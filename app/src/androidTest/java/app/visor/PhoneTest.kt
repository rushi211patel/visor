package app.visor

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.offline.Download
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.json.JSONObject
import org.junit.Assert.assertEquals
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
            if (System.currentTimeMillis() > end) { picture("missing"); throw AssertionError("Not within $seconds s: $what") }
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

    protected fun foundOn(path: String, isPrivate: Boolean = false): Video {
        val tab = open(website.address + path, isPrivate)
        return waitFor("a video on $path") { Found.of(tab.number).firstOrNull() }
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
        val named = foundOn("/named")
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
            onScreen { Export.toPhone(download.request, null, download.bytesDownloaded, {}) { said = it } }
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
        onScreen { screen.finish() }
        note("Listed and played videos from the phone, and the next episode started by itself")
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
