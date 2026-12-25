package app.visor

import android.content.pm.PackageInstaller
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.EOFException
import java.io.IOException
import java.util.zip.ZipException

/** Which update file is taken, and that "Stop" counts until the very end. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UpdatesTest {
    private val version = Updates.Version(2, "1.2", emptyList(), 100, "0".repeat(64), Updates.Part("small", 10), Updates.Part("whole", 100))

    private fun takes(problem: Exception?): List<String> {
        val taken = mutableListOf<String>()
        Updates.smallOrWhole(version) { part -> taken += part.file; if (part.file == "small" && problem != null) throw problem }
        return taken
    }

    @Test fun `a small update that is missing or damaged gives way to the whole one`() {
        assertEquals(listOf("small"), takes(null))
        for (problem in listOf(Updates.Mismatch(), Updates.Refused(404), EOFException(), ZipException())) assertEquals(listOf("small", "whole"), takes(problem))
    }

    @Test fun `a lost connection does not start the large download`() {
        assertThrows(IOException::class.java) { takes(IOException("unexpected end of stream")) }
    }

    @Test fun `stop pressed as the download ends still stops the update`() {
        val installer = RuntimeEnvironment.getApplication().packageManager.packageInstaller
        val session = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL))
        Updates.finish(session, isStopped = true)
        assertTrue(installer.mySessions.none { it.sessionId == session })
        assertEquals(Updates.Step.REST, Updates.step)
    }
}
