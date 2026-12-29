package app.visor

/**
 * The subtitles of a stream come in pieces. This puts them into one WebVTT file that lies beside the saved video. The words, their place on
 * the picture and their style stay as the website wrote them. Only the times change, to count from the start of the saved film.
 */
object Vtt {
    /**
     * One section of a film, between two places where its clock starts anew. [parts] are its subtitle pieces in order, [from] is what the
     * picture's clock said at its start, and [at] is where it starts in the saved film, both in milliseconds.
     */
    class Section(val parts: List<String>, val from: Long = 0, val at: Long = 0)

    private data class Cue(val start: Long, val end: Long, val name: String, val settings: String, val words: String)

    /** The picture's clock counts in 90,000ths of a second and starts again after 33 bits, in milliseconds. */
    private const val ROUND = (1L shl 33) / 90

    private val TIMES = Regex("""^\s*((?:\d+:)?\d\d:\d\d\.\d{3})\s+-->\s+((?:\d+:)?\d\d:\d\d\.\d{3})(.*)$""")
    private val MAP_CLOCK = Regex("""MPEGTS:\s*(\d+)""")
    private val MAP_LOCAL = Regex("""LOCAL:\s*((?:\d+:)?\d\d:\d\d\.\d{3})""")

    fun join(sections: List<Section>): String {
        val styles = LinkedHashSet<String>()
        // A line that runs over the end of one piece is written in the next one too. It is kept once.
        val cues = LinkedHashSet<Cue>()
        for (section in sections) for (part in section.parts) {
            val blocks = part.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n').split(Regex("\n{2,}")).map { it.trim('\n') }.filter { it.isNotBlank() }
            // A piece that does not say how its times relate to the picture's clock counts from the start of the film already.
            val map = blocks.firstOrNull()?.lines()?.firstOrNull { it.startsWith("X-TIMESTAMP-MAP=") }
            val shift = map?.let {
                val clock = MAP_CLOCK.find(it)?.groupValues?.get(1)?.toLong() ?: 0
                var since = clock / 90 - section.from
                if (since < -ROUND / 2) since += ROUND
                section.at + since - (MAP_LOCAL.find(it)?.groupValues?.get(1)?.let(::millis) ?: 0)
            } ?: 0
            for (block in blocks) {
                val lines = block.lines()
                if (lines[0].startsWith("STYLE") || lines[0].startsWith("REGION")) { styles += block; continue }
                val timing = lines.indexOfFirst { TIMES.matches(it) }.takeIf { it in 0..1 } ?: continue
                val (start, end, settings) = TIMES.matchEntire(lines[timing])!!.destructured
                val until = millis(end) + shift
                if (until <= 0) continue
                cues += Cue(maxOf(millis(start) + shift, 0), until, lines.take(timing).joinToString("\n"), settings.trim(), lines.drop(timing + 1).joinToString("\n"))
            }
        }
        val written = cues.sortedBy { it.start }.map { cue ->
            listOfNotNull(cue.name.ifEmpty { null }, "${time(cue.start)} --> ${time(cue.end)}" + if (cue.settings.isEmpty()) "" else " ${cue.settings}", cue.words.ifEmpty { null }).joinToString("\n")
        }
        return (listOf("WEBVTT") + styles + written).joinToString("\n\n", postfix = "\n")
    }

    private fun millis(time: String): Long {
        val (clock, rest) = time.split('.')
        return clock.split(':').fold(0L) { sum, part -> sum * 60 + part.toLong() } * 1000 + rest.toLong()
    }

    private fun time(millis: Long) = "%02d:%02d:%02d.%03d".format(java.util.Locale.ROOT, millis / 3_600_000, millis / 60_000 % 60, millis / 1000 % 60, millis % 1000)
}
