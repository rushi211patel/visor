package app.visor

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.media3.common.C
import androidx.media3.exoplayer.ExoPlayer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.time.Duration

/** A video that is only heard, after its screen was left: the bar, and the way back. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h860dp-port-xhdpi")
class ListeningTest {
    private val path = File("../tests/media/film-360.mp4").absoluteFile.toURI().toString()
    private fun film(title: String = "Film", type: String = "video/mp4", isPrivate: Boolean = false) =
        PlayerActivity.Item(Video(path, ON_PHONE, type, title = title), null, isPrivate = isPrivate)

    @Before fun fresh() { Memory.clear() }
    @After fun quiet() { Listening.stop() }

    private fun idle(millis: Long = 0) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))

    private fun watch(item: PlayerActivity.Item): ActivityController<PlayerActivity> {
        PlayerActivity.open(Robolectric.buildActivity(ComponentActivity::class.java).get(), item)
        return Robolectric.buildActivity(PlayerActivity::class.java).setup().also { idle() }
    }

    private fun ActivityController<PlayerActivity>.player() = PlayerActivity::class.java.getDeclaredField("player").apply { isAccessible = true }.get(get()) as ExoPlayer

    private fun ActivityController<PlayerActivity>.ready(): ExoPlayer = player().also { player ->
        for (i in 1..300) if (player.duration == C.TIME_UNSET) { idle(20); Thread.sleep(10) }
        assertTrue("The film's length never came", player.duration > 2000)
    }

    private fun ActivityController<PlayerActivity>.leave() { pause().stop().destroy(); idle() }

    private fun words(view: View, text: String): TextView? = if (view is TextView && view.text.toString().startsWith(text)) view
        else (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { words(group.getChildAt(it), text) } }

    /** The button of that name in the panel behind "More". */
    private fun ActivityController<PlayerActivity>.choose(name: String): Boolean {
        get().findViewById<View>(R.id.more).performClick()
        idle()
        val button = words(ShadowDialog.getLatestDialog().window!!.decorView, name)?.parent as View? ?: return false
        button.performClick()
        idle()
        return true
    }

    @Test fun `only listening takes the video to the bar, and back again at the same place`() {
        val item = film()
        val screen = watch(item)
        screen.ready().seekTo(3000)
        idle()
        assertTrue(screen.choose("Listen"))
        assertTrue("The screen closes", screen.get().isFinishing)
        assertSame(item, Listening.item)
        assertTrue(Listening.isPlaying)
        screen.leave()
        assertSame("Closing the screen leaves the sound", item, Listening.item)

        val again = watch(item)
        assertNull("One thing is heard at a time", Listening.item)
        assertNull(item.carried)
        assertTrue("${again.player().currentPosition}", again.player().currentPosition >= 3000)
        assertTrue(again.player().playWhenReady)
        again.get().finish()
        again.leave()
        assertNull("A film that is left with back is over", Listening.item)
    }

    @Test fun `music that is left while it plays goes on in the bar, and not once it was paused`() {
        val song = film("Song", "audio/mp4")
        val screen = watch(song)
        screen.ready()
        screen.get().finish()
        screen.leave()
        assertSame(song, Listening.item)
        Listening.toggle()
        idle()
        assertEquals(false, Listening.isPlaying)

        // Opened again from the bar while paused, it stays paused.
        val again = watch(song)
        assertEquals(false, again.player().playWhenReady)
        again.get().finish()
        again.leave()
        assertNull(Listening.item)
    }

    @Test fun `nothing of a private video goes on without its screen`() {
        val screen = watch(film(type = "audio/mp4", isPrivate = true))
        screen.ready()
        assertEquals(false, screen.choose("Listen"))
        screen.get().finish()
        screen.leave()
        assertNull(Listening.item)
    }

    @Test fun `the next part of a series follows in the bar`() {
        val first = film("Show episode 1", "audio/mp4")
        val second = film("Show episode 2", "audio/mp4")
        listOf(first, second).forEach { it.list = listOf(first, second) }
        Listening.start(first, Carried(0, true, 1f, ORIGINAL, Repeat.OFF, PlayOrder(), 0, false, false))
        for (i in 1..800) if (Listening.item === first) { idle(100); Thread.sleep(10) }
        assertSame(second, Listening.item)
        assertTrue(Listening.isPlaying)
    }

    @Test fun `a video that leaves the phone leaves the bar`() {
        val screen = watch(film())
        screen.ready()
        screen.choose("Listen")
        screen.leave()
        PlayerActivity.gone(setOf(path))
        assertNull(Listening.item)
    }
}
