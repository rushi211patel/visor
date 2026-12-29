package app.visor

import android.media.MediaCodecList
import android.os.Handler
import android.os.Looper
import androidx.annotation.Keep
import androidx.core.net.toUri
import androidx.javascriptengine.IsolateStartupParameters
import androidx.javascriptengine.JavaScriptSandbox
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Asks yt-dlp for the videos of a page that the finder cannot read, YouTube above all. yt-dlp only looks: what it finds goes to
 * Oriel's own player and downloader, so nothing is converted and the quality stays the original one.
 * It runs only when asked, and never with a Google account.
 */
/** What is said when a website turns away the phone's connection itself. */
const val BLOCKED = "YouTube is blocking this connection for now. Try another network, or try again later."

object Extractor {
    /** The yt-dlp that came with the app, the same as in app/requirements.txt. */
    const val INCLUDED = "2026.12.12"
    private const val LIMIT = 90_000L
    private const val NEWEST = "https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest"
    private const val DOWNLOADS = "https://github.com/yt-dlp/yt-dlp/releases/download"
    /** yt-dlp is about 3 MB. Anything far larger is not it. */
    private const val LARGEST = 40L shl 20
    private val AUDIO_ENDINGS = setOf("m4a", "mp3", "aac", "opus", "ogg", "flac", "wav")

    sealed interface Answer {
        data class Film(val video: Video) : Answer
        /** A playlist or a season: its pages, to be asked for one by one. */
        data class Several(val title: String, val entries: List<Entry>) : Answer
        data class Problem(val text: String) : Answer
    }

    data class Entry(val page: String, val title: String, val duration: Long)

    class Job {
        @Volatile var isStopped = false
            private set

        /** What runs goes on until its next question to the internet, and is not listened to. */
        fun stop() { isStopped = true }
    }

    private val main by lazy { Handler(Looper.getMainLooper()) }

    /** Looks for the videos of [page]. [done] is called once, on the screen's thread, unless the job was stopped. */
    fun ask(page: String, session: Session?, agent: String, wholeList: Boolean = false, done: (Answer) -> Unit): Job {
        val job = Job()
        val late = Runnable { if (!job.isStopped) { job.stop(); done(Answer.Problem("It took too long. Try again on a better connection.")) } }
        main.postDelayed(late, LIMIT)
        thread(name = "yt-dlp") {
            val answer = runCatching {
                // Never with a Google account: Google may close an account that is used this way.
                val cookies = if (isGoogle(page)) "" else session?.cookie.orEmpty()
                val result = python().callAttr("extract", page, Bridge(job), cookies, agent, File(App.context.cacheDir, "yt-dlp").path, wholeList)
                read(JSONObject(result.toString()), page)
            }.getOrElse { Answer.Problem("yt-dlp could not start on this phone.") }
            main.post {
                main.removeCallbacks(late)
                if (!job.isStopped) done(answer)
            }
        }
        return job
    }

    private fun isGoogle(page: String): Boolean {
        val site = Network.site(page.toUri().host.orEmpty())
        return site == "youtube.com" || site == "youtu.be" || site.startsWith("google.")
    }

    @Synchronized private fun python(): PyObject {
        if (!Python.isStarted()) Python.start(AndroidPlatform(App.context))
        val module = Python.getInstance().getModule("visor_ytdlp")
        downloaded()?.let { module.callAttr("use", it.path) }
        return module
    }

    // What yt-dlp said, turned into one video of Oriel's

    private class Format(json: JSONObject, seconds: Long) {
        val url: String = json.getString("url")
        val manifest: String = json.optString("manifest")
        val protocol: String = json.optString("protocol")
        val ext: String = json.optString("ext")
        val picture: String = json.optString("vcodec")
        val sound: String = json.optString("acodec")
        val height = json.optInt("height")
        val width = json.optInt("width")
        val bitrate = json.optDouble("tbr", 0.0)
        /** Where the website does not say, about the size that the bit rate, in thousands of bits a second, makes. */
        val size = json.optLong("size").takeIf { it > 0 } ?: (bitrate * seconds * 125).toLong()
        val preference = json.optInt("preference")
        val language: String = json.optString("language")
        val agent: String = json.optString("agent")
        val referer: String = json.optString("referer")
        val cookie: String = json.optString("cookie")
        // "none" says that there is none; nothing at all says that nobody knows.
        val hasPicture = picture != "none" && (picture.isNotEmpty() || height > 0 || ext !in AUDIO_ENDINGS)
        val hasSound = sound != "none"
    }

    /** Pictures that every phone shows well come before newer kinds that some cannot show. */
    private fun rank(format: Format) = if (format.picture.startsWith("av01")) 1 else 2

    /** The names that yt-dlp gives the kinds of picture, and Android's for the same ones. */
    private val CODECS = mapOf("av01" to "video/av01", "vp9" to "video/x-vnd.on2.vp9", "vp09" to "video/x-vnd.on2.vp9", "avc" to "video/avc", "hvc" to "video/hevc", "hev" to "video/hevc")

    private fun best(formats: List<Format>) = formats.maxWith(compareBy<Format> { it.height }.thenBy(::rank).thenBy { it.bitrate })

    /** The sound in the video's own language, and of those the one that every player and an MP4 file can hold, at the best bit rate. */
    private fun bestSound(formats: List<Format>) = formats.maxWith(compareBy<Format> { it.preference }
        .thenBy { if (it.sound.startsWith("opus") || it.sound.startsWith("mp4a")) 2 else if (it.sound.isNotEmpty()) 1 else 0 }.thenBy { it.bitrate })

    private fun typeOf(format: Format, isSound: Boolean) = when (format.ext) {
        "mp4" -> if (isSound) "audio/mp4" else "video/mp4"
        "m4a" -> "audio/mp4"
        "webm" -> if (isSound) "audio/webm" else "video/webm"
        "mp3" -> "audio/mpeg"
        else -> ""
    }

    /** [result] is what visor_ytdlp.py says about [page]. */
    fun read(result: JSONObject, page: String): Answer {
        // YouTube's own words ask for a sign-in, which Oriel never does, and a newer finder would not help either.
        result.optString("error").ifEmpty { null }?.let { return Answer.Problem(if (isGoogle(page) && "not a bot" in it) BLOCKED else "$it.") }
        result.optJSONArray("entries")?.let { list ->
            val entries = List(list.length()) { list.getJSONObject(it).run { Entry(getString("url"), optString("title"), (optDouble("duration", 0.0) * 1000).toLong()) } }
            return if (entries.isEmpty()) Answer.Problem("This list has no videos.") else Answer.Several(result.optString("title"), entries)
        }
        val duration = (result.optDouble("duration", 0.0) * 1000).toLong()
        val formats = result.optJSONArray("formats")?.let { list -> List(list.length()) { Format(list.getJSONObject(it), duration / 1000) } }.orEmpty()
        val video = film(formats, result.optBoolean("live")) ?: return Answer.Problem("No video was found on this page.")
        val isTall = formats.filter { it.height > 0 }.maxByOrNull { it.height }?.let { it.width in 1..it.height } == true
        return Answer.Film(video.copy(isTall = isTall, title = result.optString("title"), page = page, duration = duration, poster = result.optString("thumbnail"), subtitles = Video.subtitles(result).filter { it.url.startsWith("http", ignoreCase = true) }, chapters = Video.chapters(result)))
    }

    /** The best picture with the best sound: in one file, in two files, or as a stream, whichever goes highest. */
    private fun film(formats: List<Format>, isLive: Boolean): Video? {
        val direct = formats.filter { it.protocol == "https" || it.protocol == "http" }
        val pictures = direct.filter { it.hasPicture && !it.hasSound }
        val wholes = direct.filter { it.hasPicture && it.hasSound }
        val sounds = direct.filter { !it.hasPicture && it.hasSound }
        val hls = formats.filter { it.protocol.startsWith("m3u8") }
        val dash = formats.filter { "dash" in it.protocol && it.manifest.isNotEmpty() }
        // HLS unless DASH goes higher. A live stream stays HLS, which is what Oriel can record.
        val streams = if (!isLive && isHigher(dash, hls)) dash else hls.ifEmpty { dash }
        val apart = if (sounds.isEmpty()) -1 else pictures.maxOfOrNull { it.height } ?: -1
        val whole = wholes.maxOfOrNull { it.height } ?: -1
        val stream = streams.maxOfOrNull { it.height } ?: -1
        return when {
            isLive && streams.isNotEmpty() -> stream(streams, true)
            apart > whole && apart >= stream -> files(pictures, bestSound(sounds))
            wholes.isNotEmpty() && whole >= stream -> files(wholes, null)
            streams.isNotEmpty() -> stream(streams, false)
            pictures.isNotEmpty() -> files(pictures, null).copy(isSilent = true)
            sounds.isNotEmpty() -> bestSound(sounds).let { Video(it.url, "file", typeOf(it, true), it.size, referer = it.referer, agent = it.agent, sessions = sessions(listOf(it))) }
            else -> null
        }
    }

    /** Whether [dash] has a picture above all of [hls] that this phone plays, and none of its languages is missing. */
    private fun isHigher(dash: List<Format>, hls: List<Format>): Boolean {
        val top = hls.maxOfOrNull { it.height } ?: return false
        return top > 0 && dash.any { it.height > top && !isTooLarge(it) } && dash.map { it.language }.containsAll(hls.map { it.language }.filter { it.isNotEmpty() })
    }

    /** One file for each height, the best one first, and the sound that goes with all of them. */
    private fun files(formats: List<Format>, sound: Format?): Video {
        val chosen = formats.groupBy { it.height }.values.map(::best).sortedByDescending { it.height }
        val first = chosen.first()
        val heights = chosen.map { it.height }.filter { it > 0 }
        return Video(first.url, "file", typeOf(first, false), first.size, referer = first.referer, agent = first.agent, heights = heights,
            versions = if (heights.size > 1) chosen.filter { it.height > 0 }.map { Version(it.url, it.height, it.size, typeOf(it, false)) } else emptyList(),
            sound = sound?.let { Sound(it.url, it.size, typeOf(it, true)) }, sessions = sessions(chosen + listOfNotNull(sound)), most = most(chosen))
    }

    /** The best height that this phone plays, where the website also has larger pictures than it can. 0 where it has none such. */
    private fun most(formats: List<Format>): Int {
        val (large, fine) = formats.filter { it.height > 0 }.partition { isTooLarge(it) }
        return if (large.isEmpty()) 0 else fine.maxOfOrNull { it.height } ?: 0
    }

    /** Larger than 4K and beyond the video chip. Up to 4K nothing is held back, whatever the chip says of itself. Both sides count, as an upright 4K video is 3840 lines high. */
    private fun isTooLarge(format: Format): Boolean {
        if (format.width.toLong() * format.height <= 3840L * 2176) return false
        val kind = CODECS.entries.firstOrNull { format.picture.startsWith(it.key) }?.value
        return MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.none { codec ->
            !codec.isEncoder && codec.isHardwareAccelerated && codec.supportedTypes.any { type ->
                (if (kind == null) type.startsWith("video/") else type.equals(kind, ignoreCase = true)) && codec.getCapabilitiesForType(type).videoCapabilities
                    ?.run { isSizeSupported(format.width, format.height) || isSizeSupported(format.height, format.width) } == true
            }
        }
    }

    private fun stream(formats: List<Format>, isLive: Boolean): Video {
        val top = best(formats)
        val heights = formats.map { it.height }.filter { it > 0 }.distinct().sortedDescending()
        return Video(top.manifest.ifEmpty { top.url }, if (top.protocol.startsWith("m3u8")) "hls" else "dash", referer = top.referer, agent = top.agent, live = isLive,
            heights = heights, rates = heights.map { height -> (formats.filter { it.height == height }.maxOf { it.bitrate } * 1000).toLong() },
            languages = formats.map { it.language }.filter { it.isNotEmpty() }.distinct(), sessions = sessions(listOf(top)), most = most(formats))
    }

    /** What the website gave yt-dlp while it looked goes back to the same website with the video. */
    private fun sessions(formats: List<Format>): Map<String, Session> = formats.filter { it.cookie.isNotEmpty() }
        .mapNotNull { format -> Network.website(format.url)?.let { it to Session(format.cookie) } }.toMap()

    // A newer yt-dlp

    private val folder get() = File(App.context.filesDir, "yt-dlp")

    fun isNewer(one: String, than: String): Boolean {
        val first = one.split('.').map { it.toIntOrNull() ?: 0 }
        val second = than.split('.').map { it.toIntOrNull() ?: 0 }
        return (0 until maxOf(first.size, second.size)).map { (first.getOrElse(it) { 0 }) - (second.getOrElse(it) { 0 }) }.firstOrNull { it != 0 }?.let { it > 0 } == true
    }

    /** A downloaded yt-dlp that is newer than the one in the app. */
    private fun downloaded(): File? = folder.listFiles().orEmpty().filter { it.extension == "zip" && isNewer(it.nameWithoutExtension, INCLUDED) }
        .maxWithOrNull { one, other -> if (isNewer(one.nameWithoutExtension, other.nameWithoutExtension)) 1 else -1 }

    val version get() = downloaded()?.nameWithoutExtension ?: INCLUDED

    /** Websites change often, and yt-dlp with them. [done] receives a sentence for the user, on the screen's thread. */
    fun update(done: (String) -> Unit) {
        thread(name = "yt-dlp update") {
            val said = runCatching {
                val tag = JSONObject(String(get(NEWEST))).getString("tag_name")
                check(Regex("""\d{4}\.\d{2}\.\d{2}(\.\d+)?""").matches(tag))
                if (!isNewer(tag, version)) "yt-dlp $version is the newest one." else {
                    // The checksum that the release names must match, or nothing of it is used.
                    val expected = String(get("$DOWNLOADS/$tag/SHA2-256SUMS")).lineSequence().map { it.trim().split(Regex("""\s+""")) }.first { it.size == 2 && it[1] == "yt-dlp" }[0]
                    val program = get("$DOWNLOADS/$tag/yt-dlp")
                    val actual = MessageDigest.getInstance("SHA-256").digest(program).joinToString("") { "%02x".format(it) }
                    if (!actual.equals(expected, true)) "The download was not the published file, so it was not used." else {
                        folder.mkdirs()
                        val part = File(folder, "$tag.part").apply { writeBytes(program) }
                        check(part.renameTo(File(folder, "$tag.zip")))
                        folder.listFiles().orEmpty().filter { it.name != "$tag.zip" }.forEach { it.delete() }
                        "yt-dlp is now $tag."
                    }
                }
            }.getOrDefault("yt-dlp could not be updated. Check your connection.")
            main.post { done(said) }
        }
    }

    private fun get(address: String): ByteArray = Network.plain.newBuilder().callTimeout(2, TimeUnit.MINUTES).build()
        .newCall(Request.Builder().url(address).header("User-Agent", "Oriel").build()).execute().use { answer ->
            if (!answer.isSuccessful) throw IOException("${answer.code}")
            val body = answer.body!!
            body.source().run { if (request(LARGEST + 1)) throw IOException("Too large") }
            body.bytes()
        }
}

/** What the Python side asks of Oriel. It calls these by name, so they are kept as they are. */
@Keep
class Bridge(private val job: Extractor.Job) {
    /** The same encrypted lookup as for pages, because some providers answer certain names with an address of their own. */
    fun lookup(name: String): Array<String> {
        check(!job.isStopped) { "Stopped" }
        return Network.lookup.lookup(name).mapNotNull { it.hostAddress }.toTypedArray()
    }

    fun solve(script: String): String {
        check(!job.isStopped) { "Stopped" }
        return Sandbox.run(script)
    }
}

/** Runs a script in the web view's engine, in a process of its own that reaches neither the phone's files nor the internet. */
private object Sandbox {
    private const val OLD = "Update Android System WebView in the Play Store, then try again"

    @Synchronized fun run(script: String): String {
        check(JavaScriptSandbox.isSupported()) { OLD }
        val sandbox = JavaScriptSandbox.createConnectedInstanceAsync(App.context).get(20, TimeUnit.SECONDS)
        try {
            // The website's player is a few megabytes, more than the older way of handing a script over allows.
            check(sandbox.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_EVALUATE_WITHOUT_TRANSACTION_LIMIT)) { OLD }
            val limits = IsolateStartupParameters()
            if (sandbox.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_ISOLATE_MAX_HEAP_SIZE)) limits.maxHeapSizeBytes = 512L shl 20
            return sandbox.createIsolate(limits).use { it.evaluateJavaScriptAsync(script).get(60, TimeUnit.SECONDS) }
        } finally { sandbox.close() }
    }
}
