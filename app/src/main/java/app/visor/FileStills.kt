package app.visor

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import android.util.Size
import java.util.concurrent.Executors

/**
 * The small picture of a saved file: a frame of a video, a picture itself, the cover of a song. Android makes it, and where it
 * makes none for a video, as for one in a folder the person chose, the frame is taken from the file.
 * Made away from the screen's thread, only for rows that are shown, and kept in memory only.
 */
object FileStills {
    private val kept = object : LruCache<String, Bitmap>(8_000_000) { override fun sizeOf(key: String, picture: Bitmap) = picture.byteCount }
    /** Files that have none, so that they are not asked for again and again. */
    private val none = mutableSetOf<String>()
    private val waiting = HashMap<String, MutableList<(Bitmap) -> Unit>>()
    private val worker = Executors.newFixedThreadPool(2)

    /** These three are replaced in tests. */
    var fromAndroid: (Uri) -> Bitmap? = { App.context.contentResolver.loadThumbnail(it, Size(216, 144), null) }
    var fromVideo: (Uri) -> Bitmap? = ::frameOf
    var load: (Uri) -> Bitmap? = { runCatching { fromAndroid(it) }.getOrNull() ?: fromVideo(it) }

    private fun frameOf(place: Uri): Bitmap? {
        if (App.context.contentResolver.getType(place)?.startsWith("video/") != true) return null
        val video = MediaMetadataRetriever()
        return try {
            video.setDataSource(App.context, place)
            video.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 216, 144)
        } finally {
            video.release()
        }
    }

    /** The picture if it is here. Otherwise null, and [arrived] hears of it on the screen's thread, if there is one. */
    fun of(place: String, arrived: (Bitmap) -> Unit): Bitmap? {
        kept[place]?.let { return it }
        if (place in none) return null
        waiting[place]?.let { it += arrived; return null }
        waiting[place] = mutableListOf(arrived)
        worker.execute {
            val picture = runCatching { load(Uri.parse(place)) }.getOrNull()
            App.context.mainExecutor.execute {
                val hear = waiting.remove(place).orEmpty()
                if (picture == null) none += place else {
                    kept.put(place, picture)
                    hear.forEach { it(picture) }
                }
            }
        }
        return null
    }
}
