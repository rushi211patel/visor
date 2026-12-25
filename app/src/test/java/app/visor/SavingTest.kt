package app.visor

import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.net.Uri
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Requirements
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.inspector.MetadataRetriever
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.MediaCodecInfoBuilder
import org.robolectric.shadows.ShadowMediaCodecList
import org.robolectric.shadows.ShadowStatFs
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Saves the test films from a small website on this computer with the app's own code, as far as a computer without a video chip can. */
@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SavingTest {
    private class Answer(val status: Int = 200, val type: String = "video/mp4", val body: ByteArray = ByteArray(0), val more: Map<String, String> = emptyMap())
    private class Question(val host: String, val path: String, val headers: Map<String, String>)

    /** It answers under two names, 127.0.0.1 and localhost, which are two websites. */
    private inner class Site : AutoCloseable {
        private val door = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val one = "http://127.0.0.1:${door.localPort}"
        val two = "http://localhost:${door.localPort}"
        val asked = ConcurrentLinkedQueue<Question>()
        @Volatile var answer: (Question) -> Answer? = { null }
        /** While this is closed, every answer stops in its middle. */
        @Volatile var gate = CountDownLatch(0)

        init { thread(isDaemon = true) { try { while (true) { val visitor = door.accept(); thread(isDaemon = true) { try { visitor.use(::serve) } catch (_: Exception) {} } } } catch (_: Exception) {} } }

        private fun serve(visitor: Socket) {
            val input = visitor.getInputStream().bufferedReader()
            val output = visitor.getOutputStream()
            while (true) {
                val path = input.readLine()?.split(' ')?.getOrNull(1) ?: return
                val headers = generateSequence { input.readLine()?.ifEmpty { null } }.associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
                val question = Question(headers["host"].orEmpty().substringBefore(':'), path, headers).also(asked::add)
                val answer = answer(question) ?: file(path) ?: Answer(404)
                val part = Regex("""bytes=(\d+)-(\d*)""").find(headers["range"].orEmpty())?.takeIf { answer.status == 200 }
                val from = part?.groupValues?.get(1)?.toInt() ?: 0
                val to = minOf(part?.groupValues?.get(2)?.toIntOrNull() ?: answer.body.lastIndex, answer.body.lastIndex)
                output.write(buildString {
                    append("HTTP/1.1 ${if (part != null) 206 else answer.status} X\r\nContent-Type: ${answer.type}\r\nContent-Length: ${to - from + 1}\r\n")
                    if (part != null) append("Content-Range: bytes $from-$to/${answer.body.size}\r\n")
                    answer.more.forEach { (name, value) -> append("$name: $value\r\n") }
                    append("\r\n")
                }.toByteArray())
                val half = (to - from + 1) / 2
                output.write(answer.body, from, half)
                output.flush()
                gate.await(20, TimeUnit.SECONDS)
                output.write(answer.body, from + half, to - from + 1 - half)
                output.flush()
            }
        }

        private fun file(path: String): Answer? = File("../tests/media/${path.substringAfterLast('/').substringBefore('?')}").takeIf { path.startsWith("/media/") && it.isFile }?.let {
            Answer(type = when (it.extension) { "m3u8" -> "application/vnd.apple.mpegurl"; "mpd" -> "application/dash+xml"; "ts" -> "video/mp2t"; "webm" -> "video/webm"; else -> "video/mp4" }, body = it.readBytes())
        }

        override fun close() = door.close()
    }

    private val site = Site()
    private val main get() = shadowOf(Looper.getMainLooper())

    private fun decoder(name: String, type: String, setUp: MediaCodecInfoBuilder.CodecCapabilitiesBuilder.() -> Unit) = ShadowMediaCodecList.addCodec(MediaCodecInfoBuilder.newBuilder().setName(name).setCapabilities(
        MediaCodecInfoBuilder.CodecCapabilitiesBuilder.newBuilder().setMediaFormat(MediaFormat().apply { setString(MediaFormat.KEY_MIME, type) }).apply(setUp).build()).build())

    @Before fun start() {
        val level = MediaCodecInfo.CodecProfileLevel().apply { profile = MediaCodecInfo.CodecProfileLevel.AVCProfileHigh; level = MediaCodecInfo.CodecProfileLevel.AVCLevel52 }
        decoder("test.avc", "video/avc") { setProfileLevels(arrayOf(level)); setColorFormats(intArrayOf(MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)) }
        decoder("test.aac", "audio/mp4a-latm") { setProfileLevels(arrayOf(MediaCodecInfo.CodecProfileLevel().apply { profile = MediaCodecInfo.CodecProfileLevel.AACObjectLC })) }
        room(64_000_000_000)
        Downloads.manager.requirements = Requirements(0)
        Downloads.manager.resumeDownloads()
        waitFor("a start") { Downloads.manager.isInitialized }
    }

    @After fun stop() {
        Downloads.all().forEach { Downloads.manager.removeDownload(it.request.id) }
        waitFor("an empty list") { Downloads.all().isEmpty() && Downloads.manager.isIdle }
        site.close()
    }

    /** How much is free on this phone. */
    private fun room(bytes: Long) = ShadowStatFs.registerStats(RuntimeEnvironment.getApplication().filesDir, (100_000_000_000 / 4096).toInt(), (bytes / 4096).toInt(), (bytes / 4096).toInt())

    private fun waitFor(what: String, isDone: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!isDone()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Not in time: $what. ${Downloads.all().map { "${it.state} ${it.percentDownloaded}% ${Memory.trouble(it.request.id)}" }}")
            // The clock of this pretended phone stands still unless it is moved.
            main.idleFor(java.time.Duration.ofMillis(10))
            // The service has no phone to run on here, so what it was asked for is handed over.
            generateSequence { shadowOf(RuntimeEnvironment.getApplication()).nextStartedService }.forEach { wish ->
                val id = wish.getStringExtra(DownloadService.KEY_CONTENT_ID)
                when (wish.action) {
                    DownloadService.ACTION_ADD_DOWNLOAD -> Downloads.manager.addDownload(androidx.core.content.IntentCompat.getParcelableExtra(wish, DownloadService.KEY_DOWNLOAD_REQUEST, DownloadRequest::class.java)!!,
                        wish.getIntExtra(DownloadService.KEY_STOP_REASON, Download.STOP_REASON_NONE))
                    DownloadService.ACTION_REMOVE_DOWNLOAD -> Downloads.manager.removeDownload(id!!)
                    DownloadService.ACTION_SET_STOP_REASON -> Downloads.manager.setStopReason(id, wish.getIntExtra(DownloadService.KEY_STOP_REASON, 0))
                }
            }
            Thread.sleep(5)
        }
    }

    private fun save(video: Video, height: Int = ORIGINAL, languages: Set<String> = emptySet()): String {
        var said = ""
        Downloads.add(video, height, languages) { said = it }
        waitFor("an answer") { said.isNotEmpty() }
        return said
    }

    private fun saved(video: Video, height: Int = ORIGINAL, languages: Set<String> = emptySet()): Download {
        val before = Downloads.all().map { it.request.id }
        assertEquals(if (video.isPrivate) SAVING_PRIVATE else SAVING, save(video, height, languages))
        waitFor("${video.url} to be saved") { Downloads.all().any { it.request.id !in before && it.state == Download.STATE_COMPLETED } }
        return Downloads.all().first { it.request.id !in before }
    }

    /** The only download, once it has failed. The list knows that a moment before the reason is known, so this waits for both. */
    private fun failed(): Download {
        waitFor("it to fail") { Downloads.all().singleOrNull()?.run { state == Download.STATE_FAILED && Memory.trouble(request.id) != Downloads.Trouble.NONE } == true }
        return Downloads.all().single()
    }

    private fun stream(name: String, kind: String) = Video("${site.one}/media/$name", kind, title = "Test film", page = "${site.one}/film", heights = listOf(1080, 720, 360), languages = listOf("eng", "hin"))

    /** What is in a saved video, read without any website. */
    private fun formats(download: Download): List<Format> {
        val sources = DefaultMediaSourceFactory(RuntimeEnvironment.getApplication()).setDataSourceFactory(Downloads.source(Video.from(download.request.data)).setUpstreamDataSourceFactory(null))
        return MetadataRetriever.Builder(RuntimeEnvironment.getApplication(), download.request.toMediaItem()).setMediaSourceFactory(sources).build().use { reader ->
            val groups = reader.retrieveTrackGroups()
            waitFor("its tracks") { groups.isDone }
            groups.get().let { list -> (0 until list.length).flatMap { index -> list[index].let { group -> List(group.length) { group.getFormat(it) } } } }
        }
    }

    private fun check(download: Download, height: Int, languages: Set<String>) {
        val formats = formats(download)
        assertEquals(setOf(height), formats.filter { it.height > 0 }.map { it.height }.toSet())
        assertEquals(languages, formats.filter { it.sampleMimeType.orEmpty().startsWith("audio") || it.channelCount > 0 }.mapNotNull { it.language }.toSet())
        assertEquals(height, Video.from(download.request.data).height)
    }

    @Test fun `streams with separate sound are saved in the best quality with every language`() {
        check(saved(stream("hls.m3u8", "hls")), 1080, setOf("en", "hi"))
        assertTrue(site.asked.none { "720" in it.path && it.path.endsWith(".ts") })
        check(saved(stream("dash.mpd", "dash").copy(heights = listOf(1080, 360))), 1080, setOf("en", "hi"))
        // Nothing is asked for again to play it.
        val count = site.asked.size
        Downloads.all().forEach(::formats)
        assertEquals(count, site.asked.size)
    }

    @Test fun `a lower quality and one language when that was picked`() = check(saved(stream("hls.m3u8", "hls"), 720, setOf("Hindi")), 720, setOf("hi"))

    @Test fun `an ordinary encrypted stream is saved with its key`() {
        val download = saved(stream("aes.m3u8", "hls").copy(heights = emptyList(), languages = emptyList()))
        assertEquals(setOf(360), formats(download).map { it.height }.filter { it > 0 }.toSet())
    }

    @Test fun `the copy for the phone has the original picture and sound, and two at once do not mix`() {
        val hls = saved(stream("hls.m3u8", "hls"))
        val dash = saved(stream("dash.mpd", "dash").copy(title = "Second film"))
        val answers = mutableListOf<String>()
        // The gallery of this computer takes files but keeps no list, so the finished file is caught on its way.
        val folder = File("build/copies").apply { mkdirs() }
        val files = shadowOf(RuntimeEnvironment.getApplication().contentResolver)
        val outputs = listOf("hls", "dash").map { File(folder, "$it.mp4") }
        outputs.forEachIndexed { index, file -> files.registerOutputStream(Uri.parse("content://media/external/video/media/${index + 1}"), file.outputStream()) }
        Export.toPhone(hls.request, "hin", hls.bytesDownloaded, {}) { answers += it }
        Export.toPhone(dash.request, "eng", dash.bytesDownloaded, {}) { answers += it }
        waitFor("both copies: $answers") { answers.size == 2 }
        println("Copies: $answers, ${outputs.map { it.length() }}")
        assertEquals(listOf("Saved in the Movies folder", "Saved in the Movies folder"), answers)
        // Either one can be ready first, and gets the first place in the gallery.
        val languages = outputs.map { file -> MetadataRetriever.Builder(RuntimeEnvironment.getApplication(), androidx.media3.common.MediaItem.fromUri(Uri.fromFile(file))).build().use { reader ->
            val groups = reader.retrieveTrackGroups()
            waitFor("what is in ${file.name}") { groups.isDone }
            val formats = groups.get().let { list -> List(list.length) { list[it].getFormat(0) } }
            assertEquals(setOf(1920 to 1080, -1 to -1), formats.map { it.width to it.height }.toSet())
            formats.single { it.sampleMimeType == "audio/mp4a-latm" }.language
        } }
        assertEquals(setOf("hi", "en"), languages.toSet())
    }

    @Test fun `the same video is saved once, and only its own size of room is needed`() {
        val video = Video("${site.one}/media/film-1080.mp4", "file", "video/mp4", 141_729, "Film", "${site.one}/film")
        assertFalse(Downloads.isHeld(video, ORIGINAL))
        saved(video)
        assertEquals("This video is already saved.", save(video))
        assertTrue("So no mobile data is asked about for it", Downloads.isHeld(video, ORIGINAL))
        val stream = stream("hls.m3u8", "hls")
        saved(stream)
        assertEquals("This video is already saved.", save(stream))
        assertEquals("There is not enough free space for 90.0 GB.", save(video.copy(url = "${site.one}/large.mp4", size = 90_000_000_000)))
        assertEquals("There is not enough free space for 90.0 GB.", save(stream.copy(url = "${site.one}/large.m3u8", rates = listOf(100_000_000), duration = 7_200_000)))
        assertEquals("This video is protected, so it plays only on its own page.", save(video.copy(url = "x", isProtected = true)))
    }

    @Test fun `the best file is saved, and nothing of the sign-in stays`() {
        val video = Video("${site.one}/media/film-360.mp4", "file", "video/mp4", 102_258, "Film", "${site.one}/secret", referer = "${site.one}/secret", sessions = mapOf(site.one to Session("id=7", "Bearer z")), isPrivate = true,
            versions = listOf(Version("${site.one}/media/film-1080.mp4", 1080, 141_729, "video/mp4"), Version("${site.one}/media/film-360.mp4", 360, 102_258, "video/mp4")))
        val download = saved(video)
        val bytes = DataSourceInputStream(Downloads.source(video).setUpstreamDataSourceFactory(null).createDataSource(), DataSpec.Builder().setUri(download.request.uri).setKey(download.request.customCacheKey).build()).use { it.readBytes() }
        assertArrayEquals(File("../tests/media/film-1080.mp4").readBytes(), bytes)
        assertEquals("id=7", site.asked.last().headers["cookie"])
        waitFor("the sign-in to be gone") { Video.from(Downloads.find(download.request.id)!!.request.data).sessions.isEmpty() }
        val kept = String(Downloads.find(download.request.id)!!.request.data)
        for (secret in listOf("id=7", "Bearer", "/secret")) assertTrue(kept, secret !in kept)
        assertTrue("/" !in download.request.id && "film" !in download.request.id)
    }

    @Test fun `an expired link is renewed, or says so, and a fresh one goes on in its place`() {
        val film = File("../tests/media/film-720.mp4").readBytes()
        var token = 1
        site.answer = { question ->
            when {
                question.path == "/get" -> Answer(302, more = mapOf("Location" to "/v.mp4?token=$token"))
                question.path.startsWith("/v.mp4") -> if (question.path.endsWith("token=$token")) Answer(body = film) else Answer(403)
                else -> null
            }
        }
        val video = Video("${site.one}/v.mp4?token=1", "file", "video/mp4", film.size.toLong(), "Film", "${site.one}/film", asked = "${site.one}/get")
        token = 2
        val renewed = saved(video)
        assertEquals(film.size.toLong(), renewed.bytesDownloaded)
        Downloads.remove(renewed.request.id)
        waitFor("it to be gone") { Downloads.all().isEmpty() }

        // Without the address that led to it, only the page can give a new one.
        Downloads.manager.minRetryCount = 0
        save(video.copy(asked = ""))
        val failed = failed()
        assertEquals(Downloads.Trouble.LINK, Memory.trouble(failed.request.id))
        assertEquals(SAVING, save(video.copy(url = "${site.one}/v.mp4?token=2", asked = "")))
        waitFor("it to be saved") { Downloads.all().singleOrNull()?.state == Download.STATE_COMPLETED }
        assertEquals(failed.request.id, Downloads.all().single().request.id)
        Downloads.manager.minRetryCount = 5
    }

    @Test fun `what got no answer goes on by itself once the internet is back`() {
        Downloads.manager.minRetryCount = 0
        var isDown = true
        site.answer = { if (isDown && "hls-1080-1.ts" in it.path) Answer(500) else null }
        save(stream("hls.m3u8", "hls"))
        failed()
        isDown = false
        Downloads.retryAfterConnection()
        waitFor("it to be saved") { Downloads.all().singleOrNull()?.state == Download.STATE_COMPLETED }
        Downloads.manager.minRetryCount = 5
    }

    @Test fun `a lower quality is saved only after someone asked for it`() {
        Downloads.manager.minRetryCount = 0
        site.answer = { if ("hls-1080-1.ts" in it.path) Answer(500) else null }
        save(stream("hls.m3u8", "hls"))
        val failed = failed()
        assertEquals(Downloads.Trouble.CONNECTION, Memory.trouble(failed.request.id))
        assertTrue(site.asked.none { "720" in it.path && it.path.endsWith(".ts") })
        var said = ""
        Downloads.saveLower(failed) { said = it }
        waitFor("the lower one") { said == SAVING && Downloads.all().singleOrNull()?.state == Download.STATE_COMPLETED }
        check(Downloads.all().single(), 720, setOf("en", "hi"))
        Downloads.manager.minRetryCount = 5
    }

    @Test fun `saving stops before the phone is full, and goes on when there is room`() {
        val film = ByteArray(24 shl 20) { it.toByte() }
        site.answer = { if (it.path == "/large.mp4") Answer(body = film) else null }
        val video = Video("${site.one}/large.mp4", "file", "video/mp4", 0, "Film", "${site.one}/film")
        room(100_000_000)
        // However fast this computer is, the file cannot be complete before Visor has looked at the room that is left.
        site.gate = CountDownLatch(1)
        save(video)
        waitFor("it to stop") { Downloads.all().singleOrNull()?.run { state == Download.STATE_STOPPED && stopReason == NO_SPACE } == true }
        site.gate.countDown()
        room(64_000_000_000)
        Downloads.continueUnfinished()
        waitFor("it to be saved") { Downloads.all().single().state == Download.STATE_COMPLETED }
        assertEquals(film.size.toLong(), Downloads.all().single().bytesDownloaded)
    }

    /** Bytes that no film from another [seed] shares a stretch with. */
    private fun noise(seed: Long, size: Int = 600_000) = ByteArray(size).also(java.util.Random(seed)::nextBytes)

    private fun bytes(download: Download) = DataSourceInputStream(Downloads.source(Video.from(download.request.data)).setUpstreamDataSourceFactory(null).createDataSource(),
        DataSpec.Builder().setUri(download.request.uri).setKey(download.request.customCacheKey).build()).use { it.readBytes() }

    /** A download of [video] that the user paused half way. */
    private fun pausedHalfWay(video: Video): Download {
        site.gate = CountDownLatch(1)
        assertEquals(SAVING, save(video))
        waitFor("a part of it") { Downloads.all().any { it.request.uri == Uri.parse(video.url) && it.bytesDownloaded > 0 } }
        val id = Downloads.all().first { it.request.uri == Uri.parse(video.url) }.request.id
        Downloads.pause(id)
        waitFor("the pause to be heard") { Downloads.manager.currentDownloads.any { it.request.id == id && it.stopReason == PAUSED_BY_USER } }
        site.gate.countDown()
        site.gate = CountDownLatch(0)
        waitFor("it to stop") { Downloads.manager.isIdle }
        return Downloads.all().first { it.request.id == id }
    }

    @Test fun `a full phone does not take over a download that the user paused`() {
        site.answer = { when (it.path) { "/paused.mp4" -> Answer(body = noise(1)); "/running.mp4" -> Answer(body = noise(2)); else -> null } }
        val paused = pausedHalfWay(Video("${site.one}/paused.mp4", "file", "video/mp4", 600_000, "Paused", "${site.one}/one"))
        room(100_000_000)
        site.gate = CountDownLatch(1)
        // Without a size, nothing speaks against starting it, and the phone is found to be full while it runs.
        save(Video("${site.one}/running.mp4", "file", "video/mp4", 0, "Running", "${site.one}/two"))
        fun of(name: String) = Downloads.all().firstOrNull { name in it.request.uri.toString() }
        waitFor("the running one to stop") { of("running")?.run { state == Download.STATE_STOPPED && stopReason == NO_SPACE } == true }
        assertEquals(PAUSED_BY_USER, of("paused")!!.stopReason)
        site.gate.countDown()
        room(64_000_000_000)
        Downloads.continueUnfinished()
        waitFor("the running one to be saved") { of("running")?.state == Download.STATE_COMPLETED }
        assertEquals(Download.STATE_STOPPED, of("paused")!!.state)
        assertEquals(paused.bytesDownloaded, of("paused")!!.bytesDownloaded)
    }

    @Test fun `a paused download never goes on with another film of the same size`() {
        val (first, second) = noise(3) to noise(4)
        site.answer = { when (it.path) { "/one/film.mp4" -> Answer(body = first); "/two/film.mp4" -> Answer(body = second); else -> null } }
        val video = Video("${site.one}/one/film.mp4", "file", "video/mp4", first.size.toLong(), "Film", "${site.one}/films")
        val old = pausedHalfWay(video)
        // Under another name it is another video altogether, with a download of its own.
        assertNull(Downloads.known(video.copy(url = "${site.one}/two/trailer.mp4")))
        // Under the same name it looks like a fresh link, so what the website hands over decides.
        assertEquals(SAVING, save(video.copy(url = "${site.one}/two/film.mp4")))
        waitFor("it to be saved") { Downloads.all().singleOrNull()?.state == Download.STATE_COMPLETED }
        assertEquals(old.request.id, Downloads.all().single().request.id)
        assertArrayEquals(second, bytes(Downloads.all().single()))
    }

    @Test fun `a document that arrives short is not called saved`() {
        fun save(announced: Int, sent: Int, packed: Boolean = false): String {
            val response = org.mozilla.geckoview.WebResponse.Builder("https://a.example/paper.pdf").addHeader("Content-Length", "$announced")
                .apply { if (packed) addHeader("Content-Encoding", "gzip") }.body(java.io.ByteArrayInputStream(ByteArray(sent))).build()
            var said = ""
            Export.save(response) { said = it }
            waitFor("an answer") { said.isNotEmpty() }
            return said
        }
        var placed: Uri? = null
        fun saveAt(sent: Int): String {
            var said = ""
            placed = null
            val response = org.mozilla.geckoview.WebResponse.Builder("https://a.example/paper.pdf").addHeader("Content-Length", "10").body(java.io.ByteArrayInputStream(ByteArray(sent))).build()
            Export.save(response, { placed = it }) { said = it }
            waitFor("an answer") { said.isNotEmpty() }
            return said
        }
        // Where it is, for "Open", and nothing when it did not arrive.
        saveAt(10)
        assertTrue(placed != null)
        saveAt(4)
        assertEquals(null, placed)
        assertEquals("Saved in the Download folder", save(10, 10))
        assertEquals("The website did not send all of the file. Try again.", save(10, 4))
        // The length of a packed answer is that of the parcel, so it says nothing about the file.
        assertEquals("Saved in the Download folder", save(10, 40, packed = true))
    }

    @Test fun `a sign-in that was left behind goes at the next start`() {
        val video = Video("${site.one}/done.mp4", "file", title = "Film", referer = "${site.one}/secret", sessions = mapOf(site.one to Session("id=7")))
        val request = DownloadRequest.Builder("left-behind", Uri.parse(video.url)).setData(video.toBytes()).build()
        (Downloads.manager.downloadIndex as androidx.media3.exoplayer.offline.WritableDownloadIndex).putDownload(Download(request, Download.STATE_COMPLETED, 0, 0, 10, 0, 0))
        Downloads.continueUnfinished()
        waitFor("the sign-in to be gone") { Video.from(Downloads.find("left-behind")!!.request.data).sessions.isEmpty() }
        val kept = String(Downloads.find("left-behind")!!.request.data)
        for (secret in listOf("id=7", "/secret")) assertTrue(kept, secret !in kept)
    }

    // The list of saved videos

    /** A video that is on the phone already. */
    private fun onPhone(id: String, isPrivate: Boolean = false): Download {
        val video = Video("${site.one}/$id.mp4", "file", title = id, isPrivate = isPrivate)
        val request = DownloadRequest.Builder(id, Uri.parse(video.url)).setData(video.toBytes()).build()
        return Download(request, Download.STATE_COMPLETED, 0, 0, 10, 0, 0).also((Downloads.manager.downloadIndex as androidx.media3.exoplayer.offline.WritableDownloadIndex)::putDownload)
    }

    private fun screenWithList(): Pair<androidx.activity.ComponentActivity, androidx.recyclerview.widget.RecyclerView> {
        val activity = org.robolectric.Robolectric.buildActivity(androidx.activity.ComponentActivity::class.java).also { it.get().setTheme(R.style.Theme_Visor) }.setup().get()
        return activity to androidx.recyclerview.widget.RecyclerView(activity).also(activity::setContentView)
    }

    /** What a screen reader would say about the cards and rows, from the top. */
    private fun androidx.recyclerview.widget.RecyclerView.rows() = (0 until childCount).map { getChildAt(it) }.sortedBy { it.top }.mapNotNull {
        it.contentDescription?.toString() ?: it.findViewById<android.widget.TextView>(R.id.title)?.let { title -> "${title.text}: ${it.findViewById<android.widget.TextView>(R.id.detail)?.text ?: ""}" }
    }

    @Test fun `the list is read again only when something changed, and follows what is unfinished`() {
        onPhone("first")
        val (activity, list) = screenWithList()
        val saved = Saved(list, activity, {}) { _, _, _ -> }
        saved.start()
        waitFor("the first video") { list.rows().any { it.startsWith("Play first") } }
        // Nobody is told of this change, so a list that waits to be told does not notice it.
        Memory.setName("first", "renamed")
        main.idleFor(java.time.Duration.ofSeconds(10))
        assertTrue(list.rows().toString(), list.rows().any { it.startsWith("Play first") })
        // A new download is something it is told of.
        Downloads.manager.addDownload(DownloadRequest.Builder("second", Uri.parse("${site.one}/second.mp4")).setData(Video("${site.one}/second.mp4", "file", title = "second").toBytes()).build(), PAUSED_BY_USER)
        waitFor("the new one and the new name") { list.rows().any { it.startsWith("second: Paused") } && list.rows().any { it.startsWith("Play renamed") } }
        // While something is unfinished, its card is looked at every second.
        Memory.setName("second", "waiting")
        // The list works out what changed on a thread of its own, so it is waited for.
        waitFor("the card to be looked at again") { list.rows().any { it.startsWith("waiting: Paused") } }
        saved.stop()
    }

    @Test fun `a video saved from a private tab is named so and stays off the start screen`() {
        val ordinary = onPhone("ordinary")
        onPhone("secret", isPrivate = true)
        // As an earlier version left them.
        for (name in listOf("secret", "ordinary")) Memory.watched(Memory.Film(name, name, true, 20_000, 60_000))
        val (activity, list) = screenWithList()
        val saved = Saved(list, activity, {}) { _, _, _ -> }
        saved.start()
        waitFor("both videos") { list.rows().size >= 2 && list.rows().any { it.startsWith("Play secret, Private · ") } }
        assertTrue(list.rows().toString(), list.rows().none { it.startsWith("Play ordinary, Private") })
        assertEquals(listOf("ordinary"), Memory.films.map { it.key })
        // From the list, next and previous go through everything. From "Continue watching", which is on the start screen, not to private ones.
        saved.play(ordinary)
        assertEquals(setOf("ordinary", "secret"), PlayerActivity.last!!.list.map { it.key }.toSet())
        saved.play(ordinary, continues = true)
        assertEquals(listOf("ordinary"), PlayerActivity.last!!.list.map { it.key })
        saved.stop()
    }

    @Test fun `a saved private video keeps its place and stays off the start screen`() {
        // A minute of silence, so that there is a place worth keeping. The player goes by what is in a file, not by its name.
        val sound = ByteArray(60 * 8000) { 128.toByte() }
        val head = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN).put("RIFF".toByteArray()).putInt(36 + sound.size).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(8000).putInt(8000).putShort(1).putShort(8).put("data".toByteArray()).putInt(sound.size)
        val minute = head.array() + sound
        site.answer = { Answer(body = minute) }
        fun watch(name: String, isPrivate: Boolean) {
            val video = Video("${site.one}/$name.mp4", "file", "video/mp4", title = name, page = "https://a.example/", isPrivate = isPrivate)
            val request = DownloadRequest.Builder(name, Uri.parse(video.url)).setData(video.toBytes()).build()
            PlayerActivity.open(org.robolectric.Robolectric.buildActivity(androidx.activity.ComponentActivity::class.java).get(), PlayerActivity.Item(video, request))
            val screen = org.robolectric.Robolectric.buildActivity(PlayerActivity::class.java).setup()
            val length = screen.get().findViewById<android.widget.TextView>(R.id.duration)
            waitFor("the film to be read") { length.text.toString() == "1:00" }
            // The viewer is half a minute in. On this pretended phone a playing film is over at once, so the place is set.
            val player = PlayerActivity::class.java.getDeclaredField("player").apply { isAccessible = true }.get(screen.get()) as androidx.media3.common.Player
            player.pause()
            player.seekTo(30_000)
            screen.pause()
            // The screen behind is drawn again before this one stops, so the place has to be kept by now.
            assertEquals("The place is kept on leaving", 30_000L, Memory.position(name))
            screen.stop().destroy()
        }
        watch("secret", true)
        watch("ordinary", false)
        assertEquals(listOf("ordinary"), Memory.films.map { it.key })
        assertEquals("The place is kept", 30_000L, Memory.position("secret"))
        assertEquals(60_000L, Memory.length("secret"))
    }

    @Test fun `the card says how far saving is, and a tap then saves nothing twice`() {
        val activity = org.robolectric.Robolectric.buildActivity(androidx.activity.ComponentActivity::class.java).also { it.get().setTheme(R.style.Theme_Visor) }.setup().get()
        val frame = android.widget.FrameLayout(activity).apply { setBackgroundResource(R.drawable.pill_white_save) }
        val words = android.widget.TextView(activity).also(frame::addView)
        activity.setContentView(frame)
        val told = mutableListOf<Pair<String, Boolean>>()
        var saves = 0
        lateinit var button: SaveButton
        val video = Video("${site.one}/film.mp4", "file", "video/mp4", title = "Film")
        button = SaveButton(frame, words, { true }, { _, wish -> saves++; button.saving(video, wish) }) { said, isInList -> told += said to isInList }
        button.start()
        button.show(video)
        assertEquals("Save", words.text.toString())
        button.tap(video)
        // Only the moving sign. A screen reader is told in words.
        assertEquals("", words.text.toString())
        assertEquals("Starting…", frame.contentDescription.toString())
        // An animation begins once it is on the screen.
        main.idle()
        frame.draw(android.graphics.Canvas(android.graphics.Bitmap.createBitmap(frame.width, frame.height, android.graphics.Bitmap.Config.ARGB_8888)))
        assertTrue("The sign moves", (words.compoundDrawablesRelative[0] as android.graphics.drawable.Animatable).isRunning)
        // Tapped again before anything is on the list.
        button.tap(video)
        assertEquals(1, saves)
        assertEquals(listOf("Getting ready to save" to false), told)
        // Added as the app adds it, and held so that it stays where it is.
        val id = Downloads.idOf(video, Memory.downloadHeight)
        Downloads.manager.addDownload(DownloadRequest.Builder(id, Uri.parse(video.url)).setData(video.toBytes()).build(), PAUSED_BY_USER)
        waitFor("the button to hear of it") { words.text.toString() == "Continue" }
        assertEquals("Paused at 0% · Continue", frame.contentDescription.toString())
        assertTrue("What is paused lies still", words.compoundDrawablesRelative[0] !is android.graphics.drawable.Animatable)
        // A film that is saved says so.
        val done = onPhone("kept")
        button.show(Video.from(done.request.data))
        assertEquals("Saved", words.text.toString())
        // And one that is deleted can be saved again.
        Downloads.manager.removeDownload(done.request.id)
        waitFor("the button to offer saving") { words.text.toString() == "Save" }
        button.stop()
    }

    /** The pretended phone counts what is used on everything but Wi-Fi, as a real one does. */
    @Suppress("DEPRECATION")
    private fun onData(on: Boolean) = shadowOf(RuntimeEnvironment.getApplication().getSystemService(android.net.ConnectivityManager::class.java)).setActiveNetworkInfo(org.robolectric.shadows.ShadowNetworkInfo.newInstance(
        android.net.NetworkInfo.DetailedState.CONNECTED, if (on) android.net.ConnectivityManager.TYPE_MOBILE else android.net.ConnectivityManager.TYPE_WIFI, 0, true, true))

    @Test fun `a save that waits for Wi-Fi starts once there is one`() {
        onData(true)
        site.answer = { Answer(body = noise(1)) }
        var said = ""
        Downloads.add(Video("${site.one}/film.mp4", "file", title = "Film"), waitsForWifi = true) { said = it }
        waitFor("it to be listed") { Downloads.all().singleOrNull()?.let { it.state == Download.STATE_STOPPED && it.stopReason == NO_WIFI } == true }
        assertEquals(SAVING_LATER, said)
        onData(false)
        Downloads.followNetwork()
        waitFor("it to be saved") { Downloads.all().single().state == Download.STATE_COMPLETED }
    }

    @Test fun `what began on Wi-Fi does not go on over mobile data without a yes`() {
        onData(false)
        // Held back, so that it is still on its way when the network changes.
        Downloads.manager.pauseDownloads()
        val video = Video("${site.one}/film.mp4", "file", title = "Film")
        Downloads.start(DownloadRequest.Builder("film", Uri.parse(video.url)).setData(video.toBytes()).build())
        waitFor("it to be listed") { Downloads.all().singleOrNull()?.state == Download.STATE_QUEUED }
        onData(true)
        Downloads.followNetwork()
        waitFor("it to wait") { Downloads.all().single().stopReason == NO_WIFI }
        // "Save now" is the yes.
        Downloads.resume("film")
        waitFor("it to go on") { Downloads.all().single().stopReason == Download.STOP_REASON_NONE }
        Downloads.followNetwork()
        main.idle()
        assertTrue(Memory.mayUseData("film"))
        assertEquals(Download.STOP_REASON_NONE, Downloads.all().single().stopReason)
        onData(false)
        Downloads.manager.resumeDownloads()
    }

    @Test fun `several saved films are deleted together, after one question`() {
        // With a picture and a length each, so that nothing is read from the films, which are not really there.
        val bright = android.graphics.Bitmap.createBitmap(32, 32, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.WHITE) }
        listOf("one", "two", "three").forEach { onPhone(it); Memory.setLength(it, 60_000); Pictures.keep(it, bright) }
        val (activity, list) = screenWithList()
        var message = ""
        var after = {}
        val saved = Saved(list, activity, {}) { said, _, otherwise -> message = said; after = otherwise }
        saved.start()
        waitFor("the films") { saved.films.size == 3 }
        saved.picked.set(listOf("one", "two"))
        saved.deletePicked()
        main.idle()
        val question = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        assertTrue(question.isShowing)
        assertEquals("Nothing goes before the answer", "", message)
        question.window!!.decorView.findViewById<android.view.View>(R.id.delete).performClick()
        assertEquals("Deleted 2 videos", message)
        assertEquals(listOf("three"), saved.films.map { it.request.id })
        assertEquals(0, saved.picked.size)
        // The message goes without "Undo".
        after()
        waitFor("them to be gone") { Downloads.all().map { it.request.id } == listOf("three") }
        saved.stop()
    }

    @Test fun `a copy for the phone leaves the room that saving keeps free`() {
        room(300_000_000)
        val request = DownloadRequest.Builder("copy", Uri.parse("${site.one}/film.mp4")).setData(Video("${site.one}/film.mp4", "file", title = "Film").toBytes()).build()
        var said = ""
        Export.toPhone(request, null, 150_000_000, {}) { said = it }
        assertEquals("There is not enough free space for a copy.", said)
    }

    // Sign-ins

    private fun ask(video: Video, address: String) = Network.source(video).createDataSource().run { open(DataSpec(Uri.parse(address))); close() }

    @Test fun `a sign-in goes to its own website only, also after a redirect`() {
        site.answer = { question ->
            when (question.path) {
                "/away" -> Answer(302, more = mapOf("Location" to "${if (question.host == "localhost") site.one else site.two}/landed"))
                "/set" -> Answer(body = ByteArray(9), more = mapOf("Set-Cookie" to "id=new; Path=/"))
                else -> Answer(body = ByteArray(9))
            }
        }
        val video = Video("${site.one}/film.m3u8", "hls", referer = "${site.one}/page?secret=1", origin = site.one, sessions = mapOf(site.one to Session("id=7; theme=dark", "Bearer z")), agent = "test")
        fun last() = site.asked.last().headers.run { listOf(this["cookie"], this["authorization"], this["referer"]) }
        ask(video, "${site.one}/film.m3u8")
        assertEquals(listOf("id=7; theme=dark", "Bearer z", "${site.one}/page?secret=1"), last())
        ask(video, "${site.two}/part.ts")
        assertEquals(listOf(null, null, "${site.one}/"), last())
        ask(video, "${site.one}/away")
        assertEquals("/landed", site.asked.last().path)
        assertEquals(listOf(null, null, "${site.one}/"), last())
        // Another website with a sign-in of its own.
        ask(video.copy(sessions = video.sessions + (site.two to Session("other=1"))), "${site.one}/away")
        assertEquals(listOf("other=1", null), last().take(2))
        // Two videos of the same website, such as one from a private tab, know nothing of each other.
        val source = Network.source(video)
        for (path in listOf("/set", "/next")) source.createDataSource().run { open(DataSpec(Uri.parse(site.one + path))); close() }
        assertEquals("theme=dark; id=new", last()[0])
        ask(video.copy(sessions = emptyMap()), "${site.one}/film.m3u8")
        assertNull(last()[0])
    }

    @Test fun `failures are told apart`() {
        fun trouble(status: Int): Downloads.Trouble {
            site.answer = { Answer(status) }
            return Downloads.troubleOf(assertThrows(HttpDataSource.HttpDataSourceException::class.java) { ask(Video("${site.one}/x", "file", agent = "test"), "${site.one}/x") })
        }
        assertEquals(listOf(Downloads.Trouble.LINK, Downloads.Trouble.LINK, Downloads.Trouble.CONNECTION), listOf(403, 410, 500).map(::trouble))
        assertEquals(Downloads.Trouble.SPACE, Downloads.troubleOf(java.io.IOException(java.io.IOException("write failed: ENOSPC (No space left on device)"))))
        assertEquals(Downloads.Trouble.OTHER, Downloads.troubleOf(IllegalStateException()))
        assertEquals(C.LENGTH_UNSET, -1)
    }
}
