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

/** One still per film, taken from the film itself. They stay inside the app, where no other app can read them. */
object Pictures {
    private const val WIDTH = 720
    private val folder by lazy { File(App.context.filesDir, "pictures").apply { mkdirs() } }
    private val loaded = object : LruCache<String, Bitmap>(16_000_000) { override fun sizeOf(key: String, picture: Bitmap) = picture.byteCount }
    private val missing = mutableSetOf<String>()
    /** Saved films whose still and length were already looked for since the app started. */
    private val seen = mutableSetOf<String>()

    /** The file's name says nothing about the film. */
    private fun file(of: String) = File(folder, MessageDigest.getInstance("SHA-256").digest(of.toByteArray()).take(16).joinToString("") { "%02x".format(it) } + ".jpg")

    fun of(key: String): Bitmap? = loaded[key] ?: if (key in missing) null else {
        val picture = BitmapFactory.decodeFile(file(key).path, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 })
        if (picture == null) missing += key else loaded.put(key, picture)
        picture
    }

    /** Keeps a still, unless it is as good as black. */
    fun keep(of: String, picture: Bitmap) {
        if (isDark(picture)) return
        val small = if (picture.width > WIDTH) picture.scale(WIDTH, picture.height * WIDTH / picture.width) else picture
        runCatching { file(of).outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 85, it) } }
        loaded.remove(of)
        missing -= of
    }

    fun isDark(picture: Bitmap): Boolean {
        val dots = picture.scale(16, 9)
        val light = (0 until 16 * 9).map { Color.luminance(dots.getPixel(it % 16, it / 16)) }
        return light.average() < 0.004
    }

    fun forget(key: String) { file(key).delete(); loaded.remove(key); missing += key; seen -= key }

    /** Leaves only the stills of films that are still saved. */
    fun clear(saved: Collection<String>) {
        val stay = saved.map { file(it).name }.toSet()
        folder.listFiles().orEmpty().filter { it.name !in stay }.forEach { it.delete() }
        loaded.evictAll()
    }

    /** Looks once for the length and a still of a saved film. Reads only what is on the phone. */
    fun prepare(download: Download, done: () -> Unit) {
        val id = download.request.id
        if (Video.from(download.request.data).isAudio || Memory.length(id) > 0 && of(id) != null || !seen.add(id)) return
        val video = Video.from(download.request.data)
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
            stills.getFrame(length / 5).then { still -> stills.close(); still?.let { keep(id, it.bitmap); done() } }
        }
    }

    private fun <T> ListenableFuture<T>.then(action: (T?) -> Unit) = Futures.addCallback(this, object : FutureCallback<T> {
        override fun onSuccess(result: T) = action(result)
        override fun onFailure(error: Throwable) = action(null)
    }, App.context.mainExecutor)
}
