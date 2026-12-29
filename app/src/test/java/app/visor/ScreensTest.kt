package app.visor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.activity.ComponentActivity
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.media3.common.C
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadProgress
import androidx.media3.exoplayer.offline.DownloadRequest
import app.visor.databinding.BrowserBinding
import app.visor.databinding.PageControlsBinding
import app.visor.databinding.PlayerBinding
import org.junit.Assert.assertSame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File

/** Draws the real layouts to build/screens, to look at them without a phone. The size is that of a Pixel 6a, and once that of a small phone with large text. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class ScreensTest(private val theme: String) {
    @Config(sdk = [36], qualifiers = "w411dp-h860dp-night-xhdpi") class Dark : ScreensTest("dark")
    @Config(sdk = [36], qualifiers = "w411dp-h860dp-notnight-xhdpi") class Light : ScreensTest("light")

    @Config(sdk = [36], qualifiers = "w360dp-h640dp-notnight-xhdpi") class Small : ScreensTest("small") {
        @org.junit.Before fun enlarge() = org.robolectric.RuntimeEnvironment.setFontScale(1.3f)
    }

    /** The largest text Android offers. */
    @Config(sdk = [36], qualifiers = "w411dp-h860dp-notnight-xhdpi") class Huge : ScreensTest("huge") {
        @org.junit.Before fun enlarge() = org.robolectric.RuntimeEnvironment.setFontScale(2f)
    }

    private val activity by lazy {
        Robolectric.buildActivity(ComponentActivity::class.java).also { it.get().setTheme(R.style.Theme_Visor) }.setup().get()
    }

    private fun picture(name: String): Bitmap = javaClass.getResourceAsStream("/$name.png")!!.use { BitmapFactory.decodeStream(it) }

    private fun draw(view: View, name: String, width: Int = activity.resources.displayMetrics.widthPixels, height: Int = activity.resources.displayMetrics.heightPixels) {
        shadowOf(activity.mainLooper).idle()
        val tall = if (height > 0) View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY) else View.MeasureSpec.makeMeasureSpec(1700, View.MeasureSpec.AT_MOST)
        repeat(3) { view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), tall); view.layout(0, 0, width, view.measuredHeight); shadowOf(activity.mainLooper).idle() }
        val picture = Bitmap.createBitmap(width, view.measuredHeight, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(picture).apply { drawColor(activity.getColor(R.color.background)) })
        File("build/screens").apply { mkdirs() }.resolve("$name-$theme.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** As on the phone, what fills the screen ends above what floats at its bottom. */
    private fun drawAbove(view: BrowserBinding, list: View, name: String, height: Int = activity.resources.displayMetrics.heightPixels) {
        draw(view.root, name, height = height)
        val top = if (view.tabsRow.isVisible) view.tabsRow.top else view.bar.top
        list.updatePadding(bottom = view.stack.height - top + (14 * activity.resources.displayMetrics.density).toInt())
        draw(view.root, name, height = height)
    }

    private fun drawSheet(name: String) { shadowOf(activity.mainLooper).idle(); draw(ShadowDialog.getLatestDialog().window!!.decorView, name, height = 0) }

    /** A page that fills the screen, as tall as this phone's. */
    private fun drawPage(name: String) { shadowOf(activity.mainLooper).idle(); draw(ShadowDialog.getLatestDialog().window!!.decorView, name) }

    private fun words(view: View, text: String): android.widget.TextView? = if (view is android.widget.TextView && view.text.toString() == text) view
        else (view as? android.view.ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { words(group.getChildAt(it), text) } }

    private fun browser() = BrowserBinding.inflate(activity.layoutInflater).apply {
        page.isInvisible = true
        home.root.isVisible = false
        pageRow.isVisible = false
        field.isVisible = false
        nav.isVisible = false
        navTabs.setCompoundDrawablesWithIntrinsicBounds(null, TabCount(activity).apply { count = 4 }, null, null)
        stack.setBackgroundResource(R.drawable.fade)
    }

    @Test fun `the bar of what is only heard`() {
        Memory.clear()
        val item = PlayerActivity.Item(Video(File("../tests/media/film-360.mp4").absoluteFile.toURI().toString(), ON_PHONE, "video/mp4", title = "Evening song, and a name that is much too long for one line of a phone", page = ""), null)
        Listening.start(item, Carried(0, true, 1f, ORIGINAL, Repeat.OFF, PlayOrder(), 0, false, false))
        val view = browser()
        view.home.root.isVisible = true
        view.nav.isVisible = true
        view.navHome.isActivated = true
        Home(view.home, object : Home.Actions {}).run { show(emptyList(), Memory.sites, emptyList()); showShield(Engine.Shield.ON) }
        view.listening.root.isVisible = true
        for (i in 1..200) { shadowOf(activity.mainLooper).idle(); Thread.sleep(10) }
        Listening.show(view.listening)
        view.listening.listeningProgress.progress = 420
        draw(view.root, "listening-plain")
        Pictures.keep(item.key, picture("night"))
        Listening.toggle()
        shadowOf(activity.mainLooper).idle()
        Listening.show(view.listening)
        view.listening.listeningProgress.progress = 420
        draw(view.root, "listening")
        Listening.stop()
    }

    @Test fun home() {
        Memory.clear()
        // One website with a square picture of its own and one with a small dark mark, beside one that was not visited yet.
        SiteIcons.keep("mxplayer.in", picture("sintel").let { Bitmap.createScaledBitmap(it, 180, 180, true) })
        SiteIcons.keep("archive.org", Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).also { Canvas(it).drawCircle(48f, 48f, 40f, android.graphics.Paint().apply { color = 0xFF000000.toInt() }) })
        listOf("Metropolis" to "metropolis", "A Trip to the Moon" to "moon", "Sintel" to "sintel", "Night" to "night").forEach { (key, file) -> Pictures.keep(key, picture(file)) }
        val others = listOf(Memory.Film("Metropolis", "Metropolis", true, 4_000_000, 8_880_000), Memory.Film("A Trip to the Moon", "A Trip to the Moon", true, 300_000, 840_000), Memory.Film("A film without a still", "none", false, 100_000, 900_000))
        for ((name, film) in listOf("home" to Memory.Film("Sintel", "Sintel", true, 510_000, 888_000), "home-long" to Memory.Film("Night of the Living Dead", "Night", true, 1_960_000, 5_760_000), "home-first" to null)) {
            val view = browser()
            view.home.root.isVisible = true
            view.nav.isVisible = true
            view.navHome.isActivated = true
            val home = Home(view.home, object : Home.Actions {})
            home.show(listOfNotNull(film) + if (film?.title == "Sintel") others else emptyList(), Memory.sites + if (film?.title == "Sintel") emptyList() else listOf(Memory.Visit("https://nasa.gov", "Nasa")),
                if (film == null) emptyList() else listOf(Memory.Visit("https://archive.org/details/sintel", "Sintel, a short film"), Memory.Visit("https://www.nasa.gov/live", "NASA Live")))
            home.showShield(if (film == null) Engine.Shield.GETTING else Engine.Shield.ON)
            draw(view.root, name)
        }
        val view = browser()
        view.home.root.isVisible = true
        view.nav.isVisible = true
        view.navHome.isActivated = true
        Home(view.home, object : Home.Actions {}).run { showPrivate(Memory.sites); showShield(Engine.Shield.ON) }
        draw(view.root, "home-private")
        Home(view.home, object : Home.Actions {}).showShield(Engine.Shield.OFF)
        draw(view.root, "home-unprotected")
        assertEquals("Not protected", view.home.status.contentDescription)

        // After the first visits, without anything to continue: the visits are in view.
        val used = browser()
        used.home.root.isVisible = true
        used.nav.isVisible = true
        used.navHome.isActivated = true
        val home = Home(used.home, object : Home.Actions {})
        val visits = listOf(Memory.Visit("https://archive.org/details/sintel", "Sintel, a short film"), Memory.Visit("https://www.nasa.gov/live", "NASA Live"))
        home.show(emptyList(), Memory.sites, visits)
        home.showShield(Engine.Shield.ON)
        draw(used.root, "home-used")
    }

    @Test fun `a video of a page is called after its link, only where that is in words`() {
        mapOf(
            "https://a.example/v/woman-holding-a-sign_large.mp4?token=1" to "Woman holding a sign",
            "https://a.example/Night_Of_The_Living_Dead.mp4" to "Night Of The Living Dead",
            "https://a.example/uploads/183042_medium.mp4" to "",
            "https://a.example/hls/index.m3u8" to "",
            "https://a.example/xKqzPw-aBcDeF.mp4" to "",
            "https://a.example/trailer.mp4" to "",
            "https://a.example/a%E2%80%AEsea-waves.mp4" to "",
            "https://a.example/sea%20waves.mp4" to "Sea waves",
        ).forEach { (address, name) -> assertEquals(address, name, Stills.nameFromLink(address)) }
    }

    @Test fun `each film on the start screen has a cross, and one word clears them all`() {
        val done = mutableListOf<String>()
        val view = browser().home
        val home = Home(view, object : Home.Actions {
            override fun play(film: Memory.Film?) { done += "play ${film?.title}" }
            override fun forget(film: Memory.Film) { done += "forget ${film.title}" }
            override fun clearFilms() { done += "clear" }
        })
        val films = listOf("One", "Two", "Three").map { Memory.Film(it, it, false, 60_000, 600_000) }
        home.show(films, emptyList(), emptyList())
        view.remove.performClick()
        view.films.getChildAt(1).run { findViewById<View>(R.id.remove).performClick(); performClick() }
        view.watchingClear.performClick()
        assertEquals(listOf("forget One", "forget Three", "play Three", "clear"), done)
        assertEquals("Remove One", view.remove.contentDescription)

        // One film is at the top, and nothing below it. Without a film there is nothing to remove.
        home.show(films.take(1), emptyList(), emptyList())
        view.root.isVisible = true
        draw(view.root, "home-one")
        assertEquals(listOf(true, true, false), listOf(view.remove, view.watching, view.filmsLine).map { it.isVisible })
        home.show(emptyList(), emptyList(), emptyList())
        // Without films their part goes, and the search line is the way to a new one.
        assertEquals(listOf(false, false, false), listOf(view.visor, view.watching, view.filmsLine).map { it.isVisible })
        view.searchOpen.performClick()
        assertEquals("play null", done.last())
        draw(view.root, "home-cleared")
        val screen = activity.resources.displayMetrics
        draw(view.root, "home-sideways", width = (1000 * screen.density).toInt(), height = screen.widthPixels)
        home.showPrivate(emptyList())
        assertEquals(listOf(false, false), listOf(view.visor, view.watching).map { it.isVisible })
    }

    @Test fun `a website on the start screen is held, then dragged or let go`() {
        Memory.clear()
        val done = mutableListOf<String>()
        val view = browser()
        view.home.root.isVisible = true
        lateinit var home: Home
        home = Home(view.home, object : Home.Actions {
            override fun open(url: String) { done += "open $url" }
            override fun hold(title: String, url: String) { done += "menu $title" }
            override fun arrange(sites: List<Memory.Visit>) { Memory.sites = sites; done += sites.joinToString { it.title } }
        })
        val before = Memory.sites
        val sites = listOf("One", "Two", "Three").map { Memory.Visit("https://${it.lowercase()}.example", it) }
        Memory.sites = sites
        home.show(emptyList(), sites, emptyList())
        activity.setContentView(view.root)
        val list = view.home.sites
        // Drawn as on a phone: a tile that was let go settles only while the list is drawn.
        val canvas = Canvas(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888))
        fun wait(millis: Long) = repeat(5) { shadowOf(activity.mainLooper).idleFor(java.time.Duration.ofMillis(millis / 5)); list.draw(canvas) }
        fun middle(place: Int) = list.getChildAt(place).let { (it.left + it.width / 2f) to (it.top + it.height / 2f) }
        fun touch(action: Int, at: Pair<Float, Float>) = android.view.MotionEvent.obtain(0, android.os.SystemClock.uptimeMillis(), action, at.first, at.second, 0)
            .let { list.dispatchTouchEvent(it); it.recycle(); wait(20) }
        fun holdAt(place: Int) { wait(1000); touch(android.view.MotionEvent.ACTION_DOWN, middle(place)); wait(1000) }
        fun dragTo(from: Int, to: Int) {
            val start = middle(from)
            // Just past the middle of that place, as a finger does.
            val end = middle(to).let { (x, y) -> x + list.getChildAt(to).width / 8f to y }
            holdAt(from)
            for (step in 1..10) touch(android.view.MotionEvent.ACTION_MOVE, (start.first + (end.first - start.first) * step / 10) to start.second)
            touch(android.view.MotionEvent.ACTION_UP, end)
            wait(1000)
        }

        holdAt(1)
        touch(android.view.MotionEvent.ACTION_UP, middle(1))
        wait(1000)
        assertEquals("Held and let go: what else can be done, and nothing moves or opens", listOf("menu Two"), done)

        done.clear()
        dragTo(0, 2)
        assertEquals(listOf("Two, Three, One"), done)

        // "Add site" stays last, also when a website is dragged onto it.
        done.clear()
        dragTo(0, 3)
        assertEquals("Add site", (list.getChildAt(3).findViewById<android.widget.TextView>(R.id.name)).text.toString())
        assertEquals("Two", Memory.sites.last().title)

        // A screen reader holds without a finger.
        done.clear()
        list.getChildAt(0).findViewById<View>(R.id.tile).performLongClick()
        assertEquals(listOf("menu ${Memory.sites.first().title}"), done)
        Memory.sites = before
    }

    /** Whether words that are on the screen have [text] in them, also in rows of a list. */
    private fun holds(view: View, text: String): Boolean = view is android.widget.TextView && text in view.text ||
        view is android.view.ViewGroup && (0 until view.childCount).any { holds(view.getChildAt(it), text) }

    @Test fun page() {
        for (isSmall in listOf(false, true)) {
            val view = browser()
            view.root.setBackgroundColor(android.graphics.Color.WHITE)
            view.stack.background = null
            view.pageRow.isVisible = true
            view.host.text = "archive.org"
            view.host.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_secure_small, 0, 0, 0)
            view.shield.text = "31"
            view.drawer.isVisible = !isSmall
            view.tabs.setImageDrawable(TabCount(activity).apply { count = 4 })
            view.foundSmall.isVisible = isSmall
            view.foundSmallText.text = "Video ready"
            view.foundTitle.text = "Video ready"
            view.foundDetail.text = "Up to 1080p · Hindi, English"
            view.message.isVisible = isSmall
            view.messageText.text = "Opened in the background"
            view.messageAction.text = "Show"
            view.host.squeezeToFit()
            draw(view.root, if (isSmall) "page-small" else "page")
            view.foundSign.isVisible = !activity.resources.configuration.isNarrow
            view.foundSign.showPoster(picture("sintel"))
            draw(view.root, if (isSmall) "page-poster-small" else "page-poster")
            view.foundSign.showPoster(null)
            view.foundDetail.text = "Live · Up to 720p"
            showRecording(view.foundSave, view.foundSaveText, Video("https://a.example/live.m3u8", "hls", live = true))
            draw(view.root, if (isSmall) "page-live-small" else "page-live")
            // The name of the website is all there, also on a small phone with large text.
            assertEquals(0, view.host.layout.getEllipsisCount(0))
            // A page on its way draws a line in the address. Once it is there the line is full and goes, and another tab starts empty.
            // Only what is on a screen moves.
            activity.setContentView(view.root)
            val loading = PageLoading(view.loading)
            val tab = Any()
            loading.show(tab, 62, true)
            shadowOf(activity.mainLooper).idleFor(java.time.Duration.ofSeconds(1))
            assertEquals(6200, view.loading.background.level)
            draw(view.root, if (isSmall) "page-loading-small" else "page-loading")
            loading.show(tab, 100, false)
            assertEquals(10_000, view.loading.background.level)
            shadowOf(activity.mainLooper).idleFor(java.time.Duration.ofSeconds(2))
            assertEquals(0f, view.loading.alpha)
            loading.show(Any(), 100, false)
            assertEquals(0f, view.loading.alpha)
            if (!isSmall) {
                // Everything the Save button can say fits on it, also on a small phone with large text.
                val d = androidx.media3.exoplayer.offline.Download.STATE_DOWNLOADING
                fun show(state: Int?, words: Int, percent: Int = 0, isStarting: Boolean = false) {
                    showSaveState(view.foundSave, view.foundSaveText, R.color.white_fill, state, isStarting, percent, activity.getString(words, percent), "")
                    // The water has glided to where it belongs.
                    shadowOf(activity.mainLooper).idleFor(java.time.Duration.ofSeconds(1))
                    draw(view.root, "page-saving")
                    assertEquals(view.foundSaveText.text.toString(), 0, view.foundSaveText.layout.getEllipsisCount(0))
                }
                show(null, R.string.save, isStarting = true)
                draw(view.root, "page-starting")
                show(androidx.media3.exoplayer.offline.Download.STATE_STOPPED, R.string.save_continue, 99)
                show(androidx.media3.exoplayer.offline.Download.STATE_QUEUED, R.string.save_queued)
                show(androidx.media3.exoplayer.offline.Download.STATE_FAILED, R.string.retry)
                show(d, R.string.save, 100)
                show(androidx.media3.exoplayer.offline.Download.STATE_COMPLETED, R.string.save_done)
                draw(view.root, "page-saved")
                show(d, R.string.save, 42)
                // A name too long for the field loses its beginning, never the end, which says whose website it is.
                view.host.text = "secure-login.your-bank.example.verification.neverssl.com"
                view.host.squeezeToFit()
                draw(view.root, "page-long-name")
                assertTrue(view.host.layout.getEllipsisCount(0) > 0)
                assertEquals(0, view.host.layout.getEllipsisStart(0))
                view.host.text = "archive.org"
            }
            if (!isSmall) continue
            view.foundSmallText.text = "Protected video"
            view.foundSmallText.setBackgroundResource(R.drawable.pill_card)
            view.foundSmallText.setTextColor(activity.getColor(R.color.text))
            view.foundSmallText.compoundDrawableTintList = android.content.res.ColorStateList.valueOf(activity.getColor(R.color.text))
            view.foundSmallText.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_secure, 0, 0, 0)
            view.message.isVisible = false
            draw(view.root, "page-note")
            view.foundSmallText.setText(R.string.look_harder)
            view.foundSmallText.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0)
            draw(view.root, "page-look-harder")
            assertEquals(0, view.foundSmallText.layout.getEllipsisCount(0))
            view.foundSmallText.setText(R.string.get_video)
            view.foundSmallText.setBackgroundResource(R.drawable.pill_accent)
            view.foundSmallText.setTextColor(activity.getColor(R.color.on_accent))
            view.foundSmallText.compoundDrawableTintList = android.content.res.ColorStateList.valueOf(activity.getColor(R.color.on_accent))
            view.foundSmallText.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_film, 0, 0, 0)
            draw(view.root, "page-get-video")
        }
    }

    /** An activity takes new questions only before it starts. */
    private fun notStarted() = Robolectric.buildActivity(ComponentActivity::class.java).also { it.get().setTheme(R.style.Theme_Visor) }.create().get()

    @Test fun `nothing typed yet`() {
        val view = browser()
        view.field.isVisible = true
        view.clear.isVisible = false
        view.paste.isVisible = true
        view.suggestions.isVisible = true
        view.typingEmpty.run {
            root.isVisible = true
            note.setText(R.string.where_to_note)
            art.isVisible = !activity.resources.configuration.isShort
            websites.showSites(Memory.sites) {}
            copied.isVisible = true
        }
        // Above the keyboard. The websites and the copied link are the last to leave the screen.
        view.typingEmpty.root.stayAtEnd()
        drawAbove(view, view.typingEmpty.root, "typing-first", activity.resources.displayMetrics.heightPixels * 2 / 3)
        view.typingEmpty.run { assertTrue("The link is in view", copied.bottom - root.scrollY <= root.height - root.paddingBottom) }
    }

    @Test fun typing() {
        val view = browser()
        view.field.isVisible = true
        view.address.setText("arch")
        view.paste.isVisible = false
        view.clear.isVisible = true
        view.suggestions.isVisible = true
        view.suggestions.setPadding(0, 0, 0, 200)
        view.suggestions.showRows(fromBottom = true, asCards = true).submitList(listOf(Row("arch", "Open or search", R.drawable.ic_search, onClick = {}), Row("Feature films", "archive.org/details/feature_films", R.drawable.ic_clock, onClick = {})))
        draw(view.root, "typing", height = 1000)
    }

    @Test fun protection() {
        val view = browser()
        view.protection.root.isVisible = true
        view.nav.isVisible = true
        val screen = Protection(view.protection, {}, {}, {}, {}, {})
        screen.show(Engine.Shield.ON, "archive.org", "31")
        draw(view.root, "protection")
        screen.show(Engine.Shield.ON, "archive.org", "", isAllowed = true)
        draw(view.root, "protection-allowed")
        screen.show(Engine.Shield.ON, "archive.org", "31", isUnprotected = true)
        assertEquals("Tracking allowed", view.protection.title.text.toString())
        assertEquals("31", view.protection.count.text.toString())
        draw(view.root, "protection-tracking")
        screen.show(Engine.Shield.FAILED, "", "")
        draw(view.root, "protection-off")
    }

    private fun download(title: String, state: Int, percent: Float = 100f, bytes: Long = 1_200_000_000, stop: Int = PAUSED_BY_USER, isPrivate: Boolean = false, at: Long = 0): Download {
        val video = Video("https://a.example/$title", "hls", title = title, page = "https://a.example/", languages = listOf("hi", "en"), heights = listOf(1080, 720), height = 1080, isPrivate = isPrivate)
        val progress = DownloadProgress().apply { bytesDownloaded = bytes; percentDownloaded = percent }
        val reason = if (state == Download.STATE_FAILED) Download.FAILURE_REASON_UNKNOWN else Download.FAILURE_REASON_NONE
        return Download(DownloadRequest.Builder(title, android.net.Uri.parse(video.url)).setData(video.toBytes()).build(), state, at, at, C.LENGTH_UNSET.toLong(), if (state == Download.STATE_STOPPED) stop else 0, reason, progress)
    }

    /** The phone's downloads, as far as that each file can be opened. */
    class Stored : android.content.ContentProvider() {
        override fun openFile(uri: android.net.Uri, mode: String): android.os.ParcelFileDescriptor =
            android.os.ParcelFileDescriptor.open(java.io.File.createTempFile("stored", null), android.os.ParcelFileDescriptor.MODE_READ_ONLY)
        override fun query(uri: android.net.Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): android.database.Cursor? = null
        override fun onCreate() = true
        override fun getType(uri: android.net.Uri): String? = null
        override fun insert(uri: android.net.Uri, values: android.content.ContentValues?): android.net.Uri? = null
        override fun delete(uri: android.net.Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun update(uri: android.net.Uri, values: android.content.ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    }

    @Test fun `downloaded files, one that is coming and one that is paused`() {
        Memory.clear()
        Robolectric.setupContentProvider(Stored::class.java, "downloads")
        Memory.keepFiles(listOf(Memory.Kept("Annual report 2025 with a long name.pdf", "content://downloads/1", 4_200_000, 1_766_000_000_000), Memory.Kept("map.zip", "content://downloads/2", 380_000_000, 1_765_000_000_000)))
        val task = Work.begin("file big", "Lecture notes.pdf", isCopy = false)!!
        task.length = 2_100_000_000
        task.canPause = true
        Work.moved(task, 42, 880_000_000)
        Unfinished.keep(Part("file paused", "Holiday photos.zip", "https://a.example/p.zip", "", "application/zip", 640_000_000, "", false, "content://downloads/3", 210_000_000, Unfinished.PAUSED))
        showFiles(activity) {}
        drawSheet("files")
        val list = ShadowDialog.getLatestDialog()
        list.findViewById<android.widget.TextView>(R.id.word).performClick()
        list.findViewById<android.widget.TextView>(R.id.word).performClick()
        drawSheet("files-select")
        ShadowDialog.getLatestDialog().dismiss()
        Work.end(task)
        Memory.clear()
    }

    @Test fun `a time to jump to`() {
        for ((name, length) in listOf("jump" to 2_520_000L, "jump-long" to 8_880_000L)) {
            val sheet = Sheet(activity, "Jump to time", "This video is ${if (length > 3_600_000) "2:28:00" else "42:00"} long")
            sheet.add(jumpPanel(sheet.inflater, length) {}).show(emptyList())
            drawSheet(name)
            sheet.close()
        }
    }

    @Test fun `a video that Android makes no picture of gets one from the file itself`() {
        val usual = FileStills.fromAndroid
        val video = FileStills.fromVideo
        val frame = android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888)
        try {
            FileStills.fromAndroid = { throw java.io.FileNotFoundException() }
            FileStills.fromVideo = { frame }
            assertSame(frame, FileStills.load(android.net.Uri.parse("content://tree/document/film")))
        } finally {
            FileStills.fromAndroid = usual
            FileStills.fromVideo = video
        }
    }

    @Test fun `downloads show a picture of each file`() {
        Memory.clear()
        Moving.isOn = false
        val index = Downloads.manager.downloadIndex as androidx.media3.exoplayer.offline.WritableDownloadIndex
        Downloads.all().forEach { index.removeDownload(it.request.id) }
        Robolectric.setupContentProvider(Stored::class.java, "downloads")
        val asked = mutableListOf<String>()
        val before = FileStills.load
        FileStills.load = { asked += it.toString(); if (it.toString().endsWith("/13")) null else picture("metropolis") }
        Memory.keepFiles(listOf("Beach in Goa.mp4", "Holiday.jpg", "A song without a cover.mp3", "Annual report.pdf").mapIndexed { at, name ->
            Memory.Kept(name, "content://downloads/${11 + at}", 4_200_000, 1_766_000_000_000 - at) })
        showFiles(activity) {}
        repeat(100) { Thread.sleep(5); shadowOf(activity.mainLooper).idle() }
        drawSheet("downloads-pictures")
        assertTrue("A file that can't be seen or heard is not asked about: $asked", asked.none { it.endsWith("/14") })
        FileStills.load = before
    }

    @Test fun `downloads on their way, stopped, and none at all`() {
        Memory.clear()
        val index = Downloads.manager.downloadIndex as androidx.media3.exoplayer.offline.WritableDownloadIndex
        // Nothing that another test left behind, and no moving: there is no room for it on this pretended phone.
        Moving.isOn = false
        Downloads.all().forEach { index.removeDownload(it.request.id) }
        showFiles(activity) {}
        drawSheet("downloads-empty")
        ShadowDialog.getLatestDialog().dismiss()
        val list = listOf(download("Night of the Living Dead", Download.STATE_DOWNLOADING, 62f, 740_000_000), download("Newton", Download.STATE_STOPPED, 40f),
            download("A film with a rather long name that needs a second line", Download.STATE_FAILED, 12f), download("Sintel", Download.STATE_COMPLETED))
        list.forEach(index::putDownload)
        Memory.setTrouble(list[2].request.id, Downloads.Trouble.LINK)
        val screen = showFiles(activity) {}
        drawSheet("downloads")
        val page = ShadowDialog.getLatestDialog()
        val rows = (ShadowDialog.getLatestDialog().findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.list).adapter as Rows).currentList
        assertEquals(rows.joinToString { it.title }, 4, rows.size)
        rows.first { it.title == "Newton" }.onAction()
        drawSheet("downloads-more")
        ShadowDialog.getLatestDialog().dismiss()
        page.window!!.decorView.findViewById<View>(R.id.sign).performClick()
        drawSheet("download-settings")
        ShadowDialog.getLatestDialog().dismiss()
        screen.sheet.close()
        list.forEach { index.removeDownload(it.request.id) }
        Moving.isOn = true
    }

    @Test fun `watch later`() {
        Memory.clear()
        listOf("Night" to "night", "moon" to "moon", "metro" to "metropolis", "Sintel" to "sintel").forEach { (page, file) -> Pictures.keep(page, picture(file)) }
        val kept = listOf(Memory.Visit("Night", "Night of the Living Dead"), Memory.Visit("moon", "A Trip to the Moon"), Memory.Visit("metro", "Metropolis, a film with a long name that needs a second line"))
        val visits = listOf(Memory.Visit("https://archive.org/details/sintel", "Sintel, a short film"), Memory.Visit("https://www.nasa.gov/live", "NASA Live"))
        for ((name, films) in listOf("later-home" to listOf(Memory.Film("Sintel", "Sintel", true, 510_000, 888_000)), "later-home-empty" to emptyList())) {
            val view = browser()
            view.home.root.isVisible = true
            view.nav.isVisible = true
            view.navHome.isActivated = true
            Home(view.home, object : Home.Actions {}).run { show(films, Memory.sites, if (films.isEmpty()) visits else emptyList(), kept); showShield(Engine.Shield.ON) }
            draw(view.root, name)
        }
        for (isKept in listOf(false, true)) {
            val view = browser()
            view.root.setBackgroundColor(android.graphics.Color.WHITE)
            view.stack.background = null
            view.pageRow.isVisible = true
            view.host.text = "archive.org"
            view.tabs.setImageDrawable(TabCount(activity).apply { count = 4 })
            view.drawer.isVisible = true
            view.foundTitle.text = "2 videos ready"
            view.foundSign.isVisible = !activity.resources.configuration.isNarrow
            view.foundDetail.text = "Up to 1080p · Hindi, English"
            view.foundLater.isActivated = isKept
            view.foundLater.setImageResource(if (isKept) R.drawable.ic_later_on else R.drawable.ic_later)
            view.foundLater.imageTintList = android.content.res.ColorStateList.valueOf(activity.getColor(if (isKept) R.color.white else R.color.on_accent))
            draw(view.root, if (isKept) "later-card-kept" else "later-card")
        }
        listOf("Night" to "night", "moon" to "moon", "metro" to "metropolis").forEach { (page, file) -> Pictures.keep("https://www.archive.org/details/$page", picture(file)) }
        Memory.later = kept.map { it.copy(url = "https://www.archive.org/details/${it.url}") }
        Later.show(activity, {}, {}, {})
        drawSheet("later-list")
    }

    @Test fun `the question about mobile data and a website to edit`() {
        @Suppress("DEPRECATION")
        shadowOf(activity.getSystemService(android.net.ConnectivityManager::class.java)).setActiveNetworkInfo(org.robolectric.shadows.ShadowNetworkInfo.newInstance(
            android.net.NetworkInfo.DetailedState.CONNECTED, android.net.ConnectivityManager.TYPE_MOBILE, 0, true, true))
        askAboutData(activity, 2_300_000_000) {}
        drawSheet("data-ask")
        val field = app.visor.databinding.EditSiteBinding.inflate(activity.layoutInflater)
        field.name.setText("Archive"); field.address.setText("https://archive.org/details/feature_films")
        Sheet(activity, "Edit website", "Place 2 of 3").add(field.root).show(listOf(Row("Move earlier", icon = R.drawable.ic_up), Row("Move later", icon = R.drawable.ic_down), Row("Remove from the start screen", icon = R.drawable.ic_close)))
        drawSheet("site-edit")
        showDetails(activity, "Name" to "Sintel", "Length" to "14 min", "Size" to "1.2 GB", "Quality" to "1080p", "Format" to "MKV", "Folder" to "Movies")
        drawSheet("details")
    }

    @Test fun `help for a site that does not work names what can be switched off there`() {
        val done = mutableListOf<String>()
        fun rows() = ShadowDialog.getLatestDialog().window!!.decorView.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.list)
        SiteHelp.show(activity, "archive.org", isUnprotected = false, isAllowed = false, { done += "tracking" }, { done += "ads" })
        drawSheet("site-help")
        assertEquals(2, rows().adapter!!.itemCount)
        rows().findViewHolderForAdapterPosition(0)!!.itemView.performClick()
        SiteHelp.show(activity, "archive.org", isUnprotected = true, isAllowed = true, { done += "tracking" }, { done += "ads" })
        drawSheet("site-help-off")
        rows().findViewHolderForAdapterPosition(1)!!.itemView.performClick()
        assertEquals(listOf("tracking", "ads"), done)
        SiteHelp.show(activity, "archive.org", isUnprotected = null, isAllowed = null, {}, {})
        drawSheet("site-help-nothing")
        assertEquals(0, rows().adapter!!.itemCount)
    }

    @Test fun `held sideways, Play and Save stay in sight however much there is to choose`() {
        org.robolectric.RuntimeEnvironment.setQualifiers("+w760dp-h360dp-land")
        val wide = Robolectric.buildActivity(ComponentActivity::class.java).also { it.get().setTheme(R.style.Theme_Visor) }.setup().get()
        val many = Video("https://media.example/x.m3u8", "hls", title = "Night of the Living Dead", heights = listOf(2160, 1440, 1080, 720, 480, 360), languages = listOf("en", "hi", "ta", "te", "bn", "mr"), duration = 5_760_000)
        Options(wide, listOf(many), { _, _ -> }, { _, _ -> }).show()
        val sheet = ShadowDialog.getLatestDialog().window!!.decorView
        val height = wide.resources.displayMetrics.heightPixels
        draw(sheet, "options-sideways", (576 * wide.resources.displayMetrics.density).toInt(), height)
        for (id in listOf(R.id.play, R.id.save)) sheet.findViewById<View>(id).let {
            val bottom = IntArray(2).also(it::getLocationInWindow)[1] + it.height
            assertTrue("$bottom of $height", it.height > 0 && bottom <= height)
        }
    }

    /** A ring for a keyboard, which goes with it from one button to the next and leaves what was there. */
    @Test fun `a keyboard shows where it stands`() {
        val before = android.graphics.drawable.ColorDrawable(0)
        val one = android.widget.Button(activity).apply { foreground = before }
        val two = android.widget.Button(activity)
        activity.window.showKeyboardFocus()
        activity.setContentView(android.widget.LinearLayout(activity).apply { addView(one); addView(two) })
        shadowOf(activity.mainLooper).idle()
        assertTrue(one.requestFocusFromTouch())
        assertTrue(one.foreground is android.graphics.drawable.GradientDrawable)
        assertTrue(two.requestFocus())
        assertTrue(one.foreground === before && two.foreground is android.graphics.drawable.GradientDrawable)
    }

    /** What lies over a film stays readable on a white picture. */
    @Test fun `controls on a white picture`() {
        val view = PlayerBinding.inflate(activity.layoutInflater)
        view.title.text = "Night of the Living Dead"
        view.video.isVisible = false
        view.touch.setBackgroundColor(android.graphics.Color.WHITE)
        view.waiting.isVisible = true
        view.skipped.show(true, android.text.SpannableString("+20\nseconds").apply { setSpan(android.text.style.RelativeSizeSpan(1.83f), 0, 3, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) })
        draw(view.root, "white-picture", 1720, 822)
        // The skip leaves by itself, so it is looked at before time passes, and without waiting for it to fade in.
        view.skipped.animate().cancel()
        view.skipped.alpha = 1f
        draw(view.root, "white-picture-skip", 1720, 822)
        shadowOf(activity.mainLooper).idleFor(java.time.Duration.ofSeconds(1))
        draw(view.root, "white-picture", 1720, 822)
    }

    @Test fun `the licences come with the app`() {
        for (file in listOf("GPL-3.0.txt", "urbanist-license.txt")) assertTrue(file, activity.assets.open(file).use { it.readBytes() }.size > 1000)
    }

    @Test fun `videos of one page that look alike are told apart by picture and name`() {
        fun clip(file: String, poster: String = "") = Video("https://media.example/$file", "file", "video/mp4", 3_000_000, duration = 3_000, height = 960, poster = poster)
        Posters.put("https://media.example/1.jpg", picture("sintel"))
        val played = mutableListOf<String>()
        Options(activity, listOf(clip("main.mp4"), clip("woman-holding-a-sign_small.mp4", "https://media.example/1.jpg"), clip("183042_small.mp4")), { video, _ -> played += video.url }, { _, _ -> }).show()
        shadowOf(activity.mainLooper).idle()
        drawSheet("options-alike")
        val sheet = ShadowDialog.getLatestDialog().window!!.decorView
        assertTrue("Named after its link", holds(sheet, "Woman holding a sign"))
        assertTrue("A code is no name", holds(sheet, "Video 3"))
    }

    @Test fun sheets() {
        val video = Video("https://media.example/x.m3u8", "hls", title = "Night of the Living Dead", heights = listOf(1080, 720, 480), languages = listOf("en", "hi", "ta"), rates = listOf(5_200_000, 2_800_000, 1_100_000), duration = 5_760_000)
        Options(activity, listOf(video, Video("https://media.example/trailer.mp4", "file", "video/mp4", 24_000_000, duration = 134_000)), { _, _ -> }, { _, _ -> }).show()
        drawSheet("options")
        // Each video of the page says how long it is.
        for (said in listOf("1 h 36 min · Up to 1080p", "2 min 14 s · MP4")) assertTrue(said, holds(ShadowDialog.getLatestDialog().window!!.decorView, said))
        Options(activity, listOf(Video("https://media.example/x.mp4", "file", "video/mp4", 424_000_000, title = "Newton")), { _, _ -> }, { _, _ -> }).show()
        drawSheet("options-simple")
        val files = listOf(2160 to 2_400_000_000L, 1080 to 900_000_000L, 720 to 424_000_000L, 480 to 210_000_000L, 360 to 98_000_000L).map { (height, size) -> Version("https://media.example/$height.mp4", height, size, "video/mp4") }
        Options(activity, listOf(Video("https://media.example/360.mp4", "file", "video/mp4", 98_000_000, title = "Newton", versions = files)), { _, _ -> }, { _, _ -> }).show()
        drawSheet("options-files")
        // The button names the quality it saves: the one from the settings, until another is tapped.
        val wished = mutableListOf<Int?>()
        Memory.downloadHeight = 720
        Options(activity, listOf(video), { _, _ -> }, { _, wish -> wished += wish.height }).show()
        fun dialog() = ShadowDialog.getLatestDialog().window!!.decorView
        drawSheet("options-save")
        assertTrue(words(dialog(), "Save 720p") != null)
        (words(dialog(), "Save 720p")!!.parent as View).performClick()
        Options(activity, listOf(video), { _, _ -> }, { _, wish -> wished += wish.height }).show()
        drawSheet("options-save")
        ArrayList<View>().also { dialog().findViewById<View>(R.id.quality).findViewsWithText(it, "480p", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION) }.single().performClick()
        (words(dialog(), "Save 480p")!!.parent as View).performClick()
        assertEquals(listOf(null, 480), wished)
        assertEquals(480, Options.savedHeight(listOf(480, 360), AUTO, 1080))
        assertEquals(1080, Options.savedHeight(listOf(1080, 720), null, ORIGINAL))
        assertEquals(null, Options.savedHeight(listOf(1080), null, 720))
        Memory.downloadHeight = ORIGINAL
        Sheet(activity, "Save file?").question(activity, "annual-report-2025-final-signed-copy.pdf", "Save", "Cancel") {}
        drawSheet("ask-file")
        // A deleted playlist can be had back, where it stood.
        val lists = listOf(Playlist("Travel", emptyList()), Playlist("Music", listOf("a")), Playlist("Later", emptyList()))
        Memory.playlists = lists
        val bringBack = Library.delete("Music")
        assertEquals(listOf("Travel", "Later"), Memory.playlists.map { it.name })
        bringBack()
        assertEquals(lists, Memory.playlists)
        Memory.playlists = emptyList()
        // A file whose size is not told has no percentage.
        fun download(percent: Float) = androidx.media3.exoplayer.offline.Download(androidx.media3.exoplayer.offline.DownloadRequest.Builder("a", android.net.Uri.parse("https://media.example/a.mp4")).build(),
            androidx.media3.exoplayer.offline.Download.STATE_DOWNLOADING, 0, 0, -1, 0, 0, androidx.media3.exoplayer.offline.DownloadProgress().apply { percentDownloaded = percent; bytesDownloaded = 12_000_000 })
        assertEquals(null, download(-1f).knownPercent())
        assertEquals(42, download(42.6f).knownPercent())
        // What a website asks, on Oriel's own sheet.
        Sheet(activity, "Play protected video?").question(activity, "Allow archive.org to play protected video on its page?", "Allow", "Don't allow") {}
        drawSheet("ask-permission")
        val name = app.visor.databinding.QuestionFieldBinding.inflate(activity.layoutInflater).root.apply { hint = "User name" }
        val password = app.visor.databinding.QuestionFieldBinding.inflate(activity.layoutInflater).root.apply { hint = "Password" }
        Sheet(activity, "Sign in").question(activity, "archive.org", "Sign in", "Cancel", listOf(name, password)) {}
        drawSheet("ask-sign-in")
        Sheet(activity, "archive.org says").question(activity, "This film is in the public domain. ".repeat(40).trim(), "OK", null) {}
        drawSheet("ask-long")
        Sheet(activity, "Audio").show(listOf(Row("Hindi", isChosen = true, onClick = {}), Row("Tamil", onClick = {}), Row("English", "5.1 surround", onClick = {})))
        drawSheet("audio")
        Sheet(activity, "Speed").also { it.add(speedPanel(activity, 1.25f, {}, it::close)) }.show(emptyList())
        drawSheet("speed")
        Sheet(activity, "No video to take yet", "This page plays its video in its own way, which Oriel cannot read. It can be watched here and not be saved.")
            .show(listOf(Row(activity.getString(R.string.look_harder), "First tries without tracking protection on archive.org", R.drawable.ic_search, onClick = {})))
        drawSheet("look-harder")
        Sheet(activity, "Night of the Living Dead", "No video found yet. Play it on the page for a moment.")
            .setTools(Sheet.Tool("Forward", R.drawable.ic_forward, isOn = false) {}, Sheet.Tool("Reload", R.drawable.ic_reload) {}, Sheet.Tool("Add site", R.drawable.ic_add) {}, Sheet.Tool("Find", R.drawable.ic_find) {}, Sheet.Tool("Share", R.drawable.ic_share) {})
            .show(listOf(Row("31", "ads and trackers blocked here", kind = Row.Kind.BANNER, onClick = {}), Row("Desktop site", "Show archive.org as on a computer", R.drawable.ic_desktop, isOn = true, onClick = {}),
                Row("tabs", kind = Row.Kind.PAIR, pair = listOf(Row("New tab", "Start fresh", R.drawable.ic_add, onClick = {}), Row("Private tab", "Keeps no history", R.drawable.ic_private, onClick = {}))),
                Row("places", kind = Row.Kind.PAIR, pair = listOf(Row("History", "Pages you visited", R.drawable.ic_clock, onClick = {}), Row("Downloads", "Videos and files", R.drawable.ic_download, onClick = {}))),
                Row("Bookmarks", "Pages you kept", R.drawable.ic_star, onClick = {})))
        drawSheet("more")
        Sheet(activity, "More").show(listOf(Row("History", icon = R.drawable.ic_clock, onClick = {}), Row("Clear history", icon = R.drawable.ic_delete, onClick = {}), Row("Protection", "Ads, trackers, pop-ups and private tabs", R.drawable.ic_shield, onClick = {}),
            Row("Your websites", "Change what is on the start screen", R.drawable.ic_globe, onClick = {}), Row("Settings", "Theme, playback and text size", R.drawable.ic_settings, onClick = {}),
            Row("Check for updates", "This is Oriel 1.4", R.drawable.ic_reload, onClick = {})))
        drawSheet("more-start")
        val settings = Settings(activity, {}, {}, {})
        settings.show()
        drawPage("settings")
        val page = ShadowDialog.getLatestDialog().window!!.decorView
        // All groups, one after the other, however far down the screen they are.
        draw(page.findViewById<View>(R.id.list).let { list -> (list as androidx.recyclerview.widget.RecyclerView).getChildAt(0) }, "settings-all", height = 4600)
        drawPage("settings")
        (words(page, "Home screen")!!.parent.parent as View).performClick()
        drawSheet("home-parts")
        ShadowDialog.getLatestDialog().dismiss()
        (words(page, "Search engine")!!.parent.parent as View).performClick()
        drawSheet("search-engine")
        ShadowDialog.getLatestDialog().dismiss()
        assertTrue(settings.isOpen)
        Sheet(activity, "Episode 4: The return", shortAddress("https://archive.org/details/episode-4")).show(listOf(Row("Open in the background", "What you see now stays", R.drawable.ic_behind, onClick = {}), Row("Open in a new tab", icon = R.drawable.ic_add, onClick = {}),
            Row("Open in a private tab", icon = R.drawable.ic_private, onClick = {}), Row("Copy the link", icon = R.drawable.ic_copy, onClick = {}), Row("Share", icon = R.drawable.ic_share, onClick = {}), Row("Save the picture", icon = R.drawable.ic_picture, onClick = {})))
        drawSheet("link")
        Memory.clear()
        listOf("https://archive.org/details/sintel" to "Sintel, a short film", "https://www.nasa.gov/live" to "NASA Live", "https://www.bbc.com/news" to "BBC News").forEach { (url, title) -> Memory.visited(url, title) }
        val nothing = object : History.Actions { override fun open(url: String) {}; override fun hold(title: String, url: String) {}; override fun offerUndo(text: String, undo: () -> Unit) {}; override fun clearEverything() {}; override fun changed() {}; override fun cleared() {} }
        History(activity, nothing).show()
        drawSheet("history")
        History(activity, nothing).chooseClear()
        drawSheet("clear")
        Memory.clear()
        val version = Updates.Version(7, "1.7", listOf("Original quality is now the rule for playing and saving", "Files save over several connections, which is faster"), 202_000_000, "", Updates.Part("small", 1_400_000), Updates.Part("whole", 95_000_000))
        UpdateSheet(activity, version, {}, {}).show()
        drawSheet("update")
        UpdateSheet(activity, version, {}, {}).show().fill(Updates.Step.GETTING, 43, "", true)
        drawSheet("update-running")
        UpdateSheet(activity, null, {}, {}).show()
        drawSheet("update-looking")
        UpdateSheet(activity, null, {}, {}).show().upToDate()
        drawSheet("update-newest")
        UpdateSheet(activity, null, {}, {}).show().failed {}
        drawSheet("update-failed")
    }

    @Test fun `looking for a newer version stays in one sheet, and only a closed offer is put off`() {
        var postponed = 0
        var tries = 0
        val version = Updates.Version(7, "1.7", emptyList(), 202_000_000, "", null, Updates.Part("whole", 95_000_000))
        fun idle() = shadowOf(activity.mainLooper).idle()
        fun find(id: Int) = ShadowDialog.getLatestDialog().window!!.decorView.findViewById<View>(id)
        fun title() = (find(R.id.title) as android.widget.TextView).text.toString()

        val sheet = UpdateSheet(activity, null, {}) { postponed++ }.show()
        idle()
        val dialog = ShadowDialog.getLatestDialog()
        assertEquals("Checking for updates", title())
        sheet.failed { tries++ }
        find(R.id.install).performClick()
        assertEquals(1, tries)
        sheet.look()
        sheet.found(version)
        idle()
        assertEquals("Oriel 1.7 is ready", title())
        assertEquals(dialog, ShadowDialog.getLatestDialog())
        sheet.upToDate()
        find(R.id.later).performClick()
        idle()
        assertEquals(1, postponed)

        UpdateSheet(activity, null, {}) { postponed++ }.show()
        idle()
        find(R.id.close).performClick()
        idle()
        assertEquals(1, postponed)
    }

    @Test fun tabs() {
        // A tab keeps the top of its page in the tall shape of its card, so that nothing is cut off at the sides.
        assertEquals(540 to 720, TabsScreen.shrink(Bitmap.createBitmap(1080, 2200, Bitmap.Config.ARGB_8888)).run { width to height })
        for (name in listOf("tabs", "tabs-one", "tabs-none", "tabs-bare")) {
            val view = browser()
            view.openTabs.isVisible = true
            view.tabsRow.isVisible = true
            view.nav.isVisible = true
            view.navTabs.isActivated = true
            val open = listOf(Tab("https://archive.org/details/night", "Night of the Living Dead", false).apply { picture = TabsScreen.shrink(picture("night")); number = 77 }, Tab("https://www.nasa.gov/live", "NASA Live", false),
                Tab("https://www.bbc.com/news", "BBC News", false).apply { picture = TabsScreen.shrink(picture("metropolis")) }, Tab("https://a.example/", "A private page", true))
            Found.receive(org.json.JSONObject("""{"event":"video","tab":77,"url":"https://a.example/x.m3u8","kind":"hls"}"""))
            val closed = if (name == "tabs-bare") emptyList() else listOf(Tab("https://archive.org/details/sintel", "Sintel, a short film", false), Tab("https://www.dailymotion.com/", "Dailymotion", false))
            TabsScreen(view.openTabs, view.tabsEmpty, object : TabsScreen.Actions {}).show(when (name) { "tabs" -> open; "tabs-one" -> listOf(open[0]); else -> emptyList() }, closed, if (name == "tabs-one") open[0] else open[2], 411, Memory.sites)
            assertEquals(name == "tabs-bare", view.tabsEmpty.root.isVisible)
            if (name == "tabs-bare") drawAbove(view, view.tabsEmpty.root, name) else draw(view.root, name)
        }
    }

    /** The screen turns, or the window is made wider or narrower, while the lists stay as they are. */
    @Test fun `the grids take as many in a line as the new width holds`() {
        Memory.clear()
        Memory.isGrid = true
        shadowOf(activity.application).grantPermissions(PhoneVideos.permissions[0])
        val view = browser()
        view.videos.root.isVisible = true
        // In a window, as on the phone: only there is word of a new width passed on.
        val window = android.widget.FrameLayout(activity).apply { addView(view.root) }
        activity.setContentView(window)
        val screen = Videos(view.videos, view.pickedRow, notStarted()) {}
        screen.start()
        var isRead = false
        PhoneVideos.load { isRead = true }
        while (!isRead) { Thread.sleep(5); shadowOf(activity.mainLooper).idle() }
        screen.show(List(12) { Clip(android.net.Uri.parse("content://media/external/video/media/$it"), "Video $it", "Movies", 61_000, 41_000_000, 0, 1080, "video/mp4", "Movies/") })
        val density = activity.resources.displayMetrics.density
        fun at(width: Int, height: Int): Pair<Int, Int> {
            // The window stays as it is, and what is in it gets the other size, as the phone does when it turns.
            view.root.layoutParams = android.widget.FrameLayout.LayoutParams((width * density).toInt(), (height * density).toInt())
            repeat(3) { shadowOf(activity.mainLooper).idle() }
            val list = view.videos.phone
            val top = list.getChildAt(0).top
            return (list.layoutManager as androidx.recyclerview.widget.GridLayoutManager).spanCount to (0 until list.childCount).count { list.getChildAt(it).top == top }
        }
        for ((width, height) in listOf(411 to 860, 860 to 411, 411 to 860)) {
            val (spans, inLine) = at(width, height)
            assertEquals("at $width", width / 170, spans)
            assertEquals("drawn at $width", spans, inLine)
        }
        screen.stop()
        Memory.isGrid = false
    }

    @Test fun `a long website name gets the room of the address bar`() {
        for ((at, name) in listOf("en.wikipedia.org", "news.ycombinator.com", "timesofindia.indiatimes.com", "a-very-long-name-of-a-website.example.co.uk").withIndex()) {
            val view = browser()
            view.stack.background = null
            view.pageRow.isVisible = true
            view.host.squeezeToFit(least = 0.85f)
            view.host.text = name
            view.host.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_secure_small, 0, 0, 0)
            view.shield.text = "31"
            view.tabs.setImageDrawable(TabCount(activity).apply { count = 4 })
            activity.setContentView(view.root)
            draw(view.root, "address-$at")
            if (theme == "light" && at < 2) assertEquals("$name is cut", 0, view.host.layout.getEllipsisCount(0))
        }
    }

    @Test fun phone() {
        for (isAsking in listOf(false, true)) {
            val view = browser()
            view.videos.root.isVisible = true
            view.nav.isVisible = true
            view.navVideos.isActivated = true
            if (!isAsking) shadowOf(activity.application).grantPermissions(PhoneVideos.permissions[0]) else shadowOf(activity.application).denyPermissions(*PhoneVideos.permissions)
            // An activity takes new questions only before it starts.
            val fresh = Robolectric.buildActivity(ComponentActivity::class.java).also { it.get().setTheme(R.style.Theme_Visor) }.create().get()
            val screen = Videos(view.videos, view.pickedRow, fresh) {}
            val clips = listOf("Beach in Goa" to "Camera", "Night of the Living Dead 1968" to "Movies", "Show S01E02 The return of a very long title that needs two lines" to "Movies", "VID-20261224-WA0003" to "WhatsApp Video", "PXL 20260214 183000123" to "Camera", "screen-20261224-183000" to "Screenrecorder").mapIndexed { index, (title, folder) ->
                Clip(android.net.Uri.parse("content://media/external/video/media/$index"), title, folder, 61_000L * (index * 20 + 1), 41_000_000L * (index * 9 + 1), 0, 1080, "video/mp4", if (folder == "Camera") "DCIM/Camera/" else "Movies/") }
            Memory.setPosition(clips[1].key, 700_000)
            screen.start()
            // The list of this phone is empty. It has to arrive before the one that is drawn.
            var isRead = false
            PhoneVideos.load { isRead = true }
            while (!isRead) { Thread.sleep(5); shadowOf(activity.mainLooper).idle() }
            if (!isAsking) {
                // A phone that does not answer is not a phone without videos.
                screen.show(null)
                draw(view.root, "phone-failed")
                assertEquals("Could not load your videos", view.videos.askTitle.text.toString())
                assertEquals(activity.getString(R.string.retry), view.videos.askYes.text.toString())
                screen.show(clips)
                assertTrue(!view.videos.ask.isVisible)
            }
            draw(view.root, if (isAsking) "phone-ask" else "phone")
            if (isAsking) {
                // As the screen does it: it ends above the bar, and its last button can be scrolled there.
                view.videos.ask.updatePadding(bottom = view.stack.height - view.bar.top + (14 * activity.resources.displayMetrics.density).toInt())
                draw(view.root, "phone-ask")
                view.videos.ask.scrollTo(0, view.videos.ask.getChildAt(0).height)
                draw(view.root, "phone-ask-end")
                val button = android.graphics.Rect(0, 0, view.videos.askFile.width, view.videos.askFile.height)
                (view.root as ViewGroup).offsetDescendantRectToMyCoords(view.videos.askFile, button)
                val bar = view.stack.top + view.bar.top
                assertTrue("\"Open a file\" stays behind the bar: ${button.bottom} of $bar", button.height() > 0 && button.bottom <= bar)
            }
            if (!isAsking) {
                view.videos.phone.findViewHolderForAdapterPosition(0)!!.itemView.performLongClick()
                // The activity puts the row of picked videos in the place of the bar at the bottom.
                view.nav.isVisible = false
                view.pickedRow.root.isVisible = true
                view.videos.pickedBar.alpha = 1f
                draw(view.root, "phone-picked")
                assertEquals("1 selected", view.videos.pickedCount.text.toString())
                assertEquals("Delete 1 video", view.pickedRow.deleteLabel.text.toString())
                assertTrue(!view.videos.pickedAll.isActivated)
                view.videos.pickedAll.performClick()
                assertEquals("All 6 selected", view.videos.pickedCount.text.toString())
                assertEquals("Delete 6 videos", view.pickedRow.deleteLabel.text.toString())
                assertTrue(view.videos.pickedAll.isActivated)
                assertEquals("Select all", view.videos.pickedAll.contentDescription.toString())
                assertEquals("Checked", androidx.core.view.ViewCompat.getStateDescription(view.videos.pickedAll).toString())
                view.videos.pickedBar.alpha = 1f
                draw(view.root, "phone-all")
                view.videos.pickedCount.layout.let { words -> assertTrue("The number of selected videos is cut off", (0 until words.lineCount).all { words.getEllipsisCount(it) == 0 } && words.lineCount <= 2) }
                // Again, it lets all of them go.
                view.videos.pickedAll.performClick()
                assertTrue(!screen.isPicking && !view.videos.pickedBar.isVisible)
                // Picking closes the keyboard of the search, which would cover the row with "Delete".
                val keyboard = fresh.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                keyboard.showSoftInput(view.videos.search.text, 0)
                view.videos.phone.findViewHolderForAdapterPosition(0)!!.itemView.performLongClick()
                assertTrue("The keyboard stays open", !shadowOf(keyboard).isSoftInputVisible)
                assertTrue(screen.goBack())
                assertTrue(!view.videos.pickedBar.isVisible)
                // The line under the title counts what is listed.
                view.videos.search.text.setText("")
                shadowOf(activity.mainLooper).idle()
                assertTrue(view.videos.free.text.toString(), view.videos.free.text.startsWith("6 videos · "))
                val folder = "Camera"
                fun chip(name: String) = (0 until view.videos.folders.childCount).map { view.videos.folders.getChildAt(it) as android.widget.TextView }.first { it.text.toString() == name }
                chip(folder).performClick()
                draw(view.root, "phone-folder")
                val line = view.videos.phone.findViewHolderForAdapterPosition(0)!!.itemView.findViewById<android.widget.TextView>(R.id.detail).text.toString()
                assertTrue("The folder is picked already: $line", folder !in line)
                assertTrue(view.videos.free.text.toString(), "video" in view.videos.free.text)
                chip("All").performClick()
                draw(view.root, "phone-again")
                view.videos.search.text.setText("no such film")
                assertEquals("No videos found", view.videos.free.text.toString())
                view.videos.search.text.setText("goa")
                assertTrue(view.videos.free.text.toString(), view.videos.free.text.startsWith("1 video · "))
                // The menu of a video, and the sheet that gives its file another name.
                draw(view.root, "phone-search")
                view.videos.phone.findViewHolderForAdapterPosition(0)!!.itemView.findViewById<View>(R.id.more).performClick()
                drawSheet("clip-more")
                Robolectric.setupContentProvider(Names::class.java, clips[0].uri.authority!!)
                (words(ShadowDialog.getLatestDialog().window!!.decorView, "Rename")!!.parent.parent as View).performClick()
                drawSheet("clip-rename")
                assertEquals("Beach in Goa", ShadowDialog.getLatestDialog().window!!.decorView.findViewById<android.widget.EditText>(R.id.name).text.toString())
            }
            screen.stop()
        }
    }

    /** Stands for the phone's list of videos, as far as a file's own name. */
    class Names : android.content.ContentProvider() {
        override fun query(uri: android.net.Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?) =
            android.database.MatrixCursor(arrayOf(android.provider.MediaStore.MediaColumns.DISPLAY_NAME)).apply { addRow(arrayOf("Beach in Goa.mp4")) }
        override fun onCreate() = true
        override fun getType(uri: android.net.Uri): String? = null
        override fun insert(uri: android.net.Uri, values: android.content.ContentValues?): android.net.Uri? = null
        override fun delete(uri: android.net.Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun update(uri: android.net.Uri, values: android.content.ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    }

    private fun tile(view: android.widget.TextView, name: String, value: String) { view.text = nameAndValue(activity, name, value) }

    /** The other way of starting, as it shows for a moment over a video that was stopped partway. */
    private fun offer(view: PlayerBinding, words: String, sign: Int) {
        view.restart.isVisible = true
        view.restart.text = words
        view.restart.setCompoundDrawablesRelativeWithIntrinsicBounds(sign, 0, 0, 0)
    }

    /** Stands for the film, which lies in the middle of its room whole, whatever shape it has. */
    private fun film(picture: Bitmap) = object : android.graphics.drawable.Drawable() {
        override fun draw(canvas: Canvas) {
            val by = minOf(bounds.width().toFloat() / picture.width, bounds.height().toFloat() / picture.height)
            val across = picture.width * by
            val down = picture.height * by
            canvas.drawBitmap(picture, null, android.graphics.RectF((bounds.width() - across) / 2, (bounds.height() - down) / 2, (bounds.width() + across) / 2, (bounds.height() + down) / 2), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(filter: android.graphics.ColorFilter?) {}
        @Deprecated("Android asks for it") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }

    @Test fun player() {
        val shape = android.content.res.Configuration(activity.resources.configuration).apply { orientation = android.content.res.Configuration.ORIENTATION_LANDSCAPE; uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES }
        val view = PlayerBinding.inflate(android.view.LayoutInflater.from(android.view.ContextThemeWrapper(activity.createConfigurationContext(shape), R.style.Theme_Visor)))
        view.title.text = "Sintel"
        view.position.text = "8:35"; view.duration.text = "14:48"
        view.time.max = 888_000; view.time.progress = 515_000; view.time.secondaryProgress = 600_000
        view.previous.isVisible = true; view.next.isVisible = true
        view.upNext.isVisible = true; view.upNextClose.isVisible = true; view.upNext.text = "Next in 5: Show S01E03"
        offer(view, activity.getString(R.string.resume_from, "8:35"), R.drawable.ic_play)
        view.touch.background = android.graphics.drawable.BitmapDrawable(activity.resources, picture("sintel"))
        draw(view.root, "player", 1720, 822)
        view.problemTitle.text = "This video is protected"
        view.problemDetail.text = "It plays only on its own page, where the service can check your access."
        view.problemRetry.isVisible = false
        view.problem.isVisible = true
        draw(view.root, "problem", 1720, 822)
        view.problemTitle.text = "The original quality does not play"
        view.problemDetail.text = "The website did not hand it over. You can try again, or watch it a little less sharp."
        view.problemRetry.isVisible = true
        view.problemLower.isVisible = true
        view.problemLower.text = activity.getString(R.string.play_lower, 720)
        draw(view.root, "problem-lower", 1720, 822)
    }

    /** A line of subtitles stands above the bar of full screen while it is shown, and at its usual place without it. */
    @Test fun `subtitles keep clear of the controls`() {
        val shape = android.content.res.Configuration(activity.resources.configuration).apply { orientation = android.content.res.Configuration.ORIENTATION_LANDSCAPE; uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES }
        val view = PlayerBinding.inflate(android.view.LayoutInflater.from(android.view.ContextThemeWrapper(activity.createConfigurationContext(shape), R.style.Theme_Visor)))
        view.title.text = "Sintel"
        view.position.text = "8:35"; view.duration.text = "14:48"
        view.time.max = 888_000; view.time.progress = 515_000
        view.video.findViewById<View>(androidx.media3.ui.R.id.exo_shutter).isVisible = false
        view.video.background = android.graphics.drawable.BitmapDrawable(activity.resources, picture("sintel"))
        val subtitles = view.video.subtitleView!!
        subtitles.setCues(listOf(androidx.media3.common.text.Cue.Builder().setText("I have been looking for you for a very long time.").build()))
        activity.setContentView(view.root)
        draw(view.root, "subtitles-behind", 1720, 822)
        view.liftSubtitles()
        shadowOf(activity.mainLooper).idleFor(java.time.Duration.ofSeconds(1))
        draw(view.root, "subtitles-lifted", 1720, 822)
        val bar = IntArray(2).also(view.filmBar!!::getLocationInWindow)
        val at = IntArray(2).also(subtitles::getLocationInWindow)
        assertTrue("The words end above the bar", at[1] + subtitles.height * 0.92f <= bar[1] + 1)
        view.controls.isVisible = false
        view.liftSubtitles()
        shadowOf(activity.mainLooper).idleFor(java.time.Duration.ofSeconds(1))
        assertEquals("Back where they belong", 0f, subtitles.translationY)
    }

    @Test fun `subtitles stay whole when the picture is zoomed to fill the screen`() {
        val shape = android.content.res.Configuration(activity.resources.configuration).apply { orientation = android.content.res.Configuration.ORIENTATION_LANDSCAPE; uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES }
        val view = PlayerBinding.inflate(android.view.LayoutInflater.from(android.view.ContextThemeWrapper(activity.createConfigurationContext(shape), R.style.Theme_Visor)))
        view.controls.isVisible = false
        val subtitles = view.video.subtitleView!!
        subtitles.setCues(listOf(androidx.media3.common.text.Cue.Builder().setText("We'll be dancing till the morning, and then some more.").setLine(-1f, androidx.media3.common.text.Cue.LINE_TYPE_NUMBER).build()))
        val picture = subtitles.parent as androidx.media3.ui.AspectRatioFrameLayout
        picture.setAspectRatio(16f / 9)
        view.video.resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        activity.setContentView(view.root)
        fun settle() {
            draw(view.root, "subtitles-filled", 1720, 774)
            view.liftSubtitles()
            shadowOf(activity.mainLooper).idleFor(java.time.Duration.ofSeconds(1))
        }
        settle(); settle()
        // The picture of it as it has come to rest.
        draw(view.root, "subtitles-filled", 1720, 774)
        assertTrue("The picture is taller than the screen", picture.height > view.root.height)
        val at = IntArray(2).also(subtitles::getLocationInWindow)
        val screen = IntArray(2).also(view.root::getLocationInWindow)
        assertTrue("Above the top", at[1] >= screen[1])
        // These words ask for the very last line, as YouTube's do. They still keep off the edge.
        assertTrue("At the edge: ${at[1] + subtitles.height}", at[1] + subtitles.height <= screen[1] + view.root.height * 0.93f)
    }

    /** The small picture over the bar while sliding, and repeat switched on. */
    @Test fun sliding() {
        fun show(view: PlayerBinding, name: String, width: Int, height: Int) {
            view.title.text = "Night of the Living Dead"
            view.position.text = "32:40"; view.duration.text = "1:36:00"
            view.time.max = 5_760_000; view.time.progress = 1_960_000
            view.repeat.isActivated = true
            activity.setContentView(view.root)
            draw(view.root, name, width, height)
            view.preview.previewPicture.setImageBitmap(picture("night"))
            view.preview.previewTime.text = "32:40"
            val card = view.preview.root
            // It is in its place from the first moment, and no movement takes it anywhere else.
            view.showPreview(1_960_000f / 5_760_000)
            val placed = card.x to card.y
            draw(view.root, name, width, height)
            shadowOf(activity.mainLooper).idleFor(java.time.Duration.ofSeconds(1))
            assertEquals(placed, card.x to card.y)
            assertEquals(1f, card.alpha)
            draw(view.root, name, width, height)
            val bar = IntArray(2).also(view.time::getLocationInWindow)
            val at = IntArray(2).also(card::getLocationInWindow)
            assertTrue("The picture stays above the bar", at[1] + card.height <= bar[1])
            assertTrue("The picture stays on the screen", card.x >= 0 && card.x + card.width <= width)
        }
        show(PlayerBinding.inflate(activity.layoutInflater), "sliding", activity.resources.displayMetrics.widthPixels, activity.resources.displayMetrics.heightPixels)
        val shape = android.content.res.Configuration(activity.resources.configuration).apply { orientation = android.content.res.Configuration.ORIENTATION_LANDSCAPE; uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES }
        show(PlayerBinding.inflate(android.view.LayoutInflater.from(android.view.ContextThemeWrapper(activity.createConfigurationContext(shape), R.style.Theme_Visor))), "sliding-wide", 1720, 822)
        Sheet(activity, "Subtitles").show(listOf(Row("Off", onClick = {}), Row("English", isChosen = true, onClick = {}), Row("Style", "Normal · Usual", R.drawable.ic_text, onClick = {}),
            Row("Timing", "In step with the speech", R.drawable.ic_timer, onClick = {}), Row("Open a subtitle file", "SRT, VTT, ASS or TTML", R.drawable.ic_folder, onClick = {})))
        drawSheet("subtitles")
    }

    /** "Delete" may never reach a video that cannot be seen. */
    @Test fun `moving to another page ends the selection`() {
        Memory.clear()
        Memory.playlists = emptyList()
        Memory.isGrid = false
        shadowOf(activity.application).grantPermissions(PhoneVideos.permissions[0])
        val view = browser()
        view.videos.root.isVisible = true
        val screen = Videos(view.videos, view.pickedRow, notStarted()) {}
        val clips = listOf("DCIM/Camera/", "Download/", "Download/").mapIndexed { index, path ->
            Clip(android.net.Uri.parse("content://media/external/video/media/$index"), "Film $index", "Folder", 60_000, 1_000_000, index.toLong(), 1080, "video/mp4", path) }
        screen.reveal()
        screen.show(clips)
        fun chips() = (0 until view.videos.folders.childCount).map { view.videos.folders.getChildAt(it) as android.widget.TextView }
        fun chip(name: String) = chips().first { it.text.toString() == name }
        fun select() {
            draw(view.root, "phone-selecting")
            view.videos.phone.findViewHolderForAdapterPosition(0)!!.itemView.performLongClick()
            draw(view.root, "phone-selecting")
            assertEquals("1 selected", view.videos.pickedCount.text.toString())
        }

        select()
        assertTrue("The tabs and folders are gone", view.videos.pages.root.isVisible && view.videos.foldersLine.isVisible)
        chip("All").performClick()
        assertTrue("A tap on the page already open ends the selection", screen.isPicking)
        chip("Download").performClick()
        assertTrue("The selection went along to another folder", !screen.isPicking)

        select()
        view.videos.pages.videos.performClick()
        assertTrue(screen.isPicking)
        view.videos.pages.playlists.performClick()
        assertTrue("The selection went along to the playlists", !screen.isPicking)
        view.videos.pages.videos.performClick()

        // Tapping the folder that is open goes back to all videos, which is another page too.
        select()
        chip("Download").performClick()
        assertTrue(!screen.isPicking)
        chip("Download").performClick()

        // Whatever takes a video off the list, also takes it out of the selection.
        select()
        // The newest is first in the list: it goes to another folder, and one stays behind.
        screen.show(listOf(clips[0], clips[1], clips[2].copy(path = "Movies/")))
        assertTrue("A video that cannot be seen is still selected", !screen.isPicking)
        screen.reveal()
    }

    @Test fun `a video is ticked into playlists`() {
        Memory.clear()
        Memory.playlists = emptyList()
        Library.create("Travel")
        Library.create("Music")
        val key = "content://media/external/video/media/0"
        Library.toggle("Travel", key)
        Library.rows(activity, key, Sheet(activity, "Video")) {}.first { it.title == "Add to playlist" }.onClick!!()
        fun sheet() = ShadowDialog.getLatestDialog().window!!.decorView
        fun settle() { shadowOf(activity.mainLooper).idle(); draw(sheet(), "library-playlist-choice", height = 0); shadowOf(activity.mainLooper).idle() }
        fun row(name: String): View { var at: View = words(sheet(), name)!!; while (!at.hasOnClickListeners()) at = at.parent as View; return at }
        fun state(name: String) = androidx.core.view.ViewCompat.getStateDescription(row(name)).toString()

        settle()
        assertEquals("Checked", state("Travel"))
        assertEquals("Not checked", state("Music"))
        row("Music").performClick()
        settle()
        // The sheet stays, so several can be ticked one after the other.
        assertEquals("Checked", state("Music"))
        row("Travel").performClick()
        settle()
        assertEquals("Not checked", state("Travel"))
        assertEquals(listOf(emptyList(), listOf(key)), Memory.playlists.map { it.keys })
        ShadowDialog.getLatestDialog().dismiss()
        Memory.playlists = emptyList()
    }

    @Test fun `the number of selected videos is whole on a small phone`() {
        org.robolectric.RuntimeEnvironment.setQualifiers("+w360dp-h640dp")
        Memory.clear()
        Memory.isGrid = false
        shadowOf(activity.application).grantPermissions(PhoneVideos.permissions[0])
        val view = browser()
        view.videos.root.isVisible = true
        val screen = Videos(view.videos, view.pickedRow, notStarted()) {}
        screen.reveal()
        screen.show((0 until 24).map { Clip(android.net.Uri.parse("content://media/external/video/media/$it"), "Film $it", "Folder", 60_000, 1_000_000, it.toLong(), 1080, "video/mp4", "Download/") })
        draw(view.root, "phone-narrow")
        view.videos.phone.findViewHolderForAdapterPosition(0)!!.itemView.performLongClick()
        view.videos.pickedAll.performClick()
        view.videos.pickedBar.alpha = 1f
        draw(view.root, "phone-narrow")
        val words = view.videos.pickedCount.layout
        assertTrue("Cut off", (0 until words.lineCount).all { words.getEllipsisCount(it) == 0 })
        assertTrue("A word is broken in two", (0 until words.lineCount - 1).all { words.text[words.getLineEnd(it) - 1] == ' ' })
    }

    @Test fun `a deleted playlist comes back also when its name is taken`() {
        Memory.clear()
        Memory.playlists = emptyList()
        Library.create("Trip")
        Library.toggle("Trip", "content://media/external/video/media/0")
        val bringBack = Library.delete("Trip")
        Library.create("trip")
        bringBack()
        bringBack()
        assertEquals(listOf("Trip 2", "trip"), Memory.playlists.map { it.name })
        assertEquals(listOf("content://media/external/video/media/0"), Memory.playlists[0].keys)
        Memory.playlists = emptyList()
    }

    /** The line over the videos is one choice, never two that leave nothing to see. */
    @Test fun `one choice of videos at a time`() {
        Memory.clear()
        Memory.playlists = emptyList()
        Memory.isGrid = false
        Memory.isReversed = false
        Memory.order = PhoneVideos.Order.NEWEST
        shadowOf(activity.application).grantPermissions(PhoneVideos.permissions[0])
        val view = browser()
        view.videos.root.isVisible = true
        val screen = Videos(view.videos, view.pickedRow, notStarted()) {}
        val clips = listOf("DCIM/Camera/", "Download/", "Movies/").mapIndexed { index, path ->
            Clip(android.net.Uri.parse("content://media/external/video/media/$index"), "Film $index", "Folder", 60_000, 1_000_000, index.toLong(), 1080, "video/mp4", path) }
        Memory.setFavourite(clips[0].key, true)
        screen.reveal()
        screen.show(clips)
        fun chips() = (0 until view.videos.folders.childCount).map { view.videos.folders.getChildAt(it) as android.widget.TextView }
        fun chip(name: String) = chips().first { it.text.toString() == name }
        fun lit() = chips().filter { it.isActivated }.map { it.text.toString() }
        fun sheet() = ShadowDialog.getLatestDialog().window!!.decorView
        fun openSheet() { view.videos.sort.performClick(); shadowOf(activity.mainLooper).idle(); draw(sheet(), "library-sort-choice", height = 0) }
        fun tap(word: String) { var at: View = words(sheet(), word)!!; while (!at.hasOnClickListeners()) at = at.parent as View; at.performClick(); shadowOf(activity.mainLooper).idle(); draw(sheet(), "library-sort-choice", height = 0) }

        chip("Download").performClick()
        chip("Favourites").performClick()
        assertEquals(listOf("Favourites"), lit())
        assertTrue(view.videos.free.text.toString(), view.videos.free.text.startsWith("1 video · "))
        chip("Download").performClick()
        assertEquals(listOf("Download"), lit())

        openSheet()
        // The sheet is about order and view. What is shown is chosen in the line above the videos.
        assertTrue(listOf("Show", "Watched", "Partly watched").none { words(sheet(), it) != null })

        // The row of the order in use names what is first now.
        tap("Newest first")
        assertTrue(words(sheet(), "Oldest first") != null)
        assertTrue(words(sheet(), "Newest first") == null)
        tap("Name, A to Z")
        assertTrue(words(sheet(), "Name, A to Z") != null)
        tap("Name, A to Z")
        assertTrue(words(sheet(), "Name, Z to A") != null)
        ShadowDialog.getLatestDialog().dismiss()

        chip("Favourites").performClick()
        Memory.setFavourite(clips[0].key, false)
        screen.show(clips)
        assertEquals("No favourites yet", view.videos.free.text.toString())
        Memory.isReversed = false
        Memory.order = PhoneVideos.Order.NEWEST
        screen.reveal()
    }

    /** What the player offers beyond playing: More, the timing of sound, the gestures, and a skip of thirty seconds. */
    @Test fun `bookmarks, backup and the library's own choices`() {
        Memory.clear()
        Memory.bookmarks = emptyList()
        Memory.playlists = emptyList()
        Bookmarks.add("https://archive.org/details/sintel", "Sintel, a short film with a name that is long enough to need two lines")
        Bookmarks.add("https://www.nasa.gov/live", "NASA Live", "Science")
        Bookmarks.add("https://www.bbc.com/news", "BBC News", "News")
        Bookmarks.show(activity, {}, {}, {})
        drawSheet("bookmarks")
        val rows = ShadowDialog.getLatestDialog().findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.list)
        rows.findViewHolderForAdapterPosition(2)!!.itemView.performLongClick()
        drawSheet("bookmark-more")
        val menu = ShadowDialog.getLatestDialog().findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.list)
        menu.findViewHolderForAdapterPosition(1)!!.itemView.performClick()
        drawSheet("bookmark-edit")
        Memory.bookmarks = emptyList()
        Bookmarks.show(activity, {}, {}, {})
        drawSheet("bookmarks-none")

        // The library as a grid, with a favourite, a playlist and the sheet that orders it.
        Memory.isGrid = true
        Memory.setFavourite("content://media/external/video/media/1", true)
        Library.create("Holiday")
        Library.toggle("Holiday", "content://media/external/video/media/0")
        Library.toggle("Holiday", "content://media/external/video/media/1")
        shadowOf(activity.application).grantPermissions(PhoneVideos.permissions[0])
        val view = browser()
        view.videos.root.isVisible = true
        view.nav.isVisible = true
        view.navVideos.isActivated = true
        val fresh = notStarted()
        val screen = Videos(view.videos, view.pickedRow, fresh) {}
        val clips = listOf("Beach in Goa" to "Camera", "Night of the Living Dead 1968" to "Movies", "VID-20261224-WA0003" to "WhatsApp Video", "PXL 20260214 183000123" to "Camera").mapIndexed { index, (title, folder) ->
            Clip(android.net.Uri.parse("content://media/external/video/media/$index"), title, folder, 61_000L * (index * 20 + 1), 41_000_000L * (index * 9 + 1), 0, 1080, "video/mp4", "Movies/") }
        Memory.setPosition(clips[1].key, 700_000)
        screen.start()
        var isRead = false
        PhoneVideos.load { isRead = true }
        while (!isRead) { Thread.sleep(5); shadowOf(activity.mainLooper).idle() }
        screen.show(clips)
        draw(view.root, "library-grid")
        view.videos.sort.performClick()
        drawSheet("library-sort")
        ShadowDialog.getLatestDialog().dismiss()
        fun chip(name: String) = (0 until view.videos.folders.childCount).map { view.videos.folders.getChildAt(it) as android.widget.TextView }.first { it.text.toString() == name }
        chip("Favourites").performClick()
        draw(view.root, "library-favourites")
        assertEquals("1 video · 410\u00a0MB", view.videos.free.text.toString())
        chip("All").performClick()
        // The playlists have a tab of their own, with only its own things above them.
        view.videos.pages.playlists.performClick()
        assertEquals("1 playlist", view.videos.free.text.toString())
        assertTrue(!view.videos.sort.isVisible && !view.videos.find.isVisible && !view.videos.foldersLine.isVisible && !view.videos.phone.isVisible)
        assertTrue(view.videos.pages.playlists.isSelected && !view.videos.pages.videos.isSelected)
        // It fades in, which does not happen in a drawing that is on no screen.
        view.videos.lists.alpha = 1f
        draw(view.root, "playlists")
        val cover = view.videos.lists.findViewHolderForAdapterPosition(0)!!.itemView
        assertTrue(words(cover, "2 videos · 22:22") != null)
        cover.performClick()
        drawPage("playlist")
        val playlist = ShadowDialog.getLatestDialog().window!!.decorView
        assertTrue(words(playlist, "Play all") != null && words(playlist, "Shuffle") != null)
        ShadowDialog.getLatestDialog().dismiss()
        assertTrue(screen.goBack())
        assertTrue(view.videos.phone.isVisible && view.videos.pages.videos.isSelected)
        assertTrue((0 until view.videos.folders.childCount).none { (view.videos.folders.getChildAt(it) as android.widget.TextView).text.toString() == "Playlists" })
        Memory.isGrid = false
        Memory.playlists = emptyList()
        Memory.setFavourite(clips[1].key, false)
    }

    @Test fun `player sheets`() {
        Memory.clear()
        Memory.skipSeconds = 30
        val film = Video(java.io.File("../tests/media/film-360.mp4").absoluteFile.toURI().toString(), ON_PHONE, "video/mp4", title = "Night of the Living Dead", chapters = listOf(Chapter(0, "The cemetery"), Chapter(1500, "The farmhouse")))
        val items = listOf(film, film.copy(url = "file:///second.mp4", title = "A Trip to the Moon", chapters = emptyList())).map { PlayerActivity.Item(it, null) }
        items.forEach { it.list = items }
        Memory.setMarks(items[0].place, listOf(1000L))
        PlayerActivity.open(activity, items[0])
        val screen = Robolectric.buildActivity(PlayerActivity::class.java).setup()
        val player = PlayerActivity::class.java.getDeclaredField("player").apply { isAccessible = true }.get(screen.get()) as androidx.media3.exoplayer.ExoPlayer
        for (i in 1..300) if (player.duration <= 0) { shadowOf(activity.mainLooper).idleFor(java.time.Duration.ofMillis(20)); Thread.sleep(10) }
        screen.get().findViewById<View>(R.id.more).performClick()
        drawSheet("player-more")
        org.robolectric.shadows.ShadowDialog.getLatestDialog().dismiss()
        // The button that ends a part lies over the film.
        PlayerActivity::class.java.getDeclaredMethod("startPart").apply { isAccessible = true }.invoke(screen.get())
        draw(screen.get().findViewById(android.R.id.content), "player-part")
        // A double tap, answered on the small picture.
        PlayerActivity::class.java.getDeclaredField("skipped").apply { isAccessible = true }.set(screen.get(), 20)
        PlayerActivity::class.java.getDeclaredMethod("showSkipped", Int::class.java).apply { isAccessible = true }.invoke(screen.get(), 1)
        draw(screen.get().findViewById(android.R.id.content), "player-skip")
        screen.pause().stop().destroy()
        Memory.skipSeconds = 10
        Sheet(activity, "Sound timing", "Move it later if you hear words before the lips move.").also { it.add(delayPanel(activity, 300, 5_000) {}) }.show(emptyList())
        drawSheet("player-timing")
        Settings::class.java.getDeclaredMethod("chooseGestures", Function0::class.java).apply { isAccessible = true }.invoke(Settings(activity, {}, {}, {}), { })
        drawSheet("player-gestures")
    }

    /** Full screen: only what is used while watching lies on the film, and the three dots open a dark panel beside it. */
    @Test fun `full screen and its panel`() {
        org.robolectric.RuntimeEnvironment.setQualifiers("+land")
        Memory.clear()
        val film = Video(java.io.File("../tests/media/film-360.mp4").absoluteFile.toURI().toString(), ON_PHONE, "video/mp4", title = "Night of the Living Dead", chapters = listOf(Chapter(0, "The cemetery")))
        val items = listOf(film, film.copy(url = "file:///second.mp4", title = "A Trip to the Moon")).map { PlayerActivity.Item(it, null) }
        items.forEach { it.list = items }
        PlayerActivity.open(activity, items[0])
        val screen = Robolectric.buildActivity(PlayerActivity::class.java).setup()
        val player = PlayerActivity::class.java.getDeclaredField("player").apply { isAccessible = true }.get(screen.get()) as androidx.media3.exoplayer.ExoPlayer
        for (i in 1..300) if (player.duration <= 0) { shadowOf(activity.mainLooper).idleFor(java.time.Duration.ofMillis(20)); Thread.sleep(10) }
        val root = screen.get().findViewById<View>(android.R.id.content)
        screen.get().findViewById<View>(R.id.touch).background = android.graphics.drawable.BitmapDrawable(activity.resources, picture("sintel"))
        screen.get().findViewById<View>(R.id.hint).isVisible = false
        draw(root, "full-screen")
        screen.get().findViewById<View>(R.id.more).performClick()
        shadowOf(activity.mainLooper).idle()
        // As wide and as tall as the panel stands beside the film.
        org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.let { draw(it.decorView, "full-screen-more", it.attributes.width, activity.resources.displayMetrics.heightPixels) }
        org.robolectric.shadows.ShadowDialog.getLatestDialog().findViewById<View>(R.id.word).performClick()
        shadowOf(activity.mainLooper).idle()
        org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.let { draw(it.decorView, "full-screen-customise", it.attributes.width, activity.resources.displayMetrics.heightPixels) }
        org.robolectric.shadows.ShadowDialog.getLatestDialog().dismiss()
        // Everything on the film, with what was changed said beside it.
        Memory.Pin.entries.forEach { Memory.set(it, true) }
        screen.get().findViewById<View>(R.id.more).performClick()
        shadowOf(activity.mainLooper).idle()
        org.robolectric.shadows.ShadowDialog.getLatestDialog().dismiss()
        fun set(name: String, value: Any) = PlayerActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.set(screen.get(), value)
        fun redraw() = PlayerActivity::class.java.getDeclaredMethod("showChoices").apply { isAccessible = true }.invoke(screen.get())
        redraw()
        screen.get().findViewById<View>(R.id.hint).isVisible = true
        draw(root, "full-screen-pins")
        // What is said on the sides, and the marks on the bar.
        PlayerActivity::class.java.getDeclaredField("skipped").apply { isAccessible = true }.set(screen.get(), 20)
        PlayerActivity::class.java.getDeclaredMethod("showSkipped", Int::class.java).apply { isAccessible = true }.invoke(screen.get(), 1)
        PlayerActivity::class.java.getDeclaredMethod("showLevel", String::class.java, Boolean::class.java).apply { isAccessible = true }.invoke(screen.get(), "Brightness 0%", true)
        screen.get().findViewById<app.visor.MarkedSeekBar>(R.id.time).run { mark(listOf(max / 4L, max / 2L, max * 3L / 4), listOf(max / 3L, max * 2L / 3)) }
        draw(root, "full-screen-feedback")
        screen.get().findViewById<View>(R.id.skipped).isVisible = false
        screen.get().findViewById<View>(R.id.level).isVisible = false
        // A narrower phone. The player is told of the width, as it decides by it how many buttons fit.
        val wide = activity.resources.configuration.let { "w${it.screenWidthDp}dp-h${it.screenHeightDp}dp" }
        fun resize(to: String) {
            org.robolectric.RuntimeEnvironment.setQualifiers("+$to")
            screen.get().onConfigurationChanged(org.robolectric.RuntimeEnvironment.getApplication().resources.configuration)
            shadowOf(activity.mainLooper).idle()
        }
        resize("w640dp-h360dp")
        draw(root, "full-screen-pins-small", 1280, 720)
        set("chosenSpeed", 1.5f); set("isTimerAtEnd", true); set("repeating", Repeat.ONE)
        redraw()
        draw(root, "full-screen-pins-changed", 1280, 720)
        // The narrowest screen that still has one line: three buttons and three changes.
        resize("w720dp-h360dp")
        Memory.Pin.entries.forEach { Memory.set(it, it == Memory.Pin.FILL || it == Memory.Pin.MUTE || it == Memory.Pin.PIP) }
        redraw()
        repeat(3) { draw(root, "full-screen-crowded", 1440, 720); shadowOf(activity.mainLooper).idle() }
        screen.get().findViewById<View>(R.id.right).let { right ->
            org.junit.Assert.assertTrue("nothing lies over playing", right.left >= screen.get().findViewById<View>(R.id.centre).right)
        }
        resize(wide)
        Memory.Pin.entries.forEach { Memory.set(it, it == Memory.Pin.FILL) }
        // Held upright: the name on a line of its own, playing on one line and the rest below it.
        set("chosenSpeed", 1f); set("isTimerAtEnd", false); set("repeating", Repeat.OFF)
        redraw()
        val small = theme == "small"
        org.robolectric.RuntimeEnvironment.setQualifiers(if (small) "+w360dp-h640dp-port" else "+w411dp-h860dp-port")
        screen.get().onConfigurationChanged(org.robolectric.RuntimeEnvironment.getApplication().resources.configuration)
        shadowOf(activity.mainLooper).idle()
        val upright = screen.get().findViewById<View>(android.R.id.content)
        screen.get().findViewById<View>(R.id.touch).background = android.graphics.drawable.BitmapDrawable(activity.resources, picture("sintel"))
        draw(upright, "full-screen-upright", if (small) 720 else 822, if (small) 1280 else 1720)
        val wideFilm = picture("sintel")
        screen.get().findViewById<View>(R.id.touch).background = film(Bitmap.createBitmap(wideFilm, (wideFilm.width - wideFilm.height * 9 / 16) / 2, 0, wideFilm.height * 9 / 16, wideFilm.height))
        set("chosenSpeed", 0.75f); set("isTimerAtEnd", true); set("repeating", Repeat.ONE)
        redraw()
        PlayerActivity::class.java.getDeclaredMethod("showRepeat").apply { isAccessible = true }.invoke(screen.get())
        draw(upright, "full-screen-upright-changed", if (small) 720 else 822, if (small) 1280 else 1720)
        // Three buttons of the user's own and three things changed: more than one line holds, so what changed stands above.
        fun stay() = screen.get().findViewById<View>(R.id.controls).run { animate().cancel(); alpha = 1f; isVisible = true }
        fun crowded(name: String, width: Int, height: Int) {
            // The window of the test keeps its old size when the phone is turned, so what fills it is given the new one.
            upright.layoutParams = upright.layoutParams.apply { this.width = width; this.height = height }
            Memory.Pin.entries.forEach { Memory.set(it, it == Memory.Pin.FILL || it == Memory.Pin.MUTE || it == Memory.Pin.PIP) }
            redraw()
            PlayerActivity::class.java.getDeclaredMethod("showRepeat").apply { isAccessible = true }.invoke(screen.get())
            repeat(3) { stay(); draw(upright, name, width, height); shadowOf(activity.mainLooper).idle() }
            val right = screen.get().findViewById<android.widget.LinearLayout>(R.id.right)
            val buttons = screen.get().findViewById<View>(R.id.buttons)
            org.junit.Assert.assertEquals("$name: what changed stands above", android.widget.LinearLayout.VERTICAL, right.orientation)
            org.junit.Assert.assertTrue("$name: laid out", right.width > 0)
            org.junit.Assert.assertTrue("$name: nothing is cut off", right.left >= 0 && right.right <= buttons.width && right.bottom <= buttons.height && right.top >= 0)
            val turn = screen.get().findViewById<View>(R.id.rotate)
            val other = if (screen.get().resources.configuration.screenWidthDp < 720) turn.right else screen.get().findViewById<View>(R.id.centre).right
            org.junit.Assert.assertTrue("$name: nothing lies over other buttons", right.left >= other)
            Memory.Pin.entries.forEach { Memory.set(it, it == Memory.Pin.FILL) }
            redraw()
            PlayerActivity::class.java.getDeclaredMethod("showRepeat").apply { isAccessible = true }.invoke(screen.get())
            repeat(3) { stay(); draw(upright, name + "-after", width, height); shadowOf(activity.mainLooper).idle() }
            org.junit.Assert.assertEquals("$name: back to one line", android.widget.LinearLayout.HORIZONTAL, right.orientation)
        }
        crowded("full-screen-upright-crowded", if (small) 720 else 822, if (small) 1280 else 1720)
        set("chosenSpeed", 1f); set("isTimerAtEnd", false); set("repeating", Repeat.OFF)
        redraw()
        for ((method, name) in listOf("chooseTimer" to "full-screen-sleep", "chooseCaptionStyle" to "full-screen-style", "chooseCaptions" to "full-screen-subtitles", "chooseRepeat" to "full-screen-repeat")) {
            PlayerActivity::class.java.getDeclaredMethod(method).apply { isAccessible = true }.invoke(screen.get())
            shadowOf(activity.mainLooper).idle()
            org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.let { draw(it.decorView, name, it.attributes.width, activity.resources.displayMetrics.heightPixels) }
            org.robolectric.shadows.ShadowDialog.getLatestDialog().dismiss()
        }
        screen.pause().stop().destroy()
    }

    /** A silent phone's button over the film, and the Save button part of the way, upright, sideways and over a page. */
    @Test fun `a silent phone and a half saved video`() {
        val words = activity.getString(R.string.sound_on_at, 70)
        val saving = activity.getString(R.string.save_running, 42)
        val upright = PlayerBinding.inflate(activity.layoutInflater)
        upright.title.text = "Sintel"
        upright.video.isVisible = false
        upright.touch.background = film(picture("sintel"))
        upright.sound.isVisible = true
        upright.sound.text = words
        showSaveState(upright.download, null, R.color.accent, androidx.media3.exoplayer.offline.Download.STATE_DOWNLOADING, false, 42, saving, saving)
        shadowOf(activity.mainLooper).idleFor(java.time.Duration.ofSeconds(1))
        draw(upright.root, "quiet")
        val shape = android.content.res.Configuration(activity.resources.configuration).apply { orientation = android.content.res.Configuration.ORIENTATION_LANDSCAPE; uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES }
        val wide = PlayerBinding.inflate(android.view.LayoutInflater.from(android.view.ContextThemeWrapper(activity.createConfigurationContext(shape), R.style.Theme_Visor)))
        wide.title.text = "Sintel"
        wide.sound.isVisible = true
        wide.sound.text = words
        showSaveState(wide.download, null, R.color.accent, androidx.media3.exoplayer.offline.Download.STATE_DOWNLOADING, false, 42, saving, saving)
        // Round the button of full screen a ring closes.
        shadowOf(activity.mainLooper).idleFor(java.time.Duration.ofSeconds(1))
        assertEquals(4200, wide.download.background.level)
        assertTrue((wide.download.background as android.graphics.drawable.LayerDrawable).findDrawableByLayerId(R.id.filled) is Fill)
        wide.touch.background = android.graphics.drawable.BitmapDrawable(activity.resources, picture("sintel"))
        draw(wide.root, "quiet-wide", 1720, 822)
        // The two rings over a film: round the button of what is being saved, and in the middle while the film is waited for.
        wide.download.isVisible = true
        wide.waiting.isVisible = true
        shadowOf(activity.mainLooper).idleFor(java.time.Duration.ofSeconds(1))
        draw(wide.root, "waiting-wide", 1720, 822)
        val page = PageControlsBinding.inflate(activity.layoutInflater)
        page.root.background = android.graphics.drawable.BitmapDrawable(activity.resources, picture("sintel"))
        page.sound.isVisible = true
        page.sound.text = words
        draw(page.root, "quiet-page", 1720, 822)
    }

    /** What Oriel lays over a page whose video fills the screen. The page's own controls are only hinted at. */
    @Test fun pageInFullScreen() {
        val view = PageControlsBinding.inflate(activity.layoutInflater)
        view.root.background = android.graphics.drawable.BitmapDrawable(activity.resources, picture("sintel"))
        view.hint.text = "Volume 60%"
        view.hint.isVisible = true
        view.fit.isActivated = true
        draw(view.root, "page-full", 1720, 822)
        view.buttons.isVisible = false
        view.hint.isVisible = false
        view.unlock.isVisible = true
        draw(view.root, "page-locked", 1720, 822)
    }

    @Test fun icon() {
        val view = FrameLayout(activity).apply { addView(ImageView(activity).apply { setImageResource(R.mipmap.ic_launcher) }, 432, 432) }
        draw(view, "icon", 432, 432)
    }
}
