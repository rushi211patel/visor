package app.visor

import android.app.KeyguardManager
import android.view.View
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.view.isVisible
import androidx.media3.common.C
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadProgress
import androidx.media3.exoplayer.offline.DownloadRequest
import app.visor.databinding.HomeBinding
import app.visor.databinding.PickedRowBinding
import app.visor.databinding.VideosBinding
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class LaterAndLockTest {
    @Test fun `the saved list goes back to one column once the screen is upright again`() {
        Memory.isGrid = false
        val activity = org.robolectric.Robolectric.buildActivity(androidx.activity.ComponentActivity::class.java).also { it.get().setTheme(R.style.Theme_Visor) }.setup().get()
        val view = VideosBinding.inflate(activity.layoutInflater)
        Saved(view.saved, activity, {}) { _, _, _ -> }
        val grid = view.saved.layoutManager as androidx.recyclerview.widget.GridLayoutManager
        val dp = activity.resources.displayMetrics.density
        // Alone in the window, so that its width is what the test says.
        (view.saved.parent as android.view.ViewGroup).removeView(view.saved)
        view.saved.visibility = android.view.View.VISIBLE
        val window = android.widget.FrameLayout(activity).also(activity::setContentView)
        window.addView(view.saved, android.widget.FrameLayout.LayoutParams((411 * dp).toInt(), (800 * dp).toInt()))
        fun lay(width: Int) {
            view.saved.layoutParams = view.saved.layoutParams.apply { this.width = (width * dp).toInt() }
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100))
        }
        lay(900)
        assertEquals(2, grid.spanCount)
        lay(411)
        assertEquals(1, grid.spanCount)
    }

    private val app get() = RuntimeEnvironment.getApplication()
    private val asked = mutableListOf<String>()
    private var isOwner = true
    private val usual = PrivateLock.prompt

    @Before fun prepare() {
        Memory.clear()
        Memory.locksPrivate = false
        PrivateLock.lock()
        PrivateLock.prompt = { _, title, done -> asked += title; done(isOwner) }
        screenLock(true)
    }

    @After fun restore() { PrivateLock.prompt = usual; PrivateLock.lock() }

    private fun screenLock(on: Boolean) = shadowOf(app.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(on)

    private fun activity() = Robolectric.buildActivity(ComponentActivity::class.java).also { it.get().setTheme(R.style.Theme_Visor) }.create()

    @Test fun `what is kept for later stands newest first, once per page, and can come back`() {
        Later.add("https://a.example/one", "One")
        Later.add("https://a.example/two", "Two")
        Later.add("https://a.example/one", "One again")
        assertEquals(listOf("One again", "Two"), Memory.later.map { it.title })
        assertTrue(Later.has("https://a.example/two"))
        val before = Memory.later
        Later.remove("https://a.example/one")
        assertFalse(Later.has("https://a.example/one"))
        Later.restore(before)
        assertEquals(before.map { it.url }.toSet(), Memory.later.map { it.url }.toSet())
        Memory.clear()
        assertTrue("Clearing everything forgets it too", Memory.later.isEmpty())
    }

    @Test fun `the start screen has one line for it, only while something is kept`() {
        var opened = 0
        val view = HomeBinding.inflate(activity().get().layoutInflater)
        val home = Home(view, object : Home.Actions { override fun showLater() { opened++ } })
        home.show(emptyList(), emptyList(), emptyList())
        assertFalse(view.later.isVisible)
        assertTrue(view.invite.isVisible)
        val kept = (1..4).map { Memory.Visit("https://a.example/$it", "Film $it") }
        home.show(emptyList(), emptyList(), emptyList(), kept)
        assertTrue(view.later.isVisible)
        assertFalse("Their own picks take the place of the invitation", view.invite.isVisible)
        assertEquals("4 videos", view.laterCount.text.toString())
        assertEquals("Watch later, 4 videos", view.later.contentDescription)
        view.later.performClick()
        assertEquals(1, opened)
        home.show(emptyList(), emptyList(), emptyList(), kept.take(1))
        assertEquals(listOf(true, false, false), listOf(view.later1, view.later2, view.later3).map { it.isVisible })
        home.showPrivate(emptyList())
        assertFalse("A private tab shows nothing of it", view.later.isVisible)
    }

    @Test fun `the lock needs a screen lock, opens only for the owner and closes when Visor is left`() {
        assertFalse("Off until it is switched on", PrivateLock.isLocked)
        Memory.locksPrivate = true
        assertTrue(PrivateLock.isLocked)
        screenLock(false)
        assertFalse("Nobody could ever unlock it", PrivateLock.isLocked)
        screenLock(true)

        val screen = activity().start()
        isOwner = false
        PrivateLock.unlock(screen.get()) {}
        assertTrue(PrivateLock.isLocked)
        isOwner = true
        var done = 0
        PrivateLock.unlock(screen.get()) { done++ }
        assertEquals(1, done)
        assertFalse(PrivateLock.isLocked)
        // The player on top of it keeps it open. Only leaving Visor closes it.
        val player = activity().start()
        screen.stop()
        assertFalse(PrivateLock.isLocked)
        player.stop()
        assertTrue(PrivateLock.isLocked)
    }

    private fun ready(title: String, isPrivate: Boolean, bytes: Long = 100): Download {
        val video = Video("https://a.example/$title", "hls", title = title, page = "https://a.example/", isPrivate = isPrivate)
        return Download(DownloadRequest.Builder(title, android.net.Uri.parse(video.url)).setData(video.toBytes()).build(), Download.STATE_COMPLETED, 0, 0, C.LENGTH_UNSET.toLong(), 0,
            Download.FAILURE_REASON_NONE, DownloadProgress().apply { bytesDownloaded = bytes; percentDownloaded = 100f })
    }

    @Test fun `locked private videos are not listed, counted or found`() {
        val controller = activity()
        val activity = controller.get()
        val view = VideosBinding.inflate(activity.layoutInflater)
        val saved = Saved(view.saved, activity, {}) { _, _, _ -> }
        Videos.isPhone = false
        val screen = Videos(view, PickedRowBinding.inflate(activity.layoutInflater), activity, saved) {}
        val list = listOf(ready("Open film", false), ready("Secret film", true, 5000))
        fun names() = saved.shown.map { it.request.id }
        fun shows(words: String): Boolean {
            // The list is compared with the last one on a thread of its own.
            Thread.sleep(300)
            shadowOf(activity.mainLooper).idle()
            view.saved.measure(View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(3000, View.MeasureSpec.EXACTLY))
            view.saved.layout(0, 0, 1000, 3000)
            fun find(at: View): Boolean = at is TextView && at.isVisible && at.text.toString() == words || at is android.view.ViewGroup && (0 until at.childCount).any { find(at.getChildAt(it)) }
            return find(view.saved)
        }
        saved.fill(list)
        assertEquals(listOf("Open film", "Secret film"), names())
        assertFalse(shows("Private videos"))

        Memory.locksPrivate = true
        saved.fill(list)
        assertEquals(listOf("Open film"), names())
        assertEquals("Saved · 1", view.partSaved.text.toString())
        assertTrue(shows("Private videos"))
        assertFalse(shows("Secret film"))
        saved.query = "secret"
        assertTrue("The search does not find it", names().isEmpty())
        assertFalse(shows("Private videos"))
        saved.query = ""
        saved.picked.toggle("Open film")
        saved.picked.set(saved.films.map { it.request.id })
        assertFalse("All does not pick a locked one", "Secret film" in saved.picked)
        saved.picked.clear()

        // With nothing but private videos, the screen does not claim that nothing was saved.
        saved.fill(list.drop(1))
        assertFalse(saved.isEmpty)
        assertTrue(shows("Private videos"))

        saved.fill(list)
        PrivateLock.unlock(activity) { saved.relist() }
        assertEquals(listOf("Open film", "Secret film"), names())
        assertTrue(shows("Private"))
        assertTrue(shows("Lock now"))
        saved.lockNow()
        assertEquals(listOf("Open film"), names())
        screen.stop()
    }
}
