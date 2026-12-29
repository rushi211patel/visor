package app.visor

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.media3.common.MimeTypes

/** Larger than any list of videos is, so that a wrong file is not read without end. */
private const val MOST_LIST = 2_000_000
private const val MOST_ENTRIES = 2000

/** A list that only describes one stream in its pieces and qualities, as websites use it. Any other list names one video after the other. */
fun isStreamList(text: String) = "#EXT-X-TARGETDURATION" in text || "#EXT-X-STREAM-INF" in text

/** The videos and sounds that a list names with a web address, each with its name. Other places, such as files beside the list, cannot be reached. */
fun listed(text: String): List<Pair<String, String>> {
    var name: String? = null
    return text.lineSequence().map { it.trim().removePrefix("\uFEFF") }.mapNotNull { line ->
        if (line.startsWith("#EXTINF:")) { name = line.substringAfter(',', "").trim(); null }
        else if (!line.startsWith("http://") && !line.startsWith("https://")) null
        else ((name?.ifEmpty { null } ?: line.substringBefore('?').trimEnd('/').substringAfterLast('/')) to line).also { name = null }
    }.take(MOST_ENTRIES).toList()
}

private fun addressVideo(address: String, title: String, type: String = ""): Video {
    val path = address.substringBefore('?').lowercase()
    val kind = if (path.endsWith(".m3u8") || type.contains("mpegurl", ignoreCase = true)) "hls" else if (path.endsWith(".mpd") || type == MimeTypes.APPLICATION_MPD) "dash" else "file"
    return Video(address, kind, title = title)
}

/** A video that another app gives as a web address, such as a stream, with the [name] that it says for it. */
fun itemForAddress(address: String, type: String, name: String?) =
    PlayerActivity.Item(addressVideo(address, name?.ifBlank { null } ?: Uri.parse(address).lastPathSegment.orEmpty(), type), null)

/**
 * The name under which Oriel keeps what belongs to a file of another app: where it was stopped, and what was chosen for it.
 * The address that the other app gives may be another one every time, so it goes by the file's name and size.
 */
fun keptNameFor(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
        if (!it.moveToFirst() || it.isNull(0) || it.getLong(1) <= 0) null else "opened ${it.getLong(1)} ${it.getString(0)}"
    }
}.getOrNull()

/**
 * What the player gets for a file that was picked or handed over by another app: a video, a sound, a stream, or a list of web
 * addresses with all of it in the list. Null for a list with nothing that can be played.
 */
fun itemFor(context: Context, uri: Uri, isPrivate: Boolean = false): PlayerActivity.Item? {
    val name = runCatching { context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull().orEmpty()
    val type = runCatching { context.contentResolver.getType(uri) }.getOrNull().orEmpty()
    val title = PhoneVideos.title(name)
    val ending = name.substringAfterLast('.', "").lowercase()
    fun one(mime: String) = PlayerActivity.Item(Video(uri.toString(), ON_PHONE, mime, title = title, subtitles = Memory.beside(uri.toString())), null, isPrivate = isPrivate)
    if (ending == "mpd" || type == MimeTypes.APPLICATION_MPD) return one(MimeTypes.APPLICATION_MPD)
    if (ending != "m3u" && ending != "m3u8" && !type.contains("mpegurl", ignoreCase = true)) return one(type)
    val text = runCatching {
        context.contentResolver.openInputStream(uri)!!.use { input ->
            val bytes = ByteArray(MOST_LIST)
            var length = 0
            while (length < bytes.size) length += input.read(bytes, length, bytes.size - length).takeIf { it > 0 } ?: break
            String(bytes, 0, length)
        }
    }.getOrNull() ?: return null
    if (isStreamList(text)) return one(MimeTypes.APPLICATION_M3U8)
    val items = listed(text).map { (title, address) -> PlayerActivity.Item(addressVideo(address, title), null, isPrivate = isPrivate) }
    items.forEach { it.list = items }
    return items.firstOrNull()
}
