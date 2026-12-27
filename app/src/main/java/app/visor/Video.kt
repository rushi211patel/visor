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
) {
    val host get() = Uri.parse(url).host.orEmpty()
    /** The last part of the address, without what follows the question mark. */
    val fileName get() = url.toUri().lastPathSegment.orEmpty()
    /** The name for places that others can see, such as notifications. */
    val publicTitle get() = if (isPrivate) null else title
    /** All qualities to choose from, from high to low. */
    val offered: List<Int> get() = versions.map { it.height }.ifEmpty { heights }

    /** This film in another quality. Only a film in several files has another address for it. */
    fun inQuality(height: Int): Video {
        val version = (if (height > 0) versions.firstOrNull { it.height <= height } ?: versions.lastOrNull() else versions.firstOrNull()) ?: return this
        return if (version.url == url) copy(height = version.height) else copy(url = version.url, size = version.size, type = version.type, height = version.height, asked = "")
    }

    /** About how large this film is in one of its qualities, or 0 when nobody knows. */
    fun sizeIn(height: Int): Long {
        if (kind == "file") return if (versions.isEmpty()) size else inQuality(height).size
        val index = if (height > 0) heights.indexOfFirst { it <= height } else 0
        return (rates.getOrNull(index) ?: 0) * duration / 8000
    }
    val isAudio get() = type.startsWith("audio/")
    val isOnPhone get() = kind == ON_PHONE

    /** For example "Up to 1080p, Hindi, English" or "MP4, 120 MB". */
    fun describe(): String {
        val parts = mutableListOf<String>()
        if (live) parts += "Live"
        val best = offered.firstOrNull() ?: 0
        if (height > 0) parts += "${height}p" else if (best > 0) parts += if (offered.size > 1) "Up to ${best}p" else "${best}p"
        if (kind == "file") parts += (type.substringAfter('/').takeIf { it.length in 2..5 } ?: extension()).uppercase(Locale.ROOT)
        val bytes = if (height > 0 && kind == "file") size else sizeIn(ORIGINAL)
        // A stream says how much it needs in a second, so its size is a good guess and no more.
        if (bytes > 0) parts += (if (kind == "file") "" else "about ") + readableSize(bytes)
        if (isSilent) parts += "no sound"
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
        .put("referer", referer).put("origin", origin).put("agent", agent).put("asked", asked).put("duration", duration).put("height", height).put("isPrivate", isPrivate).put("isSilent", isSilent)
        .put("sessions", JSONObject().also { all -> sessions.forEach { (website, session) -> all.put(website, JSONObject().put("cookie", session.cookie).put("authorization", session.authorization)) } })
        .put("versions", JSONArray(versions.map { JSONObject().put("url", it.url).put("height", it.height).put("size", it.size).put("type", it.type) }))
        .put("heights", JSONArray(heights)).put("rates", JSONArray(rates)).put("languages", JSONArray(languages)).toString().toByteArray()

    /** What is left of a video once it is on the phone. It needs no sign-in any more, and one from a private tab forgets its page. */
    fun withoutSecrets() = copy(sessions = emptyMap(), referer = "", origin = "", asked = "", versions = emptyList(), page = if (isPrivate) "" else page)

    companion object {
        fun from(data: ByteArray) = from(JSONObject(String(data)))

        fun from(json: JSONObject) = Video(
            url = json.getString("url"), kind = json.getString("kind"), type = json.optString("type"), size = json.optLong("size"),
            title = json.optString("title"), page = json.optString("page"), referer = json.optString("referer"), origin = json.optString("origin"),
            agent = json.optString("agent"), live = json.optBoolean("live"), isProtected = json.optBoolean("isProtected"),
            heights = json.list("heights").mapNotNull { it.toIntOrNull() }, languages = json.list("languages"), rates = json.list("rates").mapNotNull { it.toLongOrNull() },
            versions = versions(json), duration = json.optLong("duration"), asked = json.optString("asked"), height = json.optInt("height"), isSilent = json.optBoolean("isSilent"), isPrivate = json.optBoolean("isPrivate"),
            sessions = buildMap {
                // The finder and older versions of Visor name a cookie without its website, which is the one of the address.
                fun add(address: String, cookie: String, authorization: String = "") { if (cookie.isNotEmpty() || authorization.isNotEmpty()) Network.website(address)?.let { put(it, Session(cookie, authorization)) } }
                add(json.optString("asked"), json.optString("askedCookie"))
                add(json.getString("url"), json.optString("cookie"), json.optString("authorization"))
                json.optJSONObject("sessions")?.let { all -> all.keys().forEach { website -> all.getJSONObject(website).run { add(website, optString("cookie"), optString("authorization")) } } }
            },
        )

        fun versions(json: JSONObject): List<Version> = json.optJSONArray("versions")?.let { list ->
            List(list.length()) { list.getJSONObject(it).run { Version(getString("url"), getInt("height"), optLong("size"), optString("type")) } }.sortedByDescending { it.height }
        }.orEmpty()
    }
}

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
