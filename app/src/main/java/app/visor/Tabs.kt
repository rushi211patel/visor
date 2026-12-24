package app.visor

import android.graphics.Bitmap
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
    /** The page this one was opened from. Going back from the first page leads there. */
    var parent: Tab? = null
    /** Where this tab has been, how far each page was scrolled and what was typed there. */
    var state: GeckoSession.SessionState? = null
    /** When this tab opens next, it comes back as it was, instead of loading only its address. */
    var isReturning = false
    /** A small picture of the page for the screen with all tabs. In memory only, and never of a private tab. */
    var picture: Bitmap? = null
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
    /** Whoever has read why this page's video cannot be saved does not need to see it again. */
    var isNoteRead = false
    /** Where reading started, or -1. */
    var scrolled = -1

    /** Another page is shown, so what was folded away before counts no more. */
    fun startFresh() { isFoundSmall = false; isNoteRead = false; scrolled = -1 }

    /** Opens the page that waits here. */
    fun load() {
        val url = waiting ?: return
        val past = state?.takeIf { isReturning && it.isNotEmpty() }
        waiting = null
        isReturning = false
        if (past != null) session.restoreState(past) else session.loadUri(url)
    }

    val isHome get() = url.isEmpty()
    val host get() = if (url.startsWith("moz-extension:")) "uBlock Origin" else android.net.Uri.parse(url).host.orEmpty().removePrefix("www.")
    val name get() = title.ifBlank { host.ifBlank { if (isPrivate) "Private tab" else "New tab" } }
}

object Tabs {
    val all = mutableListOf<Tab>()
    lateinit var current: Tab

    /** Closed since Visor started, the newest first, to open again. Private tabs are never in here. */
    val closed = mutableListOf<Tab>()

    /** What the user calls a tab: a page. The start screen is not one. */
    val pages get() = all.filter { !it.isHome }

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
