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
import android.util.LruCache
import android.util.Size
import android.widget.ImageView
import androidx.core.view.isVisible
import java.util.Locale
import java.util.concurrent.Executors

/** A video that is on the phone itself, from the camera or another app. [title] is the name of its file, without the ending. */
data class Clip(val uri: Uri, val title: String, val folder: String, val length: Long, val size: Long, val added: Long, val height: Int, val type: String,
    /** Where it lies, such as "Movies/Trips/". */ val path: String = "",
    /** Taller than wide, as it is shown. */ val isTall: Boolean = false) {
    val key get() = uri.toString()
    fun toVideo() = Video(key, ON_PHONE, type, size, title, subtitles = Memory.beside(key))
    fun describe() = listOfNotNull(if (height > 0) "${height}p" else null, if (size > 0) readableSize(size) else null, folder.ifEmpty { null }).joinToString(" · ")
}

/** Reads the list of videos on the phone. Android gives Oriel only videos, and only after the user has said yes. Nothing about them leaves the phone. */
object PhoneVideos {
    /** With [SOME], the user picked single videos in Android's own question. */
    enum class Access { NONE, SOME, ALL }
    /** Where a video lies, as far as the list is told apart by it. */
    enum class Place(val title: String) { CAMERA("Camera"), /** Has the folder's own name, see [titleOf]. */ CHOSEN("Your folder"), ORIEL("Oriel"), DOWNLOAD("Download"), OTHER("Other") }

    /** The folder that was chosen for saving, or null. To learn it, Android is asked, so for a list it is asked once. */
    fun chosenFolder(): String? = Memory.saveFolder?.let { Folder.name }

    /** What the button over the list calls the folder of [clip]: a known place by its name, any other by the folder's own. */
    fun folderName(clip: Clip, chosen: String? = chosenFolder()): String {
        val place = placeOf(clip.path, chosen)
        return if (place == Place.OTHER) clip.folder.ifEmpty { place.title } else titleOf(place, chosen.orEmpty())
    }

    /** The folders that [clips] lie in: the known places first, in a fixed order, then the others by name. */
    fun folders(clips: List<Clip>, chosen: String? = chosenFolder()): List<String> = clips.map { placeOf(it.path, chosen) to folderName(it, chosen) }
        .sortedWith(compareBy({ it.first }, { it.second.lowercase(Locale.getDefault()) })).map { it.second }.distinct()

    /** What the button over the list says for [place]. */
    fun titleOf(place: Place, chosen: String = Folder.name) = if (place == Place.CHOSEN) chosen.substringAfterLast('/') else place.title

    /**
     * [path] is such as "Movies/Trips/". The folder that was chosen goes by its own name, so that nobody has to guess where
     * a video went. Oriel's are those of its usual folder, also of earlier names.
     */
    fun placeOf(path: String, chosen: String? = chosenFolder()): Place {
        val folders = path.lowercase(Locale.ROOT).trim('/')
        fun isIn(of: String) = folders == of || folders.startsWith("$of/")
        val own = chosen?.lowercase(Locale.ROOT)?.takeIf { it != Folder.USUAL.lowercase(Locale.ROOT) }
        return when {
            own != null && isIn(own) -> Place.CHOSEN
            folders.split('/').any { it == "oriel" || it == "visor" } -> Place.ORIEL
            // Screen recordings lie beside the camera's on some phones.
            isIn("dcim") && "screen" !in folders -> Place.CAMERA
            isIn("download") -> Place.DOWNLOAD
            else -> Place.OTHER
        }
    }

    /** [turned] is what the order is called the other way round. */
    enum class Order(val title: String, val turned: String) {
        NEWEST("Newest first", "Oldest first"), NAME("Name, A to Z", "Name, Z to A"), LONGEST("Longest first", "Shortest first"), LARGEST("Largest first", "Smallest first")
    }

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

    /** [done] gets null when the phone did not hand its videos over, which is not the same as having none. */
    fun load(done: (List<Clip>?) -> Unit) = worker.also {
        // A picture that could not be made the last time, such as of a video that was still being written, is tried again.
        missing.clear()
    }.execute {
        val list = runCatching { read() }.getOrNull()
        main.post { done(list) }
    }

    private fun read(): List<Clip>? {
        val place = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val columns = arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.BUCKET_DISPLAY_NAME, MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.SIZE, MediaStore.Video.Media.DATE_ADDED, MediaStore.Video.Media.WIDTH, MediaStore.Video.Media.HEIGHT, MediaStore.Video.Media.MIME_TYPE, MediaStore.Video.Media.RELATIVE_PATH,
            MediaStore.Video.Media.ORIENTATION)
        return App.context.contentResolver.query(place, columns, null, null, "${MediaStore.Video.Media.DATE_ADDED} DESC")?.use { row ->
            buildList {
                while (row.moveToNext()) {
                    // Videos are named by their shorter side, also when the phone was held upright.
                    val lines = minOf(row.getInt(6), row.getInt(7))
                    val title = title(row.getString(1).orEmpty())
                    // The size is as recorded. A video filmed upright is often recorded lying down, with a note to turn it.
                    val isTurned = row.getInt(10) % 180 != 0
                    val isTall = if (isTurned) row.getInt(6) >= row.getInt(7) else row.getInt(7) >= row.getInt(6)
                    add(Clip(ContentUris.withAppendedId(place, row.getLong(0)), title, row.getString(2).orEmpty(), row.getLong(3), row.getLong(4), row.getLong(5) * 1000, lines, row.getString(8).orEmpty(), row.getString(9).orEmpty(), isTall && lines > 0))
                }
            }
        }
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

    /** For a video that Android has let Oriel change. */
    fun rename(uri: Uri, name: String, done: (Boolean) -> Unit) = worker.execute {
        val isDone = runCatching { App.context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, name) }, null, null) > 0 }.getOrDefault(false)
        main.post { done(isDone) }
    }

    /** Android lets videos lie in these only. */
    private val VIDEO_PLACES = listOf("DCIM/", "Movies/", "Pictures/")

    /** The folders that a video can be moved or copied to: those that have videos, and Movies. */
    fun places(clips: List<Clip>): List<String> = (clips.map { it.path }.filter { path -> VIDEO_PLACES.any(path::startsWith) } + "Movies/").distinct().sortedBy { it.lowercase(Locale.getDefault()) }

    /** A new folder in Movies, or null where nothing is left of the name. */
    fun newPlace(typed: String): String? = typed.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), " ").replace(Regex("""\s+"""), " ").trim().trimStart('.').trim().take(60).trim()
        .ifEmpty { null }?.let { "Movies/$it/" }

    /** For a video that Android has let Oriel change. */
    fun move(uri: Uri, path: String, done: (Boolean) -> Unit) = worker.execute {
        val isDone = runCatching { App.context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.RELATIVE_PATH, path) }, null, null) > 0 }.getOrDefault(false)
        main.post { done(isDone) }
    }

    /** A second file with the same content in [path]. It is seen only once it is whole, and nothing is left of one that failed. */
    fun copy(clip: Clip, path: String, done: (Boolean) -> Unit) = painters.execute {
        val resolver = App.context.contentResolver
        var made: Uri? = null
        val isDone = runCatching {
            val name = fileName(clip.uri) ?: "${clip.title}.mp4"
            val entry = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, clip.type.ifEmpty { "video/mp4" })
                put(MediaStore.MediaColumns.RELATIVE_PATH, path)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val place = resolver.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), entry)!!
            made = place
            resolver.openInputStream(clip.uri)!!.use { from -> resolver.openOutputStream(place)!!.use { to -> from.copyTo(to, 1 shl 20) } }
            resolver.update(place, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        }.isSuccess
        if (!isDone) made?.let { runCatching { resolver.delete(it, null, null) } }
        main.post { done(isDone) }
    }

    /** The file's name without its ending, letter for letter, as the Rename box and other apps show it. */
    fun title(name: String) = name.replace(Regex("""\.\w{2,4}$"""), "").trim().ifEmpty { "Video" }

    fun pick(clips: List<Clip>, folder: String?, typed: String, order: Order): List<Clip> {
        val chosen = if (folder != null) chosenFolder() else null
        val found = clips.filter { (folder == null || folderName(it, chosen) == folder) && (typed.isBlank() || it.title.contains(typed.trim(), true)) }
        return when (order) {
            Order.NEWEST -> found.sortedByDescending { it.added }
            // Worked out once for each, not at every comparison.
            Order.NAME -> found.map { it to inOrder(it.title) }.sortedBy { it.second }.map { it.first }
            Order.LONGEST -> found.sortedByDescending { it.length }
            Order.LARGEST -> found.sortedByDescending { it.size }
        }
    }

    /** For sorting by name, with episode 2 before episode 10. */
    fun inOrder(title: String) = NUMBER.replace(title.lowercase(Locale.getDefault())) { it.value.padStart(12, '0') }
    private val NUMBER = Regex("""\d+""")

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
