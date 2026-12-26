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
        PrivateLock.watch(this)
    }

    companion object { lateinit var context: Context private set }
}

/** What the app remembers between visits. It stays on the phone. */
object Memory {
    private const val VISITS_KEPT = 500
    private const val FILMS_KEPT = 10
    private val store: SharedPreferences by lazy { App.context.getSharedPreferences("memory", Context.MODE_PRIVATE) }
    private val positions: SharedPreferences by lazy { App.context.getSharedPreferences("positions", Context.MODE_PRIVATE) }

    /** [time] is 0 for the websites on the start screen, and for pages that an older version of Visor kept. */
    data class Visit(val url: String, val title: String, val time: Long = 0)

    /** The film to continue on the start screen. It says where the film was, never the address of the video itself. */
    data class Film(val title: String, /** The page, the number of the download, or the place on the phone. */ val key: String, val isSaved: Boolean, val position: Long, val length: Long) {
        val isOnPhone get() = key.startsWith("content:")
        val left get() = if (length > 0) readableTime(length - position) + " left" else ""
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
    fun setCopy(of: String, place: String?) = positions.edit { if (place == null) remove("copy $of") else putString("copy $of", place) }

    /** The name that the user gave a saved video, or null while it has its own. */
    fun name(of: String): String? = positions.getString("name $of", null)
    fun setName(of: String, name: String?) = positions.edit { if (name.isNullOrBlank()) remove("name $of") else putString("name $of", name) }

    /** Whether saved private videos show only after the fingerprint or the screen lock. See [PrivateLock]. */
    var locksPrivate: Boolean
        get() = store.getBoolean("locks_private", false)
        set(value) = store.edit { putBoolean("locks_private", value) }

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

    var audioLanguage: String?
        get() = store.getString("audio", null)
        set(value) = store.edit { putString("audio", value) }

    /** The quality for saving: a height in lines, or [ORIGINAL]. */
    var downloadHeight: Int
        get() = store.getInt("height", ORIGINAL)
        set(value) = store.edit { putInt("height", value) }

    /** How large the text of websites is, in percent. */
    var textSize: Int
        get() = store.getInt("text", 100)
        set(value) = store.edit { putInt("text", value) }

    /** The order of the videos on the phone. */
    var order: PhoneVideos.Order
        get() = PhoneVideos.Order.entries.getOrElse(store.getInt("order", 0)) { PhoneVideos.Order.NEWEST }
        set(value) = store.edit { putInt("order", value.ordinal) }

    /** The order of the saved videos, chosen apart from the one for the videos on the phone. */
    var savedOrder: PhoneVideos.Order
        get() = PhoneVideos.Order.entries.getOrElse(store.getInt("saved_order", 0)) { PhoneVideos.Order.NEWEST }
        set(value) = store.edit { putInt("saved_order", value.ordinal) }

    /** DuckDuckGo until another is chosen, as it does not keep who searched for what. */
    var searchEngine: SearchEngine
        get() = SearchEngine.entries.getOrElse(store.getInt("search", 0)) { SearchEngine.DUCKDUCKGO }
        set(value) = store.edit { putInt("search", value.ordinal) }

    /** Whether every website opens as on a computer. */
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

    /** The update that waits until Android lets Visor install it. Android closes the app when that permission changes. */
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
            Visit("https://www.mxplayer.in/", "MX Player"), Visit("https://m.youtube.com/", "YouTube"), Visit("https://archive.org/details/feature_films", "Archive"))
        set(value) = write("sites", value)

    /** What is kept to watch later, the newest first. See [Later]. */
    var later: List<Visit>
        get() = read("later")
        set(value) = write("later", value)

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
    fun renameFilm(key: String, title: String) { if (films.any { it.key == key && it.title != title }) films = films.map { if (it.key == key) it.copy(title = title) else it } }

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

    fun position(of: String): Long = positions.getLong(of, 0)
    fun setPosition(of: String, position: Long) = positions.edit { if (position > 0) putLong(of, position) else remove(of) }

    /** How long a saved film is, in milliseconds. 0 until that is known. */
    fun length(of: String): Long = positions.getLong("length $of", 0)
    fun setLength(of: String, length: Long) = positions.edit { if (length > 0) putLong("length $of", length) else remove("length $of") }

    /** Why saving a video failed, so the list can still say it tomorrow. */
    fun trouble(of: String): Downloads.Trouble = Downloads.Trouble.entries.getOrElse(positions.getInt("trouble $of", 0)) { Downloads.Trouble.OTHER }
    fun setTrouble(of: String, trouble: Downloads.Trouble) = positions.edit { if (trouble == Downloads.Trouble.NONE) remove("trouble $of") else putInt("trouble $of", trouble.ordinal) }

    /** Forgets what was visited and watched. What belongs to saved films stays with them. */
    fun clear() {
        visits = emptyList()
        films = emptyList()
        later = emptyList()
        store.edit { remove("desktop_others") }
        positions.edit { positions.all.keys.filter { !it.startsWith("length ") && !it.startsWith("trouble ") && !it.startsWith("copy ") && !it.startsWith("name ") }.forEach(::remove) }
    }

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
