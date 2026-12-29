package app.visor

import android.content.Intent
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the browser and the library keep and take over: links, bookmarks, the backup, searching, favourites and playlists. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BrowserFeaturesTest {
    @Test fun `a way back that is behind the tab's page is not used in its place`() {
        val kept = """{"history":{"entries":[{"url":"https://a.example/one","title":"One"}],"index":1}}"""
        assertNotNull(Tabs.past(kept, "https://a.example/one"))
        assertNull("The browser had not told of the page the tab is on", Tabs.past(kept, "https://a.example/two"))
    }

    @Test fun `news waits while there is a way back, and the removal happens once`() {
        val shown = mutableListOf<String>()
        var removed = 0
        val notices = Notices({ shown += it.text }, {})
        notices.say(Notice("Deleted", "Undo", isUndo = true, otherwise = { removed++ }))
        notices.say(Notice("Copied"))
        assertEquals("The way back stays", listOf("Deleted"), shown)
        assertEquals(0, removed)
        notices.expire()
        assertEquals(1, removed)
        assertEquals("Then the news is told", listOf("Deleted", "Copied"), shown)
        notices.leave()
        assertEquals(1, removed)
    }

    @Test fun `undo takes it back, a newer undo replaces it, and leaving carries it out`() {
        var undone = 0
        var removed = 0
        val notices = Notices({}, {})
        fun delete() = notices.say(Notice("Deleted", "Undo", isUndo = true, otherwise = { removed++ }, onAction = { undone++ }))
        delete()
        notices.say(Notice("Copied"))
        notices.take()
        assertEquals(1, undone)
        assertEquals(0, removed)
        delete()
        delete()
        assertEquals(1, removed)
        notices.leave()
        assertEquals(2, removed)
    }

    @Test fun `only a web address is opened from what was pasted`() {
        assertNull(linkIn("correct horse battery staple"))
        assertNull(linkIn("hunter2!"))
        assertEquals("https://archive.org", linkIn("archive.org"))
        assertEquals("https://a.example/film?x=1", linkIn("Look at https://a.example/film?x=1 tonight"))
    }

    @Test fun `a private page is not named when its tab is closed`() {
        assertEquals("Private tab closed", closedWords(1, "Something of mine", true))
        assertEquals("Closed Archive", closedWords(1, "Archive", false))
        assertEquals("Closed 3 tabs", closedWords(3, "Something of mine", true))
    }

    @Test fun `a private download is listed only in a private tab`() {
        Memory.keepFiles(emptyList())
        val task = Work.begin("private file", "secret.pdf", isCopy = false, isPrivate = true)!!
        assertFalse(hasFiles())
        assertTrue(hasFiles(isPrivate = true))
        Work.end(task)
    }

    @Test
    fun `a file on its way says how much of it is there`() {
        Memory.clear()
        val task = Work.begin("file news", "map.zip", isCopy = false, isPrivate = false)!!
        assertEquals("Starting", task.how())
        task.length = 200_000_000
        Work.moved(task, 24, 48_000_000)
        assertEquals("48\u00a0MB of 200\u00a0MB", task.how())
        // Where the website says no size.
        task.length = 0
        assertEquals("48\u00a0MB so far", task.how())
        Work.end(task)
    }

    @Test
    fun `a renamed file keeps its ending`() {
        assertEquals("Holiday.pdf", renamed("scan 12.pdf", "  Holiday "))
        assertEquals("Holiday.pdf", renamed("scan 12.pdf", "Holiday.pdf"))
        assertEquals("a b.zip", renamed("x.zip", "a/b"))
        assertEquals("notes", renamed("README", "notes"))
        assertEquals(null, renamed("scan 12.pdf", " .pdf "))
    }

    @Before
    fun empty() {
        Memory.bookmarks = emptyList()
        Memory.playlists = emptyList()
        Memory.clear()
        Memory.videoMemory().keys.forEach { Memory.setFavourite(it.removePrefix("fav "), false) }
        Memory.ownSearch = ""
        Memory.searchEngine = SearchEngine.DUCKDUCKGO
        Memory.sites = emptyList()
    }

    @Test
    fun `a search that begins with http is not a website`() {
        assertNull(websiteFrom("http tips"))
        assertNull(websiteFrom("https status codes"))
        assertEquals("http://a.example/x", websiteFrom(" http://a.example/x "))
        assertEquals("https://archive.org", websiteFrom("archive.org"))
    }

    @Test
    fun `two files of one name and size stay two unless the way on the server is the same`() {
        fun found(url: String) = Found.receive(JSONObject("""{"event":"video","tab":9001,"url":"$url","kind":"file","size":5000000}"""))
        Found.receive(JSONObject("""{"event":"page","tab":9001,"url":"https://a.example/films"}"""))
        found("https://cdn1.example/one/video.mp4?t=1")
        // The same file from another server, with another pass.
        found("https://cdn2.example/one/video.mp4?t=2")
        assertEquals(1, Found.of(9001).size)
        found("https://cdn1.example/two/video.mp4")
        assertEquals(2, Found.of(9001).size)
    }

    @Test
    fun `a page gets another app to open only what any link may`() {
        val own = "app.visor"
        val payment = outsideLink("upi://pay?pa=shop@bank&am=5", own)!!.intent!!
        assertEquals(Intent.ACTION_VIEW, payment.action)
        assertTrue(payment.hasCategory(Intent.CATEGORY_BROWSABLE))

        val named = outsideLink("intent://open#Intent;scheme=shop;component=other.app/.Secret;S.browser_fallback_url=https%3A%2F%2Fshop.example%2F;launchFlags=0x1;end", own)!!
        assertNull(named.intent!!.component)
        assertNull(named.intent.selector)
        assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK, named.intent.flags)
        assertFalse(named.intent.hasExtra("browser_fallback_url"))
        assertEquals("https://shop.example/", named.fallback)

        // Oriel's own parts and the phone's files are never reached this way.
        assertNull(outsideLink("intent://x#Intent;scheme=shop;package=$own;component=$own/.PlayerActivity;end", own)!!.intent)
        assertNull(outsideLink("intent:///data/x#Intent;scheme=file;end", own)!!.intent)
        assertNull(outsideLink("intent://x#Intent;scheme=content;end", own)!!.intent)
        // Nor is a fallback that is no web page followed.
        assertNull(outsideLink("intent://x#Intent;scheme=shop;S.browser_fallback_url=javascript%3Aalert(1);end", own)!!.fallback)
        listOf("https://a.example", "javascript:alert(1)", "file:///etc/hosts", "content://media/1", "no address").forEach { assertNull(it, outsideLink(it, own)) }
    }

    @Test
    fun `a yes to protected video is kept for that website, until it is taken back`() {
        Memory.clear()
        assertFalse(Memory.allowsProtected("primevideo.com", "primevideo.com"))
        Memory.allowProtected("primevideo.com", "primevideo.com")
        assertTrue(Memory.allowsProtected("primevideo.com", "primevideo.com"))
        assertFalse("Not on another website", Memory.allowsProtected("a.example", "primevideo.com"))
        assertFalse("Nor for another player on it", Memory.allowsProtected("primevideo.com", "a.example"))
        val kept = Memory.protectedPlayersOf("primevideo.com")
        Memory.setProtected("primevideo.com", emptyList())
        assertFalse(Memory.allowsProtected("primevideo.com", "primevideo.com"))
        Memory.setProtected("primevideo.com", kept)
        assertTrue(Memory.allowsProtected("primevideo.com", "primevideo.com"))
        Memory.clear()
        assertFalse("Clearing everything forgets it", Memory.allowsProtected("primevideo.com", "primevideo.com"))
    }

    @Test
    fun `a speed limit holds all connections together to it, and none leaves them alone`() {
        assertEquals(0, Brake.wait(1_000_000, 0, 0))
        // Far in the future, so that nothing taken before counts.
        val now = 10_000_000_000L
        assertEquals(500, Brake.wait(500_000, 1_000_000, now))
        assertEquals("The second connection waits for both", 1000, Brake.wait(500_000, 1_000_000, now))
        assertEquals("After a pause, nothing is owed", 100, Brake.wait(100_000, 1_000_000, now + 5000))
    }

    @Test
    fun `files from websites are listed, without what no line can hold, and clearing everything forgets them`() {
        Memory.clear()
        Memory.keepFiles(listOf(Memory.Kept("a\tb.pdf", "content://downloads/1", 12, 5)))
        assertEquals(listOf("a b.pdf"), Memory.files.map { it.name })
        assertTrue(hasFiles())
        Memory.clear()
        assertFalse(hasFiles())
    }

    @Test
    fun `only what would go on by itself asks Android to come back to it`() {
        fun download(state: Int, stop: Int = androidx.media3.exoplayer.offline.Download.STOP_REASON_NONE) = androidx.media3.exoplayer.offline.Download(
            androidx.media3.exoplayer.offline.DownloadRequest.Builder("d$state-$stop", android.net.Uri.parse("https://a.example/$state")).build(), state, 0, 0, -1, stop, androidx.media3.exoplayer.offline.Download.FAILURE_REASON_NONE)
        val done = androidx.media3.exoplayer.offline.Download.STATE_COMPLETED
        val stopped = androidx.media3.exoplayer.offline.Download.STATE_STOPPED
        assertFalse(ResumeService.isNeeded(listOf(download(done), download(stopped, PAUSED_BY_USER))))
        assertTrue(ResumeService.isNeeded(listOf(download(androidx.media3.exoplayer.offline.Download.STATE_QUEUED))))
        assertTrue(ResumeService.isNeeded(listOf(download(stopped, NO_WIFI))))
    }

    @Test
    fun `the same work is not done twice, and a cancelled one hears of it`() {
        val task = Work.begin("one", "One", isCopy = true, isPrivate = false)!!
        assertNull(Work.begin("one", "One", isCopy = true, isPrivate = false))
        var isStopped = false
        task.stop = { isStopped = true }
        Work.cancel("one")
        assertTrue(task.isCancelled && isStopped)
        Work.end(task)
        assertTrue(Work.running.isEmpty())
    }

    @Test
    fun `bookmarks keep their folder and outlive the history`() {
        Bookmarks.add("https://a.example/one", "One")
        Bookmarks.add("https://a.example/two", "Two", "Films")
        Bookmarks.add("https://a.example/one", "One again")
        assertEquals(listOf("One again", "Two"), Memory.bookmarks.map { it.title })
        Bookmarks.change(Bookmarks.find("https://a.example/one")!!, "  First  ", " Music ")
        assertEquals(listOf("Films", "Music"), Bookmarks.folders())
        assertEquals(listOf("Films", "Music"), Bookmarks.arranged("").map { it.first })
        assertEquals(listOf("First"), Bookmarks.arranged("music").flatMap { it.second }.map { it.title })
        Memory.clear()
        assertEquals(2, Memory.bookmarks.size)
        val before = Bookmarks.remove("https://a.example/two")
        assertNull(Bookmarks.find("https://a.example/two"))
        Memory.bookmarks = before
        assertNotNull(Bookmarks.find("https://a.example/two"))
    }

    @Test
    fun `a backup brings back what was kept, and nothing of private videos`() {
        Bookmarks.add("https://a.example/one", "One", "Films")
        Memory.visited("https://a.example/page", "A page")
        Memory.sites = listOf(Memory.Visit("https://archive.org/", "Archive"))
        Later.add("https://a.example/later", "Later")
        Memory.openTabs = listOf(Memory.Visit("https://a.example/open", "Open"))
        Memory.skipSeconds = 30
        Memory.setPosition("https://a.example/film", 12_000)
        Memory.setPosition("secret-download", 44_000)
        Memory.setName("secret-download", "Secret name")
        Memory.setFavourite("secret-download", true)
        Memory.setFavourite("plain-download", true)
        Memory.setCopy("plain-download", "content://media/external/video/1")
        Library.create("Trip")
        Library.toggle("Trip", "plain-download")
        Library.toggle("Trip", "secret-download")
        Memory.locksPrivate = true

        // What stays behind of a private video that was deleted.
        Memory.markSeen("gone-download"); Memory.setTall("gone-download", true); Memory.setWords("gone-download", true); Memory.setAllSound("gone-download", true)
        val file = Backup.write(setOf("secret-download"))
        assertFalse(file, "gone-download" in file)
        assertFalse(file, "secret-download" in file)
        assertFalse(file, "Secret name" in file)
        assertFalse(file, "content://media/external/video/1" in file)
        assertFalse(file, "locks_private" in file)

        empty()
        Memory.skipSeconds = 5
        Memory.locksPrivate = false
        val content = Backup.read(file)!!
        assertEquals("1 bookmark, 1 page of history, 1 website, 1 video to watch later, 1 open tab", content.describe())
        Backup.restore(content)
        assertEquals("Films", Memory.bookmarks.single().folder)
        assertEquals("A page", Memory.visits.single().title)
        assertEquals("Archive", Memory.sites.single().title)
        assertTrue(Later.has("https://a.example/later"))
        assertEquals("https://a.example/open", content.tabs.single().url)
        assertEquals(30, Memory.skipSeconds)
        assertEquals(12_000, Memory.position("https://a.example/film"))
        assertTrue(Memory.isFavourite("plain-download"))
        assertEquals(listOf("plain-download"), Memory.playlists.single().keys)
        // The lock stays as this phone has it.
        assertFalse(Memory.locksPrivate)
        // A newer place in a video is not set back, and a second time adds nothing twice.
        Memory.setPosition("https://a.example/film", 50_000)
        Backup.restore(content)
        assertEquals(50_000, Memory.position("https://a.example/film"))
        assertEquals(1, Memory.bookmarks.size)
        assertEquals(1, Memory.playlists.single().keys.size)
    }

    @Test
    fun `numbers that no screen offers are brought into range`() {
        Backup.restore(Backup.read("""{"app":"Oriel","format":1,"settings":{"parallel":0,"text":5000,"speed_limit":-7}}""")!!)
        assertEquals(1, Memory.parallelSaves)
        assertEquals(150, Memory.textSize)
        assertEquals(0L, Memory.savingSpeed)
    }

    @Test
    fun `a file that is no backup, or holds what it should not, is not taken over`() {
        assertNull(Backup.read("not a backup"))
        assertNull(Backup.read("""{"app":"Other","format":1}"""))
        assertNull(Backup.read("""{"app":"Oriel","format":99}"""))
        val content = Backup.read("""{"app":"Oriel","format":1,"bookmarks":[{"url":"javascript:alert(1)","title":"x"},{"url":"file:///x","title":"y"},{"url":"https://a.example","title":"z"},7],
            "films":[{"title":"t","key":"content://other.app/1","saved":false,"position":1,"length":2}],"videos":{"data x":true,"copy x":"y"},"settings":{"locks_private":false,"skip":"a lot"}}""")!!
        assertEquals(listOf("z"), content.bookmarks.map { it.title })
        assertTrue(content.films.isEmpty())
        assertTrue(content.videos.isEmpty())
        Memory.locksPrivate = true
        Memory.skipSeconds = 15
        Backup.restore(content)
        assertTrue(Memory.locksPrivate)
        assertEquals(15, Memory.skipSeconds)
    }

    @Test
    fun `a search of the user's own, which the history does not keep`() {
        assertTrue(SearchEngine.isOwn("https://find.example/s?q=%s"))
        listOf("http://find.example/?q=%s", "https://find.example/", "https://%s.example/", "https://find.example/%s/%s", "https://find.example/?q= %s").forEach { assertFalse(it, SearchEngine.isOwn(it)) }
        Memory.ownSearch = "https://find.example/s?q=%s"
        Memory.searchEngine = SearchEngine.OWN
        assertEquals("https://find.example/s?q=two+words", Address.read("two words").url)
        assertTrue(Address.isSearch("https://find.example/s?q=two+words"))
        assertNull(SearchEngine.OWN.proposals("two"))
        // Without an address of its own, the search still works.
        Memory.ownSearch = ""
        assertTrue(Address.read("two words").url.startsWith("https://duckduckgo.com/"))
    }

    @Test
    fun `what a search engine proposes is read, and anything else is nothing`() {
        assertEquals(listOf("cats", "cats and dogs"), Suggestions.parse("""["ca",["cats"," cats and dogs ","cats",""],[],{}]"""))
        assertEquals(4, Suggestions.parse("""["a",["1","2","3","4","5","6"]]""").size)
        assertTrue(Suggestions.parse("<html>blocked</html>").isEmpty())
        assertFalse(Memory.suggests)
    }

    @Test
    fun `favourites, watched and playlists`() {
        Memory.setPosition("a", 10_000)
        Memory.setDone("b", true)
        Memory.setFavourite("c", true)
        fun shown(show: Library.Show) = listOf("a", "b", "c").filter { Library.shows(show, it) }
        assertEquals(listOf("a"), shown(Library.Show.UNFINISHED))
        assertEquals(listOf("b"), shown(Library.Show.WATCHED))
        assertEquals(listOf("c"), shown(Library.Show.FAVOURITES))
        assertEquals(3, shown(Library.Show.ALL).size)

        assertEquals("Trip", Library.create("  Trip "))
        assertNull(Library.create("trip"))
        assertNull(Library.create("   "))
        listOf("a", "b", "c").forEach { Library.toggle("Trip", it) }
        Library.move("Trip", "c", -2)
        assertEquals(listOf("c", "a", "b"), Memory.playlists.single().keys)
        assertEquals("Holiday", Library.rename("Trip", "Holiday"))
        Library.forget("c")
        assertEquals(listOf("a", "b"), Memory.playlists.single().keys)
        assertFalse(Memory.isFavourite("c"))

        // Clearing forgets what was watched, not what the user chose.
        Memory.setFavourite("a", true)
        Memory.clear()
        assertTrue(Memory.isFavourite("a"))
        assertFalse(Memory.isDone("b"))
        assertEquals("Holiday", Memory.playlists.single().name)
    }

    @Test
    fun `a list of videos and a stream are told apart`() {
        val list = "#EXTM3U\n#EXTINF:-1,First channel\nhttps://a.example/1.m3u8\nbeside.mp4\n\n#EXTINF:10,\nhttp://a.example/films/Second%20film.mp4?x=1\n"
        assertFalse(isStreamList(list))
        assertEquals(listOf("First channel" to "https://a.example/1.m3u8", "Second%20film.mp4" to "http://a.example/films/Second%20film.mp4?x=1"), listed(list))
        assertTrue(isStreamList("#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXTINF:6,\nseg1.ts"))
    }

    @Test
    fun `videos are moved only to where Android lets videos lie`() {
        fun clip(path: String) = Clip(android.net.Uri.parse("content://media/external/video/media/1"), "a", "f", 1, 1, 0, 720, "video/mp4", path)
        assertEquals(listOf("DCIM/Camera/", "Movies/", "Movies/Trips/"), PhoneVideos.places(listOf(clip("Movies/Trips/"), clip("DCIM/Camera/"), clip("Download/"), clip(""))))
        assertEquals("Movies/Goa 2026/", PhoneVideos.newPlace(" Goa/2026 "))
        assertNull(PhoneVideos.newPlace(" ../ "))
    }

    @Test fun `a chip is tall enough to touch`() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val themed = android.view.ContextThemeWrapper(context, R.style.Theme_Visor)
        val chip = app.visor.databinding.ChipBinding.inflate(android.view.LayoutInflater.from(themed), android.widget.LinearLayout(themed), false).root
        assertTrue("A finger needs 48dp", chip.layoutParams.height >= 48 * context.resources.displayMetrics.density)
    }

    @Test fun `a new text or display size builds the main screen anew`() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val screen = context.packageManager.getActivityInfo(android.content.ComponentName(context, BrowserActivity::class.java), 0)
        val kept = android.content.pm.ActivityInfo.CONFIG_FONT_SCALE or android.content.pm.ActivityInfo.CONFIG_DENSITY
        assertEquals("Its words and sizes are set when it is built, so it must not be kept", 0, screen.configChanges and kept)
    }
}
