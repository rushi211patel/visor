package app.visor

import org.json.JSONObject

/** The videos each tab has loaded. Kept in memory only. */
object Found {
    private class Page(val url: String = "") { val videos = mutableListOf<Video>(); val pieces = mutableSetOf<String>() }

    private const val SMALLEST_FILE = 200_000L
    private const val PAGES_KEPT = 10
    private val pages = HashMap<Int, Page>()
    /** Earlier pages of each tab, for when the user goes back. */
    private val earlier = HashMap<Int, List<Page>>()
    var onChange: (Int) -> Unit = {}

    fun receive(message: JSONObject) {
        val tab = message.optInt("tab", -1)
        if (tab < 0) return
        if (message.optString("event") == "page") open(tab, Page(withoutPart(message.optString("url")))) else add(tab, Video.from(message), message.list("children"))
        onChange(tab)
    }

    private fun open(tab: Int, page: Page) {
        pages[tab]?.let { last -> earlier[tab] = (listOf(last) + earlier[tab].orEmpty().filter { it.url != last.url }).take(PAGES_KEPT) }
        pages[tab] = page
    }

    fun returnTo(tab: Int, url: String) {
        val address = withoutPart(url)
        if (pages[tab]?.url == address) return
        open(tab, earlier[tab]?.firstOrNull { it.url == address } ?: Page(address))
        onChange(tab)
    }

    private fun withoutPart(url: String) = url.substringBefore('#')

    private fun add(tab: Int, video: Video, children: List<String>) {
        // Sound effects and previews are not what anyone came for. YouTube sends its videos in pieces that cannot stand alone.
        if (video.kind == "file" && video.size in 1 until SMALLEST_FILE || video.host.endsWith("googlevideo.com")) return
        val page = pages.getOrPut(tab) { Page() }
        page.pieces += children
        page.videos.removeAll { it.url == video.url || it.kind == "file" && video.kind == "file" && it.size > 0 && it.size == video.size }
        page.videos.add(0, video)
        page.videos.removeAll { it.url in page.pieces }
    }

    /** Streams first, newest at the top, then files from large to small. */
    fun of(tab: Int): List<Video> = pages[tab]?.videos.orEmpty().filter { !it.isProtected }
        .sortedWith(compareBy<Video> { it.kind == "file" }.thenByDescending { if (it.kind == "file") it.size else 0 })

    /** Whether the page in [tab] has a video that Visor can play. */
    fun isReady(tab: Tab) = !tab.isHome && Services.note(tab.host) == null && of(tab.number).isNotEmpty()

    fun hasProtected(tab: Int) = pages[tab]?.videos.orEmpty().any { it.isProtected }

    fun forget(tab: Int) { pages.remove(tab); earlier.remove(tab) }
}
