package app.visor

import android.content.pm.ActivityInfo
import android.view.View
import androidx.core.view.isVisible
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Runs the real player screen. Its video does not exist, so this is about the two layouts, not about playing. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h860dp-port-xhdpi")
class PlayerTest {
    private val video = Video("file:///nothing.mp4", "file", "video/mp4", title = "Sintel", page = "https://a.example/film")

    private fun open(): org.robolectric.android.controller.ActivityController<PlayerActivity> {
        PlayerActivity.open(Robolectric.buildActivity(androidx.activity.ComponentActivity::class.java).get(), PlayerActivity.Item(video, null))
        return Robolectric.buildActivity(PlayerActivity::class.java).setup()
    }

    private fun PlayerActivity.has(id: Int): View? = findViewById(id)

    private fun org.robolectric.android.controller.ActivityController<PlayerActivity>.turn(way: String) {
        RuntimeEnvironment.setQualifiers(way)
        get().onConfigurationChanged(RuntimeEnvironment.getApplication().resources.configuration)
        shadowOf(get().mainLooper).idle()
    }

    @Test fun `the layout follows the phone and nothing is lost on the way`() {
        val screen = open()
        val activity = screen.get()
        assertNotNull(activity.has(R.id.stage))
        assertNull(activity.has(R.id.lock))
        activity.has(R.id.full)!!.performClick()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, activity.requestedOrientation)
        screen.turn("w860dp-h411dp-land")
        assertNull(activity.has(R.id.stage))
        assertEquals("Sintel", activity.findViewById<android.widget.TextView>(R.id.title).text)
        activity.has(R.id.back)!!.performClick()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, activity.requestedOrientation)
        screen.turn("w411dp-h860dp-port")
        assertNotNull(activity.has(R.id.stage))
        activity.has(R.id.back)!!.performClick()
        assertTrue(activity.isFinishing)
        screen.pause().stop().destroy()
    }

    @Test fun `a locked screen has only its unlock button and does not turn`() {
        val screen = open()
        val activity = screen.get()
        screen.turn("w860dp-h411dp-land")
        activity.has(R.id.lock)!!.performClick()
        assertEquals(false, activity.has(R.id.controls)!!.isVisible)
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_LOCKED, activity.requestedOrientation)
        activity.onBackPressedDispatcher.onBackPressed()
        assertEquals(false, activity.isFinishing)
        assertEquals(true, activity.has(R.id.unlock)!!.isVisible)
        activity.has(R.id.unlock)!!.performClick()
        assertEquals(true, activity.has(R.id.controls)!!.isVisible)
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, activity.requestedOrientation)
        screen.pause().stop().destroy()
    }
}
