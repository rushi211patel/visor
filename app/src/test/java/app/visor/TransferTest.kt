package app.visor

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.util.Random
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** Saves a file from a small website on this computer, and puts an update together. */
@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TransferTest {
    private val film = ByteArray(24 shl 20).also { Random(7).nextBytes(it) }

    /** Sends each connection at most [speed] bytes a second. With [most] connections in use, others are refused. Like many websites, it counts one for a moment longer than it lasts. */
    private inner class Website(val knowsParts: Boolean = true, val most: Int = 99, val speed: Int = 6 shl 20, val breaksOnce: Boolean = false, /** Sends every request for the film on to another address first, as large archives do. */ val forwards: Boolean = false, private val film: ByteArray = this@TransferTest.film) : AutoCloseable {
        private val door = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        private val inUse = AtomicInteger()
        private val requests = AtomicInteger()
        val mostAtOnce = AtomicInteger()
        val sent = java.util.concurrent.atomic.AtomicLong()
        /** How often a request was sent on. Only the address it was last sent to still works. */
        val detours = AtomicInteger()
        @Volatile var here = 1
        val video = Video("http://127.0.0.1:${door.localPort}/film.mp4", "file", "video/mp4", agent = "test")

        init { thread(isDaemon = true) { runCatching { while (true) { val visitor = door.accept(); thread(isDaemon = true) { runCatching { visitor.use(::serve) } } } } } }

        private fun serve(visitor: Socket) {
            val input = visitor.getInputStream().bufferedReader()
            val output = visitor.getOutputStream()
            while (true) {
                val lines = generateSequence { input.readLine()?.ifEmpty { null } }.toList().ifEmpty { return }
                val range = lines.firstNotNullOfOrNull { Regex("range: bytes=(\\d+)-(\\d*)", RegexOption.IGNORE_CASE).find(it) }?.takeIf { knowsParts }
                val start = range?.groupValues?.get(1)?.toInt() ?: 0
                val end = minOf(range?.groupValues?.get(2)?.toIntOrNull() ?: (film.size - 1), film.size - 1)
                val path = lines.first().split(' ')[1]
                if (forwards && path == "/film.mp4") { detours.incrementAndGet(); output.write("HTTP/1.1 302 Found\r\nLocation: /at-$here.mp4\r\nContent-Length: 0\r\n\r\n".toByteArray()); continue }
                if (forwards && path != "/at-$here.mp4") { output.write("HTTP/1.1 403 Gone\r\nContent-Length: 0\r\n\r\n".toByteArray()); continue }
                val now = inUse.incrementAndGet()
                try {
                    if (now > most) { output.write("HTTP/1.1 503 Busy\r\nContent-Length: 0\r\n\r\n".toByteArray()); continue }
                    mostAtOnce.accumulateAndGet(now, ::maxOf)
                    val head = if (range == null) "HTTP/1.1 200 OK" else "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes $start-$end/${film.size}"
                    output.write("$head\r\nContent-Type: video/mp4\r\nContent-Length: ${end - start + 1}\r\n\r\n".toByteArray())
                    val breaksHere = breaksOnce && requests.incrementAndGet() == 3
                    var at = start
                    while (at <= end) {
                        val count = minOf(speed / 50, end - at + 1)
                        output.write(film, at, count)
                        sent.addAndGet(count.toLong())
                        at += count
                        if (breaksHere) return
                        Thread.sleep(20)
                    }
                } finally { inUse.decrementAndGet() }
            }
        }

        override fun close() = door.close()
    }

    private class Shelf : AutoCloseable {
        val folder: File = Files.createTempDirectory("visor").toFile()
        private val database = StandaloneDatabaseProvider(RuntimeEnvironment.getApplication())
        val cache = SimpleCache(folder, NoOpCacheEvictor(), database)
        val threads = Executors.newFixedThreadPool(CONNECTIONS)
        private fun item(video: Video, name: String?) = MediaItem.Builder().setUri(video.url).setCustomCacheKey(name).build()
        fun saver(video: Video, name: String? = null) = PartsDownloader(item(video, name), CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(Network.source(video, isSaving = true)), Network.source(video, isSaving = true), threads) { Network.sizeInParts(video) }

        /** Reads the saved file without any connection, as the player does in a plane. */
        fun offline(video: Video, name: String? = null) = DataSourceInputStream(CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(null).createDataSource(), DataSpec.Builder().setUri(video.url).setKey(name).build()).use { it.readBytes() }
        override fun close() { threads.shutdownNow(); cache.release(); database.close(); folder.deleteRecursively() }
    }

    private fun save(website: Website): Double = website.use { Shelf().use { shelf ->
        var last = 0L
        val start = System.nanoTime()
        shelf.saver(website.video).download { _, saved, _ -> last = saved }
        val seconds = (System.nanoTime() - start) / 1e9
        assertEquals(film.size.toLong(), last)
        assertArrayEquals(film, shelf.offline(website.video))
        seconds
    } }

    @Test fun `several connections save the exact file much faster`() {
        val fast = Website()
        val many = save(fast)
        val one = save(Website(most = 1))
        println("24 MB with 6 MB a second per connection: $many s over ${fast.mostAtOnce} connections, $one s over one")
        assertEquals(CONNECTIONS, fast.mostAtOnce.get())
        assertTrue("$many s against $one s", many < one * 0.6)
    }

    @Test fun `saving from a website that sends every request on does not take the detour for each piece`() {
        val website = Website(speed = 40 shl 20, forwards = true)
        save(website)
        // One for asking the size, and one for each piece that began before the way was known.
        assertTrue("${website.detours}", website.detours.get() <= CONNECTIONS + 1)
    }

    @Test fun `a website that allows three connections gets three`() {
        val website = Website(most = 3)
        val seconds = save(website)
        println("24 MB with 6 MB a second per connection and at most 3 of them: $seconds s")
        assertEquals(3, website.mostAtOnce.get())
        // The website sends it over one connection in no less than four seconds.
        assertTrue("$seconds s", seconds < 4)
    }

    @Test fun `a new link goes on with what the old one began, and another film does not`() = Shelf().use { shelf ->
        val old = Website()
        old.use { website ->
            val first = shelf.saver(website.video, "one film")
            val worker = thread { runCatching { first.download { _, saved, _ -> if (saved > film.size / 2) first.cancel() } } }
            worker.join(20_000)
            assertEquals(false, worker.isAlive)
        }
        Website().use { website ->
            var startedAgain = false
            shelf.saver(website.video, "one film").apply { onStartedAgain = { startedAgain = true } }.download(null)
            assertArrayEquals(film, shelf.offline(website.video, "one film"))
            assertTrue("sent ${website.sent}", website.sent.get() < film.size * 0.8)
            assertEquals(false, startedAgain)
        }
        // The same name, but a file of another size.
        val other = film.copyOf(9 shl 20).also { it.reverse() }
        Website(film = other).use { website ->
            var startedAgain = false
            shelf.saver(website.video, "one film").apply { onStartedAgain = { startedAgain = true } }.download(null)
            assertArrayEquals(other, shelf.offline(website.video, "one film"))
            // So that whoever is watching it being saved learns why it began again.
            assertEquals(true, startedAgain)
        }
    }

    @Test fun `a website without parts still gives the exact file`() { save(Website(knowsParts = false, speed = 40 shl 20)) }

    @Test fun `a broken connection loses nothing`() {
        val website = Website(breaksOnce = true, speed = 40 shl 20)
        save(website)
        assertTrue("sent ${website.sent}", website.sent.get() < film.size * 1.2)
    }

    @Test fun `saving goes on where it stopped`() = Website().use { website -> Shelf().use { shelf ->
        val first = shelf.saver(website.video)
        val worker = thread { runCatching { first.download { _, saved, _ -> if (saved > film.size / 3) first.cancel() } } }
        worker.join(20_000)
        assertEquals(false, worker.isAlive)
        val before = website.sent.get()
        assertTrue("stopped after $before", before < film.size * 0.9)
        shelf.saver(website.video).download(null)
        assertArrayEquals(film, shelf.offline(website.video))
        assertTrue("sent ${website.sent}", website.sent.get() < film.size * 1.3)
    } }

    // Watching

    /** Reads as the player does: from [from], as far as [length] says or to the end. */
    private fun watch(website: Website, from: Long = 0, length: Long = C.LENGTH_UNSET.toLong()): ByteArray =
        DataSourceInputStream(Network.playing(website.video).createDataSource(), DataSpec.Builder().setUri(website.video.url).setPosition(from).setLength(length).build()).use { it.readBytes() }

    private fun timed(work: () -> Unit): Double { val start = System.nanoTime(); work(); return (System.nanoTime() - start) / 1e9 }

    @Test fun `watching reads the exact file over several connections, much faster`() {
        FastSource.oneByOne.clear()
        val fast = Website()
        val many = fast.use { timed { assertArrayEquals(film, watch(it)) } }
        println("Watching 24 MB with 6 MB a second per connection: $many s over ${fast.mostAtOnce} connections")
        assertEquals(CONNECTIONS, fast.mostAtOnce.get())
        // Over one connection it takes four seconds.
        assertTrue("$many s", many < 2.4)
    }

    @Test fun `a part of a stream is shared by all connections too`() {
        FastSource.oneByOne.clear()
        val part = film.copyOf(4_000_000)
        Website(speed = 2 shl 20, film = part).use { website ->
            val seconds = timed { assertArrayEquals(part, watch(website)) }
            println("Watching a 4 MB part with 2 MB a second per connection: $seconds s over ${website.mostAtOnce} connections")
            assertEquals(CONNECTIONS, website.mostAtOnce.get())
            // Over one connection it takes two seconds.
            assertTrue("$seconds s", seconds < 1.2)
        }
    }

    @Test fun `watching can start anywhere in the file`() {
        FastSource.oneByOne.clear()
        Website(speed = 40 shl 20).use { website ->
            val from = 5_000_001
            assertArrayEquals(film.copyOfRange(from, film.size), watch(website, from.toLong()))
            assertArrayEquals(film.copyOfRange(from, from + 100), watch(website, from.toLong(), 100))
            assertArrayEquals(film.copyOfRange(from, from + 7_000_000), watch(website, from.toLong(), 7_000_000))
            // A range that goes past the end gives what there is.
            assertArrayEquals(film.copyOfRange(film.size - 10, film.size), watch(website, film.size - 10L))
        }
    }

    @Test fun `a look into a file does not start more connections`() {
        FastSource.oneByOne.clear()
        Website().use { website ->
            val source = Network.playing(website.video).createDataSource()
            assertEquals(film.size.toLong(), source.open(DataSpec.Builder().setUri(website.video.url).build()))
            source.read(ByteArray(1000), 0, 1000)
            Thread.sleep(200)
            source.close()
            assertEquals(1, website.mostAtOnce.get())
        }
    }

    // The index that stands at the end of many films is read before the first picture, so its two halves must not wait for each other.
    @Test fun `a short rest is asked for at once, beside the first piece`() {
        FastSource.oneByOne.clear()
        Website(speed = 1 shl 20).use { website ->
            val source = Network.playing(website.video).createDataSource()
            source.open(DataSpec.Builder().setUri(website.video.url).setPosition(film.size - 600_000L).build())
            Thread.sleep(300)
            assertEquals(2, website.mostAtOnce.get())
            source.close()
        }
    }

    @Test fun `a website that wants one connection, or knows no parts, is watched as before`() {
        for (website in listOf(Website(most = 1, speed = 40 shl 20), Website(knowsParts = false, speed = 40 shl 20))) website.use {
            FastSource.oneByOne.clear()
            assertArrayEquals(film, watch(it))
            // It is not asked for more a second time.
            assertArrayEquals(film.copyOfRange(100, 200), watch(it, 100, 100))
            // The one that was closed may still be counted for a moment, but no more are ever asked for.
            assertTrue("${it.mostAtOnce}", it.mostAtOnce.get() <= 2)
        }
        FastSource.oneByOne.clear()
    }

    @Test fun `watching loses nothing when one connection breaks`() {
        FastSource.oneByOne.clear()
        Website(breaksOnce = true, speed = 40 shl 20).use { assertArrayEquals(film, watch(it)) }
        assertTrue("A lost connection is no refusal", FastSource.oneByOne.isEmpty())
    }

    @Test fun `a website that sends every request on is asked the way there only once`() {
        FastSource.oneByOne.clear()
        Website(speed = 40 shl 20, forwards = true).use { website ->
            val player = Network.playing(website.video)
            fun read(from: Long) = DataSourceInputStream(player.createDataSource(), DataSpec.Builder().setUri(website.video.url).setPosition(from).build()).use { it.readBytes() }
            assertArrayEquals(film, read(0))
            assertArrayEquals(film.copyOfRange(9_000_000, film.size), read(9_000_000))
            assertEquals("Every piece went straight there", 1, website.detours.get())
            // Such an address holds only for a while. The first one then leads to the new one.
            website.here = 2
            assertArrayEquals(film, read(0))
            assertTrue("${website.detours}", website.detours.get() in 2..CONNECTIONS + 1)
            assertTrue("An old address is no refusal", FastSource.oneByOne.isEmpty())
        }
    }

    // Updates

    /** Made by tests/pack.test.mjs, with the same program that packs the real app. */
    private fun file(name: String) = File("build/update-test/$name").also { assumeTrue("Run tests/pack.test.mjs first", it.exists()) }
    private fun hash(bytes: ByteArray) = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private fun build(update: File, installed: File, wanted: ByteArray) = ByteArrayOutputStream().also { Updates.build(update.inputStream(), installed, it, wanted.size.toLong(), hash(wanted)) }.toByteArray()

    @Test fun `an update gives exactly the published app`() {
        val next = file("next").readBytes()
        assertArrayEquals(next, build(file("small"), file("old"), next))
        assertArrayEquals(next, build(file("whole"), file("old"), next))
    }

    @Test fun `an update for another app is refused`() {
        val next = file("next").readBytes()
        assertThrows(Updates.Mismatch::class.java) { build(file("small"), file("whole"), next) }
        assertThrows(Updates.Mismatch::class.java) { build(file("whole"), file("old"), next.copyOf().also { it[5]++ }) }
        // Never more than was announced, however large the file claims to be.
        assertThrows(Updates.Mismatch::class.java) { Updates.build(file("whole").inputStream(), file("old"), ByteArrayOutputStream(), 100, hash(next)) }
    }

    @Test fun `Oriel and Oriel Test look for their versions in different places`() {
        assertEquals(listOf("latest/download", "download/v7"), listOf(Updates.placeOf(isTest = false), Updates.placeOf(7, isTest = false)))
        assertEquals(listOf("download/test", "download/test"), listOf(Updates.placeOf(isTest = true), Updates.placeOf(7, isTest = true)))
        // This is how the names of their files look.
        assertEquals("visor-test-7-from-5.update", Updates.read(JSONObject("""{"code":7,"name":"Test 7","size":200,"sha256":"${"a".repeat(64)}","notes":[],"whole":{"file":"visor-test-7-whole.update","size":90},"from":{"5":{"file":"visor-test-7-from-5.update","size":3}}}"""), 5)!!.small!!.file)
    }

    @Test fun `only a newer version counts, and its file names cannot lead elsewhere`() {
        fun note(file: String) = JSONObject("""{"code":7,"name":"1.7","size":200,"sha256":"${"a".repeat(64)}","notes":["Faster"],"whole":{"file":"$file","size":90},"from":{"5":{"file":"visor-from-5.update","size":3}}}""")
        assertNull(Updates.read(note("whole"), 7))
        assertEquals(3L, Updates.read(note("whole"), 5)!!.toGet)
        assertEquals(90L, Updates.read(note("whole"), 4)!!.toGet)
        assertThrows(IllegalArgumentException::class.java) { Updates.read(note("../../other"), 4) }
    }
}
