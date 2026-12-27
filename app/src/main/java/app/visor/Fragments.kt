package app.visor

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.ChunkIndex
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ForwardingExtractor
import androidx.media3.extractor.ForwardingExtractorOutput
import androidx.media3.extractor.ForwardingExtractorsFactory
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.mp4.FragmentedMp4Extractor
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** What plays [data]. A film made in pieces that nowhere says how long it is still gets its length, and can be jumped through. */
fun mediaSources(context: Context, data: DataSource.Factory, download: DownloadRequest? = null): DefaultMediaSourceFactory {
    // What was saved is kept under its own name, which need not be its address.
    val key = download?.let { request -> { uri: Uri -> request.customCacheKey?.takeIf { uri == request.uri } } }
    return DefaultMediaSourceFactory(context, Fragments(data, key ?: { null })).setDataSourceFactory(data)
}

/**
 * Some websites serve an MP4 cut into pieces with no total length and no list of where each piece starts, so a player cannot
 * show the one or jump by the other. Each piece says at its head where it belongs in time, so those heads alone are read.
 */
private class Fragments(private val data: DataSource.Factory, private val keyOf: (Uri) -> String?) : ForwardingExtractorsFactory(DefaultExtractorsFactory()) {
    override fun createExtractors(uri: Uri, headers: Map<String, List<String>>): Array<Extractor> = super.createExtractors(uri, headers)
        .map { if (it.underlyingImplementation is FragmentedMp4Extractor) Indexed(it, uri) else it }.toTypedArray()

    private inner class Indexed(extractor: Extractor, private val uri: Uri) : ForwardingExtractor(extractor) {
        @Volatile private var isReleased = false
        private var length = C.LENGTH_UNSET.toLong()

        override fun init(output: ExtractorOutput) = super.init(object : ForwardingExtractorOutput(output) {
            override fun seekMap(seekMap: SeekMap) {
                if (seekMap.isSeekable || length <= 0) return super.seekMap(seekMap)
                val lock = Any()
                val done = CountDownLatch(1)
                var found: SeekMap? = null
                var isLate = false
                thread(name = "fragments") {
                    val index = runCatching { index(uri, length) { isReleased } }.getOrNull()
                    synchronized(lock) {
                        found = index
                        done.countDown()
                        // The film has started meanwhile; it learns its length now.
                        if (isLate && !isReleased && index != null) output.seekMap(index)
                    }
                }
                // A short wait, so that a film of ordinary length opens where it was left. A very long one starts and is measured meanwhile.
                done.await(WAIT, TimeUnit.MILLISECONDS)
                synchronized(lock) {
                    isLate = done.count > 0
                    output.seekMap(found ?: seekMap)
                }
            }
        })

        override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
            length = input.length
            return super.read(input, seekPosition)
        }

        override fun release() {
            isReleased = true
            super.release()
        }
    }

    private fun read(uri: Uri, position: Long, count: Int): ByteBuffer {
        val source = data.createDataSource()
        try {
            source.open(DataSpec.Builder().setUri(uri).setKey(keyOf(uri)).setPosition(position).setLength(count.toLong()).build())
            val bytes = ByteArray(count)
            var filled = 0
            while (filled < count) {
                val got = source.read(bytes, filled, count - filled)
                if (got == C.RESULT_END_OF_INPUT) break
                filled += got
            }
            return ByteBuffer.wrap(bytes, 0, filled).slice()
        } finally { source.close() }
    }

    /** Where each piece of the file of [length] bytes starts, in bytes and in time. Null if it is not such a file. */
    private fun index(uri: Uri, length: Long, isStopped: () -> Boolean): ChunkIndex? {
        val offsets = ArrayList<Long>()
        val times = ArrayList<Long>()
        var track = 0
        var scale = 0L
        var usual = 0L
        var end = 0L
        var at = 0L
        var head = ByteBuffer.allocate(0)
        var headAt = 0L
        /** [count] bytes from [from], asking again only for what is not at hand. */
        fun bytes(from: Long, count: Int): ByteBuffer? {
            if (from < headAt || from + count > headAt + head.limit()) {
                head = read(uri, from, minOf(maxOf(count.toLong(), HEAD), length - from).toInt())
                headAt = from
            }
            val start = (from - headAt).toInt()
            return if (start + count > head.limit()) null else head.duplicate().apply { position(start); limit(start + count) }.slice()
        }
        while (at + 8 <= length) {
            if (isStopped() || offsets.size > MOST) return null
            val header = bytes(at, minOf(16, length - at).toInt()) ?: return null
            var size = header.getInt(0).toLong() and 0xffffffffL
            val type = header.getInt(4)
            if (size == 1L && header.limit() == 16) size = header.getLong(8)
            if (size == 0L) size = length - at
            // A file that was cut off keeps what is whole.
            if (size < 8 || at + size > length) break
            if (type == MOOV || type == MOOF) {
                if (size > LARGEST) return null
                val box = bytes(at, size.toInt()) ?: return null
                if (type == MOOV) {
                    val tracks = box.boxes(TRAK)
                    // The picture's own clock, or the sound's when there is no picture.
                    val chosen = tracks.firstOrNull { it.box(MDIA)?.box(HDLR)?.getInt(16) == VIDE } ?: tracks.firstOrNull() ?: return null
                    val tkhd = chosen.box(TKHD) ?: return null
                    track = tkhd.getInt(if (tkhd.get(8).toInt() == 1) 28 else 20)
                    val mdhd = chosen.box(MDIA)?.box(MDHD) ?: return null
                    scale = mdhd.getInt(if (mdhd.get(8).toInt() == 1) 28 else 20).toLong()
                    usual = box.box(MVEX)?.boxes(TREX)?.firstOrNull { it.getInt(12) == track }?.getInt(20)?.toLong() ?: 0
                } else {
                    val traf = box.boxes(TRAF).firstOrNull { it.box(TFHD)?.getInt(12) == track }
                    if (traf != null) {
                        val tfdt = traf.box(TFDT)
                        val start = if (tfdt == null) end else if (tfdt.get(8).toInt() == 1) tfdt.getLong(12) else tfdt.getInt(12).toLong() and 0xffffffffL
                        offsets.add(at)
                        times.add(start)
                        end = start + lasting(traf, usual)
                    }
                }
            }
            at += size
        }
        if (offsets.isEmpty() || scale <= 0 || end <= times.last()) return null
        val count = offsets.size
        fun micros(time: Long) = time / scale * C.MICROS_PER_SECOND + time % scale * C.MICROS_PER_SECOND / scale
        val startsUs = LongArray(count) { micros(times[it]) }
        return ChunkIndex(
            IntArray(count) { ((if (it + 1 < count) offsets[it + 1] else length) - offsets[it]).toInt() },
            offsets.toLongArray(),
            LongArray(count) { (if (it + 1 < count) startsUs[it + 1] else micros(end)) - startsUs[it] },
            startsUs,
        )
    }

    /** How long the pictures of one piece play, in the track's own clock. */
    private fun lasting(traf: ByteBuffer, usual: Long): Long {
        val tfhd = traf.box(TFHD)!!
        val flags = tfhd.getInt(8)
        var at = 16
        if (flags and 0x1 != 0) at += 8
        if (flags and 0x2 != 0) at += 4
        val each = if (flags and 0x8 != 0) tfhd.getInt(at).toLong() else usual
        return traf.boxes(TRUN).sumOf { run ->
            val says = run.getInt(8)
            val count = run.getInt(12)
            if (says and 0x100 == 0) return@sumOf count * each
            var from = 16 + (if (says and 0x1 != 0) 4 else 0) + if (says and 0x4 != 0) 4 else 0
            val step = 4 * Integer.bitCount(says and 0xf00)
            var total = 0L
            repeat(count) { total += run.getInt(from).toLong() and 0xffffffffL; from += step }
            total
        }
    }

    /** The boxes of a kind inside this one, each with its own header, so that places in it count from its start. */
    private fun ByteBuffer.boxes(type: Int): List<ByteBuffer> {
        val found = ArrayList<ByteBuffer>()
        var at = 8
        while (at + 8 <= limit()) {
            val size = getInt(at)
            if (size < 8 || size > limit() - at) break
            if (getInt(at + 4) == type) found.add(duplicate().apply { position(at); limit(at + size) }.slice())
            at += size
        }
        return found
    }

    private fun ByteBuffer.box(type: Int) = boxes(type).firstOrNull()

    private companion object {
        const val WAIT = 2500L
        /** Enough for the head of a piece, so that one asking is usually enough for each. */
        const val HEAD = 8192L
        const val LARGEST = 4L * 1024 * 1024
        const val MOST = 20_000
        fun code(name: String) = name.fold(0) { sum, letter -> sum shl 8 or letter.code }
        val MOOV = code("moov")
        val MOOF = code("moof")
        val TRAK = code("trak")
        val TKHD = code("tkhd")
        val MDIA = code("mdia")
        val MDHD = code("mdhd")
        val HDLR = code("hdlr")
        val VIDE = code("vide")
        val MVEX = code("mvex")
        val TREX = code("trex")
        val TRAF = code("traf")
        val TFHD = code("tfhd")
        val TFDT = code("tfdt")
        val TRUN = code("trun")
    }
}
