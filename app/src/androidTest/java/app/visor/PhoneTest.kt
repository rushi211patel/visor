package app.visor

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.media.AudioManager
import android.net.Uri
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.offline.Download
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters
import java.io.File

/** Runs the real app on a phone, or on a virtual one: see .github/workflows/phone.yml. It writes what it saw to a report. */
abstract class PhoneTest {
    protected companion object {
        val tools = InstrumentationRegistry.getInstrumentation()!!
        val app = tools.targetContext!!
        val folder = File(app.getExternalFilesDir(null), "report").apply { mkdirs() }

        fun file(name: String) = tools.context.assets.open(name).use { it.readBytes() }
        fun page(body: String, cookie: String = "") = Website.Answer("text/html; charset=utf-8", "<!doctype html><meta name=viewport content='width=device-width'><title>Test</title><body>$body".toByteArray(), cookie)

        val website = Website { path ->
            when {
                path == "/long" -> page("<h1>A long page</h1>" + (1..120).joinToString("") { "<p>Line $it, <a href='/named'>a link</a></p>" })
                path == "/named" -> page("<h1>A film</h1><video src='/film.mp4' preload=none controls></video>")
                path == "/script" -> page("<h1>A player</h1><script>const settings = {\"file\":\"\\/stream\\/master.m3u8?t=1\\u0026e=2\"};</script>")
                path == "/hidden" -> page("<h1>A hidden playlist</h1><script>setTimeout(() => fetch('/load.php?id=1').then(r => r.text()).then(t => document.title = t.slice(0, 7)), 500)</script>")
                path == "/element" -> page("<h1>A film without a name</h1><video src='/watch?id=5' autoplay muted controls></video>")
                path == "/app" -> page("<h1>An app</h1><video autoplay muted controls src='/film.mp4?1'></video><script>next = () => { history.pushState(0, '', '/app/2'); document.querySelector('video').src = '/film.mp4?2'; }; addEventListener('click', () => next())</script>")
                path == "/who" -> page("<h1>Who asks?</h1><script>setTimeout(() => document.title = JSON.stringify({ name: navigator.userAgent, width: innerWidth }), 400)</script>")
                path == "/theatre" -> page("""<h1>A film in full screen</h1><div id=box style='background:#000;display:grid;place-items:center'><video id=v src='/film.mp4' muted loop autoplay style='width:80vw'></video></div><script>
                    let taps = 0;
                    addEventListener('click', () => { taps++; if (!document.fullscreenElement) box.requestFullscreen().then(() => screen.orientation.lock('landscape')).catch(() => {}); });
                    setInterval(() => document.title = JSON.stringify({ isFull: !!document.fullscreenElement, scale: getComputedStyle(v).scale, taps }), 200)</script>""")
                path == "/locked" -> page("<h1>A protected stream</h1><script>fetch('/locked.m3u8').then(r => r.text())</script>")
                path == "/locked.m3u8" -> Website.Answer("application/vnd.apple.mpegurl", "#EXTM3U\n#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"skd://1\",KEYFORMAT=\"com.apple.streamingkeydelivery\"\n#EXTINF:4,\na.ts\n#EXT-X-ENDLIST\n".toByteArray())
                path == "/cookie" -> page("<h1>A cookie</h1>", "who=me; Path=/; Max-Age=9999")
                path == "/privacy" -> page("<h1>What a page can learn</h1><script>$questions</script>")
                path == "/film.mp4" -> Website.Answer("video/mp4", file("film.mp4"))
                path == "/watch" -> Website.Answer("application/octet-stream", file("film.mp4"))
                path == "/load.php" -> Website.Answer("text/plain", String(file("master.m3u8")).replace("360.m3u8", "/stream/360.m3u8").toByteArray())
                path.startsWith("/stream/") -> Website.Answer(if (path.endsWith("m3u8")) "application/vnd.apple.mpegurl" else "video/mp2t", file(path.substringAfterLast('/')))
                else -> null
            }
        }

        const val questions = """
            const seen = {}, reach = url => fetch(url, { mode: 'no-cors', cache: 'no-store' }).then(() => 'reached', () => 'stopped');
            const place = new Promise(done => navigator.geolocation.getCurrentPosition(() => done('given'), problem => done('refused'), { timeout: 8000 }));
            const camera = navigator.mediaDevices ? navigator.mediaDevices.getUserMedia({ video: true, audio: true }).then(() => 'given', () => 'refused') : 'refused';
            (async () => {
              seen.asksNotToTrack = navigator.globalPrivacyControl === true;
              seen.connection = 'connection' in navigator ? 'shown' : 'hidden';
              seen.place = await place; seen.camera = await camera;
              for (const [name, url] of Object.entries({ website: 'https://example.com/', another: 'https://www.mozilla.org/robots.txt',
                adnxs: 'https://ib.adnxs.com/seg?add=1', popads: 'https://popads.net/x.gif', propeller: 'https://propellerads.com/x.gif', criteo: 'https://static.criteo.net/x.gif',
                doubleclick: 'https://securepubads.g.doubleclick.net/gampad/ads?x=1', bing: 'https://bat.bing.com/action/0?ti=1' })) seen[name] = await reach(url);
              document.title = JSON.stringify(seen);
            })();"""
    }

    protected fun <T> onScreen(action: () -> T): T { var result: Result<T>? = null; tools.runOnMainSync { result = runCatching(action) }; return result!!.getOrThrow() }

    protected fun <T : Any> waitFor(what: String, seconds: Int = 25, look: () -> T?): T {
        val end = System.currentTimeMillis() + seconds * 1000
        while (true) {
            onScreen(look)?.let { return it }
            if (System.currentTimeMillis() > end) { picture("missing-${javaClass.simpleName}"); throw AssertionError("Not within $seconds s: $what") }
            Thread.sleep(150)
        }
    }

    protected fun note(text: String) = File(folder, "report.txt").appendText(text + "\n")
    protected fun picture(name: String) { tools.uiAutomation.takeScreenshot()?.let { shot -> File(folder, "$name.png").outputStream().use { shot.compress(Bitmap.CompressFormat.PNG, 90, it) } } }
    protected inline fun <reified A : Activity> activity(): A? = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<A>().firstOrNull()

    /** Opens a link the way another app would, in a tab of its own. The tabs before it close. */
    protected fun open(url: String, isPrivate: Boolean = false): Tab {
        val before = onScreen { Tabs.all.filter { !it.isHome } }
        Memory.set(Memory.Rule.PRIVATE, isPrivate)
        app.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url), app, BrowserActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val tab = waitFor("a tab for $url") { Tabs.current.takeIf { it !in before && !it.isHome } }
        assertEquals(isPrivate, tab.isPrivate)
        val close = BrowserActivity::class.java.getDeclaredMethod("close", Tab::class.java).apply { isAccessible = true }
        onScreen { activity<BrowserActivity>()?.let { screen -> before.forEach { close(screen, it) } } }
        return tab
    }

    protected fun foundOn(path: String, isPrivate: Boolean = false, seconds: Int = 25): Video {
        val tab = open(website.address + path, isPrivate)
        return try { waitFor("a video on $path", seconds) { Found.of(tab.number).firstOrNull() } } catch (failed: AssertionError) {
            // Says how far it got: whether the page was loaded, and whether anything asked for the film.
            val state = onScreen { "Tab ${tab.number} at ${tab.url}, ${tab.progress}% loaded, titled \"${tab.title}\", finder ${Engine.finder?.metaData?.version}" }
            throw AssertionError("${failed.message}. $state. The website was last asked for ${website.asked.toList().takeLast(8).map { it.path }}", failed)
        }
    }

    @Before fun start() {
        if (onScreen { activity<Activity>() } == null) app.startActivity(Intent(app, BrowserActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        waitFor("the start screen") { activity<BrowserActivity>() }
        waitFor("the finder") { Engine.finder }
        waitFor("the ad blocker", 60) { Engine.blocker?.takeIf { Engine.shield == Engine.Shield.ON } }
    }
}

/** Visor itself, with a website of its own. */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class VisorTest : PhoneTest() {

    @Test fun a_startsProtected() {
        picture("start")
        assertTrue(Engine.finder!!.metaData.allowedInPrivateBrowsing && Engine.blocker!!.metaData.allowedInPrivateBrowsing)
        note("uBlock Origin ${Engine.blocker!!.metaData.version} runs, also in private tabs")
    }

    @Test fun b_findsVideos() {
        // The first page after installing: the ad blocker may still be reading its lists, which holds every page back on a virtual phone.
        val started = SystemClock.elapsedRealtime()
        val named = foundOn("/named", seconds = 90)
        note("The first page after installing had its video after ${SystemClock.elapsedRealtime() - started} ms")
        assertEquals("file" to file("film.mp4").size.toLong(), named.kind to named.size)
        val question = website.asked.last { it.path == "/film.mp4" }.headers
        note("Asked for a named film with: ${question.filterKeys { it in setOf("referer", "origin", "cookie", "range", "user-agent") }}")
        assertEquals("${website.address}/named", question["referer"])
        assertTrue("$question", "origin" !in question && "cookie" !in question)
        picture("found")

        val script = foundOn("/script")
        assertEquals("hls" to listOf(360), script.kind to script.heights)
        assertTrue(script.url.endsWith("master.m3u8?t=1&e=2"))
        val hidden = foundOn("/hidden")
        assertEquals("hls" to listOf(360), hidden.kind to hidden.heights)
        assertEquals("#EXTM3U", waitFor("the page's own copy") { Tabs.current.title.takeIf { it != "Test" && it.isNotEmpty() } })
        assertEquals("file", foundOn("/element").kind)
        assertEquals("file", foundOn("/named", isPrivate = true).kind)
        note("Found: named by the page, named in a script, hidden behind another name, without a name, and in a private tab")
    }

    @Test fun b_followsPagesThatChangeAndExplainsProtectedOnes() {
        val tab = open(website.address + "/app")
        waitFor("the first film") { Found.of(tab.number).singleOrNull()?.takeIf { it.url.endsWith("?1") } }
        onScreen { tab.session.loadUri("javascript:next()") }
        waitFor("only the second film") { Found.of(tab.number).singleOrNull()?.takeIf { it.url.endsWith("?2") } }
        val locked = open(website.address + "/locked")
        waitFor("the word about protection") { Found.note(locked.number).takeIf { it == Found.Note.PROTECTED } }
        assertEquals(0, onScreen { Found.of(locked.number).size })
        waitFor("the small sign") { seen<android.view.View>(R.id.found_small)?.takeIf { it.alpha == 1f } }
        Thread.sleep(800)
        picture("protected")
        note("Followed a page that changes without loading, and explained a protected one")
    }

    @Test fun c_playsAndSaves() {
        val stream = foundOn("/script").copy(title = "Test film", page = website.address + "/script")
        onScreen { PlayerActivity.open(activity<BrowserActivity>()!!, PlayerActivity.Item(stream, null)) }
        val screen = waitFor("the player") { activity<PlayerActivity>() }
        val player = PlayerActivity::class.java.getDeclaredField("player").apply { isAccessible = true }
        val started = System.currentTimeMillis()
        waitFor("the film to play") { (player.get(screen) as? ExoPlayer)?.takeIf { it.currentPosition > 500 } }
        note("The film ran after ${System.currentTimeMillis() - started} ms, at ${onScreen { (player.get(screen) as ExoPlayer).videoSize.height }} lines")
        waitFor("eleven seconds of it") { (player.get(screen) as ExoPlayer).takeIf { it.currentPosition > 11_000 } }
        picture("player")
        // Upright, everything is in view without scrolling, down to the button that saves.
        val shown = PlayerActivity::class.java.getDeclaredField("view").apply { isAccessible = true }
        onScreen { (shown.get(screen) as app.visor.databinding.PlayerBinding).column?.run { assertTrue("Save is in view", getChildAt(0).height <= height) } }
        onScreen { screen.finish() }
        waitFor("the film on the start screen") { Memory.last?.takeIf { it.title == "Test film" } }
        waitFor("the browser") { activity<BrowserActivity>() }

        for (video in listOf(stream, foundOn("/named").copy(title = "Test file"))) {
            var said = ""
            onScreen { Downloads.add(video, ORIGINAL) { said = it } }
            waitFor("${video.title} to be saved: $said") { Downloads.all().firstOrNull { it.request.uri == Uri.parse(video.url) && it.state == Download.STATE_COMPLETED } }
        }
        note("Saved a stream and a file")

        // The copy in the gallery, read by Android itself.
        for (download in onScreen { Downloads.all() }.filter { it.state == Download.STATE_COMPLETED }) {
            var said = ""
            onScreen { Export.toPhone(download.request, null, download.bytesDownloaded) { said = it } }
            waitFor("a copy: $said", 60) { said.takeIf { it.isNotEmpty() } }
            assertEquals("Saved in the Movies folder", said)
            val title = Video.from(download.request.data).title
            val place = app.contentResolver.query(android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI, arrayOf("_id"), "_display_name LIKE ?", arrayOf("$title%"), "_id DESC")!!.use {
                assertTrue("$title is in the gallery", it.moveToFirst())
                android.content.ContentUris.withAppendedId(android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI, it.getLong(0))
            }
            val (height, sound) = android.media.MediaMetadataRetriever().run {
                setDataSource(app, place)
                (extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT) to extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)).also { release() }
            }
            assertEquals("360", height)
            note("Copied $title to the gallery: $height lines, sound: $sound")
        }
    }

    @Test fun d_keepsWebsitesOut() {
        lateinit var seen: JSONObject
        // The lists of the ad blocker arrive a moment after the ad blocker.
        val ads = listOf("adnxs", "popads", "propeller", "criteo")
        for (attempt in 1..5) {
            val tab = open("${website.address}/privacy?$attempt")
            seen = waitFor("the page's answers") { runCatching { JSONObject(tab.title) }.getOrNull() }
            if (ads.all { seen.getString(it) == "stopped" }) break
            Thread.sleep(5000)
        }
        note("A page learned: $seen")
        picture("privacy")
        val wanted = mapOf("asksNotToTrack" to "true", "connection" to "hidden", "place" to "refused", "camera" to "refused", "website" to "reached", "another" to "reached") + ads.associateWith { "stopped" }
        assertEquals(wanted, wanted.keys.associateWith { seen.get(it).toString() })
    }

    @Test fun e_privateTabsKeepNothing() {
        fun cookieSent(isPrivate: Boolean): Boolean {
            val count = website.asked.size
            open("${website.address}/cookie?${System.nanoTime()}", isPrivate)
            return waitFor("the page") { website.asked.drop(count).firstOrNull { it.path.startsWith("/cookie") } }.headers["cookie"].orEmpty().contains("who=me")
        }
        cookieSent(false)
        assertTrue("The usual tab remembers the website", cookieSent(false))
        // The history gets a page when it is done.
        Thread.sleep(2500)
        val visits = Memory.visits
        assertTrue("A private tab starts without cookies", !cookieSent(true))
        Thread.sleep(3000)
        assertEquals("A private tab is not in the history", visits.map { it.url }, Memory.visits.map { it.url })
        note("Private tabs start without cookies and stay out of the history")
    }

    private fun call(name: String, vararg values: Any) = onScreen {
        val screen = activity<BrowserActivity>()!!
        BrowserActivity::class.java.declaredMethods.single { it.name == name && it.parameterCount == values.size }.apply { isAccessible = true }.invoke(screen, *values)
    }
    private fun <T : android.view.View> seen(id: Int): T? = activity<BrowserActivity>()?.findViewById<T>(id)?.takeIf { it.isShown }
    private fun press(id: Int) { val view = waitFor("a button") { seen<android.view.View>(id) }; onScreen { view.performClick() } }

    @Test fun f_opensBehindAndTakesBack() {
        val first = open(website.address + "/long")
        waitFor("the long page") { first.takeIf { it.progress == 100 && it.title == "Test" } }
        call("openBehind", website.address + "/named", "A film")
        assertTrue("The page stays", onScreen { Tabs.current === first })
        waitFor("the message with a way there") { seen<android.widget.TextView>(R.id.message_text)?.takeIf { it.text == "Opened in the background" } }
        Thread.sleep(800)
        picture("behind")
        val behind = onScreen { Tabs.all.first { it.parent === first } }
        waitFor("the video of the page in the background") { Found.of(behind.number).firstOrNull() }

        // A tab that was closed comes back with its earlier pages.
        onScreen { first.session.loadUri(website.address + "/script") }
        waitFor("the second page") { first.takeIf { it.canGoBack && it.progress == 100 && it.url.endsWith("/script") && (it.state?.size ?: 0) > 1 } }
        waitFor("the drawer") { seen<android.view.View>(R.id.found_play) }
        Thread.sleep(1500)
        picture("drawer")
        press(R.id.tabs)
        waitFor("the screen with all tabs") { seen<android.view.View>(R.id.open_tabs) }
        Thread.sleep(600)
        assertTrue("A picture of the page", onScreen { first.picture != null })
        picture("tabs")
        call("closeForNow", onScreen { Tabs.pages }, first)
        assertEquals(0, onScreen { Tabs.pages.size })
        Thread.sleep(1500)
        picture("tabs-closed")
        press(R.id.message_action)
        assertEquals(listOf("/script", "/named"), onScreen { Tabs.pages.map { Uri.parse(it.url).path } })
        waitFor("the page to come back") { first.takeIf { it === Tabs.current && it.progress == 100 && it.canGoBack && it.number > 0 } }
        onScreen { first.session.goBack() }
        waitFor("the first page again") { first.takeIf { it.url.endsWith("/long") } }
        note("A link opened in the background, and closed tabs came back with their earlier pages")
    }

    @Test fun g_playsVideosFromThePhone() {
        val files = app.contentResolver
        val names = listOf("Show 1.mp4", "Show 2.mp4")
        for (name in names) {
            val place = files.insert(android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI, android.content.ContentValues().apply {
                put("_display_name", name); put("mime_type", "video/mp4"); put("relative_path", "Movies/Test")
            })!!
            files.openOutputStream(place)!!.use { it.write(file("film.mp4")) }
        }
        assertEquals(PhoneVideos.Access.ALL, onScreen { PhoneVideos.access(screenOrApp()) })
        onScreen { Memory.order = PhoneVideos.Order.NAME }
        call("goHome", false)
        press(R.id.nav_videos)
        press(R.id.part_phone)
        val list = waitFor("the videos on the phone") { seen<androidx.recyclerview.widget.RecyclerView>(R.id.phone)?.takeIf { (it.adapter?.itemCount ?: 0) >= 2 } }
        Thread.sleep(1500)
        picture("phone")
        onScreen { list.findViewHolderForAdapterPosition(0)!!.itemView.performClick() }
        val screen = waitFor("the player") { activity<PlayerActivity>() }
        val item = PlayerActivity::class.java.getDeclaredField("item").apply { isAccessible = true }
        fun title() = (item.get(screen) as PlayerActivity.Item).video.title
        val player = PlayerActivity::class.java.getDeclaredField("player").apply { isAccessible = true }
        assertEquals("Show 1", onScreen { title() })
        waitFor("the video from the phone to play") { (player.get(screen) as? ExoPlayer)?.takeIf { it.currentPosition > 500 } }
        picture("phone-player")
        onScreen { (player.get(screen) as ExoPlayer).run { seekTo(duration - 300) } }
        waitFor("the next episode by itself") { title().takeIf { it == "Show 2" && (player.get(screen) as ExoPlayer).currentPosition > 300 } }
        // After the last one, the big button plays it again, and really plays.
        onScreen { (player.get(screen) as ExoPlayer).run { seekTo(duration - 300) } }
        val button = waitFor("the offer to play again") { screen.findViewById<View>(R.id.play).takeIf { it.contentDescription == "Play again" } }
        onScreen { button.performClick() }
        waitFor("it to play from the start") { (player.get(screen) as ExoPlayer).takeIf { it.isPlaying && it.currentPosition > 100 && it.currentPosition < it.duration - 300 } }
        onScreen { screen.finish() }
        note("Listed and played videos from the phone, and the next episode started by itself")
    }

    @Test fun h_changesTheme() {
        call("goHome", false)
        val field = BrowserActivity::class.java.getDeclaredField("settings\$delegate").apply { isAccessible = true }
        fun night() = activity<BrowserActivity>()?.resources?.configuration?.run { uiMode and Configuration.UI_MODE_NIGHT_MASK }
        fun settings() = activity<BrowserActivity>()?.let { (field.get(it) as Lazy<*>).value as Settings }
        val phone = waitFor("the start screen") { night() }
        onScreen { settings()!!.show() }
        for ((theme, wanted) in listOf(Memory.Theme.DARK to Configuration.UI_MODE_NIGHT_YES, Memory.Theme.LIGHT to Configuration.UI_MODE_NIGHT_NO)) {
            onScreen { activity<BrowserActivity>()!!.chooseTheme(theme) }
            waitFor("the settings in $theme") { settings()?.takeIf { night() == wanted && it.isOpen } }
            Thread.sleep(1500)
            picture("settings-${theme.name.lowercase()}")
        }
        onScreen { activity<BrowserActivity>()!!.chooseTheme(Memory.Theme.SYSTEM) }
        waitFor("the phone's own theme again") { night()?.takeIf { it == phone } }
        note("Light and dark can be chosen, the settings stay open, and System follows the phone again")
    }

    /** Windows of other apps and of Android itself can only be read once this is asked for. */
    private fun allWindows() = tools.uiAutomation.run {
        serviceInfo = serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS }
        windows.mapNotNull { it.root }
    }

    /**
     * The virtual phone is slow just after it starts, and Android may then say that another app, such as the phone's start screen,
     * "isn't responding". That box lies over Visor and takes the touch. It is told to wait. A box about Visor itself fails the test.
     */
    private fun closeBoxAboutAnotherApp() {
        repeat(10) {
            val box = allWindows().firstOrNull { it.findAccessibilityNodeInfosByViewId("android:id/aerr_wait").isNotEmpty() } ?: return
            val words = box.findAccessibilityNodeInfosByViewId("android:id/alertTitle").firstOrNull()?.text.toString()
            assertFalse(words, words.startsWith(app.applicationInfo.loadLabel(app.packageManager)))
            box.findAccessibilityNodeInfosByViewId("android:id/aerr_wait").first().performAction(AccessibilityNodeInfo.ACTION_CLICK)
            note("Closed a box of the phone: $words")
            Thread.sleep(500)
        }
        picture("box-stays")
        throw AssertionError("A box of the phone stays over Visor")
    }

    /** A finger on the screen, at places from 0 to 1 across and down. */
    private fun finger(vararg places: Pair<Float, Float>) {
        closeBoxAboutAnotherApp()
        val (width, height) = onScreen { activity<BrowserActivity>()!!.window.decorView.run { width to height } }
        val start = SystemClock.uptimeMillis()
        fun send(action: Int, place: Pair<Float, Float>) = tools.uiAutomation.injectInputEvent(MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, place.first * width, place.second * height, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }, true)
        send(MotionEvent.ACTION_DOWN, places.first())
        places.drop(1).forEach { Thread.sleep(16); send(MotionEvent.ACTION_MOVE, it) }
        Thread.sleep(50)
        send(MotionEvent.ACTION_UP, places.last())
    }

    /** The first time that an app fills the screen, Android lays a note over it that says how to leave. It takes every touch until someone has read it. */
    private fun closeNoteAboutFullScreen() {
        repeat(20) {
            val button = allWindows().firstNotNullOfOrNull { it.findAccessibilityNodeInfosByText("Got it").firstOrNull() }
            if (button?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return
            Thread.sleep(150)
        }
    }

    private fun slide(across: Float, from: Float, to: Float) = finger(*Array(15) { across to from + (to - from) * it / 14 })

    @Test fun h_laysControlsOverAPageInFullScreen() {
        val tab = open("${website.address}/theatre")
        fun page() = runCatching { JSONObject(tab.title) }.getOrNull()
        waitFor("the page") { page() }
        val screen = waitFor("the browser") { activity<BrowserActivity>() }
        val sound = app.getSystemService(AudioManager::class.java)
        sound.setStreamVolume(AudioManager.STREAM_MUSIC, 5, 0)
        Thread.sleep(1500)
        finger(0.5f to 0.6f)
        val over = onScreen { screen.findViewById<View>(R.id.over) }
        fun part(id: Int) = over.findViewById<View>(id)
        waitFor("the controls") { part(R.id.buttons).takeIf { it.isShown } }
        waitFor("the phone to turn") { screen.takeIf { it.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE } }
        closeNoteAboutFullScreen()
        Thread.sleep(1000)
        // The page knows its new width by now, and says whether there are bars.
        onScreen { screen.window.decorView.run { assertTrue("$width x $height", width > height) } }
        finger(0.5f to 0.5f)
        if (onScreen { !part(R.id.buttons).isShown }) finger(0.5f to 0.5f)
        waitFor("the zoom button") { part(R.id.fit).takeIf { it.isShown } }
        // The page counts its taps five times a second.
        Thread.sleep(500)
        picture("page-controls")
        val taps = onScreen { page()!!.getInt("taps") }

        slide(0.8f, 0.75f, 0.35f)
        val loud = sound.getStreamVolume(AudioManager.STREAM_MUSIC)
        slide(0.2f, 0.3f, 0.7f)
        val bright = onScreen { screen.window.attributes.screenBrightness }
        assertTrue("volume $loud, brightness $bright", loud > 5 && bright in 0f..1f)
        onScreen { part(R.id.fit).performClick() }
        val scale = waitFor("the picture to fill the screen") { page()?.getString("scale")?.takeIf { it != "none" } }
        Thread.sleep(500)
        picture("page-filled")
        onScreen { part(R.id.lock).performClick() }
        finger(0.5f to 0.5f)
        waitFor("the unlock button") { part(R.id.unlock).takeIf { it.isShown } }
        picture("page-locked")
        onScreen { screen.onBackPressedDispatcher.onBackPressed() }
        Thread.sleep(800)
        // Neither the slides nor a tap on the locked film reached the page.
        assertEquals(listOf(true, taps), onScreen { page()!!.run { listOf(getBoolean("isFull"), getInt("taps")) } })
        onScreen { part(R.id.unlock).performClick() }
        finger(0.5f to 0.5f)
        waitFor("a tap for the page") { page()?.takeIf { it.getInt("taps") == taps + 1 } }
        onScreen { screen.onBackPressedDispatcher.onBackPressed() }
        waitFor("the page as before") { page()?.takeIf { !it.getBoolean("isFull") && it.getString("scale") == "none" && !over.isShown } }
        assertEquals(-1f, onScreen { screen.window.attributes.screenBrightness })
        note("Over a page in full screen: volume from 5 to $loud, brightness ${(bright * 100).toInt()}%, picture enlarged $scale times, locked and unlocked")
    }

    @Test fun i_clearsWhatWasWatched() {
        val kept = onScreen { Memory.films }
        val films = listOf("One", "Two", "Three").map { Memory.Film("Film $it", "${website.address}/$it", false, 60_000, 600_000) }
        fun titles() = onScreen { Memory.films.map { it.title } }
        onScreen { kept.forEach { Memory.forgetFilm(it.key) }; films.reversed().forEach(Memory::watched) }
        call("goHome", false)
        press(R.id.watching_clear)
        assertEquals(emptyList<String>(), titles())
        waitFor("no films on the start screen") { activity<BrowserActivity>()?.takeIf { seen<View>(R.id.watching) == null && seen<View>(R.id.invite) != null } }
        Thread.sleep(500)
        picture("films-cleared")
        press(R.id.message_action)
        assertEquals(films.map { it.title }, titles())
        waitFor("the films to come back") { seen<View>(R.id.watching) }
        Thread.sleep(500)
        picture("films")
        // The cross of the large film. The next one takes its place.
        onScreen { activity<BrowserActivity>()!!.findViewById<View>(R.id.home).findViewById<View>(R.id.remove).performClick() }
        assertEquals(listOf("Film Two", "Film Three"), titles())
        onScreen { films.forEach { Memory.forgetFilm(it.key) }; kept.reversed().forEach(Memory::watched) }
        note("Cleared the films to continue all at once, brought them back, and removed one")
    }

    @Test fun j_showsTheDesktopSite() {
        /** What the website was told and what the page sees: a phone or a computer, and how wide its window is. */
        fun look(tab: Tab, count: Int): Pair<Boolean, Int> {
            val seen = waitFor("the page's answer") { website.asked.drop(count).lastOrNull { it.path.startsWith("/who") }?.let { asked -> runCatching { JSONObject(tab.title) }.getOrNull()?.takeIf { it.getString("name") == asked.headers["user-agent"] } } }
            return ("Android" !in seen.getString("name")) to seen.getInt("width")
        }
        fun visit(isPrivate: Boolean = false): Pair<Tab, Pair<Boolean, Int>> { val count = website.asked.size; val tab = open("${website.address}/who?${System.nanoTime()}", isPrivate); return tab to look(tab, count) }
        fun switch(tab: Tab): Pair<Boolean, Int> { val count = website.asked.size; call("switchDesktop"); return look(tab, count) }

        val (tab, phone) = visit()
        assertTrue("$phone", !phone.first && phone.second < 700)
        val computer = switch(tab)
        assertTrue("$computer", computer.first && computer.second > 900)
        Thread.sleep(800)
        picture("desktop")
        call("showMenu")
        Thread.sleep(1200)
        picture("desktop-menu")
        tools.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        val (again, later) = visit()
        assertEquals("Another tab remembers it", computer, later)
        assertEquals("Back to the phone's page", phone, switch(again))

        // What is chosen in a private tab stays there.
        val (hidden, first) = visit(isPrivate = true)
        assertEquals(phone.first, first.first)
        assertTrue(switch(hidden).first)
        assertTrue("Nothing is kept of it", !Memory.isDesktop(website.address))
        assertEquals(phone.first, visit(isPrivate = true).second.first)

        onScreen { Memory.allDesktop = true }
        assertTrue("Every website", visit().second.first)
        onScreen { Memory.allDesktop = false }
        assertEquals(phone, visit().second)
        note("Desktop site: the page saw a window ${phone.second} wide on the phone and ${computer.second} as on a computer, remembered for the website and forgotten in a private tab")
    }

    private fun screenOrApp(): android.content.Context = activity<Activity>() ?: app

}

/** Other people's websites change and fail, so most of this is only written down. */
class WebsitesTest : PhoneTest() {
    @Test fun opensWebsites() {
        // Here the phone's usual way gives no answer, so only the encrypted one can.
        val start = System.nanoTime()
        val closed = object : okhttp3.Dns { override fun lookup(hostname: String): List<java.net.InetAddress> = throw java.net.UnknownHostException("not found encrypted") }
        val found = runCatching { "${Lookup(usual = closed).lookup("archive.org").size} addresses" }.getOrElse { it.message }
        note("The player looked up archive.org encrypted: $found after ${(System.nanoTime() - start) / 1_000_000} ms")
        val trace = open("https://crypto.cloudflare.com/cdn-cgi/trace")
        waitFor("the trace") { trace.takeIf { it.progress == 100 } }
        Thread.sleep(2000)
        for (word in listOf("sni=encrypted", "sni=plaintext")) {
            var found: Boolean? = null
            onScreen { trace.session.finder.find(word, 0).accept({ found = it?.found }, { found = false }) }
            note("$word: ${waitFor("an answer") { found }}")
        }
        var opened = 0
        val websites = listOf("https://duckduckgo.com/?q=sintel", "https://archive.org/details/Sintel", "https://www.mxplayer.in/", "https://m.youtube.com/", "https://www.nasa.gov/", "https://www.dailymotion.com/", "https://www.bbc.com/news", "https://timesofindia.indiatimes.com/")
        for (url in websites) {
            val tab = open(url)
            val start = System.currentTimeMillis()
            val isDone = runCatching { waitFor("$url to load", 20) { tab.takeIf { it.progress == 100 && it.title.isNotEmpty() } } }.isSuccess
            val time = System.currentTimeMillis() - start
            Thread.sleep(3000)
            if (isDone) opened++
            note("${tab.host}: ${if (isDone) "$time ms" else "not done after $time ms"}, \"${tab.title}\", ${tab.blocker?.badgeText.orEmpty().ifEmpty { "0" }} blocked, ${Found.of(tab.number).size} videos")
            picture("site-" + tab.host)
        }
        assertTrue("Only $opened of ${websites.size} websites opened", opened >= websites.size - 2)
    }
}
