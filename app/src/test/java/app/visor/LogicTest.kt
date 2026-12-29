package app.visor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class LogicTest {
    @Test fun `a working copy is removed only while Oriel is on the screen`() {
        // In front, or visible; not with only a service left, in the background or with the screen off.
        assertEquals(listOf(true, true, false, false, false), listOf(100, 200, 125, 400, 325).map(Moving::isOnScreen))
    }

    @org.junit.Before fun forget() { Memory.clear() }

    /** [refused] are the pages that the website does not hand over. */
    private fun runList(count: Int, refused: MutableSet<Int>): MutableList<String> {
        val added = mutableListOf<String>()
        ListSaving.forget()
        ListSaving.isInFront = { true }
        ListSaving.ask = { page, done ->
            done(if (page.substringAfterLast('/').toInt() in refused) Extractor.Answer.Problem("Sign in first.") else Extractor.Answer.Film(Video(page, "file")))
            ({})
        }
        ListSaving.add = { video, _, done -> added += video.title; done(SAVING) }
        ListSaving.start(List(count) { Extractor.Entry("https://a.example/$it", "Video $it", 0) }, isPrivate = false, waitsForWifi = false)
        return added
    }

    @Test fun `a list stops after three refusals and goes on from the first of them`() {
        val refused = mutableSetOf(1, 3, 4, 5)
        val added = runList(8, refused)
        val list = ListSaving.run!!
        assertEquals(false, list.isRunning)
        assertEquals("video 4 of 8", list.place)
        assertEquals("Sign in first.", list.why)
        assertEquals(listOf("Video 0", "Video 2"), added)
        refused.clear()
        ListSaving.resume()
        assertEquals(null, ListSaving.run)
        assertEquals(listOf(0, 2, 3, 4, 5, 6, 7).map { "Video $it" }, added)
    }

    @Test fun `a list adds nothing while Oriel is left, and goes on when it is back`() {
        val added = runList(0, mutableSetOf())
        ListSaving.isInFront = { false }
        ListSaving.start(List(2) { Extractor.Entry("https://a.example/$it", "Video $it", 0) }, isPrivate = false, waitsForWifi = false)
        assertTrue(added.isEmpty())
        assertEquals(false, ListSaving.run!!.isRunning)
        ListSaving.isInFront = { true }
        ListSaving.backInFront()
        assertEquals(listOf("Video 0", "Video 1"), added)
        assertEquals(null, ListSaving.run)
    }

    @Test fun `a stopped list goes on where it was, and a late answer is let go`() {
        ListSaving.isInFront = { true }
        ListSaving.forget()
        val answers = mutableListOf<(Extractor.Answer) -> Unit>()
        val added = mutableListOf<String>()
        ListSaving.ask = { _, done -> answers += done; ({}) }
        ListSaving.add = { video, _, done -> added += video.title; done(SAVING) }
        ListSaving.start(List(3) { Extractor.Entry("https://a.example/$it", "Video $it", 0) }, isPrivate = false, waitsForWifi = false)
        ListSaving.stop()
        answers[0](Extractor.Answer.Film(Video("https://a.example/0", "file")))
        assertTrue(added.isEmpty())
        ListSaving.resume()
        assertEquals("video 1 of 3", ListSaving.run!!.place)
        answers[1](Extractor.Answer.Film(Video("https://a.example/0", "file")))
        assertEquals(listOf("Video 0"), added)
        assertEquals("video 2 of 3", ListSaving.run!!.place)
        ListSaving.forget()
    }

    @Test fun `licence lines run on, while headings, rules and blank lines stay`() {
        val full = "The GNU General Public License is a free, copyleft license for"
        val rule = "-".repeat(59)
        assertEquals("Preamble\n\n$full software.\n\n$rule\nDEFINITIONS", reflow("  Preamble\r\n\r\n  $full\r\nsoftware.\r\n\r\n$rule\r\nDEFINITIONS"))
    }

    @Test fun `a jump by hand may land a little aside, never further than a third of the way`() {
        assertEquals(3_000L, seekLeeway(10_000))
        assertEquals(1_500L, seekLeeway(5_000))
        assertEquals(3_000L, seekLeeway(90_000))
        assertEquals(300L, seekLeeway(1_000))
        assertEquals(0L, seekLeeway(0))
    }

    @Test fun `only pictures beyond 1440p are too large to decode without the video chip`() {
        assertFalse(isTooLargeForSoftware(2560, 1440))
        assertFalse(isTooLargeForSoftware(1080, 1920))
        assertTrue(isTooLargeForSoftware(3840, 2160))
        assertTrue(isTooLargeForSoftware(7680, 4320))
    }

    @Test fun `addresses open and everything else is searched`() {
        assertEquals("https://archive.org", Address.read("archive.org").url)
        assertEquals("https://www.mxplayer.in/shows?a=1", Address.read(" www.mxplayer.in/shows?a=1 ").url)
        assertEquals("http://old.example/x", Address.read("http://old.example/x").url)
        assertEquals("https://192.168.1.5:8080/film", Address.read("192.168.1.5:8080/film").url)
        for (text in listOf("best hindi films", "what is 3.5", "node.js tutorial", "hello")) assertEquals(text, true, Address.read(text).url.startsWith("https://duckduckgo.com/?q="))
        assertEquals("https://duckduckgo.com/?q=a%26b+c", Address.read("a&b c").url)
    }

    @Test fun `what was searched for is never kept`() {
        for (url in listOf("https://duckduckgo.com/?q=a", "https://www.google.co.in/search?client=x&q=a+b#top", "https://search.brave.com/search?q=a", "https://in.search.yahoo.com/search?p=a")) assertEquals(url, true, Address.isSearch(url))
        for (url in listOf("https://duckduckgo.com/", "https://archive.org/search?query=a", "https://google.example.org/?q=a", "https://www.google.com/maps")) assertEquals(url, false, Address.isSearch(url))
        Memory.visited("https://archive.org/details/sintel", "Sintel")
        Memory.visited("https://duckduckgo.com/?q=secret", "secret at DuckDuckGo")
        assertEquals(listOf("Sintel"), Memory.visits.map { it.title })
    }

    @Test fun `Oriel asks Android for nothing about the phone or its owner, except for the videos that the user wants to watch`() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val asked = app.packageManager.getPackageInfo(app.packageName, android.content.pm.PackageManager.GET_PERMISSIONS).requestedPermissions!!.filter { it.startsWith("android.") && it != "android.permission.READ_EXTERNAL_STORAGE" }
        val allowed = listOf("INTERNET", "ACCESS_NETWORK_STATE", "FOREGROUND_SERVICE", "FOREGROUND_SERVICE_DATA_SYNC", "FOREGROUND_SERVICE_MEDIA_PLAYBACK", "POST_NOTIFICATIONS", "WAKE_LOCK", "MODIFY_AUDIO_SETTINGS", "REQUEST_INSTALL_PACKAGES", "UPDATE_PACKAGES_WITHOUT_USER_ACTION",
            // Android asks the user before it gives these, and Oriel asks Android only under Videos.
            "READ_MEDIA_VIDEO", "READ_MEDIA_VISUAL_USER_SELECTED",
            // Asked too, and only when the user opens a device at home, such as a router. Android 17 closes those to apps otherwise.
            "ACCESS_LOCAL_NETWORK",
            // Only so that unfinished saving goes on after a restart. It tells Oriel nothing about anything.
            "RECEIVE_BOOT_COMPLETED")
        assertEquals(allowed.map { "android.permission.$it" }.sorted(), asked.distinct().sorted())
    }

    @Test fun `only a guessed address may fall back to a page without encryption`() {
        assertEquals(true, Address.read("old.example").isGuess)
        assertEquals(false, Address.read("https://safe.example").isGuess)
        assertEquals(false, Address.read("two words").isGuess)
    }

    @Test fun `a guessed address falls back only when nothing answers, never after a failed handshake`() {
        val guess = "https://old.example/x"
        fun plain(category: Int, code: Int, url: String = guess) = Address.withoutEncryption(url, guess, category, code)
        val (network, security) = org.mozilla.geckoview.WebRequestError.ERROR_CATEGORY_NETWORK to org.mozilla.geckoview.WebRequestError.ERROR_CATEGORY_SECURITY
        assertEquals("http://old.example/x", plain(network, org.mozilla.geckoview.WebRequestError.ERROR_CONNECTION_REFUSED))
        assertNull(plain(security, org.mozilla.geckoview.WebRequestError.ERROR_SECURITY_SSL))
        assertNull(plain(security, org.mozilla.geckoview.WebRequestError.ERROR_SECURITY_BAD_CERT))
        assertNull(plain(network, org.mozilla.geckoview.WebRequestError.ERROR_OFFLINE))
        assertNull(plain(network, org.mozilla.geckoview.WebRequestError.ERROR_CONNECTION_REFUSED, "https://safe.example/"))
    }

    @Test fun `what is said about photos fits the version of Android`() {
        // Since Android 13 videos have a permission of their own.
        assertTrue("your videos only" in Privacy.asking(33))
        assertTrue("photos" in Privacy.closed(36))
        // Before that, one permission covers photos, music and videos.
        for (version in listOf(29, 32)) {
            assertTrue("your videos only" !in Privacy.asking(version))
            assertTrue("photos" in Privacy.asking(version))
            assertTrue("photos and music" in Privacy.closed(version))
        }
        for (version in listOf(29, 36)) assertTrue("you pick" in Privacy.closed(version))
    }

    @Test fun `a private tab is offered nothing from history`() {
        Memory.visited("https://a.example/private-suggestion", "Seen before")
        assertTrue(Memory.suggestions(isPrivate = false).any { it.url.endsWith("private-suggestion") })
        assertTrue(Memory.suggestions(isPrivate = true).isEmpty())
    }

    @Test fun `languages show as the user calls them`() {
        assertEquals("Hindi", languageName("hi"))
        assertEquals("Hindi", languageName("hin"))
        assertEquals("English", languageName("en"))
        assertEquals("Tamil", languageName("ta"))
        assertEquals("Original", languageName("und"))
        assertEquals("Director's commentary", languageName("Director's commentary"))
    }

    @Test fun `times are short and in words`() {
        assertEquals("20 s", readableTime(20_000))
        assertEquals("14 min", readableTime(840_000))
        assertEquals("2 h 28 min", readableTime(8_880_000))
        assertEquals("1 h", readableTime(3_600_000))
        // The length of a video agrees with the time on its picture.
        assertEquals("34 s", readableLength(34_900))
        assertEquals("1 min 1 s", readableLength(61_000))
        assertEquals("2 min", readableLength(120_000))
        assertEquals("21 min", readableLength(1_281_000))
        assertEquals("2 h 28 min", readableLength(8_880_000))
    }

    @Test fun `two videos of one page are told apart, and the same one is known again`() {
        // The same film on a later visit: another question after it, another passing key, another size.
        for ((one, again) in listOf("/films/sintel.mp4?key=1" to "/films/sintel.mp4?key=2", "/v/sintel/index.m3u8" to "/v/sintel/index.m3u8?t=9",
            "/hls/f3a9c1e27b/index.m3u8" to "/hls/0d44b7a1c9/index.m3u8", "/s/1735200000/clip.mp4" to "/s/1735999999/clip.mp4", "/a/sintel_720p.mp4" to "/a/sintel_1080p.mp4"))
            assertEquals(one, videoMark("https://a.example$one"), videoMark("https://a.example$again"))
        for ((one, other) in listOf("/films/one.mp4" to "/films/two.mp4", "/v/101/index.m3u8" to "/v/102/index.m3u8", "/episode-1.mp4" to "/episode-2.mp4", "/video123.mp4" to "/video124.mp4"))
            assertTrue(one, videoMark("https://a.example$one") != videoMark("https://a.example$other"))
        val page = "https://a.example/film"
        fun item(address: String) = PlayerActivity.Item(Video("https://a.example$address", "file", page = page), null)
        assertTrue(item("/one.mp4").place != item("/two.mp4").place)
        assertEquals("The start screen and the pictures still go by the page", page, item("/one.mp4").key)
    }

    @Test fun `the start screen keeps where a film was and never the address of the video`() {
        val film = Memory.Film("Sintel", "https://a.example/film", false, 510_000, 888_000)
        Memory.watched(film)
        assertEquals(film, Memory.last)
        Memory.setLength("saved", 5_000)
        Memory.setPosition("saved", 1_000)
        Memory.clear()
        assertNull(Memory.last)
        assertEquals(0L, Memory.position("saved"))
        assertEquals(5_000L, Memory.length("saved"))
    }

    @Test fun `films to continue are in a short list with the last one first`() {
        val films = (1..12).map { Memory.Film("Film $it", "https://a.example/$it", false, 60_000, 600_000) }
        assertEquals(listOf("Film 1"), films.take(11).map(Memory::watched).last().map { it.title })
        Memory.watched(films[4].copy(position = 90_000))
        assertEquals("Film 5" to 90_000L, Memory.last!!.title to Memory.last!!.position)
        assertEquals(10, Memory.films.size)
        Memory.forgetFilm("https://a.example/5")
        assertEquals("Film 11", Memory.last!!.title)
        assertEquals("9 min left", Memory.last!!.left)
        // To the second while it is short: a minute and a half is not "1 min".
        assertEquals("1 min 25 s left", films[0].copy(position = 515_000).left)
    }

    @Test fun `visited pages can be cleared in part and come back`() {
        for (name in listOf("a", "b", "c")) { Memory.visited("https://$name.example/", name); Thread.sleep(3) }
        val gone = Memory.forgetVisits { it.title == "b" }
        assertEquals(listOf("c", "a"), Memory.visits.map { it.title })
        Memory.returnVisits(gone)
        assertEquals(listOf("c", "b", "a"), Memory.visits.map { it.title })
    }

    @Test fun `history is in days as people say them`() {
        val zone = java.time.ZoneId.of("Asia/Kolkata")
        fun at(text: String) = java.time.LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()
        val now = at("2026-12-24T00:30:00")
        assertEquals("Today", History.day(at("2026-12-24T00:10:00"), now, zone))
        assertEquals("Yesterday", History.day(at("2026-12-23T23:50:00"), now, zone))
        assertEquals("Earlier", History.day(at("2026-12-22T23:50:00"), now, zone))
        assertEquals("Earlier", History.day(0, now, zone))
    }

    private fun clip(title: String, folder: String = "Camera", length: Long = 60_000, size: Long = 1_000_000, added: Long = 0) =
        Clip(android.net.Uri.parse("content://media/external/video/media/${title.hashCode()}"), title, folder, length, size, added, 1080, "video/mp4")

    @Test fun `videos on the phone are found and sorted as people expect`() {
        val clips = listOf(clip("Show 10", "Movies", added = 1), clip("Show 2", "Movies", added = 2), clip("Birthday", length = 90_000, added = 3), clip("birds", size = 9_000_000, added = 4), clip("Show 1", "Movies", added = 5))
        fun pick(place: PhoneVideos.Place? = null, typed: String = "", order: PhoneVideos.Order) = PhoneVideos.pick(clips, place, typed, order).map { it.title }
        assertEquals(listOf("Show 1", "Show 2", "Show 10"), pick(typed = "show", order = PhoneVideos.Order.NAME))
        assertEquals(listOf("birds", "Birthday"), pick(typed = " bir", order = PhoneVideos.Order.NEWEST))
        assertEquals("Birthday", pick(order = PhoneVideos.Order.LONGEST).first())
        assertEquals("birds", pick(order = PhoneVideos.Order.LARGEST).first())
        fun placeOf(path: String, chosen: String? = null) = PhoneVideos.placeOf(path, chosen)
        assertEquals(PhoneVideos.Place.CAMERA, placeOf("DCIM/Camera/"))
        assertEquals("A screen recording is not the camera's", PhoneVideos.Place.OTHER, placeOf("DCIM/Screen recordings/"))
        for (path in listOf("Download/Oriel/", "Movies/Oriel/", "Movies/Visor/")) assertEquals(path, PhoneVideos.Place.ORIEL, placeOf(path))
        assertEquals(PhoneVideos.Place.ORIEL, placeOf("Movies/Films/", "Movies/Films"))
        assertEquals(PhoneVideos.Place.DOWNLOAD, placeOf("Download/"))
        assertEquals(PhoneVideos.Place.OTHER, placeOf("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video/"))
        assertEquals("1080p · 1\u00a0MB · Camera", clip("x").describe())
        assertEquals("Holiday_2026", PhoneVideos.title("Holiday_2026.mp4"))
        assertEquals("PXL_20240714_114317262.TS", PhoneVideos.title("PXL_20240714_114317262.TS.mp4"))
        assertEquals("Mr. Bean", PhoneVideos.title("Mr. Bean"))
    }

    @Test fun `a phone video goes by its file name and is found by it`() {
        val filmed = clip(PhoneVideos.title("PXL_20240714_114317262.TS.mp4"))
        assertEquals(filmed.title, filmed.toVideo().title)
        for (typed in listOf("pxl_2024", "114317", ".TS")) assertEquals(listOf(filmed), PhoneVideos.pick(listOf(filmed, clip("Birthday")), null, typed, PhoneVideos.Order.NEWEST))
    }

    @Test fun `the next part is found by name, whatever order the list is in`() {
        val newestFirst = listOf("Show 10", "Another film", "Show 2", "Show 1")
        fun after(one: String) = PhoneVideos.nextPart(one, newestFirst) { it }
        assertEquals(listOf("Show 2", "Show 10", null, null), listOf("Show 1", "Show 2", "Show 10", "Another film").map(::after))
    }

    @Test fun `only the next part of a series starts by itself`() {
        assertEquals(true, PhoneVideos.isSeries("Show S01E02", "show s01e03"))
        assertEquals(true, PhoneVideos.isSeries("Show 1 - Pilot", "Show 2 - The return"))
        assertEquals(false, PhoneVideos.isSeries("Sintel", "Metropolis"))
        assertEquals(false, PhoneVideos.isSeries("Show 1", "Film 1"))
        assertEquals(false, PhoneVideos.isSeries("2012", "1917"))
        assertEquals(false, PhoneVideos.isSeries("VID 20261224 183000", "VID 20261224 183105"))
        assertEquals(false, PhoneVideos.isSeries("Birthday 2025", "Birthday 2026"))
    }

    @Test fun `subtitle files are known by their name`() {
        assertEquals("application/x-subrip", subtitleType("Film.en.SRT"))
        assertEquals("text/vtt", subtitleType("film.vtt"))
        assertNull(subtitleType("film.jpg"))
    }

    @Test fun `websites on the start screen get short letters`() {
        assertEquals("MX", Home.letters("MX Player"))
        assertEquals("Na", Home.letters("Nasa"))
        assertEquals("Archive", Home.siteName("https://www.archive.org/details/x"))
    }

    @Test fun `sites are compared without their first part`() {
        assertEquals("example.com", Network.site("www.example.com"))
        assertEquals("example.co.in", Network.site("video.example.co.in"))
        assertEquals("localhost", Network.site("localhost"))
    }

    @Test fun `the desktop site is remembered for each website, or on for all`() {
        val video = "https://m.youtube.com/watch?v=1"
        val archive = "https://archive.org/details/x"
        fun on() = listOf(video, "https://www.youtube.com/", archive).map(Memory::isDesktop)
        assertEquals(listOf(false, false, false), on())
        Memory.setDesktop(Address.site(video), true)
        assertEquals(listOf(true, true, false), on())
        Memory.setDesktop("youtube.com", false)
        assertEquals(listOf(false, false, false), on())
        // For all websites but one. The switch for all takes back what was chosen for single ones.
        Memory.setDesktop("archive.org", true)
        Memory.allDesktop = true
        assertEquals(listOf(true, true, true), on())
        Memory.setDesktop("archive.org", false)
        assertEquals(listOf(true, true, false), on())
        // The names of websites go with the history, and the choice for all stays.
        Memory.clear()
        assertEquals(listOf(true, true, true), on())
        Memory.allDesktop = false
        assertEquals(listOf(false, false, false), on())
    }

    @Test fun `the theme and the way videos open are remembered, and clearing the history keeps them`() {
        assertEquals(Memory.Theme.SYSTEM to Memory.Start.RESUME, Memory.theme to Memory.start)
        Memory.theme = Memory.Theme.DARK
        Memory.start = Memory.Start.ASK
        Memory.clear()
        assertEquals(Memory.Theme.DARK to Memory.Start.ASK, Memory.theme to Memory.start)
        Memory.theme = Memory.Theme.SYSTEM
        Memory.start = Memory.Start.RESUME
    }

    @Test fun `brightness and volume are remembered until the switch is turned off`() {
        fun levels() = listOf(Memory.brightness, Memory.volume(onHeadphones = false), Memory.volume(onHeadphones = true))
        assertEquals(true, Memory.keepsLevels)
        assertEquals(listOf(-1f, -1f, -1f), levels())
        Memory.brightness = 0.4f
        Memory.setVolume(false, 0.8f)
        Memory.setVolume(true, 0.2f)
        assertEquals(listOf(0.4f, 0.8f, 0.2f), levels())
        Memory.keepsLevels = false
        assertEquals(listOf(-1f, -1f, -1f), levels())
        Memory.keepsLevels = true
    }

    @Test fun `the place of a copy in the gallery outlasts the history, and goes with the saved video`() {
        assertEquals(false, Export.hasCopy("a film"))
        Memory.setCopy("a film", "content://media/external/video/media/7")
        Memory.setPosition("a film", 60_000)
        Memory.clear()
        assertEquals("content://media/external/video/media/7" to 0L, Memory.copy("a film") to Memory.position("a film"))
        Memory.setCopy("a film", null)
        assertNull(Memory.copy("a film"))
    }

    @Test fun `a computer gets the page that is not for phones`() {
        for ((phone, computer) in listOf("https://m.youtube.com/watch?v=m.youtube.com" to "https://youtube.com/watch?v=m.youtube.com", "https://en.m.wikipedia.org/wiki/Film" to "https://en.wikipedia.org/wiki/Film",
            "https://mobile.example.co.uk:8443/a#b" to "https://example.co.uk:8443/a#b")) assertEquals(computer, Address.forComputer(phone))
        for (same in listOf("https://www.youtube.com/watch?v=1", "https://www.mobile.de/", "https://m.me/visor", "https://media.example.com/m.html", "http://192.168.1.5:8080/film", "about:blank")) assertEquals(same, Address.forComputer(same))
    }

    @Test fun `file names are safe on a phone`() {
        assertEquals("A B C.mp4", Export.fileName("A/B:  C", "mp4"))
        assertEquals("Video.mp4", Export.fileName(" ?? ", "mp4"))
        // The ending of the website's own file is not kept in front of the new one.
        assertEquals("Big Buck Bunny.webm", Export.fileName("Big Buck Bunny.webm", "webm"))
        assertEquals("hls.mp4", Export.fileName("hls.M3U8", "mp4"))
        assertEquals("Part 1.5.mp4", Export.fileName("Part 1.5", "mp4"))
        assertEquals("हिन्दी फ़िल्म.webm", Export.fileName("हिन्दी फ़िल्म", "webm"))
    }

    @Test fun `videos are described in plain words`() {
        val stream = Video("https://a.example/x.m3u8", "hls", heights = listOf(1080, 720), languages = listOf("hi", "en"))
        assertEquals("Up to 1080p · Hindi, English", stream.describe())
        assertEquals("MP4 · 120\u00a0MB", Video("https://a.example/x", "file", "video/mp4", 120_400_000).describe())
        assertEquals("MKV", Video("https://a.example/x.mkv?t=1", "file", "application/octet-stream").describe())
        assertEquals("Live", Video("https://a.example/x.m3u8", "hls", live = true).describe())
    }

    @Test fun `a saved video keeps everything a download needs`() {
        val video = Video("https://a.example/x.m3u8", "hls", "t", 5, "Title", "https://a.example/", "r", "o", mapOf("https://a.example" to Session("c=1", "Bearer x"), "https://b.example:8443" to Session("d=2")), "agent", listOf(1080), listOf("hi"),
            rates = listOf(5_000_000), versions = listOf(Version("https://a.example/1.mp4", 1080, 9, "video/mp4")), duration = 60_000, asked = "https://a.example/go", height = 1080, isSilent = true, isPrivate = true)
        assertEquals(video, Video.from(video.toBytes()))
        // As the finder and older versions of Oriel say it.
        val old = Video.from(org.json.JSONObject("""{"url":"https://a.example/x.mp4","kind":"file","cookie":"c=1","asked":"https://b.example/go","askedCookie":"d=2"}"""))
        assertEquals(mapOf("https://a.example" to Session("c=1"), "https://b.example" to Session("d=2")), old.sessions)
    }

    @Test fun `what is saved forgets the sign-in, and a private video also its page`() {
        val video = Video("https://a.example/x.mp4", "file", title = "Film", page = "https://a.example/film", referer = "r", origin = "o", sessions = mapOf("https://a.example" to Session("c=1")), asked = "https://a.example/go", height = 720)
        assertEquals(Video("https://a.example/x.mp4", "file", title = "Film", page = "https://a.example/film", height = 720), video.withoutSecrets())
        assertEquals("", video.copy(isPrivate = true).withoutSecrets().page)
        assertEquals("Session", video.sessions.values.single().toString())
    }

    @Test fun `every quality has its file and its size`() {
        val files = Video("https://a.example/360.mp4", "file", "video/mp4", 30_000_000, versions = listOf(Version("https://b.example/1080.mp4", 1080, 300_000_000), Version("https://a.example/720.mp4", 720, 120_000_000), Version("https://a.example/360.mp4", 360, 30_000_000)))
        assertEquals("https://b.example/1080.mp4" to 300_000_000L, files.inQuality(ORIGINAL).run { url to size })
        assertEquals("https://a.example/720.mp4", files.inQuality(900).url)
        assertEquals("https://a.example/360.mp4", files.inQuality(144).url)
        assertEquals("Up to 1080p · MP4 · 300\u00a0MB", files.describe())
        assertEquals("720p · MP4 · 120\u00a0MB", files.inQuality(720).copy(type = "video/mp4").describe())
        val stream = Video("https://a.example/x.m3u8", "hls", heights = listOf(1080, 720), rates = listOf(8_000_000, 4_000_000), duration = 600_000)
        assertEquals(600_000_000L to 300_000_000L, stream.sizeIn(ORIGINAL) to stream.sizeIn(720))
        assertEquals("Up to 1080p · about 600\u00a0MB", stream.describe())
        assertEquals(0L, stream.copy(duration = 0).sizeIn(ORIGINAL))
        assertEquals(720, Downloads.lowerThan(stream.copy(height = 1080)))
        assertEquals(720, Downloads.lowerThan(stream))
        assertEquals(0, Downloads.lowerThan(stream.copy(height = 720)))
        assertEquals(0, Downloads.lowerThan(Video("https://a.example/x", "file")))
    }

    @Test fun `a sign-in belongs to one website, and a page is named only to its own`() {
        assertEquals("https://a.example", Network.website("https://A.example:443/x?y"))
        assertEquals("http://a.example:8080", Network.website("http://a.example:8080/x"))
        assertNull(Network.website("blob:https://a.example/1"))
        assertEquals("https://a.example/secret?x=1", Network.refererFor("https://a.example/secret?x=1#y", "https://a.example/v.mp4"))
        assertEquals("https://a.example/", Network.refererFor("https://a.example/secret?x=1", "https://b.example/v.mp4"))
        assertEquals("", Network.refererFor("https://a.example/secret", "http://a.example/v.mp4"))
    }

    @Test fun `the speed is said once it is known, and a stop shows`() {
        val pace = Pace()
        pace.add(0, 0, 0f)
        pace.add(1000, 3_000_000, 1f)
        assertNull(pace.describe())
        for (second in 2..10) pace.add(second * 1000L, second * 3_000_000L, second.toFloat())
        assertEquals("3.0\u00a0MB/\u2060s, about 2 min left", pace.describe())
        for (second in 11..20) pace.add(second * 1000L, 30_000_000, 10f)
        assertEquals("waiting for the website", pace.describe())
        // A pause begins anew.
        pace.add(90_000, 30_000_000, 10f)
        assertNull(pace.describe())
    }

    @Test fun `a film on the start screen goes on where its card says, also after a short while`() {
        // 22 of 34 seconds: the card says "12 s left", so Play must not start over.
        assertEquals(22_000L, placeToKeep(22_000, 34_000, isListed = true))
        // What is not on the start screen starts afresh after a quick look.
        assertEquals(0L, placeToKeep(22_000, 600_000, isListed = false))
        assertEquals(40_000L, placeToKeep(40_000, 600_000, isListed = false))
        // As good as finished.
        assertEquals(0L, placeToKeep(580_000, 600_000, isListed = true))
    }

    /** Stands for the phone's gallery, with one film in it that may lie in the bin, or be gone. */
    class Gallery : android.content.ContentProvider() {
        companion object { var trashed: Int? = 0 }
        override fun onCreate() = true
        override fun query(uri: android.net.Uri, columns: Array<String>?, selection: String?, arguments: Array<String>?, order: String?): android.database.Cursor =
            android.database.MatrixCursor(columns!!).apply { trashed?.let { addRow(columns.map { _ -> it }) } }
        override fun getType(uri: android.net.Uri) = null
        override fun insert(uri: android.net.Uri, values: android.content.ContentValues?) = null
        override fun delete(uri: android.net.Uri, selection: String?, arguments: Array<String>?) = 0
        override fun update(uri: android.net.Uri, values: android.content.ContentValues?, selection: String?, arguments: Array<String>?) = 0
    }

    @Test fun `a copy that lies in the gallery's bin is no copy, or deleting would lose the film without asking`() {
        org.robolectric.Robolectric.setupContentProvider(Gallery::class.java, "media")
        Memory.setCopy("a film", "content://media/external/video/media/7")
        Gallery.trashed = 0
        assertEquals(true, Export.hasCopy("a film"))
        Gallery.trashed = 1
        assertEquals(false, Export.hasCopy("a film"))
        Gallery.trashed = null
        assertEquals(false, Export.hasCopy("a film"))
        Memory.setCopy("a film", null)
    }

    @Test fun `a file is called what its website calls it`() {
        val at = "https://a.example/get.php?id=4"
        assertEquals("Annual report.pdf", Export.nameOf("attachment; filename=\"Annual report.pdf\"", at))
        assertEquals("notes.zip", Export.nameOf("attachment; filename=notes.zip", at))
        // The full name, with its own letters, goes before the simple one.
        assertEquals("हिन्दी.pdf", Export.nameOf("attachment; filename=\"x.pdf\"; filename*=UTF-8''%E0%A4%B9%E0%A4%BF%E0%A4%A8%E0%A5%8D%E0%A4%A6%E0%A5%80.pdf", at))
        assertEquals("get.php", Export.nameOf("attachment", at))
        assertEquals("a b", Export.nameOf("attachment; filename=\"a/b\"", at))
    }

    @Test fun `titles lose what the website says about itself, and nothing else`() {
        for ((title, page, clean) in listOf(
            Triple("Sintel - YouTube", "https://m.youtube.com/watch?v=1", "Sintel"),
            Triple("Sintel : Free Download, Borrow, and Streaming : Internet Archive", "https://archive.org/details/sintel", "Sintel"),
            Triple("The Return | Watch Online in HD | MX Player", "https://www.mxplayer.in/x", "The Return"),
            Triple("Watch Newton Full Movie Online Free in HD", "https://a.example/x", "Newton"),
            Triple("Mission: Impossible - Dead Reckoning", "https://a.example/x", "Mission: Impossible - Dead Reckoning"),
            Triple("Watch Dogs", "https://a.example/x", "Watch Dogs"),
            Triple("Tom and Jerry - The Movie", "https://a.example/x", "Tom and Jerry - The Movie"),
            Triple("YouTube", "https://youtube.com/", "YouTube"),
        )) assertEquals(clean, cleanTitle(title, page))
    }

    @Test fun `addresses of devices at home are told from websites`() {
        for (url in listOf("http://192.168.1.1/", "http://10.0.0.5:8096/web", "https://172.20.1.1", "http://169.254.3.4", "http://[fe80::1]/", "http://[fd12::5]:80/", "http://nas/", "http://tv.local:8080", "http://router.home.arpa")) assertEquals(url, true, Address.isAtHome(url))
        for (url in listOf("https://archive.org", "http://8.8.8.8", "http://172.32.0.1", "http://192.169.0.1", "http://localhost:8765", "http://127.0.0.1", "https://fd.example.com", "moz-extension://abc/x.html", "about:blank")) assertEquals(url, false, Address.isAtHome(url))
        assertEquals("192.168.1.1", Home.siteName("http://192.168.1.1/admin"))
        assertEquals("Example", Home.siteName("https://www.example.co.in/"))
    }

    @Test fun `what was saved before a new try does not count as speed`() {
        val pace = Pace()
        for (second in 0..2) pace.add(second * 1000L, 0, 0f)
        // All that was there before is reported at once.
        pace.add(3000, 40_000_000, 40f)
        for (second in 4..6) pace.add(second * 1000L, 40_000_000 + (second - 3) * 1_000_000L, 40f + (second - 3))
        assertEquals("1.0\u00a0MB/\u2060s", pace.describe())
        for (second in 7..10) pace.add(second * 1000L, 40_000_000 + (second - 3) * 1_000_000L, 40f + (second - 3))
        assertEquals("1.0\u00a0MB/\u2060s, about 1 min left", pace.describe())
    }

    @Test fun `a name of the user's own stays with its saved video`() {
        Memory.setName("a film", "Holiday")
        Memory.clear()
        assertEquals("Holiday", Memory.name("a film"))
        Memory.setName("a film", " ")
        assertNull(Memory.name("a film"))
    }

    @Test fun `a link from another app goes to the one browser screen`() {
        val link = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://a.example/x"))
        val entry = org.robolectric.Robolectric.buildActivity(LinkActivity::class.java, link).create().get()
        assertTrue(entry.isFinishing)
        val next = org.robolectric.Shadows.shadowOf(entry).nextStartedActivity
        assertEquals(BrowserActivity::class.java.name to "https://a.example/x", next.component!!.className to next.dataString)
        assertEquals(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP, next.flags)
    }

    @Test fun `a shared text goes on alone, without what else the other app sent`() {
        val shared = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, "https://a.example/y").putExtra("more", "x")
        val entry = org.robolectric.Robolectric.buildActivity(LinkActivity::class.java, shared).create().get()
        val next = org.robolectric.Shadows.shadowOf(entry).nextStartedActivity
        assertEquals("https://a.example/y", next.getStringExtra(android.content.Intent.EXTRA_TEXT))
        assertFalse(next.hasExtra("more"))
    }

    @Test fun `names of files hide nothing and do not turn round`() {
        assertEquals("gpj.exe", Export.nameOf("attachment; filename=\"..\u202Egpj.exe\"", "https://a.example/x"))
        assertEquals("hidden", Export.nameOf("", "https://a.example/.hidden"))
        assertEquals("secret.mp4", Export.fileName(".secret", "mp4"))
    }

    /** Choices are stored by their place in these lists, so a new one is only ever added at the end. */
    @Test fun `saved choices keep their places`() {
        assertEquals("SYSTEM LIGHT DARK", Memory.Theme.entries.joinToString(" ") { it.name })
        assertEquals("RESUME BEGINNING ASK", Memory.Start.entries.joinToString(" ") { it.name })
        assertEquals("NEWEST NAME LONGEST LARGEST", PhoneVideos.Order.entries.joinToString(" ") { it.name })
        assertEquals("NONE LINK SPACE CONNECTION OTHER", Downloads.Trouble.entries.joinToString(" ") { it.name })
    }

    private fun tell(text: String) = Found.receive(org.json.JSONObject(text))

    @Test fun `a picture without sound gets the sound file that can only be meant for it`() {
        fun page(vararg sounds: String): Video {
            tell("""{"event":"page","tab":65,"url":"https://a.example/film${sounds.size}${sounds.joinToString("")}"}""")
            tell("""{"event":"video","tab":65,"url":"https://cdn.a.example/picture.mp4","kind":"file","type":"video/mp4","size":9000000,"isSilent":true,"frames":["0"]}""")
            sounds.forEach { tell("""{"event":"video","tab":65,"url":"$it","kind":"file","type":"audio/mp4","size":800000,"frames":["0"],"cookie":"key=1"}""") }
            return Found.of(65).first { it.url.endsWith("picture.mp4") }
        }
        val paired = page("https://audio.a.example/sound.m4a")
        assertEquals("https://audio.a.example/sound.m4a", paired.sound?.url)
        assertFalse(paired.isSilent)
        assertEquals(9_800_000L, paired.sizeIn(ORIGINAL))
        assertEquals("key=1", paired.sessions["https://audio.a.example"]?.cookie)
        // It is still the same after being handed to the player.
        assertEquals(paired.sound, Video.from(paired.toBytes()).sound)
        // Two that could be meant, or one of another website: a wrong sound would be worse than none.
        assertNull(page("https://audio.a.example/sound.m4a", "https://audio.a.example/other.m4a").sound)
        val alone = page("https://elsewhere.example/music.mp3")
        assertNull(alone.sound)
        assertTrue(alone.isSilent)
        Found.forget(65)
    }

    @Test fun `looking harder tries one thing after another, and each only once`() {
        val search = LookHarder("a.example")
        assertTrue("It is said before protection is switched off", search.unprotectsNext(true) && !search.unprotectsNext(false))
        assertEquals(LookHarder.Step.PROTECTION, search.next(canUnprotect = true, isDesktop = false, player = "https://p.example/e"))
        // The protection still counts as on until the page has loaded again. It is not switched twice.
        assertEquals(LookHarder.Step.DESKTOP, search.next(canUnprotect = true, isDesktop = false, player = null))
        assertEquals(LookHarder.Step.PLAYER, search.next(canUnprotect = false, isDesktop = true, player = "https://p.example/e"))
        assertEquals(LookHarder.Step.EXTRACTOR, search.next(canUnprotect = false, isDesktop = true, player = "https://p.example/e"))
        assertEquals(LookHarder.Step.NONE, search.next(canUnprotect = false, isDesktop = true, player = "https://p.example/e"))
        // What the user had chosen already is not tried and so not put back.
        val chosen = LookHarder("a.example")
        assertEquals(LookHarder.Step.NONE, chosen.next(canUnprotect = false, isDesktop = true, player = null, canAsk = false))
        assertEquals(emptySet<LookHarder.Step>(), chosen.tried)
        tell("""{"event":"page","tab":66,"url":"https://a.example/watch"}""")
        assertNull(Found.player(66))
        tell("""{"event":"player","tab":66,"url":"https://p.example/e/1"}""")
        assertEquals("https://p.example/e/1", Found.player(66))
        Found.forget(66)
    }

    @Test fun `Original stops at what the phone can play, and a larger quality is had by naming it`() {
        fun picture(height: Int, width: Int, size: Long, codec: String = "av01.0.17M") = org.json.JSONObject().put("url", "https://r1.example/v$height").put("protocol", "https").put("ext", "mp4")
            .put("vcodec", codec).put("acodec", "none").put("width", width).put("height", height).put("size", size)
        val sound = org.json.JSONObject().put("url", "https://r1.example/a").put("protocol", "https").put("ext", "webm").put("vcodec", "none").put("acodec", "opus").put("size", 10_000_000)
        fun read(vararg formats: org.json.JSONObject) = (Extractor.read(org.json.JSONObject().put("title", "Song").put("duration", 200).put("formats", org.json.JSONArray(formats.toList() + sound)), "https://youtu.be/1") as Extractor.Answer.Film).video
        // No video chip on the computer that tests, so 8K counts as too large, and 4K never does.
        val film = read(picture(4320, 7680, 911_000_000), picture(2160, 3840, 884_000_000), picture(1080, 1920, 186_000_000))
        assertEquals(listOf(4320, 2160, 1080), film.offered)
        assertEquals(2160, film.most)
        assertEquals("https://r1.example/v2160" to 2160, film.inQuality(ORIGINAL).let { it.url to it.height })
        assertEquals("https://r1.example/v4320", film.inQuality(4320).url)
        assertEquals(894_000_000L to 921_000_000L, film.sizeIn(ORIGINAL) to film.sizeIn(4320))
        assertEquals("Up to 2160p · MP4 · 894\u00a0MB", film.describe())
        assertEquals(2160, Options.savedHeight(film.offered, null, film.usual(ORIGINAL)))
        assertEquals(4320, Options.savedHeight(film.offered, 4320, film.usual(ORIGINAL)))
        assertEquals(2160, Video.from(film.toBytes()).most)
        // An upright 4K video is 3840 lines high and no larger than any other 4K one.
        assertEquals(0, read(picture(3840, 2160, 5), picture(1920, 1080, 3)).most)
        // Where nothing smaller is to be had, the large one stays.
        assertEquals(0, read(picture(4320, 7680, 911_000_000)).most)
    }

    @Test fun `what yt-dlp says becomes one video with the best picture and sound`() {
        assertTrue(java.io.File("requirements.txt").readText().contains("yt-dlp==${Extractor.INCLUDED} --hash=sha256:"))
        fun format(url: String, protocol: String, ext: String, picture: String, sound: String, height: Int = 0, rate: Int = 100, size: Long = 0, manifest: String = "", preference: Int = 0) =
            org.json.JSONObject().put("url", "https://r1.example/$url").put("protocol", protocol).put("ext", ext).put("vcodec", picture).put("acodec", sound)
                .put("height", height).put("tbr", rate).put("size", size).put("manifest", manifest).put("preference", preference)
        fun read(vararg formats: org.json.JSONObject, live: Boolean = false) = Extractor.read(org.json.JSONObject().put("title", "Film").put("duration", 600).put("live", live)
            .put("formats", org.json.JSONArray(formats.toList())), "https://www.youtube.com/watch?v=1")
        // As on YouTube: pictures and sounds in files of their own, a small file with both, and streams.
        val film = (read(
            format("a-low", "https", "webm", "none", "opus", rate = 50), format("a-best", "https", "webm", "none", "opus", rate = 160, size = 12_000_000),
            format("a-surround", "https", "m4a", "none", "ec-3", rate = 384), format("a-other-language", "https", "webm", "none", "opus", rate = 200, preference = -10),
            format("v2160-av1", "https", "mp4", "av01.0.13M", "none", 2160, 9000, 700_000_000), format("v2160-vp9", "https", "webm", "vp09.00.51", "none", 2160, 18000, 1_400_000_000),
            format("v1080", "https", "mp4", "avc1.64002", "none", 1080, 3000, 280_000_000), format("both", "https", "mp4", "avc1.42001", "mp4a.40.2", 360, 400),
            format("s", "m3u8_native", "mp4", "vp09.00.51", "none", 2160, manifest = "https://r1.example/master.m3u8"),
        ) as Extractor.Answer.Film).video
        assertEquals("https://r1.example/v2160-vp9" to "https://r1.example/a-best", film.url to film.sound?.url)
        assertEquals(listOf(2160, 1080), film.offered)
        assertEquals(1_412_000_000L, film.sizeIn(ORIGINAL))
        assertEquals("https://r1.example/v1080", film.inQuality(1080).url)
        assertEquals("video/webm" to 600_000L, film.type to film.duration)
        // One file with both, where nothing apart is better: no joining is needed. No size said: the bit rate tells about it.
        val whole = (read(format("sound", "https", "m4a", "none", "mp4a", rate = 128), format("file", "https", "mp4", "", "", 720, 2000)) as Extractor.Answer.Film).video
        assertEquals(Triple("https://r1.example/file", null, 150_000_000L), Triple(whole.url, whole.sound, whole.size))
        // A stream where it goes higher than any file, and a live one stays one.
        val stream = (read(format("small", "https", "mp4", "avc1", "mp4a", 360), format("s", "m3u8_native", "mp4", "avc1", "mp4a", 1080, 5000, manifest = "https://r1.example/master.m3u8")) as Extractor.Answer.Film).video
        assertEquals("https://r1.example/master.m3u8" to listOf(1080), stream.url to stream.heights)
        assertTrue((read(format("s", "m3u8_native", "mp4", "avc1", "mp4a", 720, manifest = "https://r1.example/live.m3u8"), live = true) as Extractor.Answer.Film).video.live)
        // DASH where it goes higher than HLS, but not for a live stream, and not where a language would be lost.
        fun hls(height: Int, language: String = "") = format("h$height", "m3u8_native", "mp4", "avc1", "mp4a", height, manifest = "https://r1.example/master.m3u8").put("language", language)
        fun dash(height: Int, language: String = "") = format("d$height", "http_dash_segments", "mp4", "avc1", "mp4a", height, manifest = "https://r1.example/film.mpd").put("language", language)
        fun kind(vararg formats: org.json.JSONObject, live: Boolean = false) = (read(*formats, live = live) as Extractor.Answer.Film).video.kind
        assertEquals("dash", kind(hls(720), dash(1080)))
        assertEquals("hls", kind(hls(1080), dash(1080)))
        assertEquals("hls", kind(hls(720), dash(1080), live = true))
        assertEquals("hls", kind(hls(720, "en"), hls(720, "hi"), dash(1080, "en")))
        // A website's subtitles are on the internet, never on the phone.
        val words = org.json.JSONArray().put(org.json.JSONObject().put("url", "file:///data/words.vtt")).put(org.json.JSONObject().put("url", "content://x/words.vtt")).put(org.json.JSONObject().put("url", "https://r1.example/words.vtt"))
        val worded = (Extractor.read(org.json.JSONObject().put("title", "Film").put("duration", 600).put("subtitles", words).put("formats", org.json.JSONArray().put(hls(720))), "https://a.example/") as Extractor.Answer.Film).video
        assertEquals(listOf("https://r1.example/words.vtt"), worded.subtitles.map { it.url })
        assertEquals(Extractor.Answer.Problem("Private video."), Extractor.read(org.json.JSONObject().put("error", "Private video"), "https://youtu.be/1"))
        // The named parts come along, and stay with a saved video.
        val parts = org.json.JSONArray().put(org.json.JSONObject().put("at", 0).put("title", "Intro")).put(org.json.JSONObject().put("at", 90_000).put("title", "The middle"))
        val named = (Extractor.read(org.json.JSONObject().put("title", "Film").put("duration", 600).put("chapters", parts)
            .put("formats", org.json.JSONArray().put(format("both", "https", "mp4", "avc1.42001", "mp4a.40.2", 360, 400))), "https://www.youtube.com/watch?v=1") as Extractor.Answer.Film).video
        assertEquals(listOf(Chapter(0, "Intro"), Chapter(90_000, "The middle")), named.chapters)
        assertEquals(named.chapters, Video.from(named.toBytes()).chapters)
        assertTrue(Services.isYouTubeVideo("https://m.youtube.com/watch?v=1") && Services.isYouTubeVideo("https://youtu.be/1") && !Services.isYouTubeVideo("https://m.youtube.com/") && !Services.isYouTubeVideo("https://a.example/watch"))
        assertTrue(Extractor.isNewer("2027.01.02", Extractor.INCLUDED) && !Extractor.isNewer(Extractor.INCLUDED, Extractor.INCLUDED) && Extractor.isNewer("2026.12.12.1", "2026.12.12"))
        Found.offer(67, "https://www.youtube.com/watch?v=1", film)
        assertEquals(listOf(film), Found.of(67))
        Found.forget(67)
    }

    @Test fun `one file under two spellings of its address is listed once`() {
        fun video(url: String) = tell("""{"event":"video","tab":96,"url":"$url","kind":"file","type":"video/mp4","size":61878609}""")
        tell("""{"event":"page","tab":96,"url":"https://a.example/film"}""")
        video("https://one.example/0/items/Bunny/Content/bunny.mp4")
        video("https://two.example/0/items/Bunny/Content%2Fbunny.mp4")
        assertEquals(1, Found.of(96).size)
    }

    @Test fun `two videos stay two when only their size is the same`() {
        tell("""{"event":"page","tab":61,"url":"https://a.example/clips"}""")
        tell("""{"event":"video","tab":61,"url":"https://a.example/first.mp4","kind":"file","size":3000000}""")
        tell("""{"event":"video","tab":61,"url":"https://a.example/second.mp4","kind":"file","size":3000000}""")
        assertEquals(2, Found.of(61).size)
    }

    @Test fun `the film is offered before the advert and the trailer, whatever came last`() {
        tell("""{"event":"page","tab":62,"url":"https://a.example/film"}""")
        fun stream(name: String, seconds: Int, height: Int, more: String = "") =
            tell("""{"event":"video","tab":62,"url":"https://a.example/$name.m3u8","kind":"hls","duration":${seconds * 1000},"heights":[$height]$more}""")
        stream("film", 7200, 1080)
        stream("trailer", 120, 2160)
        stream("advert", 30, 720)
        assertEquals(listOf("film.m3u8", "trailer.m3u8", "advert.m3u8"), addresses(62))
        // Alike in length, the better picture goes first, and among equals the newest.
        stream("small", 7000, 480)
        stream("next", 7100, 1080)
        assertEquals(listOf("next.m3u8", "film.m3u8", "small.m3u8"), addresses(62).take(3))
        // A live stream has no length, and is nobody's trailer.
        stream("live", 30, 2160, ""","live":true""")
        assertEquals("live.m3u8", addresses(62).first())
    }

    @Test fun `while better qualities are asked for, the video says so`() {
        tell("""{"event":"page","tab":63,"url":"https://a.example/film"}""")
        tell("""{"event":"video","tab":63,"url":"https://a.example/film.mp4","kind":"file","size":9000000}""")
        tell("""{"event":"looking","tab":63,"url":"https://a.example/film.mp4"}""")
        assertEquals(true, Found.isLooking(63, Found.of(63).single()))
        tell("""{"event":"looked","tab":63,"url":"https://a.example/film.mp4"}""")
        assertEquals(false, Found.isLooking(63, Found.of(63).single()))
    }

    @Test fun `with every tab private, no way of opening one gives an ordinary tab`() {
        Memory.set(Memory.Rule.PRIVATE, false)
        assertEquals(listOf(false, true), listOf(Tabs.isPrivate(false), Tabs.isPrivate(true)))
        Memory.set(Memory.Rule.PRIVATE, true)
        try {
            assertEquals(listOf(true, true), listOf(Tabs.isPrivate(false), Tabs.isPrivate(true)))
        } finally { Memory.set(Memory.Rule.PRIVATE, false) }
    }

    private fun addresses(tab: Int) = Found.of(tab).map { it.url.substringAfterLast('/') }

    @Test fun `a page that changes without loading anew leaves its old video behind`() {
        tell("""{"event":"page","tab":21,"url":"https://a.example/film/1"}""")
        tell("""{"event":"video","tab":21,"at":1000,"url":"https://a.example/1.mp4","kind":"file","size":9000000}""")
        tell("""{"event":"page","tab":21,"url":"https://a.example/film/1?t=5","isSame":true}""")
        assertEquals(listOf("1.mp4"), addresses(21))
        tell("""{"event":"video","tab":21,"at":5000,"url":"https://a.example/2.mp4","kind":"file","size":8000000}""")
        tell("""{"event":"page","tab":21,"url":"https://a.example/film/2","since":4800}""")
        assertEquals(listOf("2.mp4"), addresses(21))
        tell("""{"event":"page","tab":21,"url":"https://a.example/#/list","since":9000}""")
        assertEquals(emptyList<String>(), addresses(21))
        // Back to the first one, which the website may not ask for again.
        tell("""{"event":"page","tab":21,"url":"https://a.example/film/1?t=5","since":12000}""")
        assertEquals(listOf("1.mp4"), addresses(21))
    }

    @Test fun `another player in the same frame takes the place of the one before`() {
        tell("""{"event":"page","tab":22,"url":"https://a.example/"}""")
        tell("""{"event":"video","tab":22,"url":"https://b.example/1.m3u8","kind":"hls","frames":[7,4,0]}""")
        tell("""{"event":"video","tab":22,"url":"https://b.example/other.m3u8","kind":"hls","frames":[5,0]}""")
        tell("""{"event":"frame","tab":22,"frame":4}""")
        assertEquals(listOf("other.m3u8"), addresses(22))
    }

    @Test fun `the qualities of a film are one video, also when the page changes between them`() {
        tell("""{"event":"page","tab":23,"url":"https://a.example/"}""")
        tell("""{"event":"video","tab":23,"url":"https://a.example/360.mp4","kind":"file","size":3000000}""")
        tell("""{"event":"video","tab":23,"url":"https://a.example/720.mp4","kind":"file","size":6000000}""")
        tell("""{"event":"about","tab":23,"url":"https://a.example/360.mp4","duration":60000}""")
        tell("""{"event":"versions","tab":23,"url":"https://a.example/360.mp4","versions":[{"url":"https://a.example/720.mp4","height":720,"size":6000000},{"url":"https://a.example/1080.mp4","height":1080,"size":9000000},{"url":"https://a.example/360.mp4","height":360,"size":3000000}]}""")
        tell("""{"event":"video","tab":23,"url":"https://a.example/1080.mp4","kind":"file","size":9000000}""")
        val film = Found.of(23).single()
        assertEquals(listOf(1080, 720, 360) to 60_000L, film.offered to film.duration)
        assertEquals("https://a.example/1080.mp4", film.inQuality(ORIGINAL).url)
        // A second copy, made from the same original.
        tell("""{"event":"video","tab":23,"url":"https://a.example/480.webm","kind":"file","size":4000000}""")
        tell("""{"event":"versions","tab":23,"url":"https://a.example/480.webm","versions":[{"url":"https://a.example/1080.mp4","height":1080,"size":9000000},{"url":"https://a.example/480.webm","height":480,"size":4000000}]}""")
        assertEquals(listOf(1080, 720, 480, 360), Found.of(23).single().offered)
        // The same file under another address keeps what is known about it.
        tell("""{"event":"page","tab":27,"url":"https://a.example/"}""")
        tell("""{"event":"video","tab":27,"url":"https://a.example/a.mp4","kind":"file","size":3000000,"heights":[240]}""")
        tell("""{"event":"video","tab":27,"url":"https://b.example/a.mp4?x=1","kind":"file","size":3000000}""")
        assertEquals(listOf(240), Found.of(27).single().offered)
    }

    @Test fun `a film as a stream and as files is one video, the better of the two`() {
        fun page(tab: Int, stream: String, best: Int, languages: String = "[]"): List<String> {
            tell("""{"event":"page","tab":$tab,"url":"https://a.example/"}""")
            tell("""{"event":"same","tab":$tab,"urls":["https://a.example/x.mpd","https://a.example/x.m3u8","https://a.example/480.webm","https://a.example/1080.webm"]}""")
            tell("""{"event":"video","tab":$tab,"url":"https://a.example/x.mpd","kind":"dash","heights":$stream,"languages":$languages}""")
            tell("""{"event":"video","tab":$tab,"url":"https://a.example/480.webm","kind":"file","size":3000000}""")
            tell("""{"event":"versions","tab":$tab,"url":"https://a.example/480.webm","versions":[{"url":"https://a.example/original.webm","height":$best,"size":90000000},{"url":"https://a.example/480.webm","height":480,"size":3000000}]}""")
            tell("""{"event":"video","tab":$tab,"url":"https://a.example/other.mp4","kind":"file","size":1000000}""")
            return addresses(tab)
        }
        assertEquals(listOf("480.webm", "other.mp4"), page(31, "[1080,480]", 2160))
        assertEquals("https://a.example/original.webm" to listOf(2160, 480), Found.of(31).first().run { inQuality(ORIGINAL).url to offered })
        assertEquals(listOf("x.mpd", "other.mp4"), page(32, "[2160,480]", 1080))
        // Nothing is lost: the stream has the languages, the file the better picture.
        assertEquals(listOf("x.mpd", "480.webm", "other.mp4"), page(33, "[1080]", 2160, "[\"en\",\"hi\"]"))
        assertEquals(listOf("x.mpd", "other.mp4"), page(34, "[1080]", 1080, "[\"en\",\"hi\"]"))
    }

    @Test fun `previews stay out until someone watches one, and a silent film comes last`() {
        tell("""{"event":"page","tab":24,"url":"https://a.example/"}""")
        tell("""{"event":"video","tab":24,"url":"https://a.example/clip.mp4","kind":"file","size":3000000}""")
        tell("""{"event":"about","tab":24,"url":"https://a.example/clip.mp4","duration":9000,"isPreview":true}""")
        assertEquals(emptyList<String>(), addresses(24))
        tell("""{"event":"about","tab":24,"url":"https://a.example/clip.mp4","duration":9000,"isPreview":false}""")
        tell("""{"event":"video","tab":24,"url":"https://a.example/picture.mp4","kind":"file","size":90000000,"isSilent":true}""")
        assertEquals(listOf("clip.mp4", "picture.mp4"), addresses(24))
    }

    @Test fun `what the playlist of one quality says is true for the whole stream`() {
        tell("""{"event":"page","tab":25,"url":"https://a.example/"}""")
        tell("""{"event":"video","tab":25,"url":"https://a.example/master.m3u8","kind":"hls","heights":[1080,720],"rates":[8000000,4000000],"children":["https://a.example/1080.m3u8"],"frames":[0]}""")
        tell("""{"event":"video","tab":25,"url":"https://a.example/1080.m3u8","kind":"hls","duration":600000,"frames":[0]}""")
        tell("""{"event":"session","tab":25,"origin":"https://keys.example","cookie":"k=1","authorization":"Bearer z"}""")
        val stream = Found.of(25).single()
        assertEquals(600_000L to Session("k=1", "Bearer z"), stream.duration to stream.sessions["https://keys.example"])
        assertEquals(Found.Note.NONE, Found.note(25))
        // A stream whose lock is named only in the playlist below.
        tell("""{"event":"video","tab":25,"url":"https://a.example/1080.m3u8","kind":"hls","isProtected":true}""")
        assertEquals(emptyList<String>() to Found.Note.PROTECTED, addresses(25) to Found.note(25))
    }

    @Test fun `a page says why there is nothing to save`() {
        tell("""{"event":"page","tab":26,"url":"https://a.example/"}""")
        assertEquals(Found.Note.NONE, Found.note(26))
        tell("""{"event":"unknown","tab":26}""")
        assertEquals(Found.Note.UNKNOWN, Found.note(26))
        tell("""{"event":"video","tab":26,"url":"https://a.example/x.m3u8","kind":"hls","frames":[3,0]}""")
        assertEquals(Found.Note.NONE, Found.note(26))
        tell("""{"event":"locked","tab":26,"frame":3}""")
        assertEquals(Found.Note.PROTECTED, Found.note(26))
        tell("""{"event":"page","tab":26,"url":"https://a.example/next"}""")
        assertEquals(Found.Note.NONE, Found.note(26))
    }

    @Test fun `the finder's reports become a clean list`() {
        fun report(url: String, kind: String, size: Long = 0, more: String = "") =
            Found.receive(org.json.JSONObject("""{"event":"video","tab":1,"url":"$url","kind":"$kind","size":$size$more}"""))
        Found.receive(org.json.JSONObject("""{"event":"page","tab":1,"url":"https://a.example/first"}"""))
        report("https://a.example/ding.mp4", "file", 9_000)
        report("https://a.example/720.m3u8", "hls")
        report("https://a.example/film.mp4", "file", 90_000_000)
        report("https://a.example/film.mp4?again", "file", 90_000_000)
        report("https://r1.googlevideo.com/videoplayback", "file", 90_000_000)
        report("https://a.example/master.m3u8", "hls", 0, ""","children":["https://a.example/720.m3u8"],"heights":[1080,720]""")
        report("https://a.example/locked.mpd", "dash", 0, ""","isProtected":true""")
        assertEquals(listOf("https://a.example/master.m3u8", "https://a.example/film.mp4?again"), Found.of(1).map { it.url })
        assertEquals(true, Found.hasProtected(1))
        Found.receive(org.json.JSONObject("""{"event":"page","tab":1,"url":"https://a.example/next"}"""))
        assertEquals(0, Found.of(1).size)
        Found.returnTo(1, "https://a.example/first#comments")
        assertEquals(2, Found.of(1).size)
        Found.returnTo(1, "https://a.example/next")
        assertEquals(0, Found.of(1).size)
        assertNull(Found.of(2).firstOrNull())
    }

    @Test fun `a fine step of speed stays on round numbers and within the slowest and fastest`() {
        assertEquals(1.05f, stepSpeed(1f, 1))
        assertEquals("1.1×", speedName(stepSpeed(1f, 2)))
        assertEquals(2f, (1..20).fold(1f) { speed, _ -> stepSpeed(speed, 1) })
        assertEquals(3f, stepSpeed(3f, 1))
        assertEquals(0.25f, stepSpeed(0.25f, -1))
        assertEquals("Normal", speedName(stepSpeed(1.05f, -1)))
    }

    @Test fun `subtitles of a page go with its videos, from their frame or around it, and only from the web`() {
        Found.forget(7)
        fun tell(text: String) = Found.receive(org.json.JSONObject(text))
        tell("""{"event":"video","tab":7,"url":"https://a.example/film.mp4","kind":"file","size":5000000,"frames":[3,0]}""")
        tell("""{"event":"subtitles","tab":7,"frames":[3,0],"at":1,"list":[{"url":"https://a.example/en.vtt","language":"en"},{"url":"file:///data/x","language":"fr"}]}""")
        tell("""{"event":"subtitles","tab":7,"frames":[3,0],"at":2,"list":[{"url":"https://a.example/en.vtt","language":"en","label":"English CC"}]}""")
        tell("""{"event":"subtitles","tab":7,"frames":[9,0],"at":2,"list":[{"url":"https://a.example/other.vtt"}]}""")
        assertEquals(listOf("English CC"), Found.of(7).single().subtitles.map { it.title })
        // Gone with the player that had them.
        tell("""{"event":"frame","tab":7,"frame":3}""")
        assertEquals(0, Found.of(7).size)
        Found.forget(7)
    }

    @Test fun `a video is named after its page's address where that says which it is`() {
        val file = "https://v.example/video-files/7100983/7100983-uhd.mp4"
        assertEquals("Close up shot of a camera", Found.nameInAddress("https://s.example/video/close-up-shot-of-a-camera-7100983/?a=1", file))
        assertEquals(null, Found.nameInAddress("https://s.example/video/close-up-shot-of-a-camera-19023512/", file))
        assertEquals(null, Found.nameInAddress("https://s.example/video/camera-7100983/", file))
        assertEquals(null, Found.nameInAddress("https://s.example/video/7100983/comments", file))
    }

    @Test fun `a page that moved on gives its open video its own name and no earlier picture`() {
        val file = "https://v.example/7100983/7100983-hd.mp4"
        tell("""{"event":"page","tab":92,"url":"https://s.example/search/good/"}""")
        tell("""{"event":"poster","tab":92,"frames":["0"],"url":"https://v.example/55555555/still.jpg"}""")
        tell("""{"event":"video","tab":92,"url":"$file","kind":"file","type":"video/mp4","size":9000000}""")
        assertEquals("https://v.example/55555555/still.jpg", Found.of(92).first().poster)
        assertEquals(null, Found.nameOpen(92, file))
        tell("""{"event":"page","tab":92,"url":"https://s.example/video/a-woman-who-signs-7100983/","isSame":true}""")
        // Also while it is the only video that was found.
        assertEquals("", Found.of(92).first().poster)
        assertEquals("A woman who signs", Found.nameOpen(92, file))
        Found.forget(92)
    }

    @Test fun `of the videos that a page has gathered, the one that its address names comes first`() {
        fun video(id: Int, size: Long) = tell("""{"event":"video","tab":91,"url":"https://v.example/$id/$id-hd.mp4","kind":"file","type":"video/mp4","size":$size}""")
        fun open(address: String) = tell("""{"event":"page","tab":91,"url":"$address","isSame":true}""")
        fun order() = Found.of(91).map { it.url.substringAfterLast('/').substringBefore('-') }
        tell("""{"event":"page","tab":91,"url":"https://s.example/videos/"}""")
        video(7100983, 29_000_000); video(19023512, 236_000_000); video(38609497, 40_000_000)
        assertEquals("No number, the largest first", listOf("19023512", "38609497", "7100983"), order())
        open("https://s.example/video/a-camera-7100983/")
        assertEquals(listOf("7100983", "19023512", "38609497"), order())
        open("https://s.example/video/a-candle-38609497/?autoplay=1")
        assertEquals(listOf("38609497", "19023512", "7100983"), order())
        // A part of another number is not this one, and a year or a page of results is none.
        open("https://s.example/2026/video/902351/")
        assertEquals(listOf("19023512", "38609497", "7100983"), order())
        Found.forget(91)
    }

    // A website of film clips plays the open one short, silent and round, which alone would make it a preview. It then had no card after two seconds.
    @Test fun `a clip that the page's address names is no preview, and the others still are`() {
        val open = "https://cdn.example/video/2026/12/20/397223_large.mp4"
        val other = "https://cdn.example/video/2026/07/12/363550_small.mp4"
        fun video(url: String) = tell("""{"event":"video","tab":95,"url":"$url","kind":"file","type":"video/mp4","size":4000000}""")
        fun preview(url: String) = tell("""{"event":"about","tab":95,"url":"$url","duration":20000,"height":1080,"isPreview":true}""")
        tell("""{"event":"page","tab":95,"url":"https://s.example/videos/beach-drone-397223/"}""")
        video(open); video(other); preview(open); preview(other)
        assertEquals(listOf(open), Found.of(95).map { it.url })
        // On the list of them all, no address says which one is meant.
        tell("""{"event":"page","tab":95,"url":"https://s.example/videos/"}""")
        video(open); preview(open)
        assertEquals(emptyList<Video>(), Found.of(95))
        Found.forget(95)
    }

    @Test fun `what a page's player says of a video's shape is kept`() {
        tell("""{"event":"page","tab":94,"url":"https://s.example/a"}""")
        tell("""{"event":"video","tab":94,"url":"https://v.example/a.mp4","kind":"file","type":"video/mp4","size":1000000}""")
        assertFalse(Found.of(94).single().isTall)
        tell("""{"event":"about","tab":94,"url":"https://v.example/a.mp4","duration":3000,"height":1920,"isTall":true}""")
        assertTrue(Found.of(94).single().isTall)
        Found.forget(94)
    }

    @Test fun `the one picture of a list of videos is given to none of them`() {
        fun video(id: Int) = tell("""{"event":"video","tab":93,"url":"https://v.example/$id/$id-hd.mp4","kind":"file","type":"video/mp4","size":1000000}""")
        tell("""{"event":"page","tab":93,"url":"https://s.example/videos/"}""")
        tell("""{"event":"poster","tab":93,"frames":["0"],"url":"https://s.example/first.jpg"}""")
        video(1)
        assertEquals("One video: the picture is its own", "https://s.example/first.jpg", Found.of(93).single().poster)
        video(2)
        assertEquals(listOf("", ""), Found.of(93).map { it.poster })
        Found.forget(93)
    }
}
