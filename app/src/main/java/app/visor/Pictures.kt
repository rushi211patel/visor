package app.visor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.util.LruCache
import androidx.core.graphics.scale
import androidx.media3.common.C
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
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
    private val folder by lazy { File(App.context.filesDir, "pictures").apply { mkdirs() } }
    private val loaded = object : LruCache<String, Bitmap>(16_000_000) { override fun sizeOf(key: String, picture: Bitmap) = picture.byteCount }
    private val missing = mutableSetOf<String>()
    /** One thread for writing and removing stills, so that the screen never waits and nothing overtakes anything. */
    private val disk = Executors.newSingleThreadExecutor()
    /** Saved films whose still and length were already looked for since the app started. */
    private val seen = mutableSetOf<String>()

    /** The file's name says nothing about the film. */
    private fun file(of: String) = File(folder, MessageDigest.getInstance("SHA-256").digest(of.toByteArray()).take(16).joinToString("") { "%02x".format(it) } + ".jpg")

    fun of(key: String): Bitmap? = loaded[key] ?: if (key in missing) null else {
        val picture = BitmapFactory.decodeFile(file(key).path, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 })
        if (picture == null) missing += key else loaded.put(key, picture)
        picture
    }

    /** The still as it is stored, a JPEG. Small enough to read straight away. */
    fun bytes(key: String): ByteArray? = if (key in missing) null else runCatching { file(key).readBytes() }.getOrNull()

    /** Keeps a still, unless it is as good as black. It takes a moment, so screens use [keepLater]. */
    fun keep(of: String, picture: Bitmap) { if (write(of, picture)) changed(of) }

    /** Like [keep], on a thread of its own. [done] hears on the screen's thread that there is a new still. */
    fun keepLater(of: String, picture: Bitmap, done: () -> Unit = {}) = disk.execute { if (write(of, picture)) App.context.mainExecutor.execute { changed(of); done() } }

    private fun write(of: String, picture: Bitmap): Boolean {
        if (isDark(picture)) return false
        val small = if (picture.width > WIDTH) picture.scale(WIDTH, picture.height * WIDTH / picture.width) else picture
        return runCatching { file(of).outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 85, it) } }.getOrDefault(false)
    }

    private fun changed(of: String) {
        loaded.remove(of)
        missing -= of
    }

    fun isDark(picture: Bitmap): Boolean {
        val dots = picture.scale(16, 9)
        val light = (0 until 16 * 9).map { Color.luminance(dots.getPixel(it % 16, it / 16)) }
        return light.average() < 0.004
    }

    fun forget(key: String) { disk.execute { file(key).delete() }; loaded.remove(key); missing += key; seen -= key }

    /** Leaves only the stills of the films in [kept]. */
    fun clear(kept: Collection<String>) {
        val stay = kept.map { file(it).name }.toSet()
        disk.execute { folder.listFiles().orEmpty().filter { it.name !in stay }.forEach { it.delete() } }
        loaded.evictAll()
    }

    /** Looks once for the length and a still of a saved film. Reads only what is on the phone. */
    fun prepare(download: Download, done: () -> Unit) {
        val id = download.request.id
        // Once for each film since the app started. The list asks again and again.
        if (!seen.add(id)) return
        val video = Video.from(download.request.data)
        // Whether there is a still is enough to know. Reading them all would slow a long list down, as they do not all fit in memory.
        if (video.isAudio || Memory.length(id) > 0 && file(id).exists()) return
        val item = download.request.toMediaItem()
        val sources = DefaultMediaSourceFactory(App.context).setDataSourceFactory(Downloads.source(video).setUpstreamDataSourceFactory(null))
        val reader = MetadataRetriever.Builder(App.context, item).setMediaSourceFactory(sources).build()
        reader.retrieveDurationUs().then { found ->
            reader.close()
            val length = found?.takeIf { it != C.TIME_UNSET }?.div(1000) ?: 0
            if (length > 0) { Memory.setLength(id, length); done() }
            if (of(id) != null) return@then
            val stills = FrameExtractor.Builder(App.context, item).setMediaSourceFactory(sources).build()
            // Far enough in to be past titles, not so far that it gives the ending away.
            stills.getFrame(length / 5).then { still -> stills.close(); still?.let { keepLater(id, it.bitmap, done) } }
        }
    }

    private fun <T> ListenableFuture<T>.then(action: (T?) -> Unit) = Futures.addCallback(this, object : FutureCallback<T> {
        override fun onSuccess(result: T) = action(result)
        override fun onFailure(error: Throwable) = action(null)
    }, App.context.mainExecutor)
}
