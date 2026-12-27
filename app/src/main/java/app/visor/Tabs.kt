package app.visor

import android.graphics.Bitmap
import android.net.Uri
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.MediaSession
import org.mozilla.geckoview.WebExtension

/** A private tab has its own cookies, and leaves nothing behind when it closes. */
class Tab(var url: String = "", var title: String = "", val isPrivate: Boolean = Memory.has(Memory.Rule.PRIVATE)) {
    val session = GeckoSession(GeckoSessionSettings.Builder().suspendMediaWhenInactive(true).useTrackingProtection(true).usePrivateMode(isPrivate).build())
    /** An address to open when the tab is shown for the first time, so restored tabs cost nothing until then. */
    var waiting: String? = null
    /** Where Oriel sent this tab, until the page that came of it has said where its picture is. */
    var asked: String? = null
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
    /** The engine's entry that says whether this website is kept from following. It comes with every page. */
    var tracking: GeckoSession.PermissionDelegate.ContentPermission? = null
        set(entry) { field = entry; isUnprotected = entry?.value == GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW }
    /** The user switched that protection off for this website. */
    var isUnprotected = false

    /** Whether websites get to know this tab as one on a computer, with a computer's wide window. */
    var isDesktop = false
        private set(on) {
            if (on == field) return
            field = on
            session.settings.userAgentMode = if (on) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP else GeckoSessionSettings.USER_AGENT_MODE_MOBILE
            session.settings.viewportMode = if (on) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP else GeckoSessionSettings.VIEWPORT_MODE_MOBILE
        }
    /** What was chosen in a private tab goes with it. All other choices are in [Memory]. */
    private val desktopHere = HashMap<String, Boolean>()

    /** Before [url] opens: the way that was chosen for its website. */
    fun prepare(url: String) {
        if (url.startsWith("http")) isDesktop = (if (desktopHere.isEmpty()) null else desktopHere[Address.site(url)]) ?: Memory.isDesktop(url)
    }

    /** From now on, the website on this tab opens as on a computer, or no longer does. */
    fun chooseDesktop(on: Boolean) {
        val site = Address.site(url)
        if (isPrivate) desktopHere[site] = on else Memory.setDesktop(site, on)
        isDesktop = on
        val wide = Address.forComputer(url)
        // The page for phones is not one to go back to: it would lead here again.
        if (on && wide != url) session.load(GeckoSession.Loader().uri(wide).flags(GeckoSession.LOAD_FLAGS_REPLACE_HISTORY))
        // Without the copy that the browser kept, or the same page would come back.
        else session.reload(GeckoSession.LOAD_FLAGS_BYPASS_CACHE)
    }

    /** A page that was opened from a private tab belongs to the same visit. */
    fun follow(parent: Tab) { if (isPrivate && parent.isPrivate) desktopHere += parent.desktopHere }

    /** The address as typed without "https://", to be tried without encryption if the website has none. */
    var guessed: String? = null
    /** The address that did not open, while the page that says so is shown. */
    var failed: String? = null
    var blocker: WebExtension.Action? = null
    /** What the page itself is playing. */
    var media: MediaSession? = null

    /** The way to the video that fills the screen on this page. */
    var film: WebExtension.Port? = null

    /** The panel with the found video is folded away, by the user or by reading on. */
    var isFoundSmall = false
    /** Whoever has read why this page's video cannot be saved does not need to see it again. */
    var isNoteRead = false
    /** The tries of "Look harder" on this website, or null where it was not asked for. */
    var harder: LookHarder? = null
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
        prepare(url)
        if (past != null) session.restoreState(past) else session.loadUri(if (isDesktop) Address.forComputer(url) else url)
    }

    val isHome get() = url.isEmpty()
    val host get() = if (url.startsWith("moz-extension:")) "uBlock Origin" else android.net.Uri.parse(url).host.orEmpty().removePrefix("www.")
    val name get() = title.ifBlank { host.ifBlank { if (isPrivate) "Private tab" else "New tab" } }
}

object Tabs {
    val all = mutableListOf<Tab>()
    lateinit var current: Tab

    /** Closed since Oriel started, the newest first, to open again. Private tabs are never in here. */
    val closed = mutableListOf<Tab>()

    /** A tab that the user opens is private when that was asked for, or when every tab has to be. */
    fun isPrivate(asked: Boolean) = asked || Memory.has(Memory.Rule.PRIVATE)

    /** What the user calls a tab: a page. The start screen is not one. */
    val pages get() = all.filter { !it.isHome }

    /** A page's way back is kept with it, unless it is too long to be worth keeping. */
    private const val MOST_PAST = 300_000

    /** The tabs for the next start. Private tabs are not among them. */
    fun remember() {
        val kept = all.filter { !it.isHome && !it.isPrivate }
        Memory.openTabs = kept.map { Memory.Visit(it.url, it.title) }
        Memory.tabStates = kept.map { tab -> tab.state?.takeIf { it.isNotEmpty() }?.toString()?.takeIf { it.length <= MOST_PAST }.orEmpty() }
    }

    /**
     * The way back that was kept for a tab at [url], or null. It has to end at that very page: the browser tells of its
     * history some seconds late, and an older one would bring back the page before under the new page's name.
     */
    fun past(kept: String?, url: String): GeckoSession.SessionState? = kept?.takeIf { it.isNotEmpty() }?.let { text ->
        runCatching { GeckoSession.SessionState.fromString(text)?.takeIf { state -> state[state.currentIndex].uri == url } }.getOrNull()
    }
}

/** Services that protect their videos, and YouTube. Their videos play on the page only, so the app offers nothing there. */
object Services {
    private val protected: List<String> by lazy {
        val text = App.context.assets.open("protected-services.json").bufferedReader().use { it.readText() }
        org.json.JSONArray(text).let { list -> List(list.length()) { list.getString(it) } }
    }

    fun isProtected(host: String) = protected.any { host == it || host.endsWith(".$it") }

    fun isYouTube(host: String) = host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtu.be"

    /** A page with a video on YouTube, or a list of them. */
    fun isYouTubeVideo(address: String): Boolean {
        val uri = android.net.Uri.parse(address)
        val host = uri.host.orEmpty()
        val first = uri.pathSegments.firstOrNull().orEmpty()
        return isYouTube(host) && (host == "youtu.be" && first.isNotEmpty() || first in listOf("watch", "shorts", "live", "playlist"))
    }

    fun isYouTubeList(address: String) = isYouTubeVideo(address) && android.net.Uri.parse(address).pathSegments.firstOrNull() == "playlist"

    fun note(host: String): String? = when {
        isProtected(host) -> "This service protects its videos. They play here on its own page and cannot be saved."
        isYouTube(host) -> "YouTube videos play here on the page. Get video plays or saves them in Oriel."
        else -> null
    }
}
