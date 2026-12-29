package app.visor

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.media3.common.C
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.recyclerview.widget.RecyclerView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.time.Duration
import kotlin.random.Random

/** What the player does beyond playing: lists, repeating, places in a video, timing, gestures, and coming back. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h860dp-port-xhdpi")
class PlayerFeaturesTest {
    private fun video(name: String) = Video("file:///$name.mp4", "file", "video/mp4", title = name, page = "https://a.example/$name")
    /** A film that is really there, so that the player learns how long it is. */
    private val film = Video(File("../tests/media/film-360.mp4").absoluteFile.toURI().toString(), ON_PHONE, "video/mp4", title = "Film")

    @Before fun fresh() {
        Memory.skipSeconds = 10
        Memory.Gesture.entries.forEach { Memory.set(it, true) }
        // What one test chose for a video is not to be found by the next one.
        Memory.videoMemory().keys.filter { it.startsWith("choices ") }.forEach { Memory.setChoices(it.removePrefix("choices "), Choices()) }
        Memory.isCaptionOff = false
        Memory.captionLanguage = null
    }

    private fun items(vararg videos: Video, isPrivate: Boolean = false) = videos.map { PlayerActivity.Item(it, null, isPrivate = isPrivate) }.also { all -> if (all.size > 1) all.forEach { it.list = all } }

    private fun watch(item: PlayerActivity.Item): ActivityController<PlayerActivity> {
        PlayerActivity.open(Robolectric.buildActivity(ComponentActivity::class.java).get(), item)
        return Robolectric.buildActivity(PlayerActivity::class.java).setup().also { idle() }
    }

    private fun idle(millis: Long = 0) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))
    private fun <T : View> ActivityController<PlayerActivity>.on(id: Int): T = get().findViewById(id)
    private fun ActivityController<PlayerActivity>.text(id: Int) = on<TextView>(id).text.toString()
    private fun ActivityController<PlayerActivity>.player() = PlayerActivity::class.java.getDeclaredField("player").apply { isAccessible = true }.get(get()) as ExoPlayer
    private fun ActivityController<PlayerActivity>.close() { get().finish(); pause().stop().destroy() }

    private fun rows(): RecyclerView {
        idle()
        val list = ShadowDialog.getLatestDialog().window!!.decorView.findViewById<RecyclerView>(R.id.list)
        list.measure(View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(6000, View.MeasureSpec.EXACTLY))
        list.layout(0, 0, 1000, 6000)
        return list
    }

    private fun titles(list: RecyclerView) = (0 until list.childCount).mapNotNull { list.getChildAt(it).findViewById<TextView>(R.id.title)?.text?.toString() }
    /** The signs with names below them, of the panel that is open. */
    private fun choices(): List<View> {
        fun all(of: View): List<View> = listOf(of) + if (of is android.view.ViewGroup) (0 until of.childCount).flatMap { all(of.getChildAt(it)) } else emptyList()
        return all(rows()).filter { it.isClickable && it.contentDescription != null }
    }
    private fun tapRow(title: String) {
        val list = rows()
        val row = (0 until list.childCount).map(list::getChildAt).firstOrNull { it.findViewById<TextView>(R.id.title)?.text?.toString() == title }
        assertTrue("No row \"$title\" among ${titles(list)}", row != null)
        row!!.performClick()
        idle()
    }

    @Test fun `repeat is chosen from a list, and a repeated list leads round`() {
        val screen = watch(items(video("One"), video("Two")).first())
        fun choose(name: String) { screen.on<View>(R.id.repeat).performClick(); tapRow(name) }
        assertFalse(screen.on<View>(R.id.previous).isEnabled)
        choose("This video")
        assertEquals(Player.REPEAT_MODE_ONE, screen.player().repeatMode)
        choose("The whole list")
        assertEquals("The list is played round by Oriel, not by the player", Player.REPEAT_MODE_OFF, screen.player().repeatMode)
        assertTrue(screen.on<View>(R.id.repeat).isActivated)
        assertTrue("Before the first lies the last", screen.on<View>(R.id.previous).isEnabled)
        screen.on<View>(R.id.previous).performClick()
        assertEquals("Two", screen.text(R.id.title))
        choose("Off")
        assertFalse(screen.on<View>(R.id.repeat).isActivated)
        screen.close()
    }

    @Test fun `a long name is shown in full by a tap on it`() {
        val screen = watch(items(video("One")).first())
        val title = screen.on<TextView>(R.id.title)
        title.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        // A sheet of its own, where a name of any length has room. The film's top line stays one line.
        assertEquals("One", ShadowDialog.getLatestDialog().window!!.decorView.findViewById<TextView>(R.id.note).text.toString())
        assertEquals(1, title.maxLines)
        screen.close()
    }

    @Test fun `a video on its own repeats without a list to go round`() {
        val screen = watch(items(video("Alone")).first())
        screen.on<View>(R.id.repeat).performClick()
        assertFalse("No list, no choice of it", "The whole list" in titles(rows()))
        tapRow("This video")
        assertEquals(Player.REPEAT_MODE_ONE, screen.player().repeatMode)
        screen.close()
    }

    @Test fun `a mixed list keeps the playing video first and goes back the way it came`() {
        val all = items(*(1..6).map { video("V$it") }.toTypedArray())
        val order = PlayOrder()
        order.shuffle(all[3], Random(1))
        val mixed = order.of(all[3])
        assertTrue(mixed.first() === all[3])
        assertEquals("Every video once", all.toSet(), mixed.toSet())
        val next = order.beside(all[3], 1, wraps = false)!!
        assertTrue(order.beside(next, -1, wraps = false) === all[3])
        assertNull(order.beside(all[3], -1, wraps = false))
        assertTrue("Round the end", order.beside(all[3], -1, wraps = true) === mixed.last())
        order.straight()
        assertTrue(order.beside(all[3], 1, wraps = false) === all[4])
    }

    @Test fun `a mix ends where a video of another list is opened`() {
        val first = items(*(1..4).map { video("V$it") }.toTypedArray())
        val order = PlayOrder()
        order.shuffle(first[0], Random(1))
        order.leave(first[2])
        assertTrue("Still the same list", order.isShuffled)
        val other = items(*(5..7).map { video("V$it") }.toTypedArray())
        order.leave(other[0])
        assertTrue(!order.isShuffled)
    }

    private fun tap(on: View, x: Float, y: Float) {
        val time = SystemClock.uptimeMillis()
        on.dispatchTouchEvent(MotionEvent.obtain(time, time, MotionEvent.ACTION_DOWN, x, y, 0))
        on.dispatchTouchEvent(MotionEvent.obtain(time, time + 10, MotionEvent.ACTION_UP, x, y, 0))
        idle(100)
    }

    @Test fun `skips add up with every tap, and can be switched off`() {
        Memory.skipSeconds = 15
        val screen = watch(items(film).first())
        val touch = screen.on<View>(R.id.touch)
        assertEquals("Forward 15 seconds", screen.on<View>(R.id.ahead).contentDescription)
        assertEquals(15_000, screen.player().seekForwardIncrement)
        val right = touch.width * 0.85f
        tap(touch, right, touch.height / 2f)
        tap(touch, right, touch.height / 2f)
        assertEquals("+15\nseconds", screen.text(R.id.skipped))
        tap(touch, right, touch.height / 2f)
        assertEquals("+30\nseconds", screen.text(R.id.skipped))
        idle(2000)

        Memory.set(Memory.Gesture.SKIP, false)
        screen.on<TextView>(R.id.skipped).text = ""
        tap(touch, right, touch.height / 2f)
        tap(touch, right, touch.height / 2f)
        assertEquals("", screen.text(R.id.skipped))
        screen.close()
    }

    private fun slide(on: View, fromY: Float, toY: Float) {
        val time = SystemClock.uptimeMillis()
        val x = on.width / 2f
        on.dispatchTouchEvent(MotionEvent.obtain(time, time, MotionEvent.ACTION_DOWN, x, fromY, 0))
        for (step in 1..4) on.dispatchTouchEvent(MotionEvent.obtain(time, time + step * 10, MotionEvent.ACTION_MOVE, x, fromY + (toY - fromY) * step / 4, 0))
        on.dispatchTouchEvent(MotionEvent.obtain(time, time + 50, MotionEvent.ACTION_UP, x, toY, 0))
        idle()
    }

    @Test fun `swiping up in the middle of the video shows what is next, unless that is switched off`() {
        val screen = watch(items(film, video("Two")).first())
        val touch = screen.on<View>(R.id.touch)
        Memory.set(Memory.Gesture.SWIPE, false)
        slide(touch, touch.height * 0.8f, touch.height * 0.2f)
        assertNull(ShadowDialog.getLatestDialog())
        Memory.set(Memory.Gesture.SWIPE, true)
        slide(touch, touch.height * 0.8f, touch.height * 0.2f)
        assertTrue(ShadowDialog.getLatestDialog().isShowing)
        screen.close()
    }

    @Test fun `a bookmark is kept for the video, and a part is repeated from its start to its end`() {
        val item = items(film).first()
        val screen = watch(item)
        val player = screen.player()
        for (i in 1..300) if (player.duration == C.TIME_UNSET) { idle(20); Thread.sleep(10) }
        assertTrue("The film's length never came", player.duration > 2000)

        // Held still, so that both taps fall on one moment however slow the computer is.
        player.pause()
        player.seekTo(500)
        screen.on<View>(R.id.more).performClick()
        choices().first { it.contentDescription == "Bookmarks and chapters" }.performClick()
        idle()
        tapRow("Add a bookmark")
        tapRow("Add a bookmark")
        assertEquals("One for each moment", listOf(500L), Memory.marks(item.place))
        player.play()
        assertTrue(titles(rows()).toString(), titles(rows()).contains("0:01"))

        ShadowDialog.getLatestDialog().dismiss()
        screen.on<View>(R.id.repeat).performClick()
        tapRow("Only a part")
        assertTrue("A part counts as repeating", screen.on<View>(R.id.repeat).isActivated)
        val button = screen.on<TextView>(R.id.restart)
        assertEquals("End the part here", button.text.toString())
        button.performClick()
        assertEquals("No end at the start itself", "End the part here", button.text.toString())
        player.seekTo(2000)
        button.performClick()
        assertTrue(button.text.toString(), button.text.startsWith("Stop repeating"))
        assertEquals("Back at the start of the part", 500, player.currentPosition)
        button.performClick()
        assertEquals(View.GONE, button.visibility)
        screen.close()
    }

    @Test fun `bookmarks of saved videos outlive clearing the history, those of web pages do not`() {
        Memory.setMarks("saved-id", listOf(3000L, 1000L, 1000L))
        Memory.setMarks("https://a.example/film v1", listOf(1000L))
        assertEquals(listOf(1000L, 3000L), Memory.marks("saved-id"))
        Memory.clear()
        assertEquals(listOf(1000L, 3000L), Memory.marks("saved-id"))
        assertEquals(emptyList<Long>(), Memory.marks("https://a.example/film v1"))
    }

    private fun closedByAndroid(item: PlayerActivity.Item): Pair<Bundle, ActivityController<PlayerActivity>> {
        val screen = watch(item)
        val state = Bundle()
        screen.pause().saveInstanceState(state).stop().destroy()
        // As after the app was closed in the background: nothing is left in memory.
        PlayerActivity::class.java.getDeclaredField("next").apply { isAccessible = true }.set(null, null)
        return state to Robolectric.buildActivity(PlayerActivity::class.java).create(state)
    }

    @Test fun `a video comes back after Android closed the app, a private one does not`() {
        val chapters = listOf(Chapter(0, "Start"), Chapter(60_000, "Middle"))
        val (_, back) = closedByAndroid(items(video("Kept").copy(chapters = chapters, live = true)).first())
        assertFalse(back.get().isFinishing)
        back.start().resume().visible()
        assertEquals("Kept", back.text(R.id.title))
        val restored = PlayerActivity::class.java.getDeclaredField("item").apply { isAccessible = true }.get(back.get()) as PlayerActivity.Item
        assertEquals(chapters, restored.video.chapters)
        assertTrue("A live stream stays live", restored.video.live)
        back.close()

        val (state, gone) = closedByAndroid(items(video("Secret"), isPrivate = true).first())
        assertNull(state.getByteArray("video"))
        assertTrue(gone.get().isFinishing)
    }

    @Test fun `full screen holds little, and the rest is in a panel behind the three dots`() {
        RuntimeEnvironment.setQualifiers("w860dp-h411dp-land-xhdpi")
        val screen = watch(items(film, video("Two")).first())
        fun shows(id: Int) = screen.get().findViewById<View>(id)?.visibility == View.VISIBLE
        listOf(R.id.audio, R.id.captions, R.id.lock, R.id.more).forEach { assertTrue(screen.get().resources.getResourceEntryName(it), shows(it) || it == R.id.audio) }
        // Nothing that is not in use: no speed, no timer, no repeat, no save.
        listOf(R.id.speed, R.id.timer, R.id.repeat, R.id.download).forEach { assertFalse(screen.get().resources.getResourceEntryName(it), shows(it)) }
        listOf(R.id.coming, R.id.rotate).forEach { assertTrue(screen.get().resources.getResourceEntryName(it), shows(it)) }

        screen.on<View>(R.id.more).performClick()
        idle()
        val panel = ShadowDialog.getLatestDialog().window!!
        assertEquals(android.view.Gravity.END, panel.attributes.gravity)
        assertTrue("Narrower than the film", panel.attributes.width < screen.get().resources.displayMetrics.widthPixels / 2 + 1)
        assertTrue("Dark over a film", ShadowDialog.getLatestDialog().context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)
        fun names() = choices().map { it.contentDescription.toString() }
        assertTrue(names().toString(), names().containsAll(listOf("Zoom: Best fit", "Speed: Normal", "Sleep timer: Off", "Repeat: Off", "Shuffle", "Mute", "Small window")))
        assertTrue("Jumping is here", "Jump to time" in names())
        // A switch stays in view and says how it is.
        choices().first { it.contentDescription == "Shuffle" }.performClick()
        idle()
        assertEquals("On", androidx.core.view.ViewCompat.getStateDescription(choices().first { it.contentDescription == "Shuffle" }).toString())

        // What was chosen shows on the film, and a tap on it opens the choices again.
        choices().first { it.contentDescription == "Repeat: Off" }.performClick()
        idle()
        tapRow("This video")
        assertTrue(shows(R.id.repeat))
        assertEquals("This video", androidx.core.view.ViewCompat.getStateDescription(screen.on(R.id.repeat)).toString())
        screen.on<View>(R.id.repeat).performClick()
        tapRow("Off")
        assertFalse(shows(R.id.repeat))
        screen.close()
    }

    @Test fun `buttons that the user puts on the film stand there, say what is changed, and are not shown twice`() {
        RuntimeEnvironment.setQualifiers("w860dp-h411dp-land-xhdpi")
        val screen = watch(items(film, video("Two")).first())
        val pins = screen.on<android.view.ViewGroup>(R.id.pins)
        fun shown() = (0 until pins.childCount).map { pins.getChildAt(it) as TextView }.filter { it.visibility == View.VISIBLE }
        fun names() = shown().map { it.contentDescription.toString() }
        fun tap(name: String) { shown().first { it.contentDescription == name }.performClick(); idle() }
        val view = screen.on<androidx.media3.ui.PlayerView>(R.id.video)
        assertEquals("Only this one until another is chosen", listOf("Zoom"), names())
        tap("Zoom")
        assertEquals(AspectRatioFrameLayout.RESIZE_MODE_ZOOM, view.resizeMode)
        tap("Zoom")
        assertEquals(AspectRatioFrameLayout.RESIZE_MODE_FILL, view.resizeMode)
        assertEquals("Stretch", androidx.core.view.ViewCompat.getStateDescription(shown()[0]).toString())
        assertFalse("The zoom says it by its own shape, without a disc", shown()[0].isActivated)
        tap("Zoom")
        assertEquals(AspectRatioFrameLayout.RESIZE_MODE_FIT, view.resizeMode)

        screen.on<View>(R.id.more).performClick()
        idle()
        ShadowDialog.getLatestDialog().findViewById<TextView>(R.id.word).performClick()
        idle()
        fun choose(name: String) {
            val choice = choices().first { it.contentDescription == name }
            choice.performClick()
            idle()
            assertEquals("On", androidx.core.view.ViewCompat.getStateDescription(choice).toString())
        }
        // Two stand there, so one makes room for another.
        choices().first { it.contentDescription == "Zoom" }.performClick()
        idle()
        choose("Repeat")
        choose("Shuffle")
        assertEquals(listOf("Repeat", "Shuffle"), names())
        ShadowDialog.getLatestDialog().dismiss()
        idle()
        tap("Repeat")
        tapRow("This video")
        assertEquals("This video", androidx.core.view.ViewCompat.getStateDescription(shown()[0]).toString())
        assertTrue("On a disc while it repeats", shown()[0].isActivated)
        assertEquals("Not also beside the bar", View.GONE, screen.on<View>(R.id.repeat).visibility)
        tap("Shuffle")
        assertEquals("On", androidx.core.view.ViewCompat.getStateDescription(shown()[1]).toString())
        assertTrue("Kept for another phone too", Memory.settings().keys.containsAll(listOf("pin_REPEAT", "pin_SHUFFLE")))
        Memory.Pin.entries.forEach { Memory.set(it, it == Memory.Pin.FILL) }
        screen.close()
    }

    @Test fun `the time at the end of the bar turns to the time left, and stays so`() {
        RuntimeEnvironment.setQualifiers("w860dp-h411dp-land-xhdpi")
        val screen = watch(items(film).first())
        val player = screen.player()
        for (i in 1..300) if (player.duration == C.TIME_UNSET) { idle(20); Thread.sleep(10) }
        player.pause()
        idle(600)
        val end = screen.on<TextView>(R.id.duration)
        assertFalse(end.text.toString(), end.text.startsWith("-"))
        end.performClick()
        assertTrue(end.text.toString(), end.text.startsWith("-"))
        assertTrue(end.contentDescription.toString(), "left" in end.contentDescription)
        assertTrue(Memory.showsTimeLeft)
        assertFalse("The time at the start is only the time", screen.on<View>(R.id.position).hasOnClickListeners())
        end.performClick()
        assertFalse(Memory.showsTimeLeft)
        screen.close()
    }

    @Test fun `the bottom takes three buttons and no more, and turning has a button of its own`() {
        RuntimeEnvironment.setQualifiers("w860dp-h411dp-land-xhdpi")
        Memory.set(Memory.Pin.SPEED, true)
        Memory.set(Memory.Pin.MUTE, true)
        val screen = watch(items(film).first())
        screen.on<View>(R.id.more).performClick()
        idle()
        ShadowDialog.getLatestDialog().findViewById<TextView>(R.id.word).performClick()
        idle()
        choices().first { it.contentDescription == "Sleep timer" }.performClick()
        assertFalse("A fourth does not fit", Memory.has(Memory.Pin.TIMER))
        ShadowDialog.getLatestDialog().dismiss()
        idle()
        screen.on<View>(R.id.rotate).performClick()
        assertEquals(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, screen.get().requestedOrientation)
        Memory.Pin.entries.forEach { Memory.set(it, it == Memory.Pin.FILL) }
        screen.close()
    }

    @Test fun `of more buttons chosen before, the first three stay`() {
        RuntimeEnvironment.setQualifiers("w860dp-h411dp-land-xhdpi")
        listOf(Memory.Pin.SPEED, Memory.Pin.REPEAT, Memory.Pin.PIP).forEach { Memory.set(it, true) }
        val screen = watch(items(film).first())
        assertEquals(listOf(Memory.Pin.FILL, Memory.Pin.SPEED, Memory.Pin.REPEAT), Memory.Pin.entries.filter(Memory::has))
        Memory.Pin.entries.forEach { Memory.set(it, it == Memory.Pin.FILL) }
        screen.close()
    }

    @Test fun `a skip is answered on the picture and not on the black around it`() {
        val strip = android.graphics.Rect(0, 974, 1080, 1424)
        assertEquals(android.graphics.Rect(648, 974, 1080, 1424), skipArea(1080, 2400, strip, true, 250))
        assertEquals(android.graphics.Rect(0, 974, 432, 1424), skipArea(1080, 2400, strip, false, 250))
        // A tall video held sideways: the side of the picture, not of the screen.
        assertEquals(android.graphics.Rect(1210, 0, 1460, 1080), skipArea(2400, 1080, android.graphics.Rect(940, 0, 1460, 1080), true, 250))
        // A strip too thin for the number still gets room for it, inside the screen.
        assertEquals(android.graphics.Rect(648, 0, 1080, 250), skipArea(1080, 2400, android.graphics.Rect(0, 0, 1080, 100), true, 250))
    }

    @Test fun `a second finger is a pinch and nothing else`() {
        RuntimeEnvironment.setQualifiers("w860dp-h411dp-land-xhdpi")
        val screen = watch(items(film).first())
        val player = screen.player()
        for (i in 1..300) if (player.duration == C.TIME_UNSET) { idle(20); Thread.sleep(10) }
        player.pause()
        val before = player.currentPosition
        val touch = screen.on<View>(R.id.touch)
        val start = SystemClock.uptimeMillis()
        var time = start
        fun send(action: Int, vararg at: Pair<Float, Float>) {
            val who = Array(at.size) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER } }
            val where = Array(at.size) { i -> MotionEvent.PointerCoords().apply { x = at[i].first; y = at[i].second; pressure = 1f; size = 1f } }
            time += 20
            touch.dispatchTouchEvent(MotionEvent.obtain(start, time, action, at.size, who, where, 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0))
            idle(20)
        }
        val middle = touch.height / 2f
        val left = touch.width * 0.3f
        // One finger slides sideways, which would move in the video, and then the other comes.
        send(MotionEvent.ACTION_DOWN, left to middle)
        send(MotionEvent.ACTION_MOVE, left + 60f to middle)
        send(MotionEvent.ACTION_MOVE, left + 300f to middle)
        val second = MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        send(second, left + 300f to middle, touch.width * 0.7f to middle)
        send(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), left + 300f to middle, touch.width * 0.7f to middle)
        // The finger that stays goes on moving, and that is no slide either.
        send(MotionEvent.ACTION_MOVE, left + 500f to middle)
        send(MotionEvent.ACTION_UP, left + 500f to middle)
        assertTrue("It slid to ${player.currentPosition}", player.currentPosition < before + 1000)
        screen.close()
    }

    @Test fun `over the film a skip is said on its side, and the picture can be shaped`() {
        RuntimeEnvironment.setQualifiers("w860dp-h411dp-land-xhdpi")
        val screen = watch(items(film).first())
        val touch = screen.on<View>(R.id.touch)
        val right = touch.width * 0.85f
        tap(touch, right, touch.height / 2f)
        tap(touch, right, touch.height / 2f)
        assertEquals("+10\nseconds", screen.text(R.id.skipped))
        assertEquals("Forward 10 seconds", screen.on<View>(R.id.skipped).contentDescription)

        idle(2000)
        screen.on<View>(R.id.more).performClick()
        idle()
        choices().first { it.contentDescription == "Zoom: Best fit" }.performClick()
        idle()
        tapRow("4:3")
        val film = screen.on<View>(R.id.video).layoutParams
        assertEquals(4f / 3, film.width.toFloat() / film.height, 0.01f)
        screen.close()
    }

    @Test fun `turning the phone upright takes the side panel away`() {
        RuntimeEnvironment.setQualifiers("w860dp-h411dp-land-xhdpi")
        val screen = watch(items(film).first())
        screen.on<View>(R.id.more).performClick()
        idle()
        val panel = ShadowDialog.getLatestDialog()
        assertTrue(panel.isShowing)
        RuntimeEnvironment.setQualifiers("w411dp-h860dp-port-xhdpi")
        screen.get().onConfigurationChanged(RuntimeEnvironment.getApplication().resources.configuration)
        idle()
        assertFalse(panel.isShowing)
        screen.close()
    }

    @Test fun `a time that is typed takes the video there, and one beyond its end does not`() {
        val screen = watch(items(film).first())
        val player = screen.player()
        for (i in 1..300) if (player.duration == C.TIME_UNSET) { idle(20); Thread.sleep(10) }
        player.pause()
        screen.on<View>(R.id.more).performClick()
        choices().first { it.contentDescription == "Jump to time" }.performClick()
        idle()
        rows()
        val panel = ShadowDialog.getLatestDialog().window!!.decorView
        assertEquals("A short video has no hours to type", View.GONE, panel.findViewById<View>(R.id.hours_box).visibility)
        panel.findViewById<View>(R.id.go).performClick()
        assertTrue("Nothing typed does nothing", ShadowDialog.getLatestDialog().isShowing)
        panel.findViewById<EditText>(R.id.minutes).setText("59")
        panel.findViewById<View>(R.id.go).performClick()
        assertTrue("Beyond the end, the panel stays", ShadowDialog.getLatestDialog().isShowing)
        panel.findViewById<EditText>(R.id.minutes).setText("")
        panel.findViewById<EditText>(R.id.seconds).setText("2")
        panel.findViewById<View>(R.id.go).performClick()
        idle()
        assertEquals(2000L, player.currentPosition)
        screen.on<View>(R.id.more).performClick()
        assertTrue(choices().any { it.contentDescription == "Jump to time" })
        screen.close()
    }

    @Test fun `a video is new until it has been played, and only one that came later`() {
        val now = System.currentTimeMillis()
        assertFalse("What was there before", Memory.isNew("content://media/1", Memory.newSince - 1000))
        assertTrue(Memory.isNew("content://media/1", now + 1000))
        val screen = watch(items(film).first())
        val player = screen.player()
        for (i in 1..300) if (!player.isPlaying) { idle(20); Thread.sleep(10) }
        idle(100)
        assertFalse("It has been played", Memory.isNew(film.url, now + 60_000))
        screen.close()
        Memory.setPosition(film.url, 0)
        Memory.clear()
        assertFalse("Clearing history does not make it new again", Memory.isNew(film.url, now + 60_000))
    }

    @Test fun `a kept picture gets a name that any folder takes`() {
        assertEquals("A B C 1.02.jpg", Pictures.galleryName("A/B: C? 1.02"))
        assertEquals("Video.jpg", Pictures.galleryName("..."))
        assertEquals(84, Pictures.galleryName("x".repeat(300)).length)
    }

    @Test fun `a broken subtitle file does not stop the film`() {
        val broken = listOf("broken.srt" to Random(3).nextBytes(4000), "empty.vtt" to ByteArray(0), "half.ass" to "[Events]\nDialogue: 0,9:99".toByteArray(), "open.ttml" to "<tt><body><p begin=".toByteArray())
        for ((name, bytes) in broken) {
            val file = File.createTempFile("subtitles", name).apply { writeBytes(bytes) }
            val screen = watch(items(film).first())
            val player = screen.player()
            for (i in 1..300) if (player.duration == C.TIME_UNSET) { idle(20); Thread.sleep(10) }
            PlayerActivity::class.java.getDeclaredMethod("addSubtitles", android.net.Uri::class.java).apply { isAccessible = true }.invoke(screen.get(), android.net.Uri.fromFile(file))
            for (i in 1..100) { idle(20); Thread.sleep(5) }
            assertEquals("The file was taken", 1, player.currentMediaItem?.localConfiguration?.subtitleConfigurations?.size)
            assertNull(name, player.playerError)
            assertTrue(name, player.duration > 2000)
            screen.close()
        }
    }

    @Test fun `muting is a switch that says so, and turning the sound up ends it`() {
        RuntimeEnvironment.setQualifiers("w860dp-h411dp-land-xhdpi")
        val screen = watch(items(film).first())
        screen.on<View>(R.id.more).performClick()
        idle()
        fun mute() = choices().first { it.contentDescription == "Mute" }
        mute().performClick()
        idle()
        assertEquals("On", androidx.core.view.ViewCompat.getStateDescription(mute()).toString())
        assertEquals(0f, screen.player().volume)
        mute().performClick()
        idle()
        assertEquals(1f, screen.player().volume)
        screen.close()
    }

    private fun wordsFile(name: String) = File.createTempFile("words-$name", ".srt").apply { writeText("1\n00:00:00,000 --> 00:00:05,000\nWords\n") }
    private fun uriOf(file: File) = android.net.Uri.fromFile(file)

    /** The film with subtitles of its own in two languages. */
    private fun subtitled(title: String = "Film") = film.copy(title = title, subtitles = listOf("en", "hi").map { Subtitle(uriOf(wordsFile(it)).toString(), it) })

    private fun ActivityController<PlayerActivity>.ready(): ActivityController<PlayerActivity> {
        val player = player()
        for (i in 1..300) if (player.duration == C.TIME_UNSET || player.currentTracks.groups.none { it.type == C.TRACK_TYPE_TEXT }) { idle(20); Thread.sleep(10) }
        for (i in 1..20) { idle(20); Thread.sleep(5) }
        return this
    }

    private fun ActivityController<PlayerActivity>.words() = player().currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT && it.isSelected }.map { it.getTrackFormat(0).language.orEmpty() }

    @Test fun `subtitles stay as they were chosen for each video`() {
        fun opened(of: Video) = watch(items(of).first()).ready()
        val first = subtitled("First")
        val second = subtitled("Second").copy(url = File("../tests/media/film-720.mp4").absoluteFile.toURI().toString())
        var screen = opened(first)
        screen.on<View>(R.id.captions).performClick(); tapRow("Hindi")
        screen.close()
        screen = opened(second)
        screen.on<View>(R.id.captions).performClick(); tapRow("Off")
        screen.close()
        screen = opened(first)
        assertEquals("Its own choice, not the later one of another video", listOf("hi"), screen.words())
        screen.close()
        screen = opened(second)
        assertEquals(emptyList<String>(), screen.words())
        screen.close()
    }

    @Test fun `after Off, a video does not bring its own subtitles on`() {
        Memory.isCaptionOff = true
        val file = wordsFile("asks")
        // As a file does that marks its subtitles "show these".
        val screen = watch(items(film).first())
        val player = screen.player()
        val media = player.currentMediaItem!!.buildUpon().setSubtitleConfigurations(listOf(androidx.media3.common.MediaItem.SubtitleConfiguration.Builder(uriOf(file))
            .setMimeType("application/x-subrip").setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build())).build()
        player.setMediaItem(media); player.prepare()
        screen.ready()
        assertEquals(emptyList<String>(), screen.words())
        screen.close()
    }

    @Test fun `speed, fit, subtitle timing and the user's own subtitle file come again`() {
        RuntimeEnvironment.setQualifiers("w860dp-h411dp-land-xhdpi")
        val file = wordsFile("own")
        var screen = watch(items(film).first())
        for (i in 1..300) if (screen.player().duration == C.TIME_UNSET) { idle(20); Thread.sleep(10) }
        PlayerActivity::class.java.getDeclaredMethod("addSubtitles", android.net.Uri::class.java).apply { isAccessible = true }.invoke(screen.get(), uriOf(file))
        screen.ready()
        assertEquals("The added file is shown", 1, screen.words().size)
        screen.close()
        val place = items(film).first().place
        Memory.setChoices(place, Memory.choices(place).copy(speed = 1.5f, zoom = "FILL", subtitlesMs = 500))
        screen = watch(items(film).first()).ready()
        assertEquals("The file came along", 1, screen.words().size)
        assertEquals(1.5f, screen.player().playbackParameters.speed)
        assertEquals(AspectRatioFrameLayout.RESIZE_MODE_ZOOM, screen.on<androidx.media3.ui.PlayerView>(R.id.video).resizeMode)
        val timing = PlayerActivity::class.java.getDeclaredField("timing").apply { isAccessible = true }.get(screen.get()) as Timing
        assertEquals(500L, timing.subtitlesMs)
        screen.close()
    }

    @Test fun `nothing is kept about a video from a private tab`() {
        val screen = watch(items(subtitled(), isPrivate = true).first()).ready()
        screen.on<View>(R.id.captions).performClick(); tapRow("Hindi")
        assertEquals(Choices(), Memory.choices(items(film).first().place))
        screen.close()
    }

    @Test fun `a file of another app is taken up where it was left`() {
        val item = items(film, isPrivate = true).first().apply { remembersAs = "opened 5 Film.mp4" }
        keepPlace(item, 40_000, 100_000, false)
        assertEquals(40_000L, Memory.position("opened 5 Film.mp4"))
        assertTrue("It cannot be opened from the start screen", Memory.films.isEmpty())
    }

    @Test fun `Home can tell that a place or a picture came after it was drawn`() {
        val drawn = Memory.placesKept
        keepPlace(items(film).first(), 40_000, 100_000, false)
        assertTrue(Memory.placesKept > drawn)
        var told = 0
        Pictures.onNew = { told++ }
        Pictures.keepLater("home", android.graphics.Bitmap.createBitmap(32, 18, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.RED) })
        for (i in 1..100) if (told == 0) { Thread.sleep(10); idle(10) }
        Pictures.onNew = null
        assertEquals(1, told)
    }

    @Test fun `a film that is started on a page is handed to Oriel's player once`() {
        val tab = 7_001
        fun tell(vararg more: Pair<String, Any>) = Found.receive(org.json.JSONObject(mapOf("tab" to tab) + more))
        tell("event" to "page", "url" to "https://a.example/film")
        val film = Video("https://a.example/film.m3u8", "hls", duration = 5_400_000)
        val other = Video("https://a.example/trailer.mp4", "file", duration = 90_000)
        fun started(seconds: Long, address: String = "blob:https://a.example/1") = tell("event" to "watching", "url" to address, "duration" to seconds * 1000, "position" to 30_000L)
        fun taken() = Found.takeWatched(tab, listOf(film, other))
        started(20)
        assertNull("An advert stays on the page", taken())
        started(3_000)
        assertNull("Nothing that is as long", taken())
        started(5_400)
        assertEquals(film to 30_000L, taken())
        started(5_400)
        assertNull("Back on the page, it does not jump over again", taken())
        started(90, other.url)
        assertEquals("A file is known by its address", other, taken()?.first)
        tell("event" to "page", "url" to "https://a.example/film")
        started(5_400)
        assertNull("Too late to be what was just pressed", Found.takeWatched(tab, listOf(film), System.currentTimeMillis() + 60_000))
        tell("event" to "locked")
        assertNull("A protected film stays on its page", taken())
        Found.forget(tab)
    }

    @Test fun `what is taken over goes on at the moment it was at on the page`() {
        val item = items(film).first().apply { startsAt = 2_000 }
        val screen = watch(item)
        assertTrue(screen.player().currentPosition >= 2_000)
        screen.close()
    }

    @Test fun `what was chosen is read back as it was written, and rubbish is no choice`() {
        val chosen = Choices(true, TrackPick("hi", "Hindi", 1), "content://a/b.srt", "application/x-subrip", TrackPick("", "", 2), 1.25f, "FILL", -300)
        assertEquals(chosen, Choices.read(chosen.write()))
        assertNull(Choices().write())
        assertEquals(Choices(), Choices.read("{broken"))
    }

    @Test fun `another app can share a video, or hand over the address of a stream`() {
        fun handed(intent: android.content.Intent): PlayerActivity.Item? {
            val activity = Robolectric.buildActivity(OpenActivity::class.java, intent).create().get()
            val started = shadowOf(activity).nextStartedActivity ?: return null
            assertEquals(PlayerActivity::class.java.name, started.component!!.className)
            return PlayerActivity::class.java.getDeclaredField("next").apply { isAccessible = true }.get(null) as PlayerActivity.Item
        }
        val stream = handed(android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(android.net.Uri.parse("https://a.example/live/index"), "application/x-mpegurl").putExtra("title", "Match"))!!
        assertEquals("hls", stream.video.kind)
        assertEquals("Match", stream.video.title)
        val shared = handed(android.content.Intent(android.content.Intent.ACTION_SEND).setType("video/mp4").putExtra(android.content.Intent.EXTRA_STREAM, android.net.Uri.parse("content://other.app/film.mp4")))!!
        assertEquals("content://other.app/film.mp4", shared.video.url)
        assertNull("Never something from inside Oriel", handed(android.content.Intent(android.content.Intent.ACTION_SEND).setType("video/mp4")
            .putExtra(android.content.Intent.EXTRA_STREAM, android.net.Uri.parse("content://${RuntimeEnvironment.getApplication().packageName}.files/a.mp4"))))
    }

    @Test fun `the box being typed in shows no number behind the cursor`() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val panel = jumpPanel(activity.layoutInflater, 300_000) {}
        activity.setContentView(panel)
        val minutes = panel.findViewById<TextView>(R.id.minutes)
        val seconds = panel.findViewById<TextView>(R.id.seconds)
        assertEquals("", minutes.hint.toString())
        assertEquals("0", seconds.hint.toString())
        seconds.requestFocus()
        assertEquals("0", minutes.hint.toString())
        assertEquals("", seconds.hint.toString())
    }

    @Test fun `the subtitle choices stand together, before what else can be done with them`() {
        val file = File.createTempFile("subtitles", "words.srt").apply { writeText("1\n00:00:00,000 --> 00:00:05,000\nWords\n") }
        val screen = watch(items(film).first())
        val player = screen.player()
        for (i in 1..300) if (player.duration == C.TIME_UNSET) { idle(20); Thread.sleep(10) }
        PlayerActivity::class.java.getDeclaredMethod("addSubtitles", android.net.Uri::class.java).apply { isAccessible = true }.invoke(screen.get(), android.net.Uri.fromFile(file))
        for (i in 1..300) if (player.currentTracks.groups.none { it.type == C.TRACK_TYPE_TEXT }) { idle(20); Thread.sleep(10) }
        screen.on<View>(R.id.captions).performClick()
        val shown = titles(rows())
        val off = shown.indexOf("Off")
        val open = shown.indexOf(screen.get().getString(R.string.open_subtitles))
        assertTrue("$shown", off >= 0 && open > off + 1)
        assertTrue("$shown", shown.indexOf("Timing").let { it == -1 || it > off + 1 })
        screen.close()
    }

    @Test fun `timing moves the picture and the words, not the sound`() {
        val timing = Timing()
        assertEquals(5_000_000L, timing.picture(5_000_000))
        assertEquals(5_000_000L, timing.words(5_000_000))
        timing.soundMs = 300
        timing.subtitlesMs = 1000
        assertEquals("The picture runs ahead, so the sound comes later", 5_300_000L, timing.picture(5_000_000))
        assertEquals("Later words are asked for an earlier moment", 4_300_000L, timing.words(5_000_000))
        assertEquals("+0.3 s", delayName(300))
        assertEquals("−1.0 s", delayName(-1000))
        assertEquals("0 s", delayName(0))
    }

    @Test fun `clearer voices raise the speech and lower the rumble`() {
        assertTrue(bandGain(SoundStyle.VOICE, 60) < 0)
        assertTrue(bandGain(SoundStyle.VOICE, 2000) > 0)
        assertTrue(bandGain(SoundStyle.BASS, 60) > 0)
        assertEquals(0, bandGain(SoundStyle.NORMAL, 60))
    }
}
