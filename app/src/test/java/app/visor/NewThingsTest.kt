package app.visor

import android.content.pm.ActivityInfo
import android.net.ConnectivityManager
import android.os.PowerManager
import android.view.View
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.view.isVisible
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadProgress
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.recyclerview.widget.RecyclerView
import app.visor.databinding.PickedRowBinding
import app.visor.databinding.VideosBinding
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PromptDelegate.ButtonPrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.TextPrompt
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

    @Test fun `searching goes to the chosen engine, and none of its result pages is kept`() {
        for (engine in SearchEngine.entries) {
            Memory.searchEngine = engine
            val url = Address.read("cats & dogs").url
            assertTrue(url, url.startsWith("https://") && url.endsWith("=cats+%26+dogs"))
            assertEquals(engine.title, url, engine.search("cats & dogs"))
            assertTrue("A result page of ${engine.title} would stay in the history", Address.isSearch(url))
            assertEquals("An address is still an address", "https://archive.org", Address.read("archive.org").url)
        }
        Memory.searchEngine = SearchEngine.DUCKDUCKGO
    }

    @Test fun `a renamed file keeps its ending and only signs that folders allow`() {
        assertEquals("Holiday in Goa.mp4", PhoneVideos.renamed("  Holiday   in Goa ", "VID_20261224_183000.mp4"))
        assertEquals("The ending is not written twice", "Trip.MKV", PhoneVideos.renamed("Trip.mkv", "a.MKV"))
        assertEquals("a b c.mp4", PhoneVideos.renamed("a/b:c", "x.mp4"))
        assertEquals("Not a hidden file", "hidden.mp4", PhoneVideos.renamed("..hidden", "x.mp4"))
        assertEquals("A dot in the name stays", "Vol. 2.mp4", PhoneVideos.renamed("Vol. 2", "x.mp4"))
        assertEquals("Without an ending", "new", PhoneVideos.renamed("new", "old"))
        assertNull(PhoneVideos.renamed("x", "x.mp4"))
        assertNull(PhoneVideos.renamed("  / ", "x.mp4"))
        assertNull(PhoneVideos.renamed(".mp4", "x.mp4"))
        assertEquals(124, PhoneVideos.renamed("n".repeat(400), "x.mp4")!!.length)
    }

    // Real pictures are read here, which the plain pretended phone only acts out.
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun `a website's picture is kept for its tile, and only for the start screen`() {
        fun bytes(side: Int) = java.io.ByteArrayOutputStream().also { android.graphics.Bitmap.createBitmap(side, side, android.graphics.Bitmap.Config.ARGB_8888).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        assertNull("Too small, it would blur", SiteIcons.picture(bytes(16)))
        assertNull(SiteIcons.picture("<html>".toByteArray()))
        assertEquals(180, SiteIcons.picture(bytes(180))!!.width)
        assertTrue("A large one is made smaller", SiteIcons.picture(bytes(1024))!!.width <= 256)
        assertEquals("youtube.com", SiteIcons.nameOf("https://m.YouTube.com/watch?v=1"))
        assertEquals("youtube.com", SiteIcons.nameOf("https://www.youtube.com/"))
        var changes = 0
        SiteIcons.onChange = { changes++ }
        assertNull(SiteIcons.of("https://one.example/"))
        SiteIcons.keep("one.example", SiteIcons.picture(bytes(64))!!)
        assertEquals(1, changes)
        assertTrue(SiteIcons.of("https://www.one.example/page") != null)
        SiteIcons.keepOnly(emptyList())
        SiteIcons.onChange = {}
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

    @Test fun `a website that leads on to another borrows its picture until it shows one of its own`() {
        val picture = android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888)
        SiteIcons.seen("https://www.leads-to.example/", "https://leads-to.example/icon.png", asked = "https://sent.example")
        assertEquals("https://leads-to.example/icon.png", SiteIcons.toFetch("sent.example"))
        SiteIcons.keep("sent.example", picture, isBorrowed = true)
        assertNull("Borrowed once, not asked again", SiteIcons.toFetch("sent.example"))
        SiteIcons.seen("https://sent.example/", "https://sent.example/own.png")
        assertEquals("Its own takes the place of the borrowed one", "https://sent.example/own.png", SiteIcons.toFetch("sent.example"))
        SiteIcons.keep("sent.example", picture)
        assertNull(SiteIcons.toFetch("sent.example"))
        // Another website's picture never takes the place of one of its own.
        SiteIcons.seen("https://else.example/", "https://else.example/icon.png", asked = "https://sent.example")
        assertNull(SiteIcons.toFetch("sent.example"))
    }

    @Test fun `the list kept for Continue watching follows renaming and the bin`() {
        fun clip(id: Int) = PlayerActivity.Item(Video("content://media/$id", ON_PHONE, title = "clip $id"), null).apply { file = "clip $id" }
        val list = listOf(clip(1), clip(2), clip(3))
        list.forEach { it.list = list }
        PlayerActivity.open(activity(), list[0])
        PlayerActivity.renamed("content://media/1", "Trip")
        assertEquals("Trip" to "Trip", PlayerActivity.last!!.video.title to PlayerActivity.last!!.file)
        PlayerActivity.gone(setOf("content://media/2"))
        assertEquals("content://media/3", PlayerActivity.last!!.beside(1)?.key)
        PlayerActivity.gone(setOf("content://media/1"))
        assertNull(PlayerActivity.last)
    }

    private fun ready(title: String, bytes: Long, length: Long): Download {
        val video = Video("https://a.example/$title", "hls", title = title, page = "https://a.example/")
        Memory.setLength(title, length)
        return Download(DownloadRequest.Builder(title, android.net.Uri.parse(video.url)).setData(video.toBytes()).build(), Download.STATE_COMPLETED, 0, 0, C.LENGTH_UNSET.toLong(), 0,
            Download.FAILURE_REASON_NONE, DownloadProgress().apply { bytesDownloaded = bytes; percentDownloaded = 100f })
    }

    @Test fun `saved videos are searched and put in order like the ones on the phone`() {
        // Videos asks for things as it is made, which an activity allows only before it starts.
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).also { it.get().setTheme(R.style.Theme_Visor) }.create().get()
        val view = VideosBinding.inflate(activity.layoutInflater)
        val saved = Saved(view.saved, activity, {}) { _, _, _ -> }
        Videos.isPhone = false
        val screen = Videos(view, PickedRowBinding.inflate(activity.layoutInflater), activity, saved) {}
        fun names() = saved.shown.map { it.request.id }
        saved.fill(emptyList())
        assertFalse("Nothing to search yet", view.find.isVisible || view.sort.isVisible)
        // As the list of downloads gives them: the newest first.
        saved.fill(listOf(ready("Part 10", 100, 30_000), ready("alpha", 300, 10_000), ready("Part 2", 200, 20_000)))
        assertTrue(view.find.isVisible && view.sort.isVisible)
        shadowOf(activity.mainLooper).idle()
        assertEquals("Alone in the list, no heading repeats the tab", 3, view.saved.adapter!!.itemCount)
        view.sort.performClick()
        shadowOf(activity.mainLooper).idle()
        ShadowDialog.getLatestDialog().let { sheet ->
            val rows = (sheet.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.list).adapter as androidx.recyclerview.widget.ConcatAdapter).adapters.last() as Rows
            assertFalse("Opening a file belongs to the phone's list", rows.currentList.any { it.title == "Open a file" })
            sheet.dismiss()
        }
        assertEquals(listOf("Part 10", "alpha", "Part 2"), names())
        val orders = mapOf(PhoneVideos.Order.NAME to listOf("alpha", "Part 2", "Part 10"), PhoneVideos.Order.LONGEST to listOf("Part 10", "Part 2", "alpha"), PhoneVideos.Order.LARGEST to listOf("alpha", "Part 2", "Part 10"))
        for ((order, expected) in orders) {
            Memory.savedOrder = order
            saved.sortAgain()
            assertEquals(order.name, expected, names())
        }
        assertEquals("The phone's list keeps its own order", PhoneVideos.Order.NEWEST, Memory.order)
        Memory.savedOrder = PhoneVideos.Order.NEWEST
        saved.sortAgain()

        view.find.performClick()
        view.search.text.setText(" part ")
        assertEquals(listOf("Part 10", "Part 2"), names())
        assertEquals("2 videos · ${readableSize(300)}", view.free.text.toString())
        // "All" picks what is on the screen.
        saved.picked.toggle("Part 2")
        view.pickedAll.performClick()
        assertEquals("All 2 selected", view.pickedCount.text.toString())
        assertFalse("alpha" in saved.picked)
        saved.picked.clear()
        view.search.text.setText("nothing like it")
        assertEquals("No videos found", view.free.text.toString())
        assertFalse("The videos are still there", saved.isEmpty)
        assertTrue("Back closes the search first", screen.goBack())
        assertFalse(view.search.root.isVisible)
        assertEquals(3, saved.shown.size)
        assertTrue(view.free.text.toString().endsWith("free"))

        // The other list starts with no search of its own.
        view.find.performClick()
        view.search.text.setText("alpha")
        view.partPhone.performClick()
        assertEquals("", saved.query)
        assertFalse(view.search.root.isVisible)
        Videos.isPhone = false
        screen.stop()
    }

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

    @Test fun `repeat goes on to the next video, and the sleep timer can still end one`() {
        val screen = watch()
        val button = screen.get().findViewById<View>(R.id.repeat)
        assertEquals(Player.REPEAT_MODE_OFF, screen.player().repeatMode)
        fun panel(): RecyclerView {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            val list = ShadowDialog.getLatestDialog().window!!.decorView.findViewById<RecyclerView>(R.id.list)
            list.measure(View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(4000, View.MeasureSpec.EXACTLY))
            list.layout(0, 0, 1000, 4000)
            return list
        }
        fun repeat(row: Int) { button.performClick(); panel().findViewHolderForAdapterPosition(row)!!.itemView.performClick() }
        repeat(1)
        assertEquals(Player.REPEAT_MODE_ONE, screen.player().repeatMode)
        assertTrue(button.isActivated)
        fun timer(name: String) {
            screen.get().findViewById<View>(R.id.timer).performClick()
            fun all(of: View): List<View> = listOf(of) + if (of is android.view.ViewGroup) (0 until of.childCount).flatMap { all(of.getChildAt(it)) } else emptyList()
            all(panel()).first { (it as? android.widget.TextView)?.text?.toString() == name }.performClick()
        }
        timer("End of video")
        assertEquals("At the end of this video: it has to end", Player.REPEAT_MODE_OFF, screen.player().repeatMode)
        timer("Off")
        assertEquals(Player.REPEAT_MODE_ONE, screen.player().repeatMode)
        screen.newIntent(android.content.Intent())
        assertEquals("Stays on for the next video", Player.REPEAT_MODE_ONE, screen.player().repeatMode)
        screen.get().findViewById<View>(R.id.repeat).performClick()
        panel().findViewHolderForAdapterPosition(0)!!.itemView.performClick()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(Player.REPEAT_MODE_OFF, screen.player().repeatMode)
        screen.pause().stop().destroy()
    }

    @Test fun `pictures while sliding come only from a video that is on the phone`() {
        val phone = Video("content://media/external/video/media/1", ON_PHONE, "video/mp4", title = "Holiday")
        val cases = mapOf(film to false, phone to true, phone.copy(type = "audio/mpeg") to false)
        for ((video, expected) in cases) {
            val screen = watch(video)
            val canPreview = PlayerActivity::class.java.getDeclaredMethod("getCanPreview").apply { isAccessible = true }.invoke(screen.get())
            assertEquals(video.url + " " + video.type, expected, canPreview)
            screen.pause().stop().destroy()
        }
    }

    @Test fun `the size of subtitles is kept`() {
        assertEquals(Memory.CaptionSize.NORMAL, Memory.captionSize)
        Memory.captionSize = Memory.CaptionSize.HUGE
        watch().pause().stop().destroy()
        assertEquals(Memory.CaptionSize.HUGE, Memory.captionSize)
        Memory.captionSize = Memory.CaptionSize.NORMAL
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

    /** A prompt as Gecko hands one over. Its constructor is not open to apps, and it refuses a second answer as the real one does. */
    private inline fun <reified T> prompt(vararg words: String?): T = T::class.java.declaredConstructors.single().let { maker ->
        maker.isAccessible = true
        maker.newInstance(*words, null) as T
    }

    @Test fun `a website's question is answered once, whichever way its sheet is left`() {
        val screen = Robolectric.buildActivity(ComponentActivity::class.java).also { it.get().setTheme(R.style.Theme_Visor) }.create()
        val prompts = Prompts(screen.get())
        screen.start().resume().visible()
        fun leave(by: Int, ask: () -> Unit) {
            ShadowDialog.reset()
            ask()
            ShadowDialog.getLatestDialog().findViewById<View>(by).run { performClick(); performClick() }
            shadowOf(android.os.Looper.getMainLooper()).idle()
        }
        for (way in listOf(R.id.yes, R.id.no, R.id.close)) {
            val confirm = prompt<ButtonPrompt>("1", "", "Go on?")
            leave(way) { prompts.onButtonPrompt(GeckoSession(), confirm) }
            assertTrue(confirm.isComplete)
            val words = prompt<TextPrompt>("2", "", "Your name?", "")
            leave(way) { prompts.onTextPrompt(GeckoSession(), words) }
            assertTrue(words.isComplete)
        }
    }

    @Test fun `the last picture of an ended video is laid above the black of a new surface`() {
        val video = androidx.media3.ui.PlayerView(activity())
        val frame = video.findViewById<android.view.ViewGroup>(androidx.media3.ui.R.id.exo_content_frame)
        val black = video.findViewById<View>(androidx.media3.ui.R.id.exo_shutter)
        val before = frame.childCount
        val picture = android.graphics.Bitmap.createBitmap(16, 9, android.graphics.Bitmap.Config.ARGB_8888)
        video.holdPicture(picture)
        video.holdPicture(picture)
        assertEquals("Laid once, however often", before + 1, frame.childCount)
        val held = frame.getChildAt(frame.indexOfChild(black) + 1) as android.widget.ImageView
        assertEquals(picture, (held.drawable as android.graphics.drawable.BitmapDrawable).bitmap)
        video.holdPicture(null)
        assertEquals("Gone once it plays again", before, frame.childCount)
    }
}
