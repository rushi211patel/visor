package app.visor

import android.view.View
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.view.isVisible
import app.visor.databinding.HomeBinding
import app.visor.databinding.PickedRowBinding
import app.visor.databinding.VideosBinding
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class LaterTest {
    @Test fun `the list of videos goes back to one column once the screen is upright again`() {
        Memory.isGrid = false
        val activity = org.robolectric.Robolectric.buildActivity(androidx.activity.ComponentActivity::class.java).also { it.get().setTheme(R.style.Theme_Visor) }.setup().get()
        val view = VideosBinding.inflate(activity.layoutInflater)
        Videos(view, PickedRowBinding.inflate(activity.layoutInflater), Robolectric.buildActivity(androidx.activity.ComponentActivity::class.java).also { it.get().setTheme(R.style.Theme_Visor) }.create().get()) {}
        val grid = view.phone.layoutManager as androidx.recyclerview.widget.GridLayoutManager
        val dp = activity.resources.displayMetrics.density
        // Alone in the window, so that its width is what the test says.
        (view.phone.parent as android.view.ViewGroup).removeView(view.phone)
        view.phone.visibility = android.view.View.VISIBLE
        val window = android.widget.FrameLayout(activity).also(activity::setContentView)
        window.addView(view.phone, android.widget.FrameLayout.LayoutParams((411 * dp).toInt(), (800 * dp).toInt()))
        fun lay(width: Int) {
            view.phone.layoutParams = view.phone.layoutParams.apply { this.width = (width * dp).toInt() }
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100))
        }
        lay(900)
        assertEquals(2, grid.spanCount)
        lay(411)
        assertEquals(1, grid.spanCount)
    }

    private val app get() = RuntimeEnvironment.getApplication()
    @Before fun prepare() = Memory.clear()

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
        val kept = (1..4).map { Memory.Visit("https://a.example/$it", "Film $it") }
        home.show(emptyList(), emptyList(), emptyList(), kept)
        assertTrue(view.later.isVisible)
        assertEquals("4 videos", view.laterCount.text.toString())
        assertEquals("Watch later, 4 videos", view.later.contentDescription)
        view.later.performClick()
        assertEquals(1, opened)
        home.show(emptyList(), emptyList(), emptyList(), kept.take(1))
        assertEquals(listOf(true, false, false), listOf(view.later1, view.later2, view.later3).map { it.isVisible })
        home.showPrivate(emptyList())
        assertFalse("A private tab shows nothing of it", view.later.isVisible)
    }
}
