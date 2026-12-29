package app.visor

import android.content.ContentValues
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.offline.Download
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream

/**
 * Writes a finished download as one ordinary file into [Folder], with its subtitles beside it. Nothing is converted. The working
 * copy in Oriel is left as it is: whoever asked lets it go once the file is there.
 */
object Finish {
    /** The file that was made. */
    class Made(val place: Uri, val name: String, val words: List<Subtitle>, /** The stream had subtitles of a kind that cannot be written yet. */ val areWordsLeftOut: Boolean)

    /** Nothing was kept in the phone's folder. The message is for the person. */
    class Failed(message: String) : IOException(message)

    /** The new file as the native side writes to it. A computer that runs the tests has no such path, so they answer in its place. */
    var open: (Uri) -> Pair<String, Closeable> = { place ->
        val file = App.context.contentResolver.openFileDescriptor(place, "rw")!!
        "/proc/self/fd/${file.fd}" to file
    }

    private val files get() = App.context.contentResolver

    /** Another file as the native side reads it. */
    var read: (Uri) -> Pair<String, Closeable> = { place ->
        val file = App.context.contentResolver.openFileDescriptor(place, "r")!!
        "/proc/self/fd/${file.fd}" to file
    }

    /** The sound of a video on the phone, alone and as it is, in Music/Oriel. */
    fun sound(clip: Clip, check: () -> Unit = {}, moved: (Long) -> Unit = {}): Uri {
        if (!Downloads.fits(clip.size)) throw Failed("There is not enough free space for this.")
        val (from, held) = read(clip.uri)
        held.use {
            val gathered = Pieces.Gathered(listOf(listOf(Pieces.Source(File(from), "a", ""))), listOf(emptyList()), false)
            val told = Remux.Told { count -> moved(count); runCatching(check).isSuccess }
            for ((extension, format, type) in listOf(Triple("m4a", "mp4", "audio/mp4"), Triple("mka", "matroska", "audio/x-matroska"))) {
                check()
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, Export.fileName(clip.title, extension))
                    put(MediaStore.MediaColumns.MIME_TYPE, type)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/Oriel")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val place = files.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) ?: break
                var isThere = false
                try {
                    val (into, made) = open(place)
                    isThere = made.use { Remux.join(gathered, into, format, told) != null } && Folder.publish(place)
                    if (isThere) return place
                } finally {
                    if (!isThere) Folder.delete(place)
                }
            }
        }
        throw Failed("The sound could not be taken out of this video.")
    }

    /**
     * Not on the screen's thread: it reads and writes the whole film. [check] throws where it was cancelled, and [moved] hears how many
     * bytes are written.
     */
    fun write(download: Download, check: () -> Unit = {}, moved: (Long) -> Unit = {}): Made {
        val request = download.request
        val video = Downloads.video(request)
        val isPlain = video.kind == "file" && video.sound == null
        val bytes = maxOf(download.bytesDownloaded, download.contentLength)
        // Put end to end again and written once more, a film is on the phone three times for a moment.
        if (!Downloads.fits(if (isPlain) bytes else bytes * 2)) throw Failed("There is not enough free space to finish this video.")
        if (isPlain) {
            val name = Export.fileName(video.title, video.extension())
            val place = put(name, video.mimeType) { out ->
                val source = Downloads.source(video).setUpstreamDataSourceFactory(null).createDataSource()
                val from = DataSourceInputStream(source, DataSpec.Builder().setUri(request.uri).setKey(request.customCacheKey).build())
                if (copy(from, out, check, moved) < download.contentLength) throw Failed("The saved file is not whole. Save it again.")
            }
            return finished(place, name, video, null, null)
        }
        val folder = File(App.context.externalCacheDir ?: App.context.cacheDir, "copy-finish-${request.id}")
        try {
            val gathered = Pieces.gather(request, video, folder, check)
            val told = Remux.Told { count -> moved(count); runCatching(check).isSuccess }
            // MP4 first. It does not hold every kind, such as a VP8 picture, and then MKV does.
            // Sound alone gets the name of a sound file, so that music players take it.
            val first = if (video.isAudio) Triple("m4a", "mp4", "audio/mp4") else Triple("mp4", "mp4", "video/mp4")
            for ((extension, format, type) in listOf(first, Triple("mkv", "matroska", "video/x-matroska"))) {
                check()
                val name = Export.fileName(video.title, extension)
                var times: LongArray? = null
                val place = runCatching {
                    put(name, type) { _, made ->
                        val (path, held) = open(made)
                        held.use { times = Remux.join(gathered, path, format, told) ?: throw Unfit() }
                    }
                }.getOrElse { if (it is Unfit) null else throw it }
                if (place != null) return finished(place, name, video, gathered, times)
            }
            // A stream whose picture changes size half way, say at an advert, fits neither. Its own pieces end to end still play.
            check()
            val sections = gathered.sections
            if (video.kind == "hls" && sections.all { it.size == 1 && it[0].takes == "va" && isTransport(it[0].file) }) {
                val name = Export.fileName(video.title, "ts")
                val place = put(name, "video/mp2t") { out -> sections.forEach { section -> section[0].file.inputStream().use { copy(it, out, check, moved) } } }
                return finished(place, name, video, gathered, null)
            }
            throw Failed("This video could not be made into one file. It still plays in Oriel.")
        } finally {
            folder.deleteRecursively()
        }
    }

    private class Unfit : IOException()

    private fun isTransport(file: File) = file.inputStream().use { it.read() == 0x47 }

    private fun copy(from: InputStream, to: FileOutputStream, check: () -> Unit, moved: (Long) -> Unit): Long = from.use { input ->
        val buffer = ByteArray(1 shl 18)
        var total = 0L
        while (true) {
            check()
            val count = input.read(buffer)
            if (count < 0) break
            to.write(buffer, 0, count)
            total += count
            moved(total)
        }
        total
    }

    private fun put(name: String, type: String, write: (FileOutputStream) -> Unit) = put(name, type) { out, _ -> write(out) }

    /** A new file in the folder, unseen by others until [write] has filled it. A name that is taken gets a number, so nothing is written over. */
    private fun put(name: String, type: String, write: (FileOutputStream, Uri) -> Unit): Uri {
        val place = Folder.create(name, type) ?: throw Failed("The file could not be made on your phone.")
        var isThere = false
        try {
            files.openFileDescriptor(place, "rw")!!.use { file -> FileOutputStream(file.fileDescriptor).use { write(it, place) } }
            check(Folder.publish(place))
            isThere = true
            return place
        } finally {
            if (!isThere) Folder.delete(place)
        }
    }

    /** The subtitles go beside the video, under its name, where other players look for them. One that cannot be written leaves none behind. */
    private fun finished(place: Uri, usual: String, video: Video, gathered: Pieces.Gathered?, times: LongArray?): Made {
        val name = Export.nameAt(place, usual)
        val base = name.substringBeforeLast('.')
        val written = mutableListOf<Subtitle>()
        val taken = mutableSetOf<String>()
        fun beside(language: String, ending: String, bytes: ByteArray) {
            var mark = language.ifEmpty { "subtitles" }
            var number = 2
            while (!taken.add("$mark.$ending")) mark = "${language.ifEmpty { "subtitles" }}-${number++}"
            val type = when (ending) { "srt" -> "application/x-subrip"; "ass", "ssa" -> "text/x-ssa"; "ttml" -> "application/ttml+xml"; else -> "text/vtt" }
            written += Subtitle(put("$base.$mark.$ending", type) { it.write(bytes) }.toString(), language, kind = type)
        }
        var isLeftOut = gathered?.areWordsLeftOut == true
        try {
            // Those of the stream itself. Each language is one file over all sections.
            val sections = gathered?.words.orEmpty()
            sections.flatten().map { it.language to it.ending }.distinct().forEach { (language, ending) ->
                val parts = sections.map { section -> section.filter { it.language == language && it.ending == ending }.flatMap { it.pieces } }
                if (ending == "vtt") {
                    // Without times of the sections, as for pieces end to end, they stay as the website wrote them.
                    val text = Vtt.join(parts.mapIndexed { at, pieces -> Vtt.Section(pieces, times?.get(at * 2) ?: 0, times?.get(at * 2 + 1) ?: 0) })
                    beside(language, ending, text.toByteArray())
                } else parts.flatten().singleOrNull()?.let { beside(language, ending, it.toByteArray()) } ?: run { isLeftOut = true }
            }
            // Those that the website had in files of their own, as they are.
            video.subtitles.filter { it.url.startsWith("file:") }.forEach { subtitle ->
                val file = File(Uri.parse(subtitle.url).path.orEmpty())
                if (file.isFile) beside(subtitle.language, file.extension, file.readBytes())
            }
        } catch (problem: Exception) {
            (written.map { Uri.parse(it.url) } + place).forEach { Folder.delete(it) }
            throw Failed("The subtitles could not be written. Check the free space on your phone.")
        }
        return Made(place, name, written, isLeftOut)
    }
}
