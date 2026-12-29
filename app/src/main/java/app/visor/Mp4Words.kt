package app.visor

import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mp4.FragmentedMp4Extractor
import androidx.media3.extractor.text.SubtitleParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/** Subtitles that a stream packs into MP4 ("wvtt"), written out as the WebVTT file that they were made from. The words stay as they are. */
object Mp4Words {
    private data class Cue(val name: String, val settings: String, val words: String)

    private class Timed(val cue: Cue, val start: Long, var end: Long)

    /**
     * [data] is the beginning of the file and its pieces, one after the other. [shift] moves its clock to that of the film, and [end] is
     * where the last words stop, both in microseconds. Null where these are not such subtitles.
     */
    fun vtt(data: ByteArray, shift: Long, end: Long): String? {
        val samples = read(data) ?: return null
        val cues = mutableListOf<Timed>()
        var open = listOf<Timed>()
        samples.forEachIndexed { at, (time, bytes) ->
            val start = time + shift
            val until = samples.getOrNull(at + 1)?.let { it.first + shift } ?: maxOf(end, start)
            // Words that stay while others come and go are written again in each piece of time. They are one line.
            open = cuesIn(bytes).map { cue -> open.firstOrNull { it.cue == cue && it.end == start }?.also { it.end = until } ?: Timed(cue, start, until).also { cues += it } }
        }
        val written = cues.filter { it.end > 0 && it.end > it.start }.joinToString("") { timed ->
            val name = if (timed.cue.name.isEmpty()) "" else "${timed.cue.name}\n"
            val settings = if (timed.cue.settings.isEmpty()) "" else " ${timed.cue.settings}"
            "\n$name${clock(maxOf(timed.start, 0))} --> ${clock(timed.end)}$settings\n${timed.cue.words}\n"
        }
        return "WEBVTT\n$written"
    }

    private fun clock(time: Long) = (time / 1000).let { "%02d:%02d:%02d.%03d".format(java.util.Locale.ROOT, it / 3_600_000, it / 60_000 % 60, it / 1000 % 60, it % 1000) }

    /** The boxes of one piece of time: "vttc" holds words, and "vtte" says that there are none. */
    private fun boxes(data: ByteArray): List<Pair<String, ByteArray>> {
        val found = mutableListOf<Pair<String, ByteArray>>()
        var at = 0
        while (at + 8 <= data.size) {
            val size = ByteBuffer.wrap(data, at, 4).int
            if (size < 8 || size > data.size - at) break
            found += String(data, at + 4, 4, Charsets.ISO_8859_1) to data.copyOfRange(at + 8, at + size)
            at += size
        }
        return found
    }

    private fun cuesIn(sample: ByteArray) = boxes(sample).filter { it.first == "vttc" }.map { (_, inside) ->
        val parts = boxes(inside).associate { it.first to it.second.decodeToString() }
        Cue(parts["iden"].orEmpty(), parts["sttg"].orEmpty(), parts["payl"].orEmpty().trimEnd('\n'))
    }

    /** Each piece of time with its start, in microseconds. */
    private fun read(data: ByteArray): List<Pair<Long, ByteArray>>? {
        val samples = mutableListOf<Pair<Long, ByteArray>>()
        var isWords = false
        val track = object : TrackOutput {
            private var held = ByteArrayOutputStream()

            override fun format(format: Format) {
                isWords = format.sampleMimeType == MimeTypes.APPLICATION_MP4VTT
            }

            override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int {
                val buffer = ByteArray(length)
                val count = input.read(buffer, 0, length)
                if (count > 0) held.write(buffer, 0, count)
                return count
            }

            override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
                val buffer = ByteArray(length)
                data.readBytes(buffer, 0, length)
                held.write(buffer)
            }

            override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
                val all = held.toByteArray()
                samples += timeUs to all.copyOfRange(all.size - offset - size, all.size - offset)
                held = ByteArrayOutputStream().also { it.write(all, all.size - offset, offset) }
            }
        }
        val extractor = FragmentedMp4Extractor(SubtitleParser.Factory.UNSUPPORTED, FragmentedMp4Extractor.FLAG_EMIT_RAW_SUBTITLE_DATA)
        extractor.init(object : ExtractorOutput {
            override fun track(id: Int, type: Int): TrackOutput = track
            override fun endTracks() {}
            override fun seekMap(seekMap: SeekMap) {}
        })
        val position = PositionHolder()
        var from = 0L
        fun input(): DefaultExtractorInput {
            val stream = ByteArrayInputStream(data, from.toInt(), data.size - from.toInt())
            return DefaultExtractorInput(DataReader { buffer, offset, length -> stream.read(buffer, offset, length).let { if (it < 0) C.RESULT_END_OF_INPUT else it } }, from, data.size.toLong())
        }
        var input = input()
        while (true) {
            when (extractor.read(input, position)) {
                Extractor.RESULT_END_OF_INPUT -> break
                Extractor.RESULT_SEEK -> { from = position.position; input = input() }
            }
        }
        return samples.takeIf { isWords }
    }
}
