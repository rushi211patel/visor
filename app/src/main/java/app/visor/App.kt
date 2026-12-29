package app.visor

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

/** The browser engine starts this class in each of its own processes too, so it must stay this small. */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        context = this
        // What is added from now on is marked as new until it is played. What was there before is not.
        Memory.newSince
    }

    companion object { lateinit var context: Context private set }
}

/** What the app remembers between visits. It stays on the phone. */
object Memory {
    private const val VISITS_KEPT = 500
    private const val FILMS_KEPT = 10
    private val store: SharedPreferences by lazy { App.context.getSharedPreferences("memory", Context.MODE_PRIVATE) }
    private val positions: SharedPreferences by lazy { App.context.getSharedPreferences("positions", Context.MODE_PRIVATE) }

    /** [time] is 0 for the websites on the start screen, and for pages that an older version of Oriel kept. */
    data class Visit(val url: String, val title: String, val time: Long = 0)

    /** The film to continue on the start screen. It says where the film was, never the address of the video itself. */
    data class Film(val title: String, /** The page, the number of the download, or the place on the phone. */ val key: String, val isSaved: Boolean, val position: Long, val length: Long) {
        val isOnPhone get() = key.startsWith("content:")
        val left get() = if (length > 0) readableLength(length - position) + " left" else ""
        val part get() = if (length > 0) position.toFloat() / length else 0f
    }

    /** The switches of the protection screen. All start on, except that every tab is private. */
    enum class Rule { POPUPS, DANGER, FOLLOWING, PRIVATE }
    fun has(rule: Rule) = store.getBoolean("rule_$rule", rule != Rule.PRIVATE)
    fun set(rule: Rule, on: Boolean) = store.edit { putBoolean("rule_$rule", on) }

    /** Light, dark, or whatever the phone is set to. */
    enum class Theme { SYSTEM, LIGHT, DARK }
    var theme: Theme
        get() = Theme.entries.getOrElse(store.getInt("theme", 0)) { Theme.SYSTEM }
        set(value) = store.edit { putInt("theme", value.ordinal) }

    /** What happens when a video that was stopped partway is opened again. */
    enum class Start { RESUME, BEGINNING, ASK }
    var start: Start
        get() = Start.entries.getOrElse(store.getInt("start", 0)) { Start.RESUME }
        set(value) = store.edit { putInt("start", value.ordinal) }

    /** Whether the brightness and the volume that are set over a video are there again for the next one. */
    var keepsLevels: Boolean
        get() = store.getBoolean("keeps_levels", true)
        set(value) = store.edit {
            putBoolean("keeps_levels", value)
            if (!value) listOf("brightness", "volume_speaker", "volume_headphones").forEach(::remove)
        }

    /** From 0 to 1. -1 while the phone decides. */
    var brightness: Float
        get() = store.getFloat("brightness", -1f)
        set(value) = store.edit { putFloat("brightness", value) }

    /** From 0 to 1, or -1 while none was set. Headphones keep their own, so a level for the speaker never reaches the ears. */
    fun volume(onHeadphones: Boolean): Float = store.getFloat(if (onHeadphones) "volume_headphones" else "volume_speaker", -1f)
    fun setVolume(onHeadphones: Boolean, level: Float) = store.edit { putFloat(if (onHeadphones) "volume_headphones" else "volume_speaker", level) }

    /** Where the copy of a saved video is in the phone's gallery, or null. */
    fun copy(of: String): String? = positions.getString("copy $of", null)
    fun setCopy(of: String, place: String?) = positions.edit { if (place == null) { remove("copy $of"); remove("converted $of"); remove("whole sound $of"); remove("words $of") } else putString("copy $of", place) }
    /** The copy holds every sound language. */
    fun hasAllSound(of: String) = positions.getBoolean("whole sound $of", false)
    fun setAllSound(of: String, on: Boolean) = positions.edit { if (on) putBoolean("whole sound $of", true) else remove("whole sound $of") }
    /** The subtitle files lie beside the copy. */
    fun hasWords(of: String) = positions.getBoolean("words $of", false)
    fun setWords(of: String, on: Boolean) = positions.edit { if (on) putBoolean("words $of", true) else remove("words $of") }

    /** Whether the phone had to convert that copy, so that it is not the original quality. */
    fun isConverted(of: String) = positions.getBoolean("converted $of", false)
    fun setConverted(of: String, isConverted: Boolean) = positions.edit { if (isConverted) putBoolean("converted $of", true) else remove("converted $of") }

    /** The name that the user gave a saved video, or null while it has its own. */
    fun name(of: String): String? = positions.getString("name $of", null)
    fun setName(of: String, name: String?) = positions.edit { if (name.isNullOrBlank()) remove("name $of") else putString("name $of", name) }

    /** Whether a film that is started on a website goes on in Oriel's player. */
    var playsInOriel: Boolean
        get() = store.getBoolean("in_oriel", true)
        set(value) = store.edit { putBoolean("in_oriel", value) }

    /** Whether a video goes on as sound when the screen goes off. */
    var playsScreenOff: Boolean
        get() = store.getBoolean("screen_off", true)
        set(value) = store.edit { putBoolean("screen_off", value) }

    /** Whether saving a large video on mobile data is asked about first. */
    var asksOnData: Boolean
        get() = store.getBoolean("asks_on_data", true)
        set(value) = store.edit { putBoolean("asks_on_data", value) }

    /** Whether this download may go on over mobile data: the user started it there, or said to. */
    fun mayUseData(of: String): Boolean = positions.getBoolean("data $of", false)
    fun setMayUseData(of: String, on: Boolean) = positions.edit { if (on) putBoolean("data $of", true) else remove("data $of") }

    /** How large subtitles are drawn, against the size that the phone's own caption settings give. */
    enum class CaptionSize(val title: String, val scale: Float) { SMALL("Small", 0.75f), NORMAL("Normal", 1f), LARGE("Large", 1.35f), HUGE("Huge", 1.75f) }
    var captionSize: CaptionSize
        get() = CaptionSize.entries.getOrElse(store.getInt("captions", CaptionSize.NORMAL.ordinal)) { CaptionSize.NORMAL }
        set(value) = store.edit { putInt("captions", value.ordinal) }

    /** The gestures on a video in Oriel's player. All are on until one is switched off. */
    enum class Gesture(val title: String, val detail: String) {
        SKIP("Double tap to skip", "Left or right side of the video"),
        HOLD("Hold for double speed", "While the finger rests on the video"),
        SLIDE("Slide sideways to move", "To find a place in the video"),
        LEVELS("Slide for brightness and volume", "Left and right side of the video"),
        SWIPE("Swipe up and down", "In the middle of the video: up for what is next, down for a small window"),
    }
    fun has(gesture: Gesture) = store.getBoolean("gesture_$gesture", true)
    fun set(gesture: Gesture, on: Boolean) = store.edit { putBoolean("gesture_$gesture", on) }

    /** What can stand on the film in full screen, one tap away, besides being under the three dots. The order here is their order on the film. */
    enum class Pin(val title: String, val icon: Int, /** As it is written below its sign, where it is chosen. */ val short: String = title) {
        FILL("Zoom", R.drawable.ic_fit),
        SPEED("Speed", R.drawable.ic_speed),
        TIMER("Sleep timer", R.drawable.ic_timer, "Sleep"),
        REPEAT("Repeat", R.drawable.ic_repeat),
        SHUFFLE("Shuffle", R.drawable.ic_shuffle),
        MUTE("Mute", R.drawable.ic_mute),
        PIP("Small window", R.drawable.ic_pip, "Small\nwindow"),
        LISTEN("Only listen", R.drawable.ic_listen, "Listen"),
        QUALITY("Quality", R.drawable.ic_settings),
        JUMP("Jump to time", R.drawable.ic_clock, "Jump to\ntime"),
        BOOKMARKS("Bookmarks and chapters", R.drawable.ic_bookmark, "Bookmarks"),
        PICTURE("Save this picture", R.drawable.ic_camera, "Save\npicture"),
        ;
        // Up next, turning the screen and saving have places of their own on the player.
    }
    fun has(pin: Pin) = store.getBoolean("pin_$pin", pin == Pin.FILL)
    fun set(pin: Pin, on: Boolean) = store.edit { putBoolean("pin_$pin", on) }

    /** Whether the time at the end of the bar says how much is left, not how long the video is. */
    var showsTimeLeft: Boolean
        get() = store.getBoolean("time_left", false)
        set(value) = store.edit { putBoolean("time_left", value) }

    /** How far one skip goes, in seconds. */
    val SKIPS = listOf(5, 10, 15, 30)
    var skipSeconds: Int
        get() = store.getInt("skip", 10).takeIf { it in SKIPS } ?: 10
        set(value) = store.edit { putInt("skip", value) }

    var soundStyle: SoundStyle
        get() = SoundStyle.entries.getOrElse(store.getInt("sound_style", 0)) { SoundStyle.NORMAL }
        set(value) = store.edit { putInt("sound_style", value.ordinal) }

    /** How subtitles look. [PHONE] is what the phone's own caption settings say, and keeps what a subtitle file brings. */
    enum class CaptionLook(val title: String) { PHONE("Usual"), WHITE("White on black"), YELLOW("Yellow"), OUTLINE("Outline") }
    var captionLook: CaptionLook
        get() = CaptionLook.entries.getOrElse(store.getInt("caption_look", 0)) { CaptionLook.PHONE }
        set(value) = store.edit { putInt("caption_look", value.ordinal) }

    var audioLanguage: String?
        get() = store.getString("audio", null)
        set(value) = store.edit { putString("audio", value) }

    /** Which subtitles come on by themselves: a language, "" for whichever a video has, or null for none. */
    var captionLanguage: String?
        get() = store.getString("caption_language", null)
        set(value) = store.edit { if (value == null) remove("caption_language") else putString("caption_language", value) }

    /** "Off" was chosen among the subtitles. Until then, a video that asks for its own to be shown gets that. */
    var isCaptionOff: Boolean
        get() = store.getBoolean("captions_off", false)
        set(value) = store.edit { putBoolean("captions_off", value) }

    /** What Save takes where no quality was picked on the card. */
    var downloadHeight = ORIGINAL

    /** How large the text of websites is, in percent. */
    var textSize: Int
        get() = store.getInt("text", 100).coerceIn(80, 150)
        set(value) = store.edit { putInt("text", value) }

    fun isFavourite(of: String) = positions.getBoolean("fav $of", false)
    fun setFavourite(of: String, on: Boolean) = positions.edit { if (on) putBoolean("fav $of", true) else remove("fav $of") }

    /** Whether a video was once watched to its end. */
    fun isDone(of: String) = positions.getBoolean("done $of", false)
    fun setDone(of: String, on: Boolean) = positions.edit { if (on) putBoolean("done $of", true) else remove("done $of") }

    var playlists: List<Playlist>
        get() = runCatching {
            val array = JSONArray(store.getString("playlists", "[]"))
            List(array.length()) { at -> array.getJSONObject(at).run { val keys = getJSONArray("keys"); Playlist(getString("name"), List(keys.length()) { keys.getString(it) }) } }
        }.getOrDefault(emptyList())
        set(value) = store.edit { putString("playlists", JSONArray(value.map { JSONObject().put("name", it.name).put("keys", JSONArray(it.keys)) }).toString()) }

    /** Whether the videos lie in a grid of large pictures, not in a list. */
    var isGrid: Boolean
        get() = store.getBoolean("grid", false)
        set(value) = store.edit { putBoolean("grid", value) }

    /** Whether the order of a list is turned round: oldest first, Z to A, and so on. */
    var isReversed: Boolean
        get() = store.getBoolean("reversed", false)
        set(value) = store.edit { putBoolean("reversed", value) }
    /** The order of the videos on the phone. */
    var order: PhoneVideos.Order
        get() = PhoneVideos.Order.entries.getOrElse(store.getInt("order", 0)) { PhoneVideos.Order.NEWEST }
        set(value) = store.edit { putInt("order", value.ordinal) }

    /** DuckDuckGo until another is chosen, as it does not keep who searched for what. */
    var searchEngine: SearchEngine
        get() = SearchEngine.entries.getOrElse(store.getInt("search", 0)) { SearchEngine.DUCKDUCKGO }
        set(value) = store.edit { putInt("search", value.ordinal) }

    /** The search of the user's own, for [SearchEngine.OWN]. */
    var ownSearch: String
        get() = store.getString("own_search", null).orEmpty()
        set(value) = store.edit { putString("own_search", value) }

    /** Whether the search engine proposes words while something is typed. See [Suggestions]. */
    var suggests: Boolean
        get() = store.getBoolean("suggests", false)
        set(value) = store.edit { putBoolean("suggests", value) }

    /** Whether every website opens as on a computer. */
    /** The parts of the start screen that can be left out. The question and the search always stay. */
    enum class HomePart(val title: String, val detail: String) {
        WATCHING("Continue watching", "The films stopped partway"),
        LATER("Watch later", "What you kept for later"),
        SITES("Websites", "Your websites, and the way to add one"),
        VISITED("Visited lately", "The pages opened lately"),
    }

    fun shows(part: HomePart) = store.getBoolean("home_${part.name}", true)
    fun setShows(part: HomePart, on: Boolean) = store.edit { putBoolean("home_${part.name}", on) }

    var allDesktop: Boolean
        get() = store.getBoolean("desktop", false)
        set(value) = store.edit { putBoolean("desktop", value); remove("desktop_others") }

    /** The websites for which the opposite of [allDesktop] was chosen, such as "archive.org". */
    private val desktopOthers: Set<String> get() = store.getStringSet("desktop_others", null).orEmpty()
    fun isDesktop(url: String): Boolean = desktopOthers.let { others -> allDesktop != (others.isNotEmpty() && Address.site(url) in others) }
    fun setDesktop(site: String, on: Boolean) = store.edit { putStringSet("desktop_others", if (on == allDesktop) desktopOthers - site else desktopOthers + site) }

    var lastUpdateCheck: Long
        get() = store.getLong("update", 0)
        set(value) = store.edit { putLong("update", value) }

    /** When to ask again about an update that the user put off. */
    var askAboutUpdateAt: Long
        get() = store.getLong("ask_update", 0)
        set(value) = store.edit { putLong("ask_update", value) }

    /** The update that waits until Android lets Oriel install it. Android closes the app when that permission changes. */
    var waitingUpdate: Int
        get() = store.getInt("waiting_update", 0)
        set(value) = store.edit(commit = true) { putInt("waiting_update", value) }

    var visits: List<Visit>
        get() = read("visits")
        private set(value) = write("visits", value)

    var openTabs: List<Visit>
        get() = read("tabs")
        set(value) = write("tabs", value)

    /** The websites on the start screen. */
    var sites: List<Visit>
        get() = if (store.contains("sites")) read("sites") else listOf(
            Visit("https://m.youtube.com/", "YouTube"), Visit("https://archive.org/details/feature_films", "Archive"))
        set(value) = write("sites", value)

    /** What is kept to watch later, the newest first. See [Later]. */
    var later: List<Visit>
        get() = read("later")
        set(value) = write("later", value)

    /** Pages kept by the user. See [Bookmarks]. They are looked at with every letter that is typed. */
    var bookmarks: List<Bookmark>
        get() = marked ?: runCatching {
            val array = JSONArray(store.getString("bookmarks", "[]"))
            List(array.length()) { array.getJSONObject(it).run { Bookmark(getString("url"), getString("title"), optString("folder")) } }
        }.getOrDefault(emptyList()).also { marked = it }
        set(value) {
            marked = value
            store.edit { putString("bookmarks", JSONArray(value.map { JSONObject().put("url", it.url).put("title", it.title).apply { if (it.folder.isNotEmpty()) put("folder", it.folder) } }).toString()) }
        }
    private var marked: List<Bookmark>? = null

    /**
     * Where each of [openTabs] has been, as the browser engine writes it, in the same order, and empty where nothing is known.
     * It can be long, so it is kept apart from the settings, which are read far more often.
     */
    var tabStates: List<String>
        get() = runCatching { JSONArray(pasts.getString("states", "[]")).let { array -> List(array.length()) { array.getString(it) } } }.getOrDefault(emptyList())
        set(value) = pasts.edit { putString("states", JSONArray(value).toString()) }
    private val pasts: SharedPreferences by lazy { App.context.getSharedPreferences("tab_history", Context.MODE_PRIVATE) }

    /** Films that were started and not finished, the newest first. */
    var films: List<Film>
        get() = runCatching {
            // Earlier versions kept only the last film.
            val list = store.getString("films", null)?.let(::JSONArray) ?: JSONArray().apply { store.getString("last", null)?.let { put(JSONObject(it)) } }
            List(list.length()) { list.getJSONObject(it).run { Film(getString("title"), getString("key"), getBoolean("saved"), getLong("position"), getLong("length")) } }
        }.getOrDefault(emptyList())
        private set(value) = store.edit {
            remove("last")
            putString("films", JSONArray(value.map { it.run { JSONObject().put("title", title).put("key", key).put("saved", isSaved).put("position", position).put("length", length) } }).toString())
        }

    /** The film on the start screen. */
    val last: Film? get() = films.firstOrNull()

    /** Puts [film] first. Returns the ones that no longer fit in the list. */
    fun watched(film: Film): List<Film> {
        val list = listOf(film) + films.filter { it.key != film.key }
        films = list.take(FILMS_KEPT)
        return list.drop(FILMS_KEPT)
    }

    /** The same film under another name, in the same place. */
    fun renameFilm(key: String, title: String) = renameFilms(mapOf(key to title))
    /** For many at once, so that the list is read and written only once. */
    fun renameFilms(titles: Map<String, String>) {
        val kept = films
        if (kept.any { titles[it.key].let { title -> title != null && title != it.title } }) films = kept.map { film -> titles[film.key]?.let { film.copy(title = it) } ?: film }
    }

    /** A saved video went on to the phone, where it goes by another address. */
    fun moveFilm(from: String, to: String) { if (films.any { it.key == from }) films = films.map { if (it.key == from) it.copy(key = to, isSaved = false) else it } }

    fun forgetFilm(key: String) { if (films.any { it.key == key }) films = films.filter { it.key != key } }

    /** What the address field may offer. A private tab shows none of the history, as its start screen shows none. */
    fun suggestions(isPrivate: Boolean): List<Visit> = if (isPrivate) emptyList() else visits

    fun visited(url: String, title: String) {
        if (!url.startsWith("http") || Address.isSearch(url)) return
        visits = (listOf(Visit(url, title.ifBlank { url }, System.currentTimeMillis())) + visits.filter { it.url != url && !Address.isSearch(it.url) }).take(VISITS_KEPT)
    }

    /** Takes pages out of the history. Returns them, for whoever changes their mind. */
    fun forgetVisits(which: (Visit) -> Boolean): List<Visit> {
        val (gone, kept) = visits.partition(which)
        if (gone.isNotEmpty()) visits = kept
        return gone
    }

    fun returnVisits(gone: List<Visit>) { visits = (visits + gone).distinctBy { it.url }.sortedByDescending { it.time }.take(VISITS_KEPT) }

    // How saving goes

    // Files that websites handed over, the newest first. What was taken in a private tab is not listed.

    data class Kept(val name: String, val uri: String, val size: Long, val time: Long)
    val files: List<Kept> get() = store.getString("files", null).orEmpty().lines().mapNotNull { line ->
        line.split('\t').takeIf { it.size == 4 }?.let { Kept(it[0], it[1], it[2].toLongOrNull() ?: 0, it[3].toLongOrNull() ?: 0) }
    }
    fun keepFiles(files: List<Kept>) = store.edit { putString("files", files.take(200).joinToString("\n") { "${it.name.replace('\t', ' ').replace('\n', ' ')}\t${it.uri}\t${it.size}\t${it.time}" }) }

    // Videos that have not been played yet

    /** When Oriel started to tell new videos apart. */
    val newSince: Long get() = store.getLong("new_since", 0).takeIf { it > 0 } ?: System.currentTimeMillis().also { store.edit { putLong("new_since", it) } }
    fun markSeen(of: String) = positions.edit { putBoolean("seen $of", true) }
    /** A saved video or one of the phone, that came at [added] and has not been played. */
    fun isNew(of: String, added: Long) = added > newSince && position(of) == 0L && !isDone(of) && !positions.getBoolean("seen $of", false)

    // Protected video, which a website was allowed to play

    /** Each is the website that one is on, a space, and the one that asked. */
    private val protectedPlayers get() = store.getStringSet("protected", null).orEmpty()
    fun allowsProtected(site: String, by: String) = "$site $by" in protectedPlayers
    fun protectedPlayersOf(site: String) = protectedPlayers.filter { it.substringBefore(' ') == site }
    fun allowProtected(site: String, by: String) = store.edit { putStringSet("protected", protectedPlayers + "$site $by") }
    fun setProtected(site: String, players: List<String>) = store.edit { putStringSet("protected", protectedPlayers.filterNot { it.substringBefore(' ') == site }.toSet() + players) }

    fun position(of: String): Long = positions.getLong(of, 0)
    fun setPosition(of: String, position: Long) {
        positions.edit { if (position > 0) putLong(of, position) else remove(of) }
        placesKept++
    }
    /** Goes up whenever a place in a video is kept, so that a screen knows whether what it has drawn is still true. */
    var placesKept = 0
        private set

    /** What was chosen for one video. See [Choices]. */
    fun choices(of: String): Choices = Choices.read(positions.getString("choices $of", null))
    fun setChoices(of: String, choices: Choices) = positions.edit { choices.write()?.let { putString("choices $of", it) } ?: remove("choices $of") }

    /** Whether a video stood upright when it was last played, so that it opens so. Only those are noted, as most are wide. */
    fun isTall(of: String) = positions.getBoolean("tall $of", false)
    fun setTall(of: String, isTall: Boolean) = positions.edit { putBoolean("tall $of", isTall) }
    /** Whether it was ever seen to stand upright or not. */
    fun knowsShape(of: String) = positions.contains("tall $of")

    /** How long a saved film is, in milliseconds. 0 until that is known. */
    fun length(of: String): Long = positions.getLong("length $of", 0)
    fun setLength(of: String, length: Long) = positions.edit { if (length > 0) putLong("length $of", length) else remove("length $of") }

    /** Moments of a video that the user marked, in milliseconds, the earliest first. */
    fun marks(of: String): List<Long> = positions.getString("marks $of", null)?.split(",")?.mapNotNull { it.toLongOrNull() }.orEmpty()
    fun setMarks(of: String, marks: List<Long>) = positions.edit { if (marks.isEmpty()) remove("marks $of") else putString("marks $of", marks.sorted().distinct().joinToString(",")) }

    /** Where a saved video went on the phone, as its height, a tab and the address. Or null. */
    fun savedAs(of: String): String? = positions.getString("saved $of", null)
    fun setSavedAs(of: String, line: String?) = positions.edit { if (line == null) remove("saved $of") else putString("saved $of", line) }

    /** The subtitle files that lie beside the video at [place], so that Oriel's player offers them. */
    fun beside(place: String): List<Subtitle> = positions.getString("beside $place", null)?.lines().orEmpty().mapNotNull { line ->
        line.split('\t').takeIf { it.size == 3 }?.let { Subtitle(it[0], it[1], kind = it[2]) }
    }
    fun setBeside(place: String, words: List<Subtitle>) = positions.edit { if (words.isEmpty()) remove("beside $place") else putString("beside $place", words.joinToString("\n") { "${it.url}\t${it.language}\t${it.kind}" }) }

    /** The folder that the user chose for finished files, or null for Download/Oriel. See [Folder]. */
    var saveFolder: String?
        get() = store.getString("save_folder", null)
        set(value) = store.edit { if (value == null) remove("save_folder") else putString("save_folder", value) }

    /** Why a finished download is not on the phone yet, or null. */
    fun unmoved(of: String): String? = positions.getString("unmoved $of", null)
    fun setUnmoved(of: String, why: String?) = positions.edit { if (why == null) remove("unmoved $of") else putString("unmoved $of", why) }

    /** Why saving a video failed, so the list can still say it tomorrow. */
    fun trouble(of: String): Downloads.Trouble = Downloads.Trouble.entries.getOrElse(positions.getInt("trouble $of", 0)) { Downloads.Trouble.OTHER }
    fun setTrouble(of: String, trouble: Downloads.Trouble) = positions.edit { if (trouble == Downloads.Trouble.NONE) remove("trouble $of") else putInt("trouble $of", trouble.ordinal) }

    /** Forgets what was visited and watched. What belongs to saved films stays with them. */
    fun clear() {
        visits = emptyList()
        films = emptyList()
        later = emptyList()
        store.edit { remove("desktop_others"); remove("protected"); remove("files") }
        Unfinished.clear()
        positions.edit { positions.all.keys.filter { !it.startsWith("length ") && !it.startsWith("trouble ") && !it.startsWith("copy ") && !it.startsWith("converted ") && !it.startsWith("whole sound ") && !it.startsWith("words ") && !it.startsWith("saved ") && !it.startsWith("beside ") && !it.startsWith("unmoved ") && !it.startsWith("name ") && !it.startsWith("fav ") && !it.startsWith("seen ") && !(it.startsWith("marks ") && !it.startsWith("marks http")) && !(it.startsWith("choices ") && !it.startsWith("choices http")) }.forEach(::remove) }
    }

    // What goes into a backup, and comes back from one. See [Backup].

    /** The choices that travel to another phone. */
    private val numbers = listOf("theme", "start", "captions", "caption_look", "skip", "sound_style", "text", "order", "search")
    private val words = listOf("audio", "caption_language", "own_search")
    private val switches get() = listOf("keeps_levels", "screen_off", "asks_on_data", "desktop", "suggests", "captions_off", "in_oriel", "grid", "reversed", "time_left") + HomePart.entries.map { "home_$it" } + Gesture.entries.map { "gesture_$it" } + Pin.entries.map { "pin_$it" } + Rule.entries.map { "rule_$it" }

    fun settings(): Map<String, Any> = store.all.entries.mapNotNull { (key, value) ->
        if (value != null && (key in numbers || key in words || key in switches || key == "desktop_others")) key to (if (value is Set<*>) org.json.JSONArray(value) else value) else null
    }.toMap()

    /** Only what is known, and only where it is of the right sort. */
    fun restoreSettings(from: Map<String, Any>) = store.edit {
        from.forEach { (key, value) ->
            when {
                key in numbers && value is Int -> putInt(key, value)
                key in words && value is String -> putString(key, value)
                key in switches && value is Boolean -> putBoolean(key, value)
                key == "desktop_others" && value is Set<*> -> putStringSet(key, value.filterIsInstance<String>().toSet())
            }
        }
    }

    /** What is kept about single videos, such as where each was stopped. */
    fun videoMemory(): Map<String, Any> = positions.all.entries.mapNotNull { (key, value) -> value?.let { key to it } }.toMap()

    /** Only what is not known here yet, so a newer place in a video is not set back. */
    fun restoreVideoMemory(from: Map<String, Any>) = positions.edit {
        from.filterKeys { !positions.contains(it) }.forEach { (key, value) ->
            when {
                value is String && (key.startsWith("name ") || key.startsWith("marks ") || key.startsWith("choices ")) -> putString(key, value)
                value is Boolean && (key.startsWith("fav ") || key.startsWith("done ")) -> putBoolean(key, value)
                value is Number && !key.startsWith("name ") && !key.startsWith("marks ") && !key.startsWith("choices ") -> putLong(key, value.toLong())
            }
        }
    }

    /** Whether the user ever changed the websites on the start screen. */
    val hasOwnSites get() = store.contains("sites")

    /** At the end of the films to continue, for one that comes back from a backup. */
    fun addFilm(film: Film) { films = (films + film).take(FILMS_KEPT) }

    /** These lists are looked at with every letter that is typed, so they are read from the phone only once. */
    private val lists = HashMap<String, List<Visit>>()

    private fun read(name: String): List<Visit> = lists.getOrPut(name) { runCatching {
        val array = JSONArray(store.getString(name, "[]"))
        List(array.length()) { array.getJSONObject(it).run { Visit(getString("url"), getString("title"), optLong("time")) } }
    }.getOrDefault(emptyList()) }

    private fun write(name: String, list: List<Visit>) {
        lists[name] = list
        store.edit { putString(name, JSONArray(list.map { JSONObject().put("url", it.url).put("title", it.title).apply { if (it.time > 0) put("time", it.time) } }).toString()) }
    }
}
