package app.visor

import org.json.JSONObject
import kotlin.math.abs

/** The videos each tab has loaded. Kept in memory only. */
object Found {
    /** [frames] are the part of the page that the video is in, and the ones around it. [parts] belong to it and are no videos of their own. */
    private class Entry(val video: Video, val at: Long, val frames: Set<Int>, val parts: Set<String>, val isPreview: Boolean) {
        fun with(video: Video = this.video, isPreview: Boolean = this.isPreview) = Entry(video, at, frames, parts, isPreview)
        fun isAt(address: String) = address.isNotEmpty() && (video.url == address || video.asked == address)
    }

    /** Subtitles of the page, with the frame they are in and the ones around it, and when they turned up. */
    private class Words(val subtitle: Subtitle, val frames: Set<Int>, val at: Long)

    /** What someone plays on the page itself right now. A [duration] of 0 has no end. */
    private class Watching(val url: String, val duration: Long, val position: Long, val time: Long)

    private class Page(var url: String = "") {
        var watching: Watching? = null
        /** The lengths, in seconds, of the films that have gone into Oriel's player from this page. Each goes by itself only once. */
        val handedOver = mutableSetOf<Long>()
        /** By address, in the order in which the page has them. */
        val words = LinkedHashMap<String, Words>()
        /** The picture of each frame's video. */
        val posters = HashMap<Int, String>()
        val entries = mutableListOf<Entry>()
        val sessions = HashMap<String, Session>()
        /** Addresses of one film, as a stream and as files. */
        val same = mutableSetOf<Set<String>>()
        /** Videos for which better qualities are being asked for right now. */
        val looking = mutableSetOf<String>()
        var isLocked = false
        var isUnknown = false
        /** The player that the page shows in a frame of its own. */
        var player: String? = null
        /** What yt-dlp found for this page. */
        var offered: Video? = null
        /** The page went on to another address without loading anew, so its title and its picture may still be the earlier ones. */
        var isMoved = false
    }

    /** What a page without a video for Oriel has to say about that. */
    enum class Note { NONE, PROTECTED, UNKNOWN }

    private const val SMALLEST_FILE = 200_000L
    /** What is shorter is taken for an advert or a clip, and stays on its page. */
    private const val SHORTEST_FILM = 60_000L
    /** How long a film that started on the page is waited for, until the finder has it too. */
    private const val WAITS = 15_000L
    private const val PAGES_KEPT = 10
    /** Long enough to be the number of one video, not a year or a page of results. */
    private val NUMBER = Regex("[0-9]{5,}")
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
                message.optBoolean("isSame") -> { page.url = withoutPart(url); page.isMoved = true }
                // The page changed without loading anew. What it asked for just before that belongs to what it shows now.
                message.has("since") -> page.entries.filter { it.at >= message.getLong("since") }.let { fresh ->
                    page.entries.removeAll(fresh)
                    open(tab, Page(withoutPart(url, isApp = true)).also { next ->
                        next.isMoved = true
                        earlierOf(tab, next.url)?.let { next.entries += it.entries; next.same += it.same; next.words += it.words; next.posters += it.posters; next.offered = it.offered }
                        fresh.asReversed().forEach { add(next, it) }
                        next.words += page.words.filterValues { it.at >= message.getLong("since") }
                    })
                }
                else -> open(tab, Page(withoutPart(url)))
            }
            "frame" -> message.getInt("frame").let { gone -> page.entries.removeAll { gone in it.frames }; page.words.values.removeAll { gone in it.frames } }
            "player" -> page.player = url.takeIf { it.startsWith("http") }
            "poster" -> message.list("frames").firstOrNull()?.toIntOrNull()?.let { page.posters[it] = url }
            "subtitles" -> {
                val frames = message.list("frames").mapNotNull { it.toIntOrNull() }.toSet()
                // A website's subtitles come from the web. An address of another kind is not one of them.
                Video.subtitles(message, "list").filter { it.url.startsWith("http") }.forEach { subtitle ->
                    val known = page.words[subtitle.url]
                    // The player's own list says more than a file that was only seen to load.
                    if (known == null || known.subtitle.label.isEmpty() && subtitle.label.isNotEmpty()) page.words[subtitle.url] = Words(subtitle, frames, message.optLong("at"))
                }
            }
            "session" -> page.sessions[message.getString("origin")] = Session(message.optString("cookie"), message.optString("authorization"))
            "versions" -> offerVersions(page, url, Video.versions(message))
            "same" -> page.same += message.list("urls").toSet()
            "looking" -> page.looking += url
            "looked" -> page.looking -= url
            "about" -> learn(page, message)
            "watching" -> page.watching = Watching(url, message.optLong("duration"), message.optLong("position"), System.currentTimeMillis())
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
        // A website may have one file at several addresses, on several servers or with a new pass each time. Its size and the way to it
        // on the server, its name included, then agree, while two videos can easily be of one size and both be called "video.mp4".
        // The way is compared as it reads, since one address may write "/" where another writes "%2F".
        fun way(of: Video) = android.net.Uri.parse(of.url).path
        val same = page.entries.filter { it.video.url == video.url || it.video.kind == "file" && video.kind == "file" && it.video.size > 0 && it.video.size == video.size && way(it.video) == way(video) }
        page.entries.removeAll(same)
        // The website hands it over again, which says nothing new about how long it is.
        page.entries.add(0, entry.with(video.copy(heights = video.heights.ifEmpty { same.firstOrNull { it.video.kind == video.kind }?.video?.heights.orEmpty() }, duration = video.duration.takeIf { it > 0 } ?: same.maxOfOrNull { it.video.duration } ?: 0, versions = video.versions.ifEmpty { same.firstOrNull()?.video?.versions.orEmpty() }, isTall = video.isTall || same.any { it.video.isTall }), entry.isPreview && same.all { it.isPreview }))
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
        val video = entry.video.copy(duration = if (length > 0) length else entry.video.duration, heights = if (entry.video.kind == "file" && entry.video.heights.isEmpty() && height > 0) listOf(height) else entry.video.heights, isTall = entry.video.isTall || message.optBoolean("isTall"))
        page.entries[index] = entry.with(video, message.optBoolean("isPreview"))
    }

    /**
     * The film comes first. What is not even a third as long as the longest one is an advert or a trailer, and comes after it.
     * Then streams, the best picture first, and files from large to small. Among equals, the newest is at the top.
     */
    fun of(tab: Int): List<Video> {
        val page = pages[tab] ?: return emptyList()
        val videos = page.entries.filter { counts(page, it) && !it.video.isProtected }.map { entry ->
            // Words from the frame of the video, or from the page around it.
            val words = page.words.values.filter { entry.frames.isEmpty() || it.frames.isEmpty() || it.frames.first() in entry.frames }.map { it.subtitle }
            val poster = entry.frames.firstNotNullOfOrNull(page.posters::get) ?: page.posters[0].orEmpty()
            val sound = if (entry.video.kind == "file" && entry.video.isSilent) soundFor(page, entry) else null
            entry.video.copy(sessions = page.sessions + sound?.video?.sessions.orEmpty() + entry.video.sessions, subtitles = words, poster = poster,
                sound = sound?.let { Sound(it.video.url, it.video.size, it.video.type) }, isSilent = entry.video.isSilent && sound == null)
        }
        val longest = videos.maxOfOrNull { it.duration } ?: 0
        val inOrder = theOpenOne(page, sorted(videos, longest))
        val offered = page.offered ?: return inOrder
        return listOf(offered) + inOrder.filter { it.url != offered.url }
    }

    /**
     * A short clip without sound that goes round is decoration or a preview. Not so the one that the page's own address names:
     * a website of film clips shows the open one exactly like that.
     */
    private fun counts(page: Page, entry: Entry) = !entry.isPreview || numberOf(page)?.containsMatchIn(entry.video.url) == true

    /** The number that the page's address says is open, as 7100983 in ".../video/camera-7100983/", to be looked for in a video's address. */
    private fun numberOf(page: Page) = NUMBER.findAll(page.url.substringAfter("://").substringAfter('/', "").substringBefore('?')).lastOrNull()?.let { Regex("(?<![0-9])${it.value}(?![0-9])") }

    /**
     * A page that shows one video after another keeps the earlier ones. Where its address ends in a number that a video's
     * address has too, as ".../video/camera-7100983/" and ".../7100983-uhd.mp4", that video is the one that is open. It comes
     * first, and after the page has moved on it does not wear a picture that may belong to another. Where no address says
     * which is open and there are several files, the page's one picture is given to none of them.
     */
    private fun theOpenOne(page: Page, videos: List<Video>): List<Video> {
        val itsOwn = numberOf(page) ?: return unshared(videos)
        val (open, others) = videos.partition { itsOwn.containsMatchIn(it.url) }
        if (open.isEmpty()) return unshared(videos)
        return open.map { if (!page.isMoved || itsOwn.containsMatchIn(it.poster)) it else it.copy(poster = "") } + others
    }

    /**
     * A list of videos has one picture of its own, which is at most one video's. A video that is saved without a picture
     * gets one from its own film.
     */
    private fun unshared(videos: List<Video>): List<Video> {
        val files = videos.filter { it.kind == "file" && !it.isAudio }
        val shared = files.groupingBy { it.poster }.eachCount().filter { (poster, count) -> poster.isNotEmpty() && count > 1 }.keys
        return videos.map { if (it.kind == "file" && it.poster in shared) it.copy(poster = "") else it }
    }

    private fun sorted(videos: List<Video>, longest: Long): List<Video> {
        return videos.sortedWith(compareBy<Video> { it.isSilent }.thenBy { !it.live && it.duration in 1 until longest / 3 }.thenBy { it.kind == "file" }
            .thenByDescending { if (it.kind == "file") it.size else (it.offered.firstOrNull() ?: 0).toLong() })
    }

    /** The name of the video at [url] as the address of its page in [tab] says it, for a page whose title may be an earlier one's. */
    fun nameOpen(tab: Int, url: String): String? = pages[tab]?.takeIf { it.isMoved }?.let { nameInAddress(it.url, url) }

    /**
     * The name of a video that is in the address of its page, as "A candle by a book" in ".../a-candle-by-a-book-38609497/".
     * Such a website keeps the title of its list while one video after another is opened, and all of them would be called the same.
     */
    fun nameInAddress(page: String, video: String): String? {
        val last = page.substringBefore('?').substringBefore('#').trimEnd('/').substringAfterLast('/')
        val number = NUMBER.findAll(last).lastOrNull()?.takeIf { it.range.last == last.lastIndex }?.value ?: return null
        if (!Regex("(?<![0-9])$number(?![0-9])").containsMatchIn(video)) return null
        val words = last.dropLast(number.length).split('-', '_').filter { it.isNotBlank() }
        // One or two words are a kind of page more often than a name.
        return words.takeIf { it.size >= 3 }?.joinToString(" ")?.replaceFirstChar(Char::uppercaseChar)
    }

    /**
     * The file with the sound of a picture that has none: from the same frame and website, and as long, where both lengths are known.
     * Where two could be meant, none is taken, because a wrong sound is worse than none.
     */
    private fun soundFor(page: Page, picture: Entry): Entry? {
        val website = Network.site(picture.video.host)
        val length = picture.video.duration
        return page.entries.singleOrNull {
            it.video.kind == "file" && it.video.isAudio && !it.isPreview && !it.video.isProtected && it.frames.firstOrNull() == picture.frames.firstOrNull() &&
                Network.site(it.video.host) == website && (length == 0L || it.video.duration == 0L || abs(length - it.video.duration) < 2000)
        }
    }

    /**
     * The one of [videos] that someone has just started on the page in [tab], and where it is there, for Oriel's player to go
     * on with. Null when nothing was started, when it is not surely one of them, and after it was handed out once.
     */
    fun takeWatched(tab: Int, videos: List<Video>, now: Long = System.currentTimeMillis()): Pair<Video, Long>? {
        val page = pages[tab] ?: return null
        val seen = page.watching ?: return null
        val isLive = seen.duration == 0L
        if (now - seen.time > WAITS || !isLive && seen.duration < SHORTEST_FILM || hasProtected(tab)) return null
        val video = when {
            seen.url.startsWith("http") -> videos.firstOrNull { video -> video.url == seen.url || video.asked == seen.url || video.versions.any { it.url == seen.url } }
            isLive -> videos.singleOrNull { it.live }
            // A script feeds the page's player. The stream that is as long is the one, or the only stream, while nobody knows how long it is.
            else -> videos.firstOrNull { (it.kind != "file" || it.url == page.offered?.url) && abs(it.duration - seen.duration) < 2000 }
                ?: videos.singleOrNull()?.takeIf { it.kind != "file" && it.duration == 0L }
        } ?: return null
        page.watching = null
        return if (page.handedOver.add(seen.duration / 1000)) video to seen.position else null
    }

    /** What yt-dlp found for the page at [address] in [tab]. It comes before everything that the finder saw. */
    fun offer(tab: Int, address: String, video: Video) {
        pages.getOrPut(tab) { Page(withoutPart(address)) }.offered = video
        onChange(tab)
    }

    /** What the page at [address] was signed in with for its own website, as far as the finder has seen it, or null. */
    fun session(tab: Int, address: String): Session? = Network.website(address)?.let { website -> pages[tab]?.run { sessions[website] ?: entries.firstNotNullOfOrNull { it.video.sessions[website] } } }

    /** The address of the player that the page in [tab] shows in a frame of its own, or null. */
    fun player(tab: Int) = pages[tab]?.player

    /** Whether a better quality of [video] may still turn up. */
    fun isLooking(tab: Int, video: Video) = pages[tab]?.looking?.run { video.url in this || video.asked in this } == true

    /** Whether the page in [tab] has a video that Oriel can play. */
    fun isReady(tab: Tab) = !tab.isHome && !Services.isProtected(tab.host) && of(tab.number).isNotEmpty()

    /** Why there is nothing to play or save here, once the page has shown that it does have a video. */
    fun note(tab: Int): Note {
        val page = pages[tab] ?: return Note.NONE
        return if (page.offered != null || page.entries.any { counts(page, it) && !it.video.isProtected }) Note.NONE else if (hasProtected(tab)) Note.PROTECTED else if (page.isUnknown) Note.UNKNOWN else Note.NONE
    }

    fun hasProtected(tab: Int) = pages[tab]?.run { isLocked || entries.any { it.video.isProtected } } == true

    fun forget(tab: Int) { pages.remove(tab); earlier.remove(tab) }
}
