package app.visor

import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import android.util.Size
import java.util.concurrent.Executors

/**
 * The small picture of a saved file, as Android makes it: a frame of a video, a picture itself, the cover of a song.
 * Made away from the screen's thread, only for rows that are shown, and kept in memory only.
 */
object FileStills {
    private val kept = object : LruCache<String, Bitmap>(8_000_000) { override fun sizeOf(key: String, picture: Bitmap) = picture.byteCount }
    /** Files that have none, so that they are not asked for again and again. */
    private val none = mutableSetOf<String>()
    private val waiting = HashMap<String, MutableList<(Bitmap) -> Unit>>()
    private val worker = Executors.newFixedThreadPool(2)

    /** Replaced in tests. */
    var load: (Uri) -> Bitmap? = { App.context.contentResolver.loadThumbnail(it, Size(216, 144), null) }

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
