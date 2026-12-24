package app.visor

import android.net.Uri
import androidx.media3.common.util.Util
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** The kind of a [Video] that is a file on the phone. */
const val ON_PHONE = "phone"

/** A video that a page has loaded, with what a website needs to hand it over again. */
data class Video(
    val url: String,
    /** "hls" and "dash" are streams with several qualities. "file" is one ordinary file, and [ON_PHONE] one that is on the phone already. */
    val kind: String,
    val type: String = "",
    val size: Long = 0,
    val title: String = "",
    val page: String = "",
    val referer: String = "",
    val origin: String = "",
    val cookie: String = "",
    val agent: String = "",
    val heights: List<Int> = emptyList(),
    val languages: List<String> = emptyList(),
    val live: Boolean = false,
    val isProtected: Boolean = false,
) {
    val host get() = Uri.parse(url).host.orEmpty()
    val isAudio get() = type.startsWith("audio/")
    val isOnPhone get() = kind == ON_PHONE

    /** For example "Up to 1080p, Hindi, English" or "MP4, 120 MB". */
    fun describe(): String {
        val parts = mutableListOf<String>()
        if (live) parts += "Live"
        if (heights.isNotEmpty()) parts += if (heights.size > 1) "Up to ${heights.first()}p" else "${heights.first()}p"
        if (kind == "file") parts += (type.substringAfter('/').takeIf { it.length in 2..5 } ?: extension()).uppercase(Locale.ROOT)
        if (size > 0) parts += readableSize(size)
        val names = languages.map(::languageName).distinct()
        if (names.size > 1) parts += if (names.size > 4) "${names.size} languages" else names.joinToString(", ")
        return parts.ifEmpty { listOf("Stream") }.joinToString(" · ")
    }

    fun extension(): String = when {
        type.contains("webm") -> "webm"
        type.contains("matroska") -> "mkv"
        type == "audio/mpeg" -> "mp3"
        type == "audio/mp4" -> "m4a"
        else -> Regex("""\.(mp4|webm|m4v|mkv|mov|mp3|m4a|ogg|wav|flac)(?:$|[?#])""", RegexOption.IGNORE_CASE).find(url)?.groupValues?.get(1)?.lowercase(Locale.ROOT) ?: "mp4"
    }

    fun toBytes(): ByteArray = JSONObject().put("url", url).put("kind", kind).put("type", type).put("size", size).put("title", title).put("page", page)
        .put("referer", referer).put("origin", origin).put("cookie", cookie).put("agent", agent)
        .put("heights", JSONArray(heights)).put("languages", JSONArray(languages)).toString().toByteArray()

    companion object {
        fun from(data: ByteArray) = from(JSONObject(String(data)))

        fun from(json: JSONObject) = Video(
            url = json.getString("url"), kind = json.getString("kind"), type = json.optString("type"), size = json.optLong("size"),
            title = json.optString("title"), page = json.optString("page"), referer = json.optString("referer"), origin = json.optString("origin"),
            cookie = json.optString("cookie"), agent = json.optString("agent"), live = json.optBoolean("live"), isProtected = json.optBoolean("isProtected"),
            heights = json.list("heights").mapNotNull { it.toIntOrNull() }, languages = json.list("languages"),
        )
    }
}

fun JSONObject.list(name: String): List<String> = optJSONArray(name)?.let { array -> List(array.length()) { array.get(it).toString() } }.orEmpty()

/** A language as the phone's user calls it, such as "Hindi" for "hi" or "hin". Names that are not codes stay as they are. */
fun languageName(code: String): String {
    if (!Regex("[A-Za-z]{2,3}([-_][A-Za-z0-9]+)*").matches(code)) return code
    val locale = Locale.forLanguageTag(Util.normalizeLanguageCode(code.replace('_', '-')))
    if (locale.language.isEmpty() || locale.language == "und") return "Original"
    val name = if (locale.country.isEmpty()) locale.getDisplayLanguage(Locale.getDefault()) else locale.getDisplayName(Locale.getDefault())
    return name.replaceFirstChar { it.titlecase(Locale.getDefault()) }
}

fun readableSize(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> String.format(Locale.US, "%.1f GB", bytes / 1e9)
    bytes >= 1_000_000 -> "${bytes / 1_000_000} MB"
    else -> "${(bytes / 1000).coerceAtLeast(1)} KB"
}

/** "2 h 28 min", "14 min" or "40 s". */
fun readableTime(time: Long): String {
    val minutes = (time + 30_000) / 60_000
    return if (minutes >= 60) "${minutes / 60} h" + (if (minutes % 60 > 0) " ${minutes % 60} min" else "") else if (minutes > 0) "$minutes min" else "${time / 1000} s"
}
