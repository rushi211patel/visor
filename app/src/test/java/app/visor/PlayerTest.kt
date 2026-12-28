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

    @Test fun `a film lies on black, and only sound without a picture gets a light`() {
        fun light(of: Video): Int {
            PlayerActivity.open(Robolectric.buildActivity(androidx.activity.ComponentActivity::class.java).get(), PlayerActivity.Item(of, null))
            val screen = Robolectric.buildActivity(PlayerActivity::class.java).setup()
            return screen.get().findViewById<View>(R.id.glow).visibility.also { screen.pause().stop().destroy() }
        }
        assertEquals(View.GONE, light(video))
        assertEquals(View.VISIBLE, light(video.copy(type = "audio/mpeg")))
    }

    @Test fun `one player for both ways of holding the phone, and back leaves it`() {
        val screen = open()
        val activity = screen.get()
        val controls = activity.has(R.id.controls)
        assertNotNull(activity.has(R.id.lock))
        activity.has(R.id.rotate)!!.performClick()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, activity.requestedOrientation)
        screen.turn("w860dp-h411dp-land")
        assertTrue("Turning keeps the same screen", controls === activity.has(R.id.controls))
        assertEquals("Sintel", activity.findViewById<android.widget.TextView>(R.id.title).text)
        activity.has(R.id.rotate)!!.performClick()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, activity.requestedOrientation)
        screen.turn("w411dp-h860dp-port")
        activity.has(R.id.back)!!.performClick()
        assertTrue(activity.isFinishing)
        screen.pause().stop().destroy()
    }

    @Test fun `a video opens the right way at once, before it has loaded`() {
        fun way(item: PlayerActivity.Item): Int {
            PlayerActivity.open(Robolectric.buildActivity(androidx.activity.ComponentActivity::class.java).get(), item)
            // Only created: nothing of the film is known yet.
            val screen = Robolectric.buildActivity(PlayerActivity::class.java).create()
            return screen.get().requestedOrientation.also { screen.destroy() }
        }
        assertEquals("Most are wide", ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, way(PlayerActivity.Item(video, null)))
        assertEquals("The phone says it stands upright", ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, way(PlayerActivity.Item(video, null).apply { isTall = true }))
        val item = PlayerActivity.Item(video, null)
        Memory.setTall(item.place, true)
        assertEquals("It stood upright last time", ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, way(item))
        Memory.setTall(item.place, false)
        assertEquals("It was wide last time, whatever the page says", ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, way(PlayerActivity.Item(video.copy(isTall = true), null)))
        val other = video.copy(url = "https://a.example/other.mp4", page = "https://a.example/other")
        assertEquals("The page's player says it", ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, way(PlayerActivity.Item(other.copy(isTall = true), null)))
        fun picture(width: Int, height: Int) = "https://a.example/$width-$height.jpg".also { Posters.put(it, android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888)) }
        assertEquals("A tall picture", ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, way(PlayerActivity.Item(other.copy(poster = picture(9, 16)), null)))
        assertEquals("A square one says nothing", ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, way(PlayerActivity.Item(other.copy(poster = picture(10, 10)), null)))
        assertTrue(Video.from(other.copy(isTall = true).toBytes()).isTall)
        assertEquals("Sound has no shape", ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, way(PlayerActivity.Item(video.copy(type = "audio/mpeg"), null)))
    }

    @Test fun `a wide video is turned sideways, a tall or square one stays upright`() {
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, wayFor(1920f, 1080f))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, wayFor(1080f, 1920f))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, wayFor(1080f, 1080f))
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

    @Test fun `a place kept by page alone goes to the video that is opened, but never from a private tab`() {
        fun openAt(isPrivate: Boolean): PlayerActivity.Item {
            val item = PlayerActivity.Item(video, null, isPrivate = isPrivate)
            PlayerActivity.open(Robolectric.buildActivity(androidx.activity.ComponentActivity::class.java).get(), item)
            Robolectric.buildActivity(PlayerActivity::class.java).create().get()
            return item
        }
        Memory.clear()
        Memory.setPosition(video.page, 120_000)
        val private = openAt(true)
        assertEquals(0L, Memory.position(private.place))
        val open = openAt(false)
        assertEquals(120_000L, Memory.position(open.place))
        assertEquals(0L, Memory.position(open.key))
        Memory.clear()
    }

    // A saved film that was never opened has only the picture for its card, which "Clear everything" used to delete.
    @Test fun `the picture over a change of theme never stays, and the change is made once`() {
        val screen = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        var changes = 0
        Cover.show(screen, android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888), 0) { changes++ }
        // Nothing draws it and nothing lifts it, as when a phone stops short.
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(3))
        assertEquals(1, changes)
        assertEquals(false, Cover.isOn)
    }

    @Test fun `clearing everything keeps every picture of a saved film`() {
        val picture = android.graphics.Bitmap.createBitmap(16, 9, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.GRAY) }
        val kept = listOf("never opened", "opened")
        Pictures.keep("shelf never opened", picture)
        Pictures.keep("shelf opened", picture)
        Pictures.keep("opened", picture)
        Pictures.keep("watched online", picture)
        Pictures.clearAllBut(kept)
        (Pictures::class.java.getDeclaredField("disk").apply { isAccessible = true }.get(null) as java.util.concurrent.ExecutorService).submit {}.get(10, java.util.concurrent.TimeUnit.SECONDS)
        kept.forEach { assertNotNull(it, Pictures.shelf(it)) }
        assertNull(Pictures.bytes("watched online"))
    }

    @Test fun `the clean-up at the start keeps the pictures of what is kept for later`() {
        val picture = android.graphics.Bitmap.createBitmap(16, 9, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.GRAY) }
        Memory.clear()
        Memory.later = listOf(Memory.Visit("https://a.example/later", "Later"))
        val kept = listOf("saved", Later.pictureKey("https://a.example/later"))
        (kept + "of nothing").forEach { Pictures.keep(it, picture) }
        Pictures.clearUnused(listOf("saved"))
        // The files are removed beside this thread, and this is asked behind it. Not while they are: Windows keeps a file that is being read.
        (Pictures::class.java.getDeclaredField("disk").apply { isAccessible = true }.get(null) as java.util.concurrent.ExecutorService).submit {}.get(10, java.util.concurrent.TimeUnit.SECONDS)
        assertNull(Pictures.bytes("of nothing"))
        kept.forEach { assertNotNull(it, Pictures.bytes(it)) }
        Memory.clear()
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

    @Test fun `over a silent phone the player offers the sound of before, upright and sideways`() {
        Memory.keepsLevels = false
        Memory.keepsLevels = true
        Memory.setVolume(false, 0.6f)
        val sound = RuntimeEnvironment.getApplication().getSystemService(android.media.AudioManager::class.java)
        sound.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, 0, 0)
        val screen = open()
        val activity = screen.get()
        fun volume() = sound.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
        assertEquals(0, volume())
        assertEquals(true, activity.has(R.id.sound)!!.isVisible)
        screen.turn("w860dp-h411dp-land")
        assertEquals(true, activity.has(R.id.sound)!!.isVisible)
        activity.has(R.id.sound)!!.performClick()
        assertEquals(Math.round(0.6f * sound.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)), volume())
        assertEquals(false, activity.has(R.id.sound)!!.isVisible)
        screen.pause().stop().destroy()
    }

    @Test fun `the save button tells where saving this video stands`() {
        fun words(state: Int, percent: Float, stopReason: Int = 0): Pair<String, Int> {
            val request = androidx.media3.exoplayer.offline.DownloadRequest.Builder("x", android.net.Uri.parse(video.url)).setData(video.toBytes()).build()
            val progress = androidx.media3.exoplayer.offline.DownloadProgress().apply { percentDownloaded = percent }
            (Downloads.manager.downloadIndex as androidx.media3.exoplayer.offline.WritableDownloadIndex).putDownload(
                androidx.media3.exoplayer.offline.Download(request, state, 0, 0, 100, stopReason, androidx.media3.exoplayer.offline.Download.FAILURE_REASON_NONE, progress))
            val screen = open()
            val button = screen.get().has(R.id.download)!!
            val told = button.contentDescription.toString() to button.background.level
            screen.pause().stop().destroy()
            return told
        }
        val download = androidx.media3.exoplayer.offline.Download.STATE_STOPPED
        assertEquals("Paused at 42% · Continue" to 4200, words(download, 42f, PAUSED_BY_USER))
        // All there, the ring round the button is whole.
        assertEquals("Saved" to 10_000, words(androidx.media3.exoplayer.offline.Download.STATE_COMPLETED, 100f))
    }

    @Test fun `looking for stills does not read them all into memory`() {
        val saved = Video("https://a.example/film.mp4", "file", title = "Film")
        val request = androidx.media3.exoplayer.offline.DownloadRequest.Builder("with a still", android.net.Uri.parse(saved.url)).setData(saved.toBytes()).build()
        Memory.setLength("with a still", 60_000)
        Pictures.keep("with a still", android.graphics.Bitmap.createBitmap(16, 9, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.GRAY) })
        Pictures.prepare(androidx.media3.exoplayer.offline.Download(request, androidx.media3.exoplayer.offline.Download.STATE_COMPLETED, 0, 0, 10, 0, 0)) {}
        @Suppress("UNCHECKED_CAST")
        val inMemory = Pictures.javaClass.getDeclaredField("loaded").apply { isAccessible = true }.get(null) as android.util.LruCache<String, android.graphics.Bitmap>
        assertNull("The still was read, only to see that it is there", inMemory.get("with a still"))
        assertNotNull(Pictures.of("with a still"))
    }

    @Test fun `a locked private video is covered until its owner is back, and the list passes over the others`() {
        val usual = PrivateLock.prompt
        var answer: ((Boolean) -> Unit)? = null
        PrivateLock.prompt = { _, _, done -> answer = done }
        shadowOf(RuntimeEnvironment.getApplication().getSystemService(android.app.KeyguardManager::class.java)).setIsDeviceSecure(true)
        Memory.locksPrivate = true
        fun saved(title: String, isPrivate: Boolean) = video.copy(title = title, isPrivate = isPrivate).let {
            PlayerActivity.Item(it, androidx.media3.exoplayer.offline.DownloadRequest.Builder(title, android.net.Uri.parse(it.url)).setData(it.toBytes()).build())
        }
        val list = listOf(saved("Secret", true), saved("Open", false), saved("Hidden", true), saved("Last", false))
        list.forEach { it.list = list }
        // Opens the video at [index] with the lock open, leaves Oriel, and comes back to it.
        fun away(index: Int): org.robolectric.android.controller.ActivityController<PlayerActivity> {
            val from = Robolectric.buildActivity(androidx.activity.ComponentActivity::class.java).get()
            PrivateLock.unlock(from) {}
            answer!!(true)
            PlayerActivity.open(from, list[index])
            val screen = Robolectric.buildActivity(PlayerActivity::class.java).setup()
            answer = null
            screen.pause().stop()
            shadowOf(screen.get().mainLooper).idle()
            screen.restart().start().resume()
            return screen
        }
        fun PlayerActivity.isCovered() = findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0).visibility != View.VISIBLE
        fun title(screen: PlayerActivity) = screen.findViewById<android.widget.TextView>(R.id.title).text.toString()
        try {
            val refused = away(0)
            assertTrue("Nothing of it shows while the owner is asked", refused.get().isCovered())
            // Also when the phone is turned meanwhile.
            refused.turn("w860dp-h411dp-land")
            assertTrue(refused.get().isCovered())
            answer!!(false)
            assertTrue(refused.get().isFinishing)
            refused.pause().stop().destroy()
            RuntimeEnvironment.setQualifiers("w411dp-h860dp-port")

            val owner = away(0)
            answer!!(true)
            assertEquals(false, owner.get().isCovered())
            assertEquals("Secret", title(owner.get()))
            owner.get().finish()
            owner.pause().stop().destroy()

            val open = away(1)
            assertEquals("An open video asks for nothing", null, answer)
            assertEquals(false, open.get().isCovered())
            assertEquals("The locked one before it is not offered", false, open.get().has(R.id.previous)!!.isEnabled)
            open.get().has(R.id.next)!!.performClick()
            assertEquals("Last", title(open.get()))
            open.get().finish()
            open.pause().stop().destroy()
        } finally {
            PrivateLock.prompt = usual
            PrivateLock.lock()
            Memory.locksPrivate = false
        }
    }

    @Test fun `a locked screen has only its unlock button and does not turn`() {
        val screen = open()
        val activity = screen.get()
        screen.turn("w860dp-h411dp-land")
        val before = activity.requestedOrientation
        activity.has(R.id.lock)!!.performClick()
        assertEquals(false, activity.has(R.id.controls)!!.isVisible)
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_LOCKED, activity.requestedOrientation)
        activity.onBackPressedDispatcher.onBackPressed()
        assertEquals(false, activity.isFinishing)
        assertEquals(true, activity.has(R.id.unlock)!!.isVisible)
        activity.has(R.id.unlock)!!.performClick()
        assertEquals(true, activity.has(R.id.controls)!!.isVisible)
        assertEquals("It turns again as it did before", before, activity.requestedOrientation)
        screen.pause().stop().destroy()
    }
}
