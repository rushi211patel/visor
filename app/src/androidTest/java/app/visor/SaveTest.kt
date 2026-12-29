package app.visor

import android.content.ContentValues
import android.content.Intent
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.system.Os
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * Saves one film of each kind through the whole app and reads what lies on the phone afterwards. The films come from a website on the
 * phone itself, so no run depends on anyone else's. Every file it makes is named "OrielTest" and is deleted again.
 */
class SaveTest {
    private val tools = InstrumentationRegistry.getInstrumentation()
    private val app = tools.targetContext
    private val made = mutableListOf<Uri>()

    private val website = Website { path ->
        val name = path.removePrefix("/")
        val body = when (name) {
            // Subtitles of HLS come as pieces of their own, and its clock may start anew half way.
            "words.m3u8" -> playlist("#EXTINF:4,\nwords-0.vtt\n#EXT-X-DISCONTINUITY\n#EXTINF:4,\nwords-1.vtt\n").toByteArray()
            "words-0.vtt" -> "WEBVTT\n\n00:00:01.000 --> 00:00:03.000\nThe first line\n".toByteArray()
            "words-1.vtt" -> "WEBVTT\n\n00:00:05.000 --> 00:00:06.000\nThe second line\n".toByteArray()
            "broken.m3u8" -> playlist("#EXTINF:4,\nhls-360-0.ts\n#EXT-X-DISCONTINUITY\n#EXTINF:4,\nhls-360-1.ts\n").toByteArray()
            "with-words.m3u8" -> ("#EXTM3U\n#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID=\"s\",NAME=\"English\",LANGUAGE=\"en\",URI=\"words.m3u8\"\n" +
                "#EXT-X-STREAM-INF:BANDWIDTH=45000,RESOLUTION=640x360,SUBTITLES=\"s\"\nbroken.m3u8\n").toByteArray()
            else -> runCatching { tools.context.assets.open(name).use { it.readBytes() } }.getOrNull()
        }
        body?.let {
            Website.Answer(when (name.substringAfterLast('.')) {
                "m3u8" -> "application/vnd.apple.mpegurl"
                "mpd" -> "application/dash+xml"
                "vtt" -> "text/vtt"
                "webm" -> "video/webm"
                "ts" -> "video/mp2t"
                else -> "video/mp4"
            }, it)
        }
    }

    private fun playlist(pieces: String) = "#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXT-X-PLAYLIST-TYPE:VOD\n$pieces#EXT-X-ENDLIST\n"

    /** A download service may only be started by an app that is in front. */
    @Before fun open() {
        app.startActivity(Intent(app, BrowserActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        Thread.sleep(2000)
    }

    @After fun clear() {
        made.forEach { runCatching { app.contentResolver.delete(it, null, null) } }
        tools.runOnMainSync { Downloads.all().forEach { Downloads.remove(it.request.id) } }
    }

    private fun video(name: String, kind: String, type: String = "") =
        Video("${website.address}/$name", kind, type, title = "OrielTest $name", page = website.address)

    /** One track of a file: how many packets, their bytes, and when the first and the last are shown. */
    private class Track(val name: String, val samples: Int, val bytes: Long, val first: Double, val last: Double)

    private class Read(val tracks: List<Track>, val width: Int, val height: Int) {
        operator fun get(name: String) = tracks.single { it.name == name }
        val names get() = tracks.map { it.name }.sorted()
    }

    private fun read(place: Uri): Read {
        val film = MediaExtractor()
        film.setDataSource(app, place, null)
        val formats = (0 until film.trackCount).map(film::getTrackFormat)
        val samples = MutableList(formats.size) { 0 }
        val bytes = MutableList(formats.size) { 0L }
        val first = MutableList(formats.size) { Long.MAX_VALUE }
        val last = MutableList(formats.size) { Long.MIN_VALUE }
        formats.indices.forEach(film::selectTrack)
        while (film.sampleTrackIndex >= 0) {
            val track = film.sampleTrackIndex
            samples[track]++
            bytes[track] += film.sampleSize
            first[track] = minOf(first[track], film.sampleTime)
            last[track] = maxOf(last[track], film.sampleTime)
            film.advance()
        }
        film.release()
        fun kind(format: MediaFormat) = format.getString(MediaFormat.KEY_MIME)!!.substringBefore('/')
        val tracks = formats.mapIndexed { at, format ->
            val language = format.takeIf { kind(it) == "audio" && it.containsKey(MediaFormat.KEY_LANGUAGE) }?.getString(MediaFormat.KEY_LANGUAGE)?.takeIf { it != "und" }
            Track(listOfNotNull(kind(format), language).joinToString(" "), samples[at], bytes[at], first[at] / 1_000_000.0, last[at] / 1_000_000.0)
        }
        val picture = formats.firstOrNull { kind(it) == "video" }
        return Read(tracks, picture?.getInteger(MediaFormat.KEY_WIDTH) ?: 0, picture?.getInteger(MediaFormat.KEY_HEIGHT) ?: 0)
    }

    private fun asset(name: String) = tools.context.assets.open(name).use { it.readBytes() }

    /** What the website's own pieces hold, read by the same phone. Pieces that belong to one track are given in their order. */
    private fun source(vararg pieces: ByteArray): Read {
        val file = File(app.cacheDir, "source").apply { outputStream().use { out -> pieces.forEach(out::write) } }
        return read(Uri.fromFile(file)).also { file.delete() }
    }

    private fun source(vararg names: String) = source(*names.map(::asset).toTypedArray())

    /** A track that a saved file must have, and the one of the website that it was made from. */
    private class Wanted(val name: String, val from: Track,
        /** Pieces of a transport stream are written differently in an MP4, so only the number of their packets stays. */ val isRewritten: Boolean = false)

    private fun save(video: Video): Moving.There {
        var said = ""
        var id = ""
        tools.runOnMainSync {
            id = Downloads.idOf(video, ORIGINAL)
            Downloads.add(video, ORIGINAL) { said = it }
        }
        val end = System.currentTimeMillis() + 60_000
        while (true) {
            var there: Moving.There? = null
            var trouble: String? = null
            tools.runOnMainSync {
                there = Moving.savedAs(id)
                trouble = Memory.unmoved(id) ?: Memory.trouble(id).takeIf { it != Downloads.Trouble.NONE }?.name
            }
            there?.let { found ->
                made += found.place
                Memory.beside(found.place.toString()).forEach { made += Uri.parse(it.url) }
                return found
            }
            assertNull("${video.title} was not saved ($said)", trouble)
            assertTrue("${video.title} was not saved within a minute ($said)", System.currentTimeMillis() < end)
            Thread.sleep(200)
        }
    }

    private fun column(place: Uri, name: String) = app.contentResolver.query(place, arrayOf(name), null, null, null)!!.use { it.moveToFirst(); it.getString(0) }

    private fun compare(file: String, read: Read, wanted: List<Wanted>) {
        assertEquals("the tracks of $file", wanted.map { it.name }.sorted(), read.names)
        for (want in wanted) {
            val got = read[want.name]
            assertEquals("the packets of ${want.name} in $file", want.from.samples, got.samples)
            if (!want.isRewritten) assertEquals("the bytes of ${want.name} in $file", want.from.bytes, got.bytes)
            assertEquals("how long ${want.name} of $file runs", want.from.last - want.from.first, got.last - got.first, 0.05)
        }
        // Picture and sound stay as far apart as they were.
        val (first, started) = read[wanted.first().name].first to wanted.first().from.first
        wanted.forEach { assertEquals("when ${it.name} of $file starts", it.from.first - started, read[it.name].first - first, 0.05) }
    }

    /** Saves [video] and holds the file against the website's: every packet of every track, the picture's size and where it lies. */
    private fun check(video: Video, width: Int, height: Int, vararg wanted: Wanted): Moving.There {
        val there = save(video)
        val file = column(there.place, MediaStore.MediaColumns.DISPLAY_NAME)
        val read = read(there.place)
        compare(file, read, wanted.toList())
        assertEquals("the width of $file", width, read.width)
        assertEquals("the height of $file", height, read.height)
        assertEquals("where $file lies", "Download/Oriel/", column(there.place, MediaStore.MediaColumns.RELATIVE_PATH))
        assertTrue("$file has one ending", file.count { it == '.' } == 1)
        assertEquals("$file is finished", "0", column(there.place, MediaStore.MediaColumns.IS_PENDING))
        return there
    }

    /** Both tracks of one file, as they are. */
    private fun both(read: Read) = arrayOf(Wanted("video", read["video"]), Wanted("audio", read["audio"]))

    private fun words(there: Moving.There) = Memory.beside(there.place.toString()).map { beside ->
        beside.language to app.contentResolver.openInputStream(Uri.parse(beside.url))!!.use { it.readBytes().decodeToString() }
    }

    private fun times(text: String) = Regex("""(\S+) --> (\S+)""").findAll(text).map { it.groupValues[1] to it.groupValues[2] }.toList()

    @Test fun a_plainFiles() {
        check(video("film-360.mp4", "file", "video/mp4"), 640, 360, *both(source("film-360.mp4")))
        check(video("film.webm", "file", "video/webm"), 854, 480, *both(source("film.webm")))
    }

    /** As YouTube has them. */
    @Test fun b_pictureAndSoundApart() {
        val video = video("two-picture.webm", "file", "video/webm").copy(sound = Sound("${website.address}/two-sound.webm", type = "audio/webm"))
        check(video, 854, 480, Wanted("video", source("two-picture.webm")["video"]), Wanted("audio", source("two-sound.webm")["audio"]))
    }

    /**
     * The picture of a transport stream, told by the film that the pieces were cut from: Android's own reader leaves out the last
     * picture of such a stream, so the pieces cannot be counted by it.
     */
    private fun whole(film: String) = Wanted("video", source(film)["video"], true)

    /**
     * The sound of those pieces: Android's reader hands it over in blocks, so its 376 packets of 1024 moments at 48000 a second
     * were counted on a computer.
     */
    private fun sound(name: String) = Wanted(name, Track(name, 376, 0, 0.0, 375 * 1024 / 48000.0), true)

    @Test fun c_hlsWithTwoLanguages() {
        check(video("hls.m3u8", "hls"), 1920, 1080, whole("film-1080.mp4"),
            sound("audio eng"), sound("audio hin"))
    }

    @Test fun d_hlsEncrypted() {
        check(video("aes.m3u8", "hls"), 640, 360, whole("film-360.mp4"), sound("audio"))
    }

    @Test fun e_hlsWithSubtitlesAndABreak() {
        // This picture has no sound of its own.
        val there = check(video("with-words.m3u8", "hls"), 640, 360, whole("film-360.mp4"))
        val (language, text) = words(there).single()
        assertEquals("en", language)
        assertEquals("WEBVTT\n\n00:00:01.000 --> 00:00:03.000\nThe first line\n\n00:00:05.000 --> 00:00:06.000\nThe second line", text.trim())
    }

    /** The beginning and the pieces of one track of the DASH film. */
    private fun track(number: Int, count: Int) = source("dash-$number-init.mp4", *(1..count).map { "dash-$number-$it.m4s" }.toTypedArray())

    @Test fun f_dashInPieces() {
        check(video("dash.mpd", "dash"), 1920, 1080, Wanted("video", track(0, 2)["video"]),
            Wanted("audio eng", track(2, 3).tracks.single()), Wanted("audio hin", track(3, 3).tracks.single()))
    }

    @Test fun g_dashWithOneFileForEachTrackAndSubtitlesInsideMp4() {
        val there = check(video("one.mpd", "dash"), 640, 360, Wanted("video", source("one-picture.mp4")["video"]),
            Wanted("audio eng", source("one-sound.mp4").tracks.single()))
        val (language, text) = words(there).single()
        assertEquals("en", language)
        assertEquals("WEBVTT\n\n00:00:01.000 --> 00:00:03.000\nThe first line\n\n00:00:04.000 --> 00:00:06.000 line:10%\nThe second line,\nin two rows", text.trim())
    }

    /** A private tab's download is a download like any other, and a file in Android's bin does not count as saved. */
    @Test fun h_privateAndTheBin() {
        val video = video("film-720.mp4", "file", "video/mp4").copy(isPrivate = true)
        val there = check(video, 1280, 720, *both(source("film-720.mp4")))
        var id = ""
        var saved: Moving.There? = null
        tools.runOnMainSync { id = Downloads.idOf(video.copy(isPrivate = false), ORIGINAL); saved = Moving.savedAs(id) }
        assertEquals("An ordinary tab knows it is saved", there.place, saved?.place)
        app.contentResolver.update(there.place, ContentValues().apply { put(MediaStore.MediaColumns.IS_TRASHED, 1) }, null, null)
        tools.runOnMainSync { saved = Moving.savedAs(id) }
        assertNull("A file in the bin is not there", saved)
    }

    /**
     * Into a folder of the user's own choice, Android hands over an open file that may not be opened a second time by its path. A
     * file without any rights is the same, so the writer has to do with what it was handed.
     */
    @Test fun j_aFileThatMayNotBeOpenedAgain() {
        fun copy(name: String) = File(app.cacheDir, name).apply { writeBytes(asset(name)) }
        val pieces = Pieces.Gathered(listOf(listOf(Pieces.Source(copy("two-picture.webm"), "v"), Pieces.Source(copy("two-sound.webm"), "a"))), listOf(emptyList()))
        for (format in listOf("mp4", "matroska")) {
            val file = File(app.cacheDir, "handed.$format").apply { delete() }
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE).use { held ->
                Os.fchmod(held.fileDescriptor, 0)
                assertNotNull("Written as $format", Remux.join(pieces, "/proc/self/fd/${held.fd}", format) { true })
                Os.fchmod(held.fileDescriptor, "600".toInt(8))
            }
            val wanted = listOf(Wanted("video", source("two-picture.webm")["video"]), Wanted("audio", source("two-sound.webm")["audio"]))
            compare("handed.$format", read(Uri.fromFile(file)), if (format == "mp4") wanted else wanted.map { Wanted(it.name, it.from, true) })
        }
    }

    @Test fun i_onlyTheSound() {
        val there = save(video("hls.m3u8?sound", "hls"))
        val film = read(there.place)
        val sound = Finish.sound(Clip(there.place, "OrielTest sound", "Oriel", 8000, 100_000, 0, 1080, "video/mp4"))
        made += sound
        compare("the sound alone", read(sound), listOf(Wanted("audio eng", film["audio eng"]), Wanted("audio hin", film["audio hin"])))
        assertEquals("Music/Oriel/", column(sound, MediaStore.MediaColumns.RELATIVE_PATH))
    }
}
