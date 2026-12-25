package app.visor

import org.json.JSONObject

/** The videos each tab has loaded. Kept in memory only. */
object Found {
    /** [frames] are the part of the page that the video is in, and the ones around it. [parts] belong to it and are no videos of their own. */
    private class Entry(val video: Video, val at: Long, val frames: Set<Int>, val parts: Set<String>, val isPreview: Boolean) {
        fun with(video: Video = this.video, isPreview: Boolean = this.isPreview) = Entry(video, at, frames, parts, isPreview)
        fun isAt(address: String) = address.isNotEmpty() && (video.url == address || video.asked == address)
    }

    private class Page(var url: String = "") {
        val entries = mutableListOf<Entry>()
        val sessions = HashMap<String, Session>()
        /** Addresses of one film, as a stream and as files. */
        val same = mutableSetOf<Set<String>>()
        /** Videos for which better qualities are being asked for right now. */
        val looking = mutableSetOf<String>()
        var isLocked = false
        var isUnknown = false
    }

    /** What a page without a video for Visor has to say about that. */
    enum class Note { NONE, PROTECTED, UNKNOWN }

    private const val SMALLEST_FILE = 200_000L
    private const val PAGES_KEPT = 10
    private val pages = HashMap<Int, Page>()
    /** Earlier pages of each tab, for when the user goes back. */
    private val earlier = HashMap<Int, List<Page>>()
    var onChange: (Int) -> Unit = {}

    fun receive(message: JSONObject) {
        val tab = message.optInt("tab", -1)
        if (tab < 0) return
        val page = pages.getOrPut(tab) { Page() }
        val url = message.optString("url")
        when (message.optString("event")) {
            "page" -> when {
                message.optBoolean("isSame") -> page.url = withoutPart(url)
                // The page changed without loading anew. What it asked for just before that belongs to what it shows now.
                message.has("since") -> page.entries.filter { it.at >= message.getLong("since") }.let { fresh ->
                    page.entries.removeAll(fresh)
                    open(tab, Page(withoutPart(url, isApp = true)).also { next -> earlierOf(tab, next.url)?.let { next.entries += it.entries; next.same += it.same }; fresh.asReversed().forEach { add(next, it) } })
                }
                else -> open(tab, Page(withoutPart(url)))
            }
            "frame" -> page.entries.removeAll { message.getInt("frame") in it.frames }
            "session" -> page.sessions[message.getString("origin")] = Session(message.optString("cookie"), message.optString("authorization"))
            "versions" -> offerVersions(page, url, Video.versions(message))
            "same" -> page.same += message.list("urls").toSet()
            "looking" -> page.looking += url
            "looked" -> page.looking -= url
            "about" -> learn(page, message)
            "locked" -> {
                page.isLocked = true
                page.entries.replaceAll { if (it.video.kind != "file" && message.optInt("frame") in it.frames) it.with(it.video.copy(isProtected = true)) else it }
            }
            "unknown" -> page.isUnknown = true
            "video" -> add(page, Entry(Video.from(message), message.optLong("at"), message.list("frames").mapNotNull { it.toIntOrNull() }.toSet(), message.list("children").toSet(), message.optBoolean("isPreview")))
        }
        pages[tab]?.let(::joinSame)
        onChange(tab)
    }

    private fun open(tab: Int, page: Page) {
        pages[tab]?.takeIf { it.url.isNotEmpty() || it.entries.isNotEmpty() }?.let { last -> earlier[tab] = (listOf(last) + earlier[tab].orEmpty().filter { it.url != last.url }).take(PAGES_KEPT) }
        pages[tab] = page
    }

    private fun earlierOf(tab: Int, address: String) = earlier[tab]?.firstOrNull { it.url == address }

    fun returnTo(tab: Int, url: String) {
        val address = withoutPart(url)
        if (pages[tab]?.url == address) return
        open(tab, earlierOf(tab, address) ?: Page(address))
        onChange(tab)
    }

    /** "#comments" is a place on a page. "#/film/5" is another page of a website that is an app. */
    private fun withoutPart(url: String, isApp: Boolean = false) = if (isApp && Regex("#!?/").containsMatchIn(url)) url else url.substringBefore('#')

    private fun add(page: Page, entry: Entry) {
        val video = entry.video
        // Sound effects and previews are not what anyone came for. YouTube sends its videos in pieces that cannot stand alone.
        if (video.kind == "file" && video.size in 1 until SMALLEST_FILE || video.host.endsWith("googlevideo.com")) return
        // The page went to another quality of the same film.
        page.entries.firstOrNull { old -> old.video.versions.any { entry.isAt(it.url) } }?.let { old -> page.entries.remove(old); page.entries.add(0, old); return }
        // A website may have one file at several addresses. Its size and name then agree, while two videos can easily be of one size.
        val same = page.entries.filter { it.video.url == video.url || it.video.kind == "file" && video.kind == "file" && it.video.size > 0 && it.video.size == video.size && it.video.fileName == video.fileName }
        page.entries.removeAll(same)
        // The website hands it over again, which says nothing new about how long it is.
        page.entries.add(0, entry.with(video.copy(heights = video.heights.ifEmpty { same.firstOrNull { it.video.kind == video.kind }?.video?.heights.orEmpty() }, duration = video.duration.takeIf { it > 0 } ?: same.maxOfOrNull { it.video.duration } ?: 0, versions = video.versions.ifEmpty { same.firstOrNull()?.video?.versions.orEmpty() }), entry.isPreview && same.all { it.isPreview }))
        joinParts(page)
    }

    /** The playlist of one quality is part of the stream above it. How long it is, and whether it is locked, is true for the whole stream. */
    private fun joinParts(page: Page) {
        for (whole in page.entries.filter { it.parts.isNotEmpty() }) {
            val parts = page.entries.filter { part -> part !== whole && whole.parts.any(part::isAt) }.ifEmpty { continue }
            page.entries.removeAll(parts)
            val index = page.entries.indexOf(whole).takeIf { it >= 0 } ?: continue
            page.entries[index] = whole.with(whole.video.copy(duration = maxOf(whole.video.duration, parts.maxOf { it.video.duration }), isProtected = whole.video.isProtected || parts.any { it.video.isProtected }, live = whole.video.live || parts.any { it.video.live }))
        }
    }

    /** Of a film that the page has as a stream and as files, the one with the better picture stays. Several languages are a reason to keep the stream. */
    private fun joinSame(page: Page) {
        for (addresses in page.same) {
            val (files, streams) = page.entries.filter { entry -> !entry.video.isProtected && (addresses.any(entry::isAt) || entry.video.versions.any { it.url in addresses }) }.partition { it.video.kind == "file" }
            val stream = streams.maxByOrNull { it.video.heights.firstOrNull() ?: 0 } ?: continue
            page.entries.removeAll(streams - stream)
            val best = files.maxOfOrNull { it.video.offered.firstOrNull() ?: 0 }?.takeIf { it > 0 } ?: continue
            val bestStream = stream.video.heights.firstOrNull() ?: 0
            when {
                best >= bestStream && stream.video.languages.size < 2 -> page.entries.remove(stream)
                best <= bestStream -> page.entries.removeAll(files)
            }
        }
    }

    private fun offerVersions(page: Page, url: String, versions: List<Version>) {
        val index = page.entries.indexOfFirst { it.isAt(url) }.takeIf { it >= 0 } ?: return
        val it = page.entries[index]
        // Another copy of the same film may have been first, with the same original.
        val others = page.entries.filter { other -> other !== it && versions.any { version -> other.isAt(version.url) || other.video.versions.any { it.url == version.url } } }
        page.entries[index] = it.with(it.video.copy(versions = (versions + others.flatMap { it.video.versions }).distinctBy { it.height }.sortedByDescending { it.height }))
        page.entries.removeAll(others)
    }

    /** What the player on the page says about a video. Without an address, a script feeds that player from the stream it loaded last. */
    private fun learn(page: Page, message: JSONObject) {
        val url = message.optString("url")
        val index = page.entries.indexOfFirst { if (url.isEmpty()) it.video.kind != "file" && message.optInt("frame") in it.frames else it.isAt(url) }.takeIf { it >= 0 } ?: return
        val entry = page.entries[index]
        val length = message.optLong("duration")
        val height = message.optInt("height")
        val video = entry.video.copy(duration = if (length > 0) length else entry.video.duration, heights = if (entry.video.kind == "file" && entry.video.heights.isEmpty() && height > 0) listOf(height) else entry.video.heights)
        page.entries[index] = entry.with(video, message.optBoolean("isPreview"))
    }

    /**
     * The film comes first. What is not even a third as long as the longest one is an advert or a trailer, and comes after it.
     * Then streams, the best picture first, and files from large to small. Among equals, the newest is at the top.
     */
    fun of(tab: Int): List<Video> {
        val page = pages[tab] ?: return emptyList()
        val videos = page.entries.filter { !it.isPreview && !it.video.isProtected }.map { it.video.copy(sessions = page.sessions + it.video.sessions) }
        val longest = videos.maxOfOrNull { it.duration } ?: 0
        return videos.sortedWith(compareBy<Video> { it.isSilent }.thenBy { !it.live && it.duration in 1 until longest / 3 }.thenBy { it.kind == "file" }
            .thenByDescending { if (it.kind == "file") it.size else (it.offered.firstOrNull() ?: 0).toLong() })
    }

    /** Whether a better quality of [video] may still turn up. */
    fun isLooking(tab: Int, video: Video) = pages[tab]?.looking?.run { video.url in this || video.asked in this } == true

    /** Whether the page in [tab] has a video that Visor can play. */
    fun isReady(tab: Tab) = !tab.isHome && Services.note(tab.host) == null && of(tab.number).isNotEmpty()

    /** Why there is nothing to play or save here, once the page has shown that it does have a video. */
    fun note(tab: Int): Note {
        val page = pages[tab] ?: return Note.NONE
        return if (page.entries.any { !it.isPreview && !it.video.isProtected }) Note.NONE else if (hasProtected(tab)) Note.PROTECTED else if (page.isUnknown) Note.UNKNOWN else Note.NONE
    }

    fun hasProtected(tab: Int) = pages[tab]?.run { isLocked || entries.any { it.video.isProtected } } == true

    fun forget(tab: Int) { pages.remove(tab); earlier.remove(tab) }
}
