package app.visor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
    @org.junit.Before fun forget() { Memory.clear() }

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

    @Test fun `Visor asks Android for nothing about the phone or its owner, except for the videos that the user wants to watch`() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val asked = app.packageManager.getPackageInfo(app.packageName, android.content.pm.PackageManager.GET_PERMISSIONS).requestedPermissions!!.filter { it.startsWith("android.") && it != "android.permission.READ_EXTERNAL_STORAGE" }
        val allowed = listOf("INTERNET", "ACCESS_NETWORK_STATE", "FOREGROUND_SERVICE", "FOREGROUND_SERVICE_DATA_SYNC", "POST_NOTIFICATIONS", "WAKE_LOCK", "MODIFY_AUDIO_SETTINGS", "REQUEST_INSTALL_PACKAGES", "UPDATE_PACKAGES_WITHOUT_USER_ACTION",
            // Android asks the user before it gives these, and Visor asks Android only under Videos.
            "READ_MEDIA_VIDEO", "READ_MEDIA_VISUAL_USER_SELECTED")
        assertEquals(allowed.map { "android.permission.$it" }.sorted(), asked.distinct().sorted())
    }

    @Test fun `only a guessed address may fall back to a page without encryption`() {
        assertEquals(true, Address.read("old.example").isGuess)
        assertEquals(false, Address.read("https://safe.example").isGuess)
        assertEquals(false, Address.read("two words").isGuess)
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
        fun pick(folder: String? = null, typed: String = "", order: PhoneVideos.Order) = PhoneVideos.pick(clips, folder, typed, order).map { it.title }
        assertEquals(listOf("Show 1", "Show 2", "Show 10"), pick("Movies", order = PhoneVideos.Order.NAME))
        assertEquals(listOf("birds", "Birthday"), pick(typed = " bir", order = PhoneVideos.Order.NEWEST))
        assertEquals("Birthday", pick(order = PhoneVideos.Order.LONGEST).first())
        assertEquals("birds", pick(order = PhoneVideos.Order.LARGEST).first())
        assertEquals(listOf("Movies", "Camera"), PhoneVideos.folders(clips))
        assertEquals("1080p · 1 MB · Camera", clip("x").describe())
        assertEquals("Holiday 2026", PhoneVideos.title("Holiday_2026.mp4"))
        assertEquals("Mr. Bean", PhoneVideos.title("Mr. Bean"))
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

    @Test fun `file names are safe on a phone`() {
        assertEquals("A B C.mp4", Export.fileName("A/B:  C", "mp4"))
        assertEquals("Video.mp4", Export.fileName(" ?? ", "mp4"))
        assertEquals("हिन्दी फ़िल्म.webm", Export.fileName("हिन्दी फ़िल्म", "webm"))
    }

    @Test fun `videos are described in plain words`() {
        val stream = Video("https://a.example/x.m3u8", "hls", heights = listOf(1080, 720), languages = listOf("hi", "en"))
        assertEquals("Up to 1080p · Hindi, English", stream.describe())
        assertEquals("MP4 · 120 MB", Video("https://a.example/x", "file", "video/mp4", 120_400_000).describe())
        assertEquals("MKV", Video("https://a.example/x.mkv?t=1", "file", "application/octet-stream").describe())
        assertEquals("Live", Video("https://a.example/x.m3u8", "hls", live = true).describe())
    }

    @Test fun `a saved video keeps everything a download needs`() {
        val video = Video("https://a.example/x.m3u8", "hls", "t", 5, "Title", "https://a.example/", "r", "o", "c=1", "agent", listOf(1080), listOf("hi"))
        assertEquals(video, Video.from(video.toBytes()))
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
}
