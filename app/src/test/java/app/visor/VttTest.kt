package app.visor

import org.junit.Assert.assertEquals
import org.junit.Test

class VttTest {
    private fun piece(clock: Long, vararg blocks: String) = (listOf("WEBVTT\nX-TIMESTAMP-MAP=MPEGTS:$clock,LOCAL:00:00:00.000") + blocks).joinToString("\n\n")

    @Test fun `pieces become one file, with words, place and style as they were`() {
        val style = "STYLE\n::cue { color: yellow }"
        val long = "00:00:03.000 --> 00:00:05.000 position:10% line:0 align:start\n<i>Still here</i>\nsecond line"
        val joined = Vtt.join(listOf(Vtt.Section(listOf(
            // The picture's clock started at 10 seconds, so these times count from there.
            piece(900_000, style, "1\n00:00:01.500 --> 00:00:02.000\nनमस्ते", long),
            piece(900_000, style, long, "00:06.000 --> 00:07.000\nBye")), from = 10_000)))
        assertEquals("WEBVTT\n\n$style\n\n1\n00:00:01.500 --> 00:00:02.000\nनमस्ते\n\n" +
            "00:00:03.000 --> 00:00:05.000 position:10% line:0 align:start\n<i>Still here</i>\nsecond line\n\n00:00:06.000 --> 00:00:07.000\nBye\n", joined)
    }

    @Test fun `a later section starts where the film before it ends`() {
        val joined = Vtt.join(listOf(
            Vtt.Section(listOf(piece(90_000, "00:00:00.500 --> 00:00:01.000\nOne")), from = 1_000),
            // Its clock started anew, at 7 seconds.
            Vtt.Section(listOf(piece(630_000, "00:00:00.500 --> 00:00:01.000\nTwo")), from = 7_000, at = 60_000)))
        assertEquals("WEBVTT\n\n00:00:00.500 --> 00:00:01.000\nOne\n\n00:01:00.500 --> 00:01:01.000\nTwo\n", joined)
    }

    @Test fun `a clock that went round is still read`() {
        // The picture began just before the clock's end, the words just after it started again.
        val from = (1L shl 33) / 90 - 1_000
        assertEquals("WEBVTT\n\n00:00:02.000 --> 00:00:03.000\nOn\n", Vtt.join(listOf(Vtt.Section(listOf(piece(90_000, "00:00:00.000 --> 00:00:01.000\nOn")), from = from))))
    }

    @Test fun `times of the film stay, whatever the file is written with, and notes and words before the start go`() {
        val part = "\uFEFFWEBVTT\r\n\r\nNOTE made by hand\r\n\r\n01:02:03.004 --> 01:02:04.000\r\nLate\r\n"
        assertEquals("WEBVTT\n\n01:02:03.004 --> 01:02:04.000\nLate\n", Vtt.join(listOf(Vtt.Section(listOf(part), from = 5_000, at = 9_000))))
        assertEquals("WEBVTT\n", Vtt.join(listOf(Vtt.Section(listOf(piece(0, "00:00:01.000 --> 00:00:02.000\nGone")), from = 10_000))))
    }
}
