package app.visor

import android.content.pm.ActivityInfo
import android.net.ConnectivityManager
import android.os.PowerManager
import android.view.View
import android.widget.TextView
import androidx.activity.ComponentActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
class NewThingsTest {
    private val app get() = RuntimeEnvironment.getApplication()

    private fun activity() = Robolectric.buildActivity(ComponentActivity::class.java).also { it.get().setTheme(R.style.Theme_Visor) }.setup().get()

    /** The pretended phone counts what is used on everything but Wi-Fi, as a real one does. */
    @Suppress("DEPRECATION")
    private fun onData(on: Boolean) = shadowOf(app.getSystemService(ConnectivityManager::class.java)).setActiveNetworkInfo(org.robolectric.shadows.ShadowNetworkInfo.newInstance(
        android.net.NetworkInfo.DetailedState.CONNECTED, if (on) ConnectivityManager.TYPE_MOBILE else ConnectivityManager.TYPE_WIFI, 0, true, true))

    @Test fun `a large save on mobile data is asked about, and nothing else`() {
        val activity = activity()
        val answers = mutableListOf<Boolean>()
        fun ask(size: Long) { ShadowDialog.reset(); askAboutData(activity, size) { answers += it } }
        onData(false)
        ask(2_000_000_000)
        assertEquals("On Wi-Fi it simply saves", listOf(false), answers)
        onData(true)
        assertTrue(Downloads.isOnData)
        ask(10_000_000)
        assertEquals("A small one too", listOf(false, false), answers)
        for (size in listOf(2_000_000_000L, 0L)) {
            ask(size)
            assertEquals("Nothing is saved before the answer", 2, answers.size)
            assertTrue(ShadowDialog.getLatestDialog().isShowing)
        }
        Memory.asksOnData = false
        ask(2_000_000_000)
        assertEquals(3, answers.size)
        Memory.asksOnData = true
    }

    @Test fun `picking holds on to what is there and ends with the last one`() {
        var changes = 0
        val picked = Picked { changes++ }
        assertFalse(picked.isOn)
        picked.toggle("a"); picked.toggle("b")
        assertEquals(2, picked.size)
        assertTrue("a" in picked)
        picked.keepOnly(setOf("b", "c"))
        assertFalse("a" in picked)
        picked.toggle("b")
        assertFalse(picked.isOn)
        picked.set(listOf("a", "b", "c"))
        picked.clear()
        assertEquals(0, picked.size)
        val before = changes
        picked.clear(); picked.keepOnly(emptySet())
        assertEquals("Nothing to tell when nothing changed", before, changes)
    }

    @Test fun `the format of a video by its type, or by the end of its name`() {
        assertEquals("MKV", formatName("video/x-matroska"))
        assertEquals("M4A", formatName("audio/mp4"))
        assertEquals("MP4", formatName("", "film.mp4"))
        assertEquals("", formatName("", "film"))
        assertEquals("1 video", videosWord(1))
        assertEquals("3 videos", videosWord(3))
    }

    @Test fun `websites are renamed and moved in their places`() {
        val one = Memory.Visit("https://one.example/", "One")
        val two = Memory.Visit("https://two.example/", "Two")
        val three = Memory.Visit("https://three.example/", "Three")
        val all = listOf(one, two, three)
        assertEquals(listOf(two, one, three), all.moved(two, -1))
        assertEquals(listOf(one, three, two), all.moved(two, 1))
        assertEquals("The first cannot go earlier", all, all.moved(one, -1))
        assertEquals(listOf(one, Memory.Visit("https://2.example/", "Second"), three), all.changed(two, "https://2.example/", " Second "))
        assertEquals("Without a name it gets the website's", "Two", all.changed(two, two.url, "")[1].title)
        assertEquals("There once", listOf(Memory.Visit(one.url, "Two"), three), all.changed(two, one.url, "Two"))
        assertEquals("https://archive.org", websiteFrom("archive.org"))
        assertNull(websiteFrom("cats and dogs"))
    }

    private val film = Video("file:///nothing.mp4", "file", "video/mp4", title = "Sintel", page = "https://a.example/film")

    private fun watch(video: Video = film) = Robolectric.buildActivity(PlayerActivity::class.java).also {
        PlayerActivity.open(Robolectric.buildActivity(ComponentActivity::class.java).get(), PlayerActivity.Item(video, null))
    }.setup()

    private fun org.robolectric.android.controller.ActivityController<PlayerActivity>.player() =
        PlayerActivity::class.java.getDeclaredField("player").apply { isAccessible = true }.get(get()) as androidx.media3.common.Player

    /** Whether it still plays after the player's screen is no longer seen. */
    private fun playsAfterLeaving(video: Video, isScreenOn: Boolean): Boolean {
        shadowOf(app.getSystemService(PowerManager::class.java)).setIsInteractive(isScreenOn)
        val screen = watch(video)
        screen.pause().stop()
        return screen.player().playWhenReady.also { screen.destroy(); shadowOf(app.getSystemService(PowerManager::class.java)).setIsInteractive(true) }
    }

    @Test fun `a video goes on as sound when the screen goes off, but not when it is left`() {
        assertTrue("Screen off", playsAfterLeaving(film, isScreenOn = false))
        assertFalse("Left with the screen on", playsAfterLeaving(film, isScreenOn = true))
        assertTrue("Sound goes on anyway", playsAfterLeaving(film.copy(type = "audio/mpeg"), isScreenOn = true))
        Memory.playsScreenOff = false
        assertFalse("Switched off in Settings", playsAfterLeaving(film, isScreenOn = false))
        Memory.playsScreenOff = true
    }

    private val still get() = android.graphics.Bitmap.createBitmap(64, 36, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.RED) }

    @Test fun `the lock screen names a video and shows its still, but never of a private one`() {
        for ((video, name) in listOf(film to "Sintel", film.copy(isPrivate = true) to "Private video")) {
            Pictures.keep(film.page, still)
            val screen = watch(video)
            val about = screen.player().currentMediaItem!!.mediaMetadata
            assertEquals(name, about.title.toString())
            assertEquals("A picture for $name", !video.isPrivate, about.artworkData != null)
            screen.pause().stop().destroy()
        }
        Pictures.forget(film.page)
    }

    @Test fun `a still taken while watching joins the lock screen`() {
        for (video in listOf(film, film.copy(isPrivate = true))) {
            Pictures.forget(film.page)
            val screen = watch(video)
            assertNull(screen.player().currentMediaItem!!.mediaMetadata.artworkData)
            Pictures.keep(film.page, still)
            PlayerActivity::class.java.getDeclaredMethod("showCover").apply { isAccessible = true }.invoke(screen.get())
            val about = screen.player().currentMediaItem!!.mediaMetadata
            assertEquals(!video.isPrivate, about.artworkData != null)
            assertEquals(if (video.isPrivate) "Private video" else "Sintel", about.title.toString())
            screen.pause().stop().destroy()
        }
        Pictures.forget(film.page)
    }
}
