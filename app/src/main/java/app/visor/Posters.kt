package app.visor

import android.graphics.Bitmap
import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import androidx.core.view.updateLayoutParams
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

/**
 * The picture that a page shows for its video, for the card and the list of choices. Fetched the way the page did,
 * kept in memory only, so nothing of a private tab is left behind.
 */
object Posters {
    private const val LARGEST = 3_000_000
    private const val WIDEST = 720
    private val kept = LruCache<String, Bitmap>(12)
    /** Asked for already, so that one that fails is not asked for again and again. */
    private val asked = mutableSetOf<String>()
    private val worker = Executors.newSingleThreadExecutor()
    private val main by lazy { Handler(Looper.getMainLooper()) }

    /** The picture of [video] if it is here already. Otherwise it is fetched, and [arrived] is called once it is. */
    fun of(video: Video, arrived: () -> Unit = {}): Bitmap? {
        val address = video.poster.ifEmpty { return null }
        kept.get(address)?.let { return it }
        // The website of the picture is not the phone's own network.
        if (!address.startsWith("http") || Address.isAtHome(address) || !asked.add(address)) return null
        if (asked.size > 200) asked.clear()
        worker.execute {
            val picture = runCatching { fetch(video, address) }.getOrNull() ?: return@execute
            main.post { kept.put(address, picture); arrived() }
        }
        return null
    }

    private fun fetch(video: Video, address: String): Bitmap? {
        val source = Network.source(video.copy(asked = "")).createDataSource()
        val bytes = try {
            source.open(DataSpec(address.toUri()))
            ByteArrayOutputStream().also { out ->
                val buffer = ByteArray(1 shl 15)
                while (true) {
                    val count = source.read(buffer, 0, buffer.size)
                    if (count == C.RESULT_END_OF_INPUT) break
                    out.write(buffer, 0, count)
                    check(out.size() <= LARGEST)
                }
            }.toByteArray()
        } finally { source.close() }
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
        var sample = 1
        while (size.outWidth / sample > WIDEST) sample *= 2
        val picture = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        // A tracking dot is no picture of a film.
        return picture.takeIf { it.width >= 64 && it.height >= 36 }
    }
}

/** On the card of a found video: its own picture in place of the drawing, where the page has one. */
fun ImageView.showPoster(picture: Bitmap?) {
    val density = resources.displayMetrics.density
    fun dp(value: Int) = (value * density).toInt()
    if (picture === tag) return
    tag = picture
    if (picture == null) {
        setImageResource(R.drawable.ic_film)
        imageTintList = ColorStateList.valueOf(context.getColor(R.color.on_accent))
        scaleType = ImageView.ScaleType.FIT_CENTER
        setBackgroundResource(R.drawable.round_on_accent)
        clipToOutline = false
        setPadding(dp(13), dp(13), dp(13), dp(13))
        updateLayoutParams { width = dp(52) }
        return
    }
    setImageBitmap(picture)
    imageTintList = null
    scaleType = ImageView.ScaleType.CENTER_CROP
    setBackgroundResource(R.drawable.picture_small)
    clipToOutline = true
    setPadding(0, 0, 0, 0)
    updateLayoutParams { width = dp(64) }
}
