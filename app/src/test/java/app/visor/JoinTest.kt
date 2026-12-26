package app.visor

import android.net.Uri
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.inspector.MediaExtractorCompat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** Puts separate picture and sound into one MP4 and looks into the result. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class JoinTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private fun media(vararg names: String) = File.createTempFile("join", ".bin").apply { outputStream().use { out -> names.forEach { File("../tests/media/$it").inputStream().use { from -> from.copyTo(out) } } } }

    /** The kinds of tracks of a file, and how long each runs, in seconds. */
    private fun tracks(file: File): Map<String, Double> {
        val reader = MediaExtractorCompat(DefaultExtractorsFactory(), DefaultDataSource.Factory(context))
        reader.setDataSource(Uri.fromFile(file), 0)
        val kinds = (0 until reader.trackCount).associateWith { reader.getTrackFormat(it).getString("mime")!! }
        kinds.keys.forEach(reader::selectTrack)
        val ends = HashMap<String, Long>()
        while (reader.sampleTime >= 0) {
            val kind = kinds.getValue(reader.sampleTrackIndex)
            ends[kind] = maxOf(ends[kind] ?: 0, reader.sampleTime)
            if (!reader.advance()) break
        }
        reader.release()
        return ends.mapValues { it.value / 1e6 }
    }

    /** The languages of the sound tracks of a file, as players list them. */
    private fun soundLanguages(file: File): List<String?> {
        val reader = MediaExtractorCompat(DefaultExtractorsFactory(), DefaultDataSource.Factory(context))
        reader.setDataSource(Uri.fromFile(file), 0)
        return (0 until reader.trackCount).map(reader::getTrackFormat).filter { it.getString("mime")!!.startsWith("audio/") }.map { if (it.containsKey("language")) it.getString("language") else null }.also { reader.release() }
    }

    @Test fun `a copy can hold the sound of every language`() {
        val picture = media("hls-360-0.ts", "hls-360-1.ts")
        val english = File.createTempFile("joined", ".m4a")
        val hindi = File.createTempFile("joined", ".m4a")
        assertTrue(join(context, null, Uri.fromFile(media("hls-eng-0.ts", "hls-eng-1.ts", "hls-eng-2.ts")), english))
        assertTrue(join(context, null, Uri.fromFile(media("hls-hin-0.ts", "hls-hin-1.ts", "hls-hin-2.ts")), hindi))
        val first = File.createTempFile("joined", ".mp4")
        assertTrue(join(context, Uri.fromFile(picture), Uri.fromFile(english), first))
        val out = File.createTempFile("joined", ".mp4")
        assertTrue(join(context, Uri.fromFile(first), null, out, more = listOf(Uri.fromFile(hindi))))
        assertEquals("One picture and both sounds", 2, soundLanguages(out).size)
        assertEquals(tracks(first).getValue("video/avc"), tracks(out).getValue("video/avc"), 0.2)
    }

    @Test fun `picture and sound from two files of a stream become one MP4`() {
        val picture = media("hls-360-0.ts", "hls-360-1.ts")
        val sound = media("hls-eng-0.ts", "hls-eng-1.ts", "hls-eng-2.ts")
        val out = File.createTempFile("joined", ".mp4")
        assertTrue(join(context, Uri.fromFile(picture), Uri.fromFile(sound), out))
        val result = tracks(out)
        assertEquals(setOf("video/avc", "audio/mp4a-latm"), result.keys)
        val original = tracks(picture).values.single()
        assertEquals(original, result.getValue("video/avc"), 0.2)
        assertEquals(tracks(sound).values.single(), result.getValue("audio/mp4a-latm"), 0.2)
    }

    @Test fun `parts of a DASH stream join too, and a file that is no film leaves nothing behind`() {
        val out = File.createTempFile("joined", ".mp4")
        assertTrue(join(context, Uri.fromFile(media("dash-0-init.mp4", "dash-0-1.m4s", "dash-0-2.m4s")), Uri.fromFile(media("dash-2-init.mp4", "dash-2-1.m4s", "dash-2-2.m4s")), out))
        assertEquals(2, tracks(out).size)
        val none = File.createTempFile("joined", ".mp4")
        assertFalse(join(context, Uri.fromFile(File("../tests/media/aes.key")), null, none))
        assertFalse(none.exists())
    }
}
