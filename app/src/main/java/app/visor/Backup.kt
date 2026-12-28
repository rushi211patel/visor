package app.visor

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * One file with what Oriel remembers, written where the user chooses and read from where the user picks it. It never holds
 * anything of private tabs or private videos, and not the saved videos themselves, which are far too large for such a file.
 */
object Backup {
    const val TYPE = "application/json"
    /** More than any backup of Oriel can be, so a wrong file is not read without end. */
    const val MOST = 20_000_000
    private const val FORMAT = 1
    /** What belongs to this phone only, and never comes back from a file. Some of it stays behind after a private video is deleted. */
    private val OF_PHONE = listOf("copy ", "converted ", "data ", "trouble ", "seen ", "tall ", "words ", "whole sound ")
    /** What is known about one video, by the word in front of its name in the file. The place in a video has no word. */
    private val OF_VIDEO = listOf("length ", "name ", "marks ", "choices ", "fav ", "done ")

    /** What a backup holds, read and checked, but not yet taken over. */
    class Content(
        val made: Long,
        val settings: Map<String, Any>,
        val bookmarks: List<Bookmark>,
        val history: List<Memory.Visit>,
        val websites: List<Memory.Visit>,
        val later: List<Memory.Visit>,
        val tabs: List<Memory.Visit>,
        val films: List<Memory.Film>,
        val videos: Map<String, Any>,
        val playlists: List<Playlist>,
    ) {
        /** "12 bookmarks, 40 pages of history, 3 websites" */
        fun describe(): String {
            fun count(number: Int, one: String, many: String) = if (number == 0) null else "$number ${if (number == 1) one else many}"
            return listOfNotNull(count(bookmarks.size, "bookmark", "bookmarks"), count(history.size, "page of history", "pages of history"), count(websites.size, "website", "websites"),
                count(later.size, "video to watch later", "videos to watch later"), count(tabs.size, "open tab", "open tabs")).joinToString(", ").ifEmpty { "Settings only" }
        }
    }

    fun name(now: Long = System.currentTimeMillis()) = "Oriel backup ${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))}.json"

    /** [hidden] are the numbers of the saved private videos, about which nothing goes into the file. */
    fun write(hidden: Set<String>, now: Long = System.currentTimeMillis()): String {
        fun pages(list: List<Memory.Visit>) = JSONArray(list.map { JSONObject().put("url", it.url).put("title", it.title).put("time", it.time) })
        val videos = Memory.videoMemory().filterKeys { key -> aboutVideo(key) != null && aboutVideo(key) !in hidden }
        return JSONObject()
            .put("app", "Oriel").put("format", FORMAT).put("made", now)
            .put("settings", JSONObject(Memory.settings()))
            .put("bookmarks", JSONArray(Memory.bookmarks.map { JSONObject().put("url", it.url).put("title", it.title).put("folder", it.folder) }))
            .put("history", pages(Memory.visits))
            .put("websites", pages(Memory.sites))
            .put("later", pages(Memory.later))
            .put("tabs", pages(Memory.openTabs))
            .put("films", JSONArray(Memory.films.filter { it.key !in hidden }.map { JSONObject().put("title", it.title).put("key", it.key).put("saved", it.isSaved).put("position", it.position).put("length", it.length) }))
            .put("videos", JSONObject(videos))
            .put("playlists", JSONArray(Memory.playlists.map { list -> JSONObject().put("name", list.name).put("keys", JSONArray(list.keys - hidden)) }))
            .toString(1)
    }

    /** Which video an entry is about, or null for what belongs to this phone only, such as where a copy lies. */
    private fun aboutVideo(key: String): String? = OF_VIDEO.firstOrNull(key::startsWith)?.let { key.removePrefix(it) }
        ?: key.takeUnless { OF_PHONE.any(key::startsWith) || "opened " in it }

    private fun isWeb(url: String) = url.startsWith("https://") || url.startsWith("http://")

    /** Null for a file that is no backup of Oriel. Anything in it that does not fit is left out. */
    fun read(text: String): Content? = runCatching {
        val file = JSONObject(text)
        if (file.getString("app") !in setOf("Oriel", "Visor") || file.getInt("format") > FORMAT) return null
        fun <T : Any> entries(name: String, read: (JSONObject) -> T?): List<T> {
            val array = file.optJSONArray(name) ?: return emptyList()
            return (0 until array.length()).mapNotNull { at -> runCatching { read(array.getJSONObject(at)) }.getOrNull() }
        }
        fun pages(name: String) = entries(name) { Memory.Visit(it.getString("url"), it.getString("title"), it.optLong("time")).takeIf { page -> isWeb(page.url) } }
        fun values(name: String) = file.optJSONObject(name)?.let { all -> all.keys().asSequence().associateWith { all.get(it) } }.orEmpty()
        Content(
            file.optLong("made"),
            values("settings").mapValues { (_, value) -> if (value is JSONArray) List(value.length()) { value.getString(it) }.toSet() else value },
            entries("bookmarks") { Bookmark(it.getString("url"), it.getString("title"), it.optString("folder")).takeIf { mark -> isWeb(mark.url) } },
            pages("history"), pages("websites"), pages("later"), pages("tabs"),
            entries("films") {
                Memory.Film(it.getString("title"), it.getString("key"), it.getBoolean("saved"), it.getLong("position"), it.getLong("length"))
                    .takeIf { film -> film.isSaved || isWeb(film.key) || film.key.startsWith("content://media/") }
            },
            values("videos").filterKeys { aboutVideo(it) != null },
            entries("playlists") { list -> list.getJSONArray("keys").let { keys -> Playlist(list.getString("name"), (0 until keys.length()).map(keys::getString)).takeIf { it.name.isNotBlank() } } },
        )
    }.getOrNull()

    /** Adds what the file holds to what is here. Nothing is removed. The settings become those of the file. */
    fun restore(content: Content) {
        Memory.restoreSettings(content.settings)
        Memory.bookmarks = (Memory.bookmarks + content.bookmarks).distinctBy { it.url }
        Memory.returnVisits(content.history)
        // Where the websites on the start screen were never touched, they are the ones of the file, not those Oriel came with.
        if (content.websites.isNotEmpty()) Memory.sites = if (Memory.hasOwnSites) (Memory.sites + content.websites).distinctBy { it.url } else content.websites
        Later.restore(content.later)
        content.films.reversed().filter { film -> Memory.films.none { it.key == film.key } }.forEach { Memory.addFilm(it) }
        Memory.restoreVideoMemory(content.videos)
        // A playlist that is here under the same name gets the videos that it lacks.
        val here = Memory.playlists
        Memory.playlists = here.map { list -> list.copy(keys = (list.keys + content.playlists.filter { it.name.equals(list.name, true) }.flatMap { it.keys }).distinct()) } +
            content.playlists.filter { new -> here.none { it.name.equals(new.name, true) } }
    }
}
