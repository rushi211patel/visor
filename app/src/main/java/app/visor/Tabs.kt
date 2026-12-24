package app.visor

import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.MediaSession
import org.mozilla.geckoview.WebExtension

/** A private tab has its own cookies, and leaves nothing behind when it closes. */
class Tab(var url: String = "", var title: String = "", val isPrivate: Boolean = Memory.has(Memory.Rule.PRIVATE)) {
    val session = GeckoSession(GeckoSessionSettings.Builder().suspendMediaWhenInactive(true).useTrackingProtection(true).usePrivateMode(isPrivate).build())
    /** An address to open when the tab is shown for the first time, so restored tabs cost nothing until then. */
    var waiting: String? = null
    /** The number the browser gave this tab. It connects the tab to the videos found in it. */
    var number = -1
    var canGoBack = false
    var canGoForward = false
    var progress = 100
    var isSecure = false
    var isDesktop = false
    /** The address as typed without "https://", to be tried without encryption if the website has none. */
    var guessed: String? = null
    var blocker: WebExtension.Action? = null
    /** What the page itself is playing. */
    var media: MediaSession? = null

    /** The panel with the found video is folded away, by the user or by reading on. */
    var isFoundSmall = false
    /** Where reading started, or -1. */
    var scrolled = -1

    val isHome get() = url.isEmpty()
    val host get() = if (url.startsWith("moz-extension:")) "uBlock Origin" else android.net.Uri.parse(url).host.orEmpty().removePrefix("www.")
    val name get() = title.ifBlank { host.ifBlank { if (isPrivate) "Private tab" else "New tab" } }
}

object Tabs {
    val all = mutableListOf<Tab>()
    lateinit var current: Tab

    fun remember() { Memory.openTabs = all.filter { !it.isHome && !it.isPrivate }.map { Memory.Visit(it.url, it.title) } }
}

/** Services that protect their videos, and YouTube. Their videos play on the page only, so the app offers nothing there. */
object Services {
    private val protected: List<String> by lazy {
        val text = App.context.assets.open("protected-services.json").bufferedReader().use { it.readText() }
        org.json.JSONArray(text).let { list -> List(list.length()) { list.getString(it) } }
    }

    fun note(host: String): String? = when {
        protected.any { host == it || host.endsWith(".$it") } -> "This service protects its videos. They play here on its own page and cannot be saved."
        host == "youtube.com" || host.endsWith(".youtube.com") -> "YouTube videos play here on the page, without the ads that uBlock Origin can block. They cannot be saved."
        else -> null
    }
}
