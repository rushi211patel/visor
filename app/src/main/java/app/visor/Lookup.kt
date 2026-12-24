package app.visor

import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
import java.io.IOException
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Finds websites for playing and saving the way the browser finds them for pages: encrypted, and in the phone's usual way only without an answer.
 * With two different ways, a page can open while its video cannot be reached, because the usual way may lead somewhere else.
 */
class Lookup(private val encrypted: Dns = encrypted(), private val usual: Dns = Dns.SYSTEM) : Dns {
    companion object {
        /** The browser asks here too. */
        const val PLACE = "https://cloudflare-dns.com/dns-query"
        private val KEPT = TimeUnit.SECONDS.toNanos(30)

        /** It has a client of its own, so that a lookup never waits for the videos that wait for it. Names of devices at home are not sent. */
        private fun encrypted() = DnsOverHttps.Builder().client(OkHttpClient.Builder().callTimeout(4, TimeUnit.SECONDS).build()).url(PLACE.toHttpUrl()).build()
    }

    private class Answer(val addresses: List<InetAddress>, val time: Long)
    private val known = ConcurrentHashMap<String, Answer>()

    /** Several connections to one website start together. The first one asks, and the others wait for its answer. */
    override fun lookup(hostname: String): List<InetAddress> = known.compute(hostname) { _, old ->
        old?.takeIf { System.nanoTime() - it.time < KEPT } ?: Answer(ask(hostname), System.nanoTime())
    }!!.addresses

    private fun ask(name: String): List<InetAddress> =
        (try { inOrder(encrypted.lookup(name)) } catch (_: IOException) { emptyList() }).ifEmpty { usual.lookup(name) }

    /** The newer kind of address first, as in the browser, because some links work only for the address that the page came from. Without a way there, it is left out. */
    private fun inOrder(found: List<InetAddress>): List<InetAddress> {
        val (older, newer) = found.partition { it is Inet4Address }
        // This only asks the phone for a way. Nothing is sent.
        val hasWay = newer.isNotEmpty() && try { DatagramSocket().use { it.connect(InetSocketAddress(newer.first(), 443)) }; true } catch (_: IOException) { false }
        return if (hasWay) newer + older else older.ifEmpty { newer }
    }
}
