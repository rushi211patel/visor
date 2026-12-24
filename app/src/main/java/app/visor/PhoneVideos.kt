package app.visor

import android.Manifest.permission.READ_EXTERNAL_STORAGE
import android.Manifest.permission.READ_MEDIA_VIDEO
import android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import android.widget.ImageView
import androidx.core.view.isVisible
import java.util.Locale
import java.util.concurrent.Executors

/** A video that is on the phone itself, from the camera or another app. */
data class Clip(val uri: Uri, val title: String, val folder: String, val length: Long, val size: Long, val added: Long, val height: Int, val type: String) {
    val key get() = uri.toString()
    fun toVideo() = Video(key, ON_PHONE, type, size, title)
    fun describe() = listOfNotNull(if (height > 0) "${height}p" else null, if (size > 0) readableSize(size) else null, folder.ifEmpty { null }).joinToString(" · ")
}

/** Reads the list of videos on the phone. Android gives Visor only videos, and only after the user has said yes. Nothing about them leaves the phone. */
object PhoneVideos {
    /** With [SOME], the user picked single videos in Android's own question. */
    enum class Access { NONE, SOME, ALL }
    enum class Order(val title: String) { NEWEST("Newest first"), NAME("Name"), LONGEST("Longest first"), LARGEST("Largest first") }

    private val worker = Executors.newSingleThreadExecutor()
    private val painters = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())
    private val stills = object : LruCache<Uri, Bitmap>(24_000_000) { override fun sizeOf(uri: Uri, still: Bitmap) = still.byteCount }
    private val missing = mutableSetOf<Uri>()

    val permissions = when {
        Build.VERSION.SDK_INT >= 34 -> arrayOf(READ_MEDIA_VIDEO, READ_MEDIA_VISUAL_USER_SELECTED)
        Build.VERSION.SDK_INT == 33 -> arrayOf(READ_MEDIA_VIDEO)
        else -> arrayOf(READ_EXTERNAL_STORAGE)
    }

    fun access(context: Context): Access = when {
        context.checkSelfPermission(permissions[0]) == PERMISSION_GRANTED -> Access.ALL
        permissions.size > 1 && context.checkSelfPermission(permissions[1]) == PERMISSION_GRANTED -> Access.SOME
        else -> Access.NONE
    }

    fun load(done: (List<Clip>) -> Unit) = worker.execute {
        val list = runCatching { read() }.getOrDefault(emptyList())
        main.post { done(list) }
    }

    private fun read(): List<Clip> {
        val place = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val columns = arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.BUCKET_DISPLAY_NAME, MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.SIZE, MediaStore.Video.Media.DATE_ADDED, MediaStore.Video.Media.WIDTH, MediaStore.Video.Media.HEIGHT, MediaStore.Video.Media.MIME_TYPE)
        return App.context.contentResolver.query(place, columns, null, null, "${MediaStore.Video.Media.DATE_ADDED} DESC")?.use { row ->
            buildList {
                while (row.moveToNext()) {
                    // Videos are named by their shorter side, also when the phone was held upright.
                    val lines = minOf(row.getInt(6), row.getInt(7))
                    add(Clip(ContentUris.withAppendedId(place, row.getLong(0)), title(row.getString(1).orEmpty()), row.getString(2).orEmpty(), row.getLong(3), row.getLong(4), row.getLong(5) * 1000, lines, row.getString(8).orEmpty()))
                }
            }
        }.orEmpty()
    }

    /** "Holiday 2026" for "Holiday_2026.mp4". */
    fun title(name: String) = name.replace(Regex("""\.\w{2,4}$"""), "").replace('_', ' ').trim().ifEmpty { "Video" }

    /** The folders with the most videos first. */
    fun folders(clips: List<Clip>): List<String> = clips.filter { it.folder.isNotEmpty() }.groupingBy { it.folder }.eachCount().entries.sortedByDescending { it.value }.map { it.key }

    fun pick(clips: List<Clip>, folder: String?, typed: String, order: Order): List<Clip> {
        val found = clips.filter { (folder == null || it.folder == folder) && (typed.isBlank() || it.title.contains(typed.trim(), true)) }
        return when (order) {
            Order.NEWEST -> found.sortedByDescending { it.added }
            Order.NAME -> found.sortedBy { inOrder(it.title) }
            Order.LONGEST -> found.sortedByDescending { it.length }
            Order.LARGEST -> found.sortedByDescending { it.size }
        }
    }

    /** For sorting by name, with episode 2 before episode 10. */
    fun inOrder(title: String) = Regex("""\d+""").replace(title.lowercase(Locale.getDefault())) { it.value.padStart(12, '0') }

    /** Two parts of one series have the same name up to a number, such as "Show S01E02" and "Show S01E03". A year or a date, as cameras write it, is no such number. */
    fun isSeries(one: String, other: String): Boolean {
        fun start(title: String) = Regex("""\d+""").find(title)?.takeIf { it.value.length <= 4 && it.value.toInt() < 1900 }?.let { title.take(it.range.first).trim().lowercase(Locale.getDefault()) }
        return !start(one).isNullOrEmpty() && start(one) == start(other)
    }

    /** Fills [view] with a still, at once if it is known and otherwise as soon as Android has made it. */
    fun paint(uri: Uri, view: ImageView) {
        val known = stills[uri]
        view.tag = uri
        view.animate().cancel()
        view.alpha = 1f
        view.setImageBitmap(known)
        view.isVisible = known != null
        if (known != null || uri in missing) return
        painters.execute {
            // Whoever scrolls fast has already passed this one.
            if (view.tag != uri) return@execute
            val still = runCatching { App.context.contentResolver.loadThumbnail(uri, Size(480, 270), null) }.getOrNull()
            main.post {
                if (still == null) missing += uri else stills.put(uri, still)
                if (view.tag != uri || still == null) return@post
                view.setImageBitmap(still)
                view.isVisible = true
                view.alpha = 0f
                view.animate().alpha(1f).setDuration(120)
            }
        }
    }

    fun still(uri: Uri): Bitmap? = stills[uri]
}
