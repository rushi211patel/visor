package app.visor

import android.net.Uri
import androidx.core.net.toUri
import androidx.media3.common.util.Util
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** The kind of a [Video] that is a file on the phone. */
const val ON_PHONE = "phone"

/** A sign-in that a website gave the page. It goes back to that website and to no other. */
data class Session(val cookie: String = "", val authorization: String = "") {
    /** Never in a log or a report by accident. */
    override fun toString() = "Session"
}

/** One file of a film that a website has in several qualities. */
data class Version(val url: String, val height: Int, val size: Long = 0, val type: String = "")

/** The sound of a video that a website has in a file apart from the picture. */
data class Sound(val url: String, val size: Long = 0, val type: String = "")

/** A named part of a video, and where it starts, in milliseconds. */
data class Chapter(val at: Long, val title: String)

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
    /** By website, such as "https://a.example". */
    val sessions: Map<String, Session> = emptyMap(),
    val agent: String = "",
    /** The qualities of a stream from high to low, and beside each its bits a second where they are known. */
    val heights: List<Int> = emptyList(),
    val languages: List<String> = emptyList(),
    val live: Boolean = false,
    val isProtected: Boolean = false,
    val rates: List<Long> = emptyList(),
    /** Every quality that is a file of its own, from high to low. */
    val versions: List<Version> = emptyList(),
    /** In milliseconds, or 0. */
    val duration: Long = 0,
    /** The address on the page that led to [url]. It often still works when [url] has expired. */
    val asked: String = "",
    /** The quality that was picked for saving, or 0. */
    val height: Int = 0,
    /** A picture without sound, because the website has the sound somewhere else. */
    val isSilent: Boolean = false,
    /** Found in a private tab. */
    val isPrivate: Boolean = false,
    /** A saved stream whose pieces are kept under names of their own, so that no other download shares or deletes them. */
    val apart: Boolean = false,
    /** Subtitles that the website has in files of their own. */
    val subtitles: List<Subtitle> = emptyList(),
    /** Where the page's picture for this video is. */
    val poster: String = "",
    /** The file with the sound, where the picture's file has none. */
    val sound: Sound? = null,
    /** The parts that the website names in it, in order. */
    val chapters: List<Chapter> = emptyList(),
    /** The height that [ORIGINAL] stops at, because this phone cannot play the larger ones that the website has. 0 where it stops nowhere. */
    val most: Int = 0,
    /** Said by the page's player or the website to stand upright, so that the screen need not wait to be told. */
    val isTall: Boolean = false,
) {
    val host get() = Uri.parse(url).host.orEmpty()
    /** The last part of the address, without what follows the question mark. */
    val fileName get() = url.toUri().lastPathSegment.orEmpty()
    /** The name for places that others can see, such as notifications. */
    val publicTitle get() = if (isPrivate) null else title
    /** All qualities to choose from, from high to low. */
    val offered: List<Int> get() = versions.map { it.height }.ifEmpty { heights }

    /** What [quality] means for this video. A larger one than the phone plays is only had by naming it. */
    fun usual(quality: Int) = if (quality == ORIGINAL && most > 0) most else quality

    /** This film in another quality. Only a film in several files has another address for it. */
    fun inQuality(quality: Int): Video {
        val height = usual(quality)
        val version = (if (height > 0) versions.firstOrNull { it.height <= height } ?: versions.lastOrNull() else versions.firstOrNull()) ?: return this
        return if (version.url == url) copy(height = version.height) else copy(url = version.url, size = version.size, type = version.type, height = version.height, asked = "")
    }

    /** About how large this film is in one of its qualities, or 0 when nobody knows. */
    fun sizeIn(quality: Int): Long {
        val height = usual(quality)
        if (kind == "file") return (if (versions.isEmpty()) size else inQuality(height).size).let { if (it > 0) it + (sound?.size ?: 0) else 0 }
        val index = if (height > 0) heights.indexOfFirst { it <= height } else 0
        return (rates.getOrNull(index) ?: 0) * duration / 8000
    }
    val isAudio get() = type.startsWith("audio/")
    val isOnPhone get() = kind == ON_PHONE

    /** The sound alone as a video of its own, where the website has it in a file apart. Null where picture and sound are together. */
    fun soundAlone(): Video? = sound?.let { Video(it.url, "file", it.type.ifEmpty { "audio/mp4" }, it.size, title = title, page = page, referer = referer, origin = origin, sessions = sessions, agent = agent, duration = duration, poster = poster, isPrivate = isPrivate) }

    /** For example "Up to 1080p, Hindi, English" or "MP4, 120 MB". */
    fun describe(): String {
        val parts = mutableListOf<String>()
        if (live) parts += "Live"
        val best = if (most > 0) most else offered.firstOrNull() ?: 0
        if (height > 0) parts += "${height}p" else if (best > 0) parts += if (offered.size > 1) "Up to ${best}p" else "${best}p"
        if (kind == "file") parts += extension().uppercase(Locale.ROOT)
        val bytes = sizeIn(if (kind == "file") height else ORIGINAL)
        // A stream says how much it needs in a second, so its size is a good guess and no more.
        if (bytes > 0) parts += (if (kind == "file") "" else "about ") + readableSize(bytes)
        if (isSilent) parts += "no sound"
        val names = languages.map(::languageName).distinct()
        if (names.size > 1) parts += if (names.size > 4) "${names.size} languages" else names.joinToString(", ")
        return parts.ifEmpty { listOf("Stream") }.joinToString(" · ")
    }

    fun extension(): String = TYPES.entries.firstOrNull { it.value == type }?.key
        ?: EXTENSION.find(url)?.groupValues?.get(1)?.lowercase(Locale.ROOT)
        ?: if (type.contains("webm")) "webm" else if (type.contains("matroska")) "mkv" else "mp4"

    /** The kind of file as Android knows it. Many websites call a film "a file of some kind", which the gallery refuses. */
    val mimeType get() = type.takeIf { it.startsWith("video/") || it.startsWith("audio/") } ?: TYPES[extension()] ?: "video/mp4"

    fun toBytes(): ByteArray = JSONObject().put("url", url).put("kind", kind).put("type", type).put("size", size).put("title", title).put("page", page)
        .put("referer", referer).put("origin", origin).put("agent", agent).put("asked", asked).put("duration", duration).put("height", height).put("isPrivate", isPrivate).put("apart", apart).put("isSilent", isSilent).put("live", live).put("poster", poster).put("most", most).put("isTall", isTall)
        .put("sessions", JSONObject().also { all -> sessions.forEach { (website, session) -> all.put(website, JSONObject().put("cookie", session.cookie).put("authorization", session.authorization)) } })
        .put("versions", JSONArray(versions.map { JSONObject().put("url", it.url).put("height", it.height).put("size", it.size).put("type", it.type) }))
        .put("sound", sound?.let { JSONObject().put("url", it.url).put("size", it.size).put("type", it.type) })
        .put("heights", JSONArray(heights)).put("rates", JSONArray(rates)).put("languages", JSONArray(languages))
        .put("subtitles", JSONArray(subtitles.map { JSONObject().put("url", it.url).put("language", it.language).put("label", it.label) }))
        .put("chapters", JSONArray(chapters.map { JSONObject().put("at", it.at).put("title", it.title) })).toString().toByteArray()

    /** What is left of a video once it is on the phone. It needs no sign-in any more, and one from a private tab forgets its page. */
    fun withoutSecrets() = copy(sessions = emptyMap(), referer = "", origin = "", asked = "", versions = emptyList(), poster = "", page = if (isPrivate) "" else page)

    companion object {
        fun from(data: ByteArray) = from(JSONObject(String(data)))

        fun from(json: JSONObject) = Video(
            url = json.getString("url"), kind = json.getString("kind"), type = json.optString("type"), size = json.optLong("size"),
            title = json.optString("title"), page = json.optString("page"), referer = json.optString("referer"), origin = json.optString("origin"),
            agent = json.optString("agent"), live = json.optBoolean("live"), isProtected = json.optBoolean("isProtected"),
            heights = json.list("heights").mapNotNull { it.toIntOrNull() }, languages = json.list("languages"), rates = json.list("rates").mapNotNull { it.toLongOrNull() },
            versions = versions(json), sound = json.optJSONObject("sound")?.run { Sound(getString("url"), optLong("size"), optString("type")) }, subtitles = subtitles(json), chapters = chapters(json), poster = json.optString("poster"), duration = json.optLong("duration"), asked = json.optString("asked"), height = json.optInt("height"), isSilent = json.optBoolean("isSilent"), isPrivate = json.optBoolean("isPrivate"), apart = json.optBoolean("apart"), most = json.optInt("most"), isTall = json.optBoolean("isTall"),
            sessions = buildMap {
                // The finder and older versions of Oriel name a cookie without its website, which is the one of the address.
                fun add(address: String, cookie: String, authorization: String = "") { if (cookie.isNotEmpty() || authorization.isNotEmpty()) Network.website(address)?.let { put(it, Session(cookie, authorization)) } }
                add(json.optString("asked"), json.optString("askedCookie"))
                add(json.getString("url"), json.optString("cookie"), json.optString("authorization"))
                json.optJSONObject("sessions")?.let { all -> all.keys().forEach { website -> all.getJSONObject(website).run { add(website, optString("cookie"), optString("authorization")) } } }
            },
        )

        fun subtitles(json: JSONObject, name: String = "subtitles"): List<Subtitle> = json.optJSONArray(name)?.let { list ->
            List(list.length()) { list.getJSONObject(it).run { Subtitle(getString("url"), optString("language"), optString("label")) } }
        }.orEmpty()

        fun chapters(json: JSONObject): List<Chapter> = json.optJSONArray("chapters")?.let { list ->
            List(list.length()) { list.getJSONObject(it).run { Chapter(getLong("at"), optString("title")) } }
        }.orEmpty()

        fun versions(json: JSONObject): List<Version> = json.optJSONArray("versions")?.let { list ->
            List(list.length()) { list.getJSONObject(it).run { Version(getString("url"), getInt("height"), optLong("size"), optString("type")) } }.sortedByDescending { it.height }
        }.orEmpty()
    }
}

/** The usual types of video and music files, each under the ending that goes with it. */
private val TYPES = mapOf(
    "mp4" to "video/mp4", "webm" to "video/webm", "mkv" to "video/x-matroska", "mov" to "video/quicktime", "avi" to "video/x-msvideo", "3gp" to "video/3gpp", "3g2" to "video/3gpp2",
    "ogv" to "video/ogg", "wmv" to "video/x-ms-wmv", "flv" to "video/x-flv", "mpg" to "video/mpeg", "ts" to "video/mp2t", "mp3" to "audio/mpeg", "m4a" to "audio/mp4", "aac" to "audio/aac",
    "ogg" to "audio/ogg", "opus" to "audio/opus", "wav" to "audio/wav", "flac" to "audio/flac",
)
private val EXTENSION = Regex("""\.(mp4|webm|m4v|mkv|mov|avi|3gp|3g2|ogv|wmv|flv|mpg|mpeg|asf|ts|m2ts|mts|mp3|m4a|aac|ogg|opus|wav|flac)(?:$|[?#])""", RegexOption.IGNORE_CASE)

private val BETWEEN = Regex("""\s+(?:\||-|–|—|·|::|:)\s+""")
/** Words of which a part of a title is made when it only sells the website. */
private val SELLING = setOf("watch", "online", "free", "download", "downloads", "streaming", "stream", "hd", "full", "movie", "movies", "video", "videos", "borrow", "and", "for", "in", "now", "here", "quality", "best", "high")
private val ONLINE = Regex("""\s+(?:full\s+(?:movie|video)\s+)?(?:watch\s+)?online(?:\s+(?:for\s+)?free)?(?:\s+in\s+(?:full\s+)?hd)?\s*$""", RegexOption.IGNORE_CASE)

/** A page's title without what its website says about itself: "Sintel - YouTube" is "Sintel". In doubt, it stays as it is. */
fun cleanTitle(title: String, url: String): String {
    val site = Home.siteName(url).lowercase().filter { it.isLetterOrDigit() }
    fun isAboutTheWebsite(part: String): Boolean {
        val words = part.lowercase().split(Regex("""[^\p{L}\p{N}]+""")).filter { it.isNotEmpty() }
        return words.all { it in SELLING } || site.length > 2 && words.size <= 4 && site in words.joinToString("")
    }
    var left = title.trim()
    // Only from the end, where websites put their own name. The film's name comes first.
    while (true) {
        val cut = BETWEEN.findAll(left).lastOrNull() ?: break
        if (!isAboutTheWebsite(left.substring(cut.range.last + 1))) break
        left = left.substring(0, cut.range.first)
    }
    if (ONLINE.containsMatchIn(left)) left = left.replace(ONLINE, "").replace(Regex("""^watch\s+""", RegexOption.IGNORE_CASE), "")
    return left.trim().ifEmpty { title }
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

/** The number and its unit stay on one line. */
fun readableSize(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> String.format(Locale.US, "%.1f\u00a0GB", bytes / 1e9)
    bytes >= 1_000_000 -> "${bytes / 1_000_000}\u00a0MB"
    else -> "${(bytes / 1000).coerceAtLeast(1)}\u00a0KB"
}

/** "2 h 28 min", "14 min" or "40 s". */
fun readableTime(time: Long): String {
    val minutes = (time + 30_000) / 60_000
    return if (minutes >= 60) "${minutes / 60} h" + (if (minutes % 60 > 0) " ${minutes % 60} min" else "") else if (minutes > 0) "$minutes min" else "${time / 1000} s"
}

/** How long a video is: to the second while that still tells two apart, so that it agrees with the time on its picture. */
fun readableLength(time: Long): String {
    val seconds = time / 1000
    if (seconds >= 600) return readableTime(seconds / 60 * 60_000)
    if (seconds < 60) return "$seconds s"
    return "${seconds / 60} min" + if (seconds % 60 > 0) " ${seconds % 60} s" else ""
}

/**
 * What tells one video of a page from another: the end of its address, without what may change from visit to visit,
 * such as the question after it, a passing key or the size. In doubt it says less, never something that is new each time.
 */
fun videoMark(address: String): String = Uri.parse(address).pathSegments.takeLast(2)
    .map { it.replace(SIZE_IN_NAME, "") }
    .filterNot { isPassingKey(it.substringBeforeLast('.')) }
    .joinToString("/")

private val SIZE_IN_NAME = Regex("""(?<![0-9])(?:2160|1440|1080|720|576|540|480|360|240|144)p(?![a-z0-9])""", RegexOption.IGNORE_CASE)

/** A time, or letters and digits thrown together. */
private fun isPassingKey(part: String): Boolean {
    if (part.length < 8) return false
    if (part.all(Char::isDigit)) return part.length >= 9
    val turns = part.zipWithNext().count { (one, two) -> one.isLetter() && two.isDigit() || one.isDigit() && two.isLetter() }
    return turns >= 3 || part.length >= 24 && part.any(Char::isDigit)
}
