package app.visor

import android.content.ContentValues
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.LruCache
import androidx.core.graphics.scale
import androidx.media3.common.C
import androidx.media3.exoplayer.offline.Download
import androidx.media3.inspector.MetadataRetriever
import androidx.media3.inspector.frame.FrameExtractor
import com.google.common.util.concurrent.FutureCallback
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors

/** One still per film, taken from the film itself. They stay inside the app, where no other app can read them. */
object Pictures {
    private const val WIDTH = 720
    private val folder get() = File(App.context.filesDir, "pictures").apply { mkdirs() }
    private val loaded = object : LruCache<String, Bitmap>(16_000_000) { override fun sizeOf(key: String, picture: Bitmap) = picture.byteCount }
    private val missing = mutableSetOf<String>()
    /** One thread for writing and removing stills, so that the screen never waits and nothing overtakes anything. */
    private val disk = Executors.newSingleThreadExecutor()
    /** The screen that shows these stills, to hear of one that is written while it is in view. */
    var onNew: (() -> Unit)? = null
    /** Saved films whose still and length were already looked for since the app started. */
    private val seen = mutableSetOf<String>()

    /** The file's name says nothing about the film. */
    private fun file(of: String) = File(folder, MessageDigest.getInstance("SHA-256").digest(of.toByteArray()).take(16).joinToString("") { "%02x".format(it) } + ".jpg")

    private const val SHELF = "shelf "

    /** The picture of a film in the library: one that stays, where there is one, not the last frame that was watched. */
    fun shelf(key: String): Bitmap? = of(SHELF + key) ?: of(key)

    fun of(key: String): Bitmap? = loaded[key] ?: if (key in missing) null else {
        val picture = BitmapFactory.decodeFile(file(key).path, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 })
        if (picture == null) missing += key else loaded.put(key, picture)
        picture
    }

    /**
     * The website's picture of a video that is being saved, so that its card shows what it is from the start, and goes on
     * showing it once saved. Where the website gives none, a still is taken from the film later, see [prepare].
     */
    fun keepPoster(id: String, video: Video, done: () -> Unit = {}) {
        // Not only whether the file is there: one that is empty is no picture.
        if (video.poster.isEmpty() || file(SHELF + id).length() > 0) return
        fun keepIt() { Posters.of(video)?.let { keepLater(SHELF + id, it, done) } }
        Posters.of(video, ::keepIt)?.let { keepIt() }
    }

    /** The still as it is stored, a JPEG. Small enough to read straight away. */
    fun bytes(key: String): ByteArray? = if (key in missing) null else runCatching { file(key).readBytes() }.getOrNull()

    /** Keeps a still, unless it is as good as black. It takes a moment, so screens use [keepLater]. */
    fun keep(of: String, picture: Bitmap) { if (write(of, picture)) changed(of) }

    /** Like [keep], on a thread of its own. [done] hears on the screen's thread that there is a new still. */
    fun keepLater(of: String, picture: Bitmap, done: () -> Unit = {}) = disk.execute { if (write(of, picture)) App.context.mainExecutor.execute { changed(of); done(); onNew?.invoke() } }

    private fun write(of: String, picture: Bitmap): Boolean {
        if (isDark(picture)) return false
        val small = if (picture.width > WIDTH) picture.scale(WIDTH, picture.height * WIDTH / picture.width) else picture
        return runCatching { file(of).outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 85, it) } }.getOrDefault(false)
    }

    private fun changed(of: String) {
        loaded.remove(of)
        missing -= of
    }

    /** A picture that the user asked to keep, as a photo in Pictures/Oriel. [done] hears on the screen's thread whether it was written. */
    fun keepInGallery(picture: Bitmap, title: String, done: (Boolean) -> Unit) = disk.execute {
        val resolver = App.context.contentResolver
        var made: Uri? = null
        val isDone = runCatching {
            val entry = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, galleryName(title))
                put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Oriel/")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val place = resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), entry)!!
            made = place
            resolver.openOutputStream(place)!!.use { check(picture.compress(Bitmap.CompressFormat.JPEG, 97, it)) }
            resolver.update(place, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        }.isSuccess
        // Nothing half written stays in the gallery.
        if (!isDone) made?.let { runCatching { resolver.delete(it, null, null) } }
        App.context.mainExecutor.execute { done(isDone) }
    }

    /** Without the signs that no file name allows, and short enough for any of them. */
    fun galleryName(title: String) = title.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), " ").replace(Regex("""\s+"""), " ").trim().trimStart('.').take(80).trim().ifEmpty { "Video" } + ".jpg"

    fun isDark(picture: Bitmap): Boolean {
        val dots = picture.scale(16, 9)
        val light = (0 until 16 * 9).map { Color.luminance(dots.getPixel(it % 16, it / 16)) }
        return light.average() < 0.004
    }

    fun forget(key: String) {
        listOf(key, SHELF + key).forEach { one -> disk.execute { file(one).delete() }; loaded.remove(one); missing += one }
        seen -= key
    }

    /** Removes the stills that nothing shows any more. [saved] are the numbers of the downloads. */
    fun clearUnused(saved: List<String>) = clear(ofSaved(saved) + Memory.films.map { it.key } + Memory.later.map { Later.pictureKey(it.url) })

    /** After everything was cleared, only the saved films stay, each with all of its pictures. */
    fun clearAllBut(saved: List<String>) = clear(ofSaved(saved))

    /** A saved film has the last picture that was watched and the one for its card. A film never opened has only the second. */
    private fun ofSaved(saved: List<String>) = saved + saved.map { SHELF + it }

    private fun clear(kept: Collection<String>) {
        val stay = kept.map { file(it).name }.toSet()
        disk.execute { folder.listFiles().orEmpty().filter { it.name !in stay }.forEach { it.delete() } }
        loaded.evictAll()
    }

    private val shaping = mutableSetOf<String>()
    /** How many shapes are being read now. */
    var shapesBeingRead = 0
        private set

    /**
     * Notes whether a saved film stands upright, so that the player can turn to it before the film has loaded. Else a tall
     * one would open sideways the first time, and turn a moment later. Reads only what is on the phone.
     */
    fun noteShape(download: Download) {
        val id = download.request.id
        if (Memory.knowsShape(id)) return
        val video = Video.from(download.request.data)
        if (video.isAudio || Downloads.of(id) == null || !shaping.add(id)) return
        val reader = MetadataRetriever.Builder(App.context, download.request.toMediaItem()).setMediaSourceFactory(sources(download)).build()
        shapesBeingRead++
        reader.retrieveTrackGroups().then { groups ->
            reader.close()
            shapesBeingRead--
            val picture = groups?.let { all -> (0 until all.length).map(all::get).firstOrNull { it.type == C.TRACK_TYPE_VIDEO }?.getFormat(0) }
            if (picture == null || picture.width <= 0 || picture.height <= 0) return@then
            // Phones film upright by storing the picture wide and saying to turn it.
            val isTurned = picture.rotationDegrees % 180 != 0
            val width = picture.width * picture.pixelWidthHeightRatio
            val height = picture.height.toFloat()
            Memory.setTall(id, wayFor(if (isTurned) height else width, if (isTurned) width else height) == ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
            // It may be asked again after the history was cleared.
            shaping -= id
        }
    }

    private fun sources(download: Download) = mediaSources(App.context, Downloads.source(Video.from(download.request.data)).setUpstreamDataSourceFactory(null), download.request)

    /** Looks once for the length and a still of a saved film. Reads only what is on the phone. */
    fun prepare(download: Download, done: () -> Unit) {
        noteShape(download)
        val id = download.request.id
        // Once for each film since the app started. The list asks again and again.
        if (!seen.add(id)) return
        val video = Video.from(download.request.data)
        if (video.isAudio) return
        // Whether there is a still is enough to know. Reading them all would slow a long list down, as they do not all fit in memory.
        if (Memory.length(id) > 0) {
            if (file(SHELF + id).exists()) return
            // The picture that it has now stays its picture, and nothing needs to be read from the film.
            if (file(id).exists()) return disk.execute { if (runCatching { file(id).copyTo(file(SHELF + id), overwrite = true) }.isSuccess) App.context.mainExecutor.execute { changed(SHELF + id) } }
        }
        val item = download.request.toMediaItem()
        val sources = sources(download)
        val reader = MetadataRetriever.Builder(App.context, item).setMediaSourceFactory(sources).build()
        reader.retrieveDurationUs().then { found ->
            reader.close()
            val length = found?.takeIf { it != C.TIME_UNSET }?.div(1000) ?: 0
            if (length > 0) { Memory.setLength(id, length); done() }
            if (of(SHELF + id) != null) return@then
            val stills = FrameExtractor.Builder(App.context, item).setMediaSourceFactory(sources).build()
            // Far enough in to be past titles, not so far that it gives the ending away.
            stills.getFrame(length / 5).then { still ->
                stills.close()
                still?.let { frame -> if (of(id) == null) keepLater(id, frame.bitmap); keepLater(SHELF + id, frame.bitmap, done) }
            }
        }
    }

    private fun <T> ListenableFuture<T>.then(action: (T?) -> Unit) = Futures.addCallback(this, object : FutureCallback<T> {
        override fun onSuccess(result: T) = action(result)
        override fun onFailure(error: Throwable) = action(null)
    }, App.context.mainExecutor)
}
