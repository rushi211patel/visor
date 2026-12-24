package app.visor

import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import okhttp3.Dns
import okhttp3.Request
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.ServerSocket
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** Finds websites for playing and saving the way the browser does. */
@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LookupTest {
    private fun address(text: String) = InetAddress.getByName(text)
    private fun way(answer: (String) -> List<InetAddress>) = object : Dns { override fun lookup(hostname: String) = answer(hostname) }
    private fun answers(vararg addresses: String) = way { addresses.map(::address) }
    private val nobody = way { throw UnknownHostException(it) }
    private val mustNotBeAsked = way { throw AssertionError("The usual way was asked for $it") }

    /** A website whose name only the browser's way knows. */
    private fun website(use: (Video) -> Unit) = ServerSocket(0, 50, address("127.0.0.1")).use { door ->
        thread(isDaemon = true) { runCatching { while (true) door.accept().use { visitor ->
            val lines = generateSequence(visitor.getInputStream().bufferedReader()::readLine).takeWhile { it.isNotEmpty() }.toList()
            val isPart = lines.any { it.startsWith("Range: bytes=0-0", ignoreCase = true) }
            visitor.getOutputStream().write(((if (isPart) "HTTP/1.1 206 Part\r\nContent-Range: bytes 0-0/4\r\nContent-Length: 1" else "HTTP/1.1 200 OK\r\nContent-Length: 4") + "\r\nContent-Type: video/mp4\r\nConnection: close\r\n\r\n" + if (isPart) "f" else "film").toByteArray())
        } } }
        use(Video("http://films.example:${door.localPort}/film.mp4", "file", "video/mp4", agent = "test"))
    }

    @Test fun `playing, saving and updates find a website that the phone's usual way does not`() = website { video ->
        val before = Network.lookup
        Network.lookup = Lookup(way { if (it == "films.example") listOf(address("127.0.0.1")) else throw UnknownHostException(it) }, mustNotBeAsked)
        fun read(from: DataSource.Factory) = DataSourceInputStream(from.createDataSource(), DataSpec.Builder().setUri(video.url).build()).use { it.readBytes() }
        try {
            assertArrayEquals("film".toByteArray(), read(Network.source(video)))
            assertArrayEquals("film".toByteArray(), read(Network.source(video, isSaving = true)))
            assertEquals(4, Network.sizeInParts(video))
            assertEquals("film", Network.plain.newCall(Request.Builder().url(video.url).build()).execute().use { it.body!!.string() })
        } finally { Network.lookup = before }
    }

    @Test fun `without an encrypted answer the usual way still works`() {
        assertEquals(listOf(address("10.0.0.7")), Lookup(nobody, answers("10.0.0.7")).lookup("films.example"))
        assertEquals(listOf(address("10.0.0.7")), Lookup(answers(), answers("10.0.0.7")).lookup("films.example"))
        assertThrows(UnknownHostException::class.java) { Lookup(nobody, nobody).lookup("films.example") }
        // Devices at home have names that nobody outside should hear about.
        assertEquals(listOf(address("127.0.0.1")), Lookup(usual = answers("127.0.0.1")).lookup("localhost"))
    }

    @Test fun `connections that start together ask only once`() {
        val count = AtomicInteger()
        val lookup = Lookup(way { count.incrementAndGet(); Thread.sleep(100); listOf(address("10.0.0.7")) }, mustNotBeAsked)
        List(CONNECTIONS) { thread { lookup.lookup("films.example") } }.forEach { it.join() }
        assertEquals(1, count.get())
        lookup.lookup("other.example")
        assertEquals(2, count.get())
    }

    @Test fun `the newer kind of address comes first, and never alone when there is another`() {
        val found = Lookup(answers("10.0.0.7", "::1"), mustNotBeAsked).lookup("films.example")
        assertEquals(address("10.0.0.7"), found.last())
        assertEquals(listOf(address("::1")), Lookup(answers("::1"), mustNotBeAsked).lookup("films.example"))
    }
}
