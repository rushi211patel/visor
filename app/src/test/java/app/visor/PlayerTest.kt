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

    @Test fun `a screen that is built anew goes on with its video, and a closed one keeps nothing`() {
        val second = video.copy(url = "file:///second.mp4", title = "Second")
        val items = listOf(PlayerActivity.Item(video, null), PlayerActivity.Item(second, null, isPrivate = true)).onEach { item -> item.list = emptyList() }
        items.forEach { it.list = items }
        PlayerActivity.open(Robolectric.buildActivity(androidx.activity.ComponentActivity::class.java).get(), items.first())
        val screen = Robolectric.buildActivity(PlayerActivity::class.java).setup()
        fun title() = screen.get().findViewById<android.widget.TextView>(R.id.title).text.toString()
        screen.get().has(R.id.next)!!.performClick()
        assertEquals("Second", title())
        // As after a change of the text size or of the language.
        screen.recreate()
        assertEquals("Second", title())
        screen.get().finish()
        screen.pause().stop().destroy()
        assertTrue("The private video is still held", Robolectric.buildActivity(PlayerActivity::class.java).create().get().isFinishing)
    }

    @Test @Config(sdk = [29]) fun `before Android 13, a private video stays out of the list of open apps`() {
        fun isKeptOut(isPrivate: Boolean): Boolean {
            PlayerActivity.open(Robolectric.buildActivity(androidx.activity.ComponentActivity::class.java).get(), PlayerActivity.Item(video, null, isPrivate = isPrivate))
            val screen = Robolectric.buildActivity(PlayerActivity::class.java).setup()
            return (screen.get().window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_SECURE != 0).also { screen.get().finish(); screen.pause().stop().destroy() }
        }
        assertEquals(listOf(true, false), listOf(isKeptOut(true), isKeptOut(false)))
    }

    @Test fun `a still is written beside the screen's thread, is there afterwards, and goes when forgotten`() {
        val picture = android.graphics.Bitmap.createBitmap(64, 36, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.WHITE) }
        var toldOn: android.os.Looper? = null
        Pictures.keepLater("a film", picture) { toldOn = android.os.Looper.myLooper() }
        val end = System.currentTimeMillis() + 10_000
        while (toldOn == null && System.currentTimeMillis() < end) { shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(5) }
        assertEquals(android.os.Looper.getMainLooper(), toldOn)
        assertNotNull(Pictures.of("a film"))
        Pictures.forget("a film")
        assertNull(Pictures.of("a film"))
    }

    @Test fun `a closed sheet leaves nothing behind on the screen it was on`() {
        val screen = open()
        val activity = screen.get()
        val watchers = activity.lifecycle as androidx.lifecycle.LifecycleRegistry
        val before = watchers.observerCount
        var closed = 0
        repeat(5) {
            Sheet(activity, "A sheet").onClose { closed++ }.show(emptyList()).close()
            shadowOf(activity.mainLooper).idle()
        }
        assertEquals(before, watchers.observerCount)
        assertEquals(5, closed)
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
