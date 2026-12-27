package app.visor

import android.Manifest.permission.READ_EXTERNAL_STORAGE
import android.Manifest.permission.READ_MEDIA_VIDEO
import android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.format.DateUtils
import android.util.LruCache
import android.util.Size
import android.widget.ImageView
import androidx.core.view.isVisible
import java.util.Locale
import java.util.concurrent.Executors

/** A video that is on the phone itself, from the camera or another app. [title] is the name of its file, [name] is what people read. */
data class Clip(val uri: Uri, val title: String, val folder: String, val length: Long, val size: Long, val added: Long, val height: Int, val type: String, val name: String = title) {
    val key get() = uri.toString()
    fun toVideo() = Video(key, ON_PHONE, type, size, name)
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
            MediaStore.Video.Media.SIZE, MediaStore.Video.Media.DATE_ADDED, MediaStore.Video.Media.WIDTH, MediaStore.Video.Media.HEIGHT, MediaStore.Video.Media.MIME_TYPE, MediaStore.Video.Media.DATE_TAKEN)
        return App.context.contentResolver.query(place, columns, null, null, "${MediaStore.Video.Media.DATE_ADDED} DESC")?.use { row ->
            buildList {
                while (row.moveToNext()) {
                    // Videos are named by their shorter side, also when the phone was held upright.
                    val lines = minOf(row.getInt(6), row.getInt(7))
                    val title = title(row.getString(1).orEmpty())
                    val added = row.getLong(5) * 1000
                    // The moment it was filmed, where the file says so. A video from a chat says only when it arrived.
                    val name = readable(title, row.getLong(9).takeIf { it > 0 } ?: added)
                    add(Clip(ContentUris.withAppendedId(place, row.getLong(0)), title, row.getString(2).orEmpty(), row.getLong(3), row.getLong(4), added, lines, row.getString(8).orEmpty(), name))
                }
            }
        }.orEmpty()
    }

    /** The name that the file has, with its ending, or null when Android does not say. */
    fun fileName(uri: Uri): String? = runCatching { App.context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull()?.ifEmpty { null }

    /**
     * What [file] is called after [typed] was written over its name. It keeps its ending, and loses the signs that no folder allows.
     * Null where nothing would change, or nothing is left of the name.
     */
    fun renamed(typed: String, file: String): String? {
        val ending = file.lastIndexOf('.').takeIf { it > 0 }?.let(file::substring).orEmpty()
        var name = typed.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), " ").replace(Regex("""\s+"""), " ").trim()
        // Typed with its ending, it is not written twice.
        if (ending.isNotEmpty() && name.endsWith(ending, ignoreCase = true)) name = name.dropLast(ending.length)
        // A name that begins with a dot would hide the file.
        val bare = name.trim().trimStart('.').trim().take(120).trim()
        return (bare + ending).takeIf { bare.isNotEmpty() && it != file }
    }

    /** For a video that Android has let Visor change. */
    fun rename(uri: Uri, name: String, done: (Boolean) -> Unit) = worker.execute {
        val isDone = runCatching { App.context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, name) }, null, null) > 0 }.getOrDefault(false)
        main.post { done(isDone) }
    }

    /** "Holiday 2026" for "Holiday_2026.mp4". */
    fun title(name: String) = name.replace(Regex("""\.\w{2,4}$"""), "").replace('_', ' ').trim().ifEmpty { "Video" }

    private val screenName = Regex("""(?i)^(screen|screen ?recording|screenrecorder|record)[ -]?\d{4}[-.]?\d{2}[-.]?\d{2}.*""")
    private val chatName = Regex("""(?i)^VID-\d{8}-WA\d+.*""")
    /** A date and a time, and after them nothing that a person wrote. */
    private val cameraName = Regex("""(?i)^((PXL|VID|MOV|video)[ -]?)?(\d{8}|\d{4}-\d{2}-\d{2})[ -]?\d{2}-?\d{2}-?\d{2}[\d .~()-]*(\.[a-z]{2,5})?|(IMG|MVI|MOV) \d{4,}""")

    /** What a video is, when its name was made up by a camera or an app and says nothing to a person. Null where the name is a real one. */
    fun kindOf(title: String): String? = when {
        screenName.matches(title) -> "Screen recording"
        chatName.matches(title) -> "WhatsApp video"
        cameraName.matches(title) -> "Video"
        else -> null
    }

    /** "Video, 24 Dec, 6:30 pm" for "VID 20261224 183000". The day and time are written as the phone writes them. */
    fun readable(title: String, time: Long): String = kindOf(title)?.let { "$it, ${DateUtils.formatDateTime(App.context, time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH)}" } ?: title

    /** The folders with the most videos first. */
    fun folders(clips: List<Clip>): List<String> = clips.filter { it.folder.isNotEmpty() }.groupingBy { it.folder }.eachCount().entries.sortedByDescending { it.value }.map { it.key }

    fun pick(clips: List<Clip>, folder: String?, typed: String, order: Order): List<Clip> {
        val found = clips.filter { (folder == null || it.folder == folder) && (typed.isBlank() || it.name.contains(typed.trim(), true) || it.title.contains(typed.trim(), true)) }
        return when (order) {
            Order.NEWEST -> found.sortedByDescending { it.added }
            // Videos without a name of their own stand together by what they are, in the order they were made.
            Order.NAME -> found.sortedBy { inOrder(if (it.name == it.title) it.title else "${it.name.substringBefore(',')} ${it.added}") }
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

    /** Which of [others] is the part that comes after [one], going by name and whatever order they are listed in. */
    fun <T> nextPart(one: T, others: List<T>, name: (T) -> String): T? =
        others.filter { isSeries(name(one), name(it)) && inOrder(name(it)) > inOrder(name(one)) }.minByOrNull { inOrder(name(it)) }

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
