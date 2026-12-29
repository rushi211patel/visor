package app.visor

import android.net.Uri
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.TransferListener
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.Locale

/** Subtitles that a website has in a file of their own. In a saved video, [url] is the copy on the phone. */
data class Subtitle(val url: String, val language: String = "", val label: String = "", /** For an address that has no file name to tell it by. */ val kind: String = "") {
    /** The name in the list of subtitles. */
    val title get() = label.ifEmpty { if (language.isEmpty()) "Subtitles" else languageName(language) }
    val mimeType get() = kind.ifEmpty { null } ?: subtitleType(url.toUri().lastPathSegment.orEmpty()) ?: MimeTypes.TEXT_VTT

    fun toMedia(): MediaItem.SubtitleConfiguration = MediaItem.SubtitleConfiguration.Builder(url.toUri()).setMimeType(mimeType).setLanguage(language.ifEmpty { null })
        .setLabel(title).setRoleFlags(C.ROLE_FLAG_SUBTITLE).setId(url).build()
}

/** What kind of subtitles a file has, by its name. */
fun subtitleType(name: String): String? = when (name.substringAfterLast('.').lowercase(Locale.ROOT)) {
    "srt" -> MimeTypes.APPLICATION_SUBRIP
    "vtt" -> MimeTypes.TEXT_VTT
    "ass", "ssa" -> MimeTypes.TEXT_SSA
    "ttml", "dfxp", "xml" -> MimeTypes.APPLICATION_TTML
    else -> null
}

/** Copies of subtitles for saved videos, in a folder for each. They are small, and go with their video. */
object SubtitleFiles {
    private const val LARGEST = 2_000_000
    private val all get() = File(App.context.filesDir, "subtitles")
    fun of(id: String) = File(all, id)

    /** Fetches what a website has apart from [video], into the folder of the download [id]. What cannot be had is left out. */
    fun keep(video: Video, id: String): List<Subtitle> {
        val web = Network.source(video)
        return video.subtitles.take(40).mapIndexedNotNull { index, subtitle ->
            if (subtitle.url.startsWith("file:")) return@mapIndexedNotNull subtitle
            runCatching {
                val source = web.createDataSource()
                val bytes = try {
                    source.open(DataSpec(subtitle.url.toUri()))
                    ByteArrayOutputStream().also { out ->
                        val buffer = ByteArray(1 shl 14)
                        while (true) {
                            val count = source.read(buffer, 0, buffer.size)
                            if (count == C.RESULT_END_OF_INPUT) break
                            out.write(buffer, 0, count)
                            check(out.size() <= LARGEST)
                        }
                    }.toByteArray()
                } finally { source.close() }
                val ending = subtitle.url.toUri().lastPathSegment.orEmpty().substringAfterLast('.').lowercase(Locale.ROOT).takeIf { subtitleType("x.$it") != null } ?: "vtt"
                val file = File(of(id).apply { mkdirs() }, "$index.$ending")
                file.writeBytes(bytes)
                subtitle.copy(url = Uri.fromFile(file).toString())
            }.getOrNull()
        }
    }

    /** Folders whose video is gone, such as after Android closed the app half way. */
    fun clearUnused(kept: Collection<String>) = all.listFiles().orEmpty().filter { it.name !in kept }.forEach { it.deleteRecursively() }
}

/**
 * Where subtitles come from. A file that the user picked is read from the phone by [phone], a copy kept with a saved video from its folder,
 * and everything else from where the film is. So a website's playlist cannot point at files on the phone.
 * Subtitles of a website that do not arrive are empty, and the film plays on.
 */
class SubtitleSource(private val film: DataSource, private val phone: DataSource, private val picked: () -> Uri?, private val side: () -> List<Subtitle>) : DataSource {
    private val listeners = mutableListOf<TransferListener>()
    private var used = film

    override fun open(spec: DataSpec): Long {
        val subtitle = side().firstOrNull { it.url.toUri() == spec.uri }
        used = when {
            spec.uri == picked() -> phone
            subtitle != null && subtitle.url.startsWith("file:") -> FileDataSource().also { own -> listeners.forEach(own::addTransferListener) }
            else -> film
        }
        if (subtitle == null) return used.open(spec)
        return try { used.open(spec) } catch (problem: IOException) {
            runCatching { used.close() }
            used = ByteArrayDataSource(nothing(subtitle.mimeType)).also { empty -> listeners.forEach(empty::addTransferListener) }
            used.open(spec.buildUpon().setPosition(0).setLength(C.LENGTH_UNSET.toLong()).build())
        }
    }

    /** A file of its kind without a single line. */
    private fun nothing(type: String) = when (type) {
        MimeTypes.APPLICATION_TTML -> "<tt xmlns=\"http://www.w3.org/ns/ttml\"/>"
        MimeTypes.TEXT_VTT -> "WEBVTT\n\n"
        else -> "\n"
    }.toByteArray()

    override fun read(buffer: ByteArray, offset: Int, length: Int) = used.read(buffer, offset, length)
    override fun getUri() = used.uri
    override fun getResponseHeaders() = used.responseHeaders
    override fun close() = used.close()
    override fun addTransferListener(listener: TransferListener) { listeners += listener; film.addTransferListener(listener); phone.addTransferListener(listener) }
}
