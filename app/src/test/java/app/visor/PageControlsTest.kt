package app.visor

import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.core.view.isVisible
import app.visor.databinding.PageControlsBinding
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.WebExtension
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Which touches on a video in full screen are for the page, and which are for Visor. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w860dp-h411dp-land-xhdpi")
class PageControlsTest {
    /** What the app says to the page. */
    private class Port : WebExtension.Port() {
        val said = mutableListOf<String>()
        override fun postMessage(message: JSONObject) { said += message.toString() }
        override fun disconnect() = Unit
    }

    private val activity by lazy { Robolectric.buildActivity(ComponentActivity::class.java).also { it.get().setTheme(R.style.Theme_Visor) }.setup().get() }
    private val sound by lazy { activity.getSystemService(AudioManager::class.java) }
    private val toPage = mutableListOf<Int>()
    private val port = Port()
    private lateinit var frame: PageFrame
    private lateinit var view: PageControlsBinding
    private lateinit var controls: PageControls
    private val brightness get() = activity.window.attributes.screenBrightness
    private val volume get() = sound.getStreamVolume(AudioManager.STREAM_MUSIC)

    @Before fun start() {
        // Nothing left over from another test.
        Memory.keepsLevels = false
        Memory.keepsLevels = true
        frame = PageFrame(activity)
        frame.addView(View(activity).apply { setOnTouchListener { _, event -> toPage += event.actionMasked; true } })
        frame.layout(0, 0, 1720, 822)
        frame.getChildAt(0).layout(0, 0, 1720, 822)
        view = PageControlsBinding.inflate(activity.layoutInflater)
        activity.setContentView(view.root)
        controls = PageControls(activity, frame, view)
        controls.follow(port)
        controls.receive(JSONObject("""{"speed":1,"isFilled":false,"canFill":true}"""))
        sound.setStreamVolume(AudioManager.STREAM_MUSIC, 5, 0)
    }

    /** Moves fingers over the frame. Each step says where they are. */
    private fun touch(vararg steps: List<Pair<Int, Int>>) {
        toPage.clear()
        val start = SystemClock.uptimeMillis()
        fun send(action: Int, fingers: List<Pair<Int, Int>>, time: Long) = frame.dispatchTouchEvent(MotionEvent.obtain(start, start + time, action, fingers.size,
            Array(fingers.size) { index -> MotionEvent.PointerProperties().apply { id = index; toolType = MotionEvent.TOOL_TYPE_FINGER } },
            Array(fingers.size) { index -> MotionEvent.PointerCoords().apply { x = fingers[index].first.toFloat(); y = fingers[index].second.toFloat(); pressure = 1f; size = 1f } }, 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0))
        send(MotionEvent.ACTION_DOWN, steps[0].take(1), 0)
        if (steps[0].size > 1) send(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), steps[0], 10)
        steps.drop(1).forEachIndexed { index, fingers -> send(MotionEvent.ACTION_MOVE, fingers, 20L + index * 16) }
        if (steps.last().size > 1) send(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), steps.last(), 400)
        send(MotionEvent.ACTION_UP, steps.last().take(1), 420)
    }

    private fun slide(x1: Int, y1: Int, x2: Int, y2: Int) = touch(*Array(11) { listOf(x1 + (x2 - x1) * it / 10 to y1 + (y2 - y1) * it / 10) })
    private fun tap(x: Int, y: Int) = touch(listOf(x to y))

    @Test fun `a tap is for the page, and the buttons come and go with it`() {
        assertTrue(view.buttons.isVisible)
        tap(800, 400)
        assertEquals(listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP), toPage)
        assertEquals(false, view.buttons.isVisible)
        tap(800, 400)
        assertTrue(view.buttons.isVisible)
        shadowOf(activity.mainLooper).idleFor(java.time.Duration.ofSeconds(4))
        assertEquals(false, view.buttons.isVisible)
    }

    @Test fun `a slide up or down changes the brightness on the left and the volume on the right`() {
        slide(1400, 600, 1400, 300)
        assertTrue("$volume", volume > 5)
        assertEquals(-1f, brightness)
        // The page learns that this touch is not for it, so nothing there takes it for a tap.
        assertEquals(MotionEvent.ACTION_CANCEL, toPage.last())
        slide(1400, 200, 1400, 700)
        assertEquals(0, volume)
        slide(300, 200, 300, 700)
        assertTrue("$brightness", brightness in 0f..0.2f)
        assertTrue(view.hint.text.startsWith("Brightness"))
        // Other pages are as bright as the phone wants.
        controls.follow(null)
        assertEquals(-1f, brightness)
        assertEquals(false, view.root.isVisible)
        slide(1400, 600, 1400, 300)
        assertEquals(0, volume)
    }

    @Test fun `what was set over one video is there again for the next`() {
        slide(1400, 600, 1400, 300)
        val loud = volume
        slide(300, 200, 300, 700)
        val dim = brightness
        controls.follow(null)
        sound.setStreamVolume(AudioManager.STREAM_MUSIC, 2, 0)
        controls.follow(port)
        assertEquals(dim to loud, brightness to volume)
        // The change in loudness is said, so it does not come as a surprise.
        assertTrue(view.hint.text.toString(), view.hint.text.startsWith("Volume") && view.hint.text.endsWith("as you left it"))
        // With the switch off, the phone decides again.
        controls.follow(null)
        Memory.keepsLevels = false
        sound.setStreamVolume(AudioManager.STREAM_MUSIC, 2, 0)
        controls.follow(port)
        assertEquals(-1f to 2, brightness to volume)
    }

    @Test fun `a silent phone stays silent until its button is tapped`() {
        slide(1400, 600, 1400, 300)
        val loud = volume
        controls.follow(null)
        sound.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
        controls.follow(port)
        assertEquals(0, volume)
        assertTrue(view.sound.isVisible)
        assertEquals("Turn sound on\u00A0·\u00A0${Math.round(loud * 100f / sound.getStreamMaxVolume(AudioManager.STREAM_MUSIC))}%", view.sound.text.toString())
        view.sound.performClick()
        assertEquals(loud to false, volume to view.sound.isVisible)
        // It goes by itself, and the level from before is still the wish.
        controls.follow(null)
        sound.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
        controls.follow(port)
        shadowOf(activity.mainLooper).idleFor(java.time.Duration.ofSeconds(9))
        assertEquals(0 to false, volume to view.sound.isVisible)
        controls.follow(null)
        sound.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
        controls.follow(port)
        assertTrue(view.sound.isVisible)
        // The finger sets the volume itself, so there is nothing left to offer.
        slide(1400, 600, 1400, 300)
        assertEquals(false, view.sound.isVisible)
    }

    @Test fun `the page keeps slides sideways, slides from the edge, and its own lists`() {
        for (move in listOf({ slide(400, 400, 1200, 430) }, { slide(1400, 20, 1400, 400) }, { slide(1400, 400, 1400, 412) })) {
            move()
            assertEquals(MotionEvent.ACTION_UP, toPage.last())
        }
        toPage.clear()
        val now = SystemClock.uptimeMillis()
        fun send(action: Int, y: Float) = frame.dispatchTouchEvent(MotionEvent.obtain(now, now, action, 1400f, y, 0))
        send(MotionEvent.ACTION_DOWN, 600f)
        controls.receive(JSONObject("""{"isInList":true}"""))
        for (y in 590 downTo 300 step 10) send(MotionEvent.ACTION_MOVE, y.toFloat())
        send(MotionEvent.ACTION_UP, 300f)
        assertEquals(MotionEvent.ACTION_UP, toPage.last())
        assertEquals(listOf(5, -1f), listOf(volume, brightness))
        // Only for that one touch.
        slide(1400, 600, 1400, 300)
        assertTrue(volume > 5)
    }

    @Test fun `two fingers fill the screen and bring the whole picture back`() {
        fun fingers(apart: Int) = listOf(860 - apart to 400, 860 + apart to 400)
        touch(*Array(12) { fingers(100 + it * 25) })
        assertEquals("""{"isFilled":true}""", port.said.last())
        controls.receive(JSONObject("""{"speed":1,"isFilled":true,"canFill":true}"""))
        assertEquals(listOf("Fills the screen", "Show the whole picture"), listOf(view.hint.text, view.fit.contentDescription))
        touch(*Array(12) { fingers(375 - it * 25) })
        assertEquals("""{"isFilled":false}""", port.said.last())
        controls.receive(JSONObject("""{"speed":1,"isFilled":false,"canFill":true}"""))
        assertEquals("Whole picture", view.hint.text)
        // Without bars there is nothing to fill.
        controls.receive(JSONObject("""{"speed":1.5,"isFilled":false,"canFill":false}"""))
        assertEquals(listOf(false, "Speed: 1.5×"), listOf(view.fit.isVisible, view.speed.contentDescription))
    }

    @Test fun `the screen turns for a wide picture, unless the page or the lock decided the way`() {
        fun says(isWide: Boolean) = controls.receive(JSONObject().put("speed", 1).put("isWide", isWide))
        says(false)
        assertEquals("An upright picture stays upright", ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, activity.requestedOrientation)
        says(true)
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, activity.requestedOrientation)
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        says(true)
        assertEquals("The page's own choice stays", ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, activity.requestedOrientation)
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        view.lock.performClick()
        says(true)
        assertEquals("A locked screen does not turn", ActivityInfo.SCREEN_ORIENTATION_LOCKED, activity.requestedOrientation)
    }

    @Test @Config(qualifiers = "sw600dp-w960dp-h600dp-land-xhdpi") fun `a large screen is not turned`() {
        controls.receive(JSONObject().put("speed", 1).put("isWide", true))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, activity.requestedOrientation)
    }

    @Test fun `a locked screen gives nothing to the page until it is unlocked`() {
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        view.lock.performClick()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_LOCKED, activity.requestedOrientation)
        assertEquals(listOf(true, false, false), listOf(controls.isLocked, view.buttons.isVisible, view.unlock.isVisible))
        slide(1400, 600, 1400, 300)
        assertEquals(listOf(emptyList<Int>(), 5, false), listOf(toPage, volume, view.unlock.isVisible))
        tap(800, 400)
        assertEquals(listOf(emptyList<Int>(), true), listOf(toPage, view.unlock.isVisible))
        view.unlock.performClick()
        assertEquals(listOf(false, true, ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE), listOf(controls.isLocked, view.buttons.isVisible, activity.requestedOrientation))
        tap(800, 400)
        assertEquals(2, toPage.size)
        // The video ends while the screen is locked.
        view.lock.performClick()
        controls.follow(null)
        assertEquals(listOf(false, ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE), listOf(controls.isLocked, activity.requestedOrientation))
    }
}
