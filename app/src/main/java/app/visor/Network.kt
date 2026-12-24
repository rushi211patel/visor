package app.visor

import androidx.media3.datasource.DataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Dispatcher
import okhttp3.Headers.Companion.toHeaders
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import org.mozilla.geckoview.GeckoSession
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Asks for a video the way the page did. Cookies go only to the website that set them, also after a redirect. */
object Network {
    private val cookies = ConcurrentHashMap<String, ConcurrentHashMap<String, String>>()

    private val jar = object : CookieJar {
        override fun loadForRequest(url: HttpUrl): List<Cookie> = cookies[url.host].orEmpty().mapNotNull { (name, value) ->
            runCatching { Cookie.Builder().name(name).value(value).hostOnlyDomain(url.host).build() }.getOrNull()
        }

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) = cookies.forEach { remember(url.host, it.name, it.value) }
    }

    private val client by lazy {
        // Normally only five requests to one website start at a time.
        OkHttpClient.Builder().cookieJar(jar).dispatcher(Dispatcher().apply { maxRequestsPerHost = 24 }).connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
    }

    /** For saving: the newer protocol would send all requests over one connection, which makes several of them useless. */
    private val saver by lazy { client.newBuilder().protocols(listOf(Protocol.HTTP_1_1)).build() }

    /** For Visor's own files. It knows no cookies and never leaves an encrypted connection. */
    val plain by lazy { client.newBuilder().cookieJar(CookieJar.NO_COOKIES).followSslRedirects(false).build() }

    fun forgetCookies() = cookies.clear()

    private fun remember(host: String, name: String, value: String) {
        val isPlain = (name + value).all { it.code in 0x21..0x7e || it == ' ' }
        if (isPlain) cookies.getOrPut(host) { ConcurrentHashMap() }[name] = value
    }

    /** What the page told the website when it asked for this video. */
    private fun headers(video: Video): Map<String, String> {
        video.cookie.split("; ").filter { '=' in it }.forEach { remember(video.host, it.substringBefore('=').trim(), it.substringAfter('=').trim()) }
        return buildMap {
            if (video.referer.isNotEmpty()) put("Referer", video.referer)
            if (video.origin.isNotEmpty() && video.origin != "null") put("Origin", video.origin)
        }
    }

    private fun agent(video: Video) = video.agent.ifEmpty { GeckoSession.getDefaultUserAgent() }

    fun source(video: Video, isSaving: Boolean = false): DataSource.Factory {
        val headers = headers(video)
        val web = OkHttpDataSource.Factory(if (isSaving) saver else client).setUserAgent(agent(video))
        return ResolvingDataSource.Factory(web) { it.withAdditionalHeaders(headers) }
    }

    /** The size of a file that the website hands over in parts. 0 when it hands over only the whole file. */
    fun sizeInParts(video: Video): Long = runCatching {
        val request = Request.Builder().url(video.url).headers((headers(video) + mapOf("User-Agent" to agent(video), "Range" to "bytes=0-0", "Accept-Encoding" to "identity")).toHeaders()).build()
        saver.newCall(request).execute().use { if (it.code == 206) it.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull() else null }
    }.getOrNull() ?: 0

    /** "example.co.in" for "www.example.co.in". */
    fun site(host: String): String =
        runCatching { HttpUrl.Builder().scheme("https").host(host).build().topPrivateDomain() }.getOrNull() ?: host
}
