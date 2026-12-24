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
    }

    companion object { lateinit var context: Context private set }
}

/** What the app remembers between visits. It stays on the phone. */
object Memory {
    private val store: SharedPreferences by lazy { App.context.getSharedPreferences("memory", Context.MODE_PRIVATE) }
    private val positions: SharedPreferences by lazy { App.context.getSharedPreferences("positions", Context.MODE_PRIVATE) }

    data class Visit(val url: String, val title: String)

    /** The film to continue on the start screen. It says where the film was, never the address of the video itself. */
    data class Film(val title: String, /** The page, or the number of the download. */ val key: String, val isSaved: Boolean, val position: Long, val length: Long)

    /** The switches of the protection screen. All start on, except that every tab is private. */
    enum class Rule { POPUPS, DANGER, FOLLOWING, PRIVATE }
    fun has(rule: Rule) = store.getBoolean("rule_$rule", rule != Rule.PRIVATE)
    fun set(rule: Rule, on: Boolean) = store.edit { putBoolean("rule_$rule", on) }

    var audioLanguage: String?
        get() = store.getString("audio", null)
        set(value) = store.edit { putString("audio", value) }

    /** The quality for saving: a height in lines, or [ORIGINAL]. */
    var downloadHeight: Int
        get() = store.getInt("height", ORIGINAL)
        set(value) = store.edit { putInt("height", value) }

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

    var last: Film?
        get() = runCatching { JSONObject(store.getString("last", null)!!).run { Film(getString("title"), getString("key"), getBoolean("saved"), getLong("position"), getLong("length")) } }.getOrNull()
        set(value) = store.edit { putString("last", value?.run { JSONObject().put("title", title).put("key", key).put("saved", isSaved).put("position", position).put("length", length).toString() }) }

    fun visited(url: String, title: String) {
        if (!url.startsWith("http") || Address.isSearch(url)) return
        visits = (listOf(Visit(url, title.ifBlank { url })) + visits.filter { it.url != url && !Address.isSearch(it.url) }).take(200)
    }

    fun position(of: String): Long = positions.getLong(of, 0)
    fun setPosition(of: String, position: Long) = positions.edit { if (position > 0) putLong(of, position) else remove(of) }

    /** How long a saved film is, in milliseconds. 0 until that is known. */
    fun length(of: String): Long = positions.getLong("length $of", 0)
    fun setLength(of: String, length: Long) = positions.edit { if (length > 0) putLong("length $of", length) else remove("length $of") }

    /** Forgets what was visited and watched. What belongs to saved films stays with them. */
    fun clear() {
        visits = emptyList()
        last = null
        positions.edit { positions.all.keys.filter { !it.startsWith("length ") }.forEach(::remove) }
    }

    private fun read(name: String): List<Visit> = runCatching {
        val array = JSONArray(store.getString(name, "[]"))
        List(array.length()) { array.getJSONObject(it).run { Visit(getString("url"), getString("title")) } }
    }.getOrDefault(emptyList())

    private fun write(name: String, list: List<Visit>) =
        store.edit { putString(name, JSONArray(list.map { JSONObject().put("url", it.url).put("title", it.title) }).toString()) }
}
