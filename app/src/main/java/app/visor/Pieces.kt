package app.visor

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.StreamKey
import androidx.media3.common.util.UriUtil
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.dash.manifest.DashManifestParser
import androidx.media3.exoplayer.dash.manifest.RangedUri
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParser
import androidx.media3.exoplayer.offline.DownloadRequest
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * A finished download lies on the phone in the pieces the website sent. This puts them end to end again, one whole file for the picture
 * and one for each sound, read from the phone alone. Nothing inside a piece is changed. An ordinary encrypted piece is opened with the key
 * that was saved with it, as the player does.
 */
object Pieces {
    /** One file to repack. [takes] is what to use of it, "va" for both, "v" or "a". */
    class Source(val file: File, val takes: String, val language: String = "")

    /** The subtitles of one language in one section. [pieces] are whole files of the kind that [ending] names. */
    class Words(val language: String, val ending: String, val pieces: List<String>)

    /** A film is one or more sections after each other, each with its own clock. Every section has the same files in the same order. */
    class Gathered(val sections: List<List<Source>>, val words: List<List<Words>>, val areWordsLeftOut: Boolean = false)

    /** What cannot be put together. Its message is for the log. */
    class Unfit(why: String) : IOException(why)

    /** Writes the files into [folder]. It takes as long as copying them, so never on the screen's thread. [check] throws to stop. */
    fun gather(request: DownloadRequest, video: Video, folder: File, check: () -> Unit = {}): Gathered {
        folder.mkdirs()
        val reader = Reader(video, check)
        return when (video.kind) {
            "hls" -> hls(request, reader, folder)
            "dash" -> dash(request, reader, folder)
            else -> whole(request, video, reader, folder)
        }
    }

    private class Reader(video: Video, val check: () -> Unit) {
        private val source: DataSource.Factory = Downloads.source(video).setUpstreamDataSourceFactory(null)

        fun copy(spec: DataSpec, out: OutputStream, key: ByteArray? = null, iv: ByteArray? = null) {
            val from = source.createDataSource()
            try {
                from.open(spec)
                var input: java.io.InputStream = object : java.io.InputStream() {
                    private val one = ByteArray(1)
                    override fun read() = if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
                    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                        check()
                        return from.read(buffer, offset, length).let { if (it == C.RESULT_END_OF_INPUT) -1 else it }
                    }
                }
                if (key != null) input = CipherInputStream(input, Cipher.getInstance("AES/CBC/PKCS7Padding").apply { init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv)) })
                input.copyTo(out, 1 shl 16)
            } finally {
                from.close()
            }
        }

        fun bytes(spec: DataSpec) = ByteArrayOutputStream().also { copy(spec, it) }.toByteArray()
    }

    private fun whole(request: DownloadRequest, video: Video, reader: Reader, folder: File): Gathered {
        val key = request.customCacheKey ?: request.uri.toString()
        val sound = video.sound
        fun file(name: String, url: Uri, cacheKey: String, takes: String) = Source(File(folder, name).also { file ->
            file.outputStream().use { reader.copy(DataSpec.Builder().setUri(url).setKey(cacheKey).build(), it) }
        }, takes)
        val files = if (sound == null) listOf(file("picture", request.uri, key, "va"))
            else listOf(file("picture", request.uri, key, "v"), file("sound", Uri.parse(sound.url), soundKey(key), "a"))
        return Gathered(listOf(files), listOf(emptyList()))
    }

    // HLS

    private fun hls(request: DownloadRequest, reader: Reader, folder: File): Gathered {
        fun parse(url: Uri) = HlsPlaylistParser().parse(url, reader.bytes(DataSpec(url)).inputStream())
        val top = parse(request.uri)
        class Track(val url: Uri, var takes: String, val language: String)
        val tracks = mutableListOf<Track>()
        val words = mutableListOf<Pair<Uri, String>>()
        if (top is HlsMultivariantPlaylist) {
            val keys = request.streamKeys
            fun chosen(group: Int) = keys.filter { it.groupIndex == group }.map(StreamKey::streamIndex).sorted()
            // Without a choice, all of it was saved, and the best is taken.
            val variant = chosen(HlsMultivariantPlaylist.GROUP_INDEX_VARIANT).firstOrNull()?.let { top.variants.getOrNull(it) }
                ?: top.variants.maxByOrNull { it.format.bitrate } ?: throw Unfit("no picture in the list")
            val sounds = chosen(HlsMultivariantPlaylist.GROUP_INDEX_AUDIO).mapNotNull { top.audios.getOrNull(it) }
                .mapNotNull { rendition -> rendition.url?.takeIf { it != variant.url }?.let { Track(it, "a", rendition.format.language.orEmpty()) } }
            tracks += Track(variant.url, if (sounds.isEmpty()) "va" else "v", "")
            tracks += sounds
            chosen(HlsMultivariantPlaylist.GROUP_INDEX_SUBTITLE).mapNotNull { top.subtitles.getOrNull(it) }
                .forEach { rendition -> rendition.url?.let { words += it to rendition.format.language.orEmpty() } }
        } else {
            tracks += Track(request.uri, "va", "")
        }
        fun sections(url: Uri): List<Pair<HlsMediaPlaylist, List<IndexedValue<HlsMediaPlaylist.Segment>>>> {
            val list = parse(url) as? HlsMediaPlaylist ?: throw Unfit("a list of lists")
            return list.segments.withIndex().filterNot { it.value.hasGapTag }.groupBy { it.value.relativeDiscontinuitySequence }.toSortedMap().values.map { list to it }
        }
        val saved = tracks.map { sections(it.url) }
        val count = saved.first().size
        if (count == 0) throw Unfit("an empty list")
        if (saved.any { it.size != count }) throw Unfit("picture and sound break in different places")
        val files = (0 until count).map { section ->
            tracks.mapIndexed { number, track ->
                val (list, segments) = saved[number][section]
                Source(File(folder, "$section-$number").also { file -> file.outputStream().buffered().use { join(list, segments, reader, it) } }, track.takes, track.language)
            }
        }
        var isLeftOut = false
        val written = words.flatMap { (url, language) ->
            val parts = sections(url)
            val texts = parts.map { (list, segments) ->
                segments.map { segment -> ByteArrayOutputStream().also { join(list, listOf(segment), reader, it) }.toString("UTF-8") }
            }
            if (texts.flatten().any { !it.removePrefix("\uFEFF").startsWith("WEBVTT") }) { isLeftOut = true; emptyList() }
            // A list without breaks of its own counts through the whole film.
            else texts.mapIndexed { section, pieces -> minOf(section, count - 1) to Words(language, "vtt", pieces) }
        }
        return Gathered(files, (0 until count).map { section -> written.filter { it.first == section }.map { it.second } }, isLeftOut)
    }

    private fun join(list: HlsMediaPlaylist, segments: List<IndexedValue<HlsMediaPlaylist.Segment>>, reader: Reader, out: OutputStream) {
        var head: HlsMediaPlaylist.Segment? = null
        for ((index, segment) in segments) {
            if (segment.drmInitData != null) throw Unfit("protected")
            fun piece(part: HlsMediaPlaylist.SegmentBase) {
                val address = part.fullSegmentEncryptionKeyUri
                val key = address?.let { reader.bytes(DataSpec(UriUtil.resolveToUri(list.baseUri, it))) }
                if (key != null && key.size != 16) throw Unfit("an unusual key")
                // Where the list names no number to start the lock with, the piece's place in the stream is it.
                val iv = key?.let { bytes(part.encryptionIV ?: java.lang.Long.toHexString(list.mediaSequence + index)) }
                val length = if (part.byteRangeLength == C.LENGTH_UNSET.toLong()) C.LENGTH_UNSET.toLong() else part.byteRangeLength
                reader.copy(DataSpec(UriUtil.resolveToUri(list.baseUri, part.url), part.byteRangeOffset, length), out, key, iv)
            }
            val first = segment.initializationSegment
            if (first != null && (head == null || first.url != head.url || first.byteRangeOffset != head.byteRangeOffset)) { piece(first); head = first }
            piece(segment)
        }
    }

    /** The sixteen bytes that a number in hexadecimal names, such as "0x1F". */
    private fun bytes(hex: String): ByteArray {
        val digits = hex.removePrefix("0x").removePrefix("0X").padStart(32, '0').takeLast(32)
        return ByteArray(16) { digits.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    // DASH

    private fun dash(request: DownloadRequest, reader: Reader, folder: File): Gathered {
        val manifest = DashManifestParser().parse(request.uri, reader.bytes(DataSpec(request.uri)).inputStream())
        var isLeftOut = false
        val files = mutableListOf<List<Source>>()
        val words = mutableListOf<List<Words>>()
        for (period in 0 until manifest.periodCount) {
            val sets = manifest.getPeriod(period).adaptationSets
            val keys = request.streamKeys.filter { it.periodIndex == period }
                // Without a choice, all of it was saved, and the best of each kind is taken.
                .ifEmpty { sets.indices.map { set -> StreamKey(period, set, sets[set].representations.indices.maxBy { sets[set].representations[it].format.bitrate }) } }
                .sortedWith(compareBy({ sets[it.groupIndex].type != C.TRACK_TYPE_VIDEO }, { it.groupIndex }, { it.streamIndex }))
            val sources = mutableListOf<Source>()
            val written = mutableListOf<Words>()
            keys.forEach { key ->
                val set = sets[key.groupIndex]
                val representation = set.representations[key.streamIndex]
                val base = representation.baseUrls.first().url
                val language = representation.format.language.orEmpty()
                fun copy(part: RangedUri, out: OutputStream) {
                    val url = part.resolveUri(base)
                    reader.copy(DataSpec.Builder().setUri(url).setPosition(part.start).setLength(part.length).setKey(representation.cacheKey ?: url.toString()).build(), out)
                }
                fun join(out: OutputStream) {
                    val index = representation.index
                    if (index == null) {
                        // One file that holds its own list of pieces. Its length is that of what was saved: without it, reading
                        // goes on past the end and asks the website for more.
                        val key = representation.cacheKey ?: base
                        val saved = Downloads.savedLength(key) ?: throw Unfit("a part of a file is missing")
                        reader.copy(DataSpec.Builder().setUri(base).setKey(key).setLength(saved).build(), out)
                        return
                    }
                    representation.initializationUri?.let { copy(it, out) }
                    val length = manifest.getPeriodDurationUs(period)
                    val first = index.firstSegmentNum
                    for (number in first until first + index.getSegmentCount(length)) copy(index.getSegmentUrl(number), out)
                }
                if (set.type == C.TRACK_TYPE_TEXT) {
                    val type = representation.format.sampleMimeType ?: representation.format.containerMimeType
                    // Words may be cut into as many pieces as the picture.
                    val count = representation.index?.getSegmentCount(manifest.getPeriodDurationUs(period)) ?: 1L
                    fun whole() = ByteArrayOutputStream().also(::join).toByteArray()
                    when {
                        type == MimeTypes.APPLICATION_MP4VTT -> {
                            val start = manifest.getPeriod(period).startMs * 1000
                            val length = manifest.getPeriodDurationUs(period)
                            val text = Mp4Words.vtt(whole(), start - representation.presentationTimeOffsetUs, if (length == C.TIME_UNSET) 0 else start + length)
                            if (text == null) isLeftOut = true else written += Words(language, "vtt", listOf(text))
                        }
                        type == MimeTypes.TEXT_VTT && count > 1 -> written += Words(language, "vtt", representation.index!!.let { index ->
                            (index.firstSegmentNum until index.firstSegmentNum + count).map { number -> ByteArrayOutputStream().also { copy(index.getSegmentUrl(number), it) }.toString("UTF-8") }
                        })
                        type == MimeTypes.TEXT_VTT -> written += Words(language, "vtt", listOf(whole().decodeToString()))
                        type == MimeTypes.APPLICATION_TTML && count == 1L -> written += Words(language, "ttml", listOf(whole().decodeToString()))
                        else -> isLeftOut = true
                    }
                } else {
                    val file = File(folder, "$period-${sources.size}")
                    file.outputStream().buffered().use(::join)
                    sources += Source(file, if (set.type == C.TRACK_TYPE_VIDEO) "v" else "a", language)
                }
            }
            if (sources.isEmpty()) throw Unfit("nothing in a section")
            // A picture that holds its sound keeps it.
            if (sources.size == 1) sources[0] = Source(sources[0].file, "va", sources[0].language)
            files += sources
            words += written
        }
        if (files.any { it.size != files.first().size }) throw Unfit("the sections have different tracks")
        return Gathered(files, words, isLeftOut)
    }
}
