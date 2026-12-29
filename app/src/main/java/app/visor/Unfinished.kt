package app.visor

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.core.content.edit
import org.json.JSONObject
import org.mozilla.geckoview.GeckoWebExecutor
import org.mozilla.geckoview.WebRequest
import org.mozilla.geckoview.WebResponse
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/** A website's file that is not whole yet: enough to go on with it where it stopped, also after Oriel was closed. */
data class Part(
    val id: String, val name: String, val url: String, val referrer: String, val type: String,
    /** The size of the whole file, or 0 while nobody knows it. */
    val total: Long,
    /** What the website calls this version of the file, so that two versions are never joined. */
    val tag: String,
    val isPrivate: Boolean,
    /** The unseen file among the phone's downloads. */
    val place: String = "",
    val done: Long = 0,
    /** Why it stands still. Empty where nobody asked for that, and then it goes on by itself when the internet is back. */
    val why: String = "",
) {
    val percent get() = if (total > 0) (done * 100 / total).toInt().coerceIn(0, 99) else null

    fun how(): String {
        val there = if (total > 0) "${readableSize(done)} of ${readableSize(total)}" else "${readableSize(done)} so far"
        return "$there · ${why.ifEmpty { "Interrupted" }}"
    }
}

/**
 * The files that stopped partway, paused or cut off. Those of private tabs are remembered only while Oriel runs,
 * apart from where their unseen file is, so that it can be removed at the next start.
 */
object Unfinished {
    const val PAUSED = "Paused"
    private const val PRIVATE_PLACES = "private places"
    private val store: SharedPreferences by lazy { App.context.getSharedPreferences("unfinished", Context.MODE_PRIVATE) }
    private val privates = ConcurrentHashMap<String, Part>()

    private val all: List<Part> get() = store.all.entries.filter { it.key != PRIVATE_PLACES }.mapNotNull { read(it.value as? String) } + privates.values

    fun of(id: String) = privates[id] ?: read(store.getString(id, null))

    /** Those that stand still, with how much of each is there. */
    fun waiting(isPrivate: Boolean) = all.filter { Work.of(it.id) == null && (isPrivate || !it.isPrivate) }.sortedBy { it.id }.map { it.copy(done = sizeOf(it) ?: it.done) }

    fun keep(part: Part) {
        if (part.isPrivate) {
            privates[part.id] = part
            store.edit { putStringSet(PRIVATE_PLACES, store.getStringSet(PRIVATE_PLACES, emptySet()).orEmpty() + part.place) }
        } else store.edit {
            putString(part.id, JSONObject().put("id", part.id).put("name", part.name).put("url", part.url).put("referrer", part.referrer).put("type", part.type)
                .put("total", part.total).put("tag", part.tag).put("place", part.place).put("done", part.done).put("why", part.why).toString())
        }
    }

    private fun read(line: String?) = line?.let {
        runCatching { JSONObject(it).run { Part(getString("id"), getString("name"), getString("url"), getString("referrer"), getString("type"), getLong("total"), getString("tag"), false, getString("place"), getLong("done"), getString("why")) } }.getOrNull()
    }

    fun forget(id: String) {
        val part = privates.remove(id) ?: return store.edit { remove(id) }
        store.edit { putStringSet(PRIVATE_PLACES, store.getStringSet(PRIVATE_PLACES, emptySet()).orEmpty() - part.place) }
    }

    /** Given up: what had arrived goes too. */
    fun drop(part: Part) {
        forget(part.id)
        remove(part.place)
    }

    fun clear() = all.filter { Work.of(it.id) == null }.forEach(::drop)

    /** What a private tab left behind when Oriel was closed. Nothing can go on with it. */
    fun sweep() {
        val left = store.getStringSet(PRIVATE_PLACES, emptySet()).orEmpty() - privates.values.map { it.place }.toSet()
        if (left.isEmpty()) return
        left.forEach(::remove)
        store.edit { putStringSet(PRIVATE_PLACES, store.getStringSet(PRIVATE_PLACES, emptySet()).orEmpty() - left) }
    }

    private fun remove(place: String) { runCatching { App.context.contentResolver.delete(Uri.parse(place), null, null) } }

    private fun sizeOf(part: Part) = runCatching { App.context.contentResolver.openFileDescriptor(Uri.parse(part.place), "r")!!.use { it.statSize } }.getOrNull()?.takeIf { it >= 0 }

    /** Goes on with what was cut off, though never by itself over mobile data where the user wants to be asked. */
    fun follow(onData: Boolean) {
        if (onData && Memory.asksOnData) return
        all.filter { it.why.isEmpty() && Work.of(it.id) == null }.forEach { resume(it.id) }
    }

    /** Asks the website for the rest of a file, with the cookies that Oriel's own pages have. Replaced in tests. */
    var fetch: (Part, Long, (WebResponse?) -> Unit) -> Unit = { part, from, answer ->
        runCatching {
            val question = WebRequest.Builder(part.url).cacheMode(WebRequest.CACHE_MODE_NO_STORE).header("Range", "bytes=$from-").header("Accept-Encoding", "identity")
            if (part.tag.isNotEmpty()) question.header("If-Range", part.tag)
            if (part.referrer.isNotEmpty()) question.referrer(part.referrer)
            GeckoWebExecutor(Engine.runtime).fetch(question.build(), if (part.isPrivate) GeckoWebExecutor.FETCH_FLAGS_PRIVATE else GeckoWebExecutor.FETCH_FLAGS_NONE)
                .accept({ answer(it) }, { answer(null) })
        }.onFailure { answer(null) }
    }

    fun resume(id: String, tell: (String) -> Unit = {}) {
        val part = of(id) ?: return
        if (Work.of(id) != null) return
        val there = sizeOf(part) ?: run { forget(id); return tell("The unfinished file is gone. Download it again.") }
        if (part.total > 0 && !Downloads.fits(part.total - there)) return tell("There is still too little free space.")
        val task = Work.begin(id, part.name, isCopy = false, isPrivate = part.isPrivate) ?: return
        task.length = part.total
        task.canPause = true
        Work.moved(task, part.copy(done = there).percent ?: -1, there)
        fun stand(why: String) {
            keep(part.copy(done = there, why = why))
            Work.end(task)
        }
        // While the website has not answered yet.
        task.stop = {
            if (task.isCancelled) drop(part) else keep(part.copy(done = there, why = PAUSED))
            Work.end(task)
        }
        if (part.total in 1..there) return Export.receive(part, byteArrayOf().inputStream(), there, done = tell)
        fetch(part, there) { response ->
            val body = response?.body
            // Paused or cancelled meanwhile.
            if (Work.of(id) !== task) { thread { runCatching { body?.close() } }; return@fetch }
            if (response == null || body == null) return@fetch stand("")
            val from = startOf(response, part, there)
            if (from == null) {
                thread { runCatching { body.close() } }
                // A website that is busy or broken for a moment may well say yes later.
                return@fetch stand(if (response.statusCode >= 500 || response.statusCode == 429) "" else "The website would not continue it. Cancel it and download it again from its page.")
            }
            if (from == 0L && there > 0) tell("Started over, as the website can't continue it.")
            Export.receive(part, body, from, done = tell)
        }
    }

    /** Where in the file the answer begins, or null where it can't be trusted to be the same file. */
    private fun startOf(response: WebResponse, part: Part, there: Long): Long? = when (response.statusCode) {
        206 -> Regex("""bytes (\d+)-\d+/(\d+|\*)""").find(Export.header(response, "content-range"))?.destructured
            ?.let { (start, total) -> there.takeIf { start.toLongOrNull() == there && (part.total <= 0 || total.toLongOrNull() == part.total) } }
        // The whole file again, which only the same length vouches for.
        200 -> 0L.takeIf { part.total > 0 && Export.header(response, "content-length").toLongOrNull() == part.total }
        else -> null
    }
}
