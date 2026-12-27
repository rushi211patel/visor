package app.visor

import android.net.Uri
import androidx.media3.common.util.Log
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import okhttp3.ConnectionPool
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.Headers.Companion.toHeaders
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import org.mozilla.geckoview.GeckoSession
import java.io.InterruptedIOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Asks for a video the way the page did. What the page was signed in with goes only to the website that gave it, also after a redirect.
 * Every video has its own cookies, in memory only, so private tabs, other tabs and other videos never share any.
 */
object Network {
    // The player's own notes name addresses, which can hold a sign-in. They stay out of the phone's log.
    init { if (!BuildConfig.DEBUG) Log.setLogLevel(Log.LOG_LEVEL_OFF) }

    private class Jar(private val sessions: Map<String, Session>) : CookieJar {
        /** What the website changed since. */
        private val received = CopyOnWriteArrayList<Cookie>()

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val newer = received.filter { it.matches(url) }
            val given = sessions[website(url)]?.cookie.orEmpty().split("; ").filter { '=' in it && newer.none { cookie -> cookie.name == it.substringBefore('=').trim() } }.mapNotNull {
                runCatching { Cookie.Builder().name(it.substringBefore('=').trim()).value(it.substringAfter('=').trim()).hostOnlyDomain(url.host).build() }.getOrNull()
            }
            return given + newer.filter { it.expiresAt > System.currentTimeMillis() }
        }

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) = cookies.forEach { cookie ->
            received.removeAll { it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path }
            received += cookie
        }
    }

    /** Only a test ever puts another one here. */
    internal var lookup: Dns = Lookup()

    private val client by lazy {
        // Normally only five requests to one website start at a time, and only five connections stay open for the next piece.
        OkHttpClient.Builder().dns(object : Dns { override fun lookup(hostname: String) = Network.lookup.lookup(hostname) }).dispatcher(Dispatcher().apply { maxRequestsPerHost = 24 }).connectionPool(ConnectionPool(4 * CONNECTIONS, 1, TimeUnit.MINUTES))
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
    }

    /** For saving: the newer protocol would send all requests over one connection, which makes several of them useless. */
    private val saver by lazy { client.newBuilder().protocols(listOf(Protocol.HTTP_1_1)).build() }

    /** For Oriel's own files. It knows no cookies and never leaves an encrypted connection. */
    val plain by lazy { client.newBuilder().followSslRedirects(false).build() }

    /** "https://a.example" for an address there, as a browser tells websites apart. Null for anything else. */
    fun website(address: String): String? = address.toHttpUrlOrNull()?.let(::website)
    private fun website(url: HttpUrl) = "${url.scheme}://${url.host}" + if (url.port == HttpUrl.defaultPort(url.scheme)) "" else ":${url.port}"

    /** What a browser tells [address] about the page it comes from: its own website the whole page, others only which website. */
    fun refererFor(page: String, address: String): String {
        val from = website(page) ?: return ""
        val to = website(address) ?: return ""
        return if (from == to) page.substringBefore('#') else if (from.startsWith("https:") && to.startsWith("http:")) "" else "$from/"
    }

    /** What the page told the website when it asked for [address], which is the video or a part of it. */
    private fun headers(video: Video, address: String, isSentOn: Boolean = false): Map<String, String> = buildMap {
        // The page sent this to the video's own website. If that is another one than the page's, the page already chose how much it says.
        // An address that the website sent Oriel on to learns no more than a browser tells it.
        val referer = if (!isSentOn && website(video.referer) != website(video.url)) video.referer else refererFor(video.referer, address)
        if (referer.isNotEmpty()) put("Referer", referer)
        if (video.origin.isNotEmpty() && video.origin != "null") put("Origin", video.origin)
        video.sessions[website(address)]?.authorization?.ifEmpty { null }?.let { put("Authorization", it) }
    }

    /** One video's own way to ask. When a website leads on to another one, that one learns no more about the page than a browser tells it. */
    private fun OkHttpClient.of(video: Video) = newBuilder().cookieJar(Jar(video.sessions)).addNetworkInterceptor { chain ->
        val request = chain.request()
        val page = request.header("Referer")
        if (page == null || website(request.url) == website(chain.call().request().url)) chain.proceed(request)
        else chain.proceed(request.newBuilder().apply { refererFor(page, request.url.toString()).let { if (it.isEmpty()) removeHeader("Referer") else header("Referer", it) } }.build())
    }.build()

    private fun agent(video: Video) = video.agent.ifEmpty { GeckoSession.getDefaultUserAgent() }

    fun source(video: Video, isSaving: Boolean = false): DataSource.Factory =
        asking(video, (if (isSaving) saver else client).of(video), AtomicBoolean(), ways(video)).let { if (isSaving) Brake.on(it) else it }

    /** For watching: over several connections, as saving does. Both ways share the video's cookies. */
    fun playing(video: Video): DataSource.Factory {
        val one = client.of(video)
        val isOld = AtomicBoolean()
        val led = ways(video)
        val whole = asking(video, one, isOld, led)
        val pieces = asking(video, one.newBuilder().protocols(listOf(Protocol.HTTP_1_1)).build(), isOld, led)
        return DataSource.Factory { FastSource(whole, pieces) }
    }

    /** Where to remember what led where. Only for a film in one file: the pieces of a stream each have an address of their own. */
    private fun ways(video: Video) = if (video.kind == "file") ConcurrentHashMap<Uri, Uri>() else null

    private fun asking(video: Video, client: OkHttpClient, isOld: AtomicBoolean, led: MutableMap<Uri, Uri>? = null): DataSource.Factory {
        val web = ResolvingDataSource.Factory(OkHttpDataSource.Factory(client).setUserAgent(agent(video))) { it.withAdditionalHeaders(headers(video, it.uri.toString(), it.customData === SENT_ON)) }
        val asked = if (video.asked.isEmpty()) web else DataSource.Factory { Renewing(web.createDataSource(), video, isOld) }
        return if (led == null) asked else DataSource.Factory { Straight(asked.createDataSource(), led) }
    }

    /** Marks a request that goes straight to where the website sent an earlier one. */
    private val SENT_ON = Any()

    /**
     * Many websites send every request for a file on to another of their servers. Asked for piece by piece, that costs the
     * detour each time, a second or more on a far website. So where it led is remembered, and the next piece goes there.
     * Once that address no longer works, the first one is asked again.
     */
    private class Straight(private val web: DataSource, private val led: MutableMap<Uri, Uri>) : DataSource by web {
        override fun open(spec: DataSpec): Long {
            val there = led[spec.uri]
            if (there != null) try { return web.open(spec.buildUpon().setUri(there).setCustomData(SENT_ON).build()) } catch (problem: HttpDataSource.HttpDataSourceException) {
                if (problem.cause is InterruptedIOException) throw problem
                led.remove(spec.uri)
                web.close()
            }
            return web.open(spec).also { web.uri?.takeIf { it != spec.uri }?.let { led[spec.uri] = it } }
        }

        // As above: Kotlin does not hand this one on.
        override fun getResponseHeaders() = web.responseHeaders
    }

    private val EXPIRED = listOf(401, 403, 404, 410)

    /** Many links work only for a while. The address that led to one then gives a new one. */
    private class Renewing(private val web: DataSource, private val video: Video, private val isOld: AtomicBoolean) : DataSource by web {
        override fun open(spec: DataSpec): Long {
            if (spec.uri.toString() != video.url) return web.open(spec)
            val renewed = spec.withUri(Uri.parse(video.asked))
            if (isOld.get()) return web.open(renewed)
            return try { web.open(spec) } catch (problem: HttpDataSource.InvalidResponseCodeException) {
                if (problem.responseCode !in EXPIRED) throw problem
                web.close()
                web.open(renewed).also { isOld.set(true) }
            }
        }

        // Kotlin hands on everything but this one, which has a body of its own in Java.
        override fun getResponseHeaders() = web.responseHeaders
    }

    /** The size of a file that the website hands over in parts. 0 when it hands over only the whole file. */
    fun sizeInParts(video: Video): Long {
        val asker = saver.of(video)
        for (address in listOf(video.url, video.asked).filter { it.isNotEmpty() }) {
            val size = runCatching {
                val request = Request.Builder().url(address).headers((headers(video, address) + mapOf("User-Agent" to agent(video), "Range" to "bytes=0-0", "Accept-Encoding" to "identity")).toHeaders()).build()
                asker.newCall(request).execute().use { if (it.code == 206) it.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull() else null }
            }.getOrNull() ?: 0
            if (size > 0) return size
        }
        return 0
    }

    /** "example.co.in" for "www.example.co.in". */
    fun site(host: String): String =
        runCatching { HttpUrl.Builder().scheme("https").host(host).build().topPrivateDomain() }.getOrNull() ?: host
}
