package app.visor

import android.app.Activity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import app.visor.databinding.RenameBinding

/** A list of videos that the user put together. Each is known by the number of its download or by its place on the phone. */
data class Playlist(val name: String, val keys: List<String>)

/** What the user makes of their videos: favourites, playlists, and which of them a list shows. */
object Library {
    enum class Show(val title: String) { ALL("All"), UNFINISHED("Partly watched"), WATCHED("Watched"), FAVOURITES("Favourites") }

    /** Watched means to the end. One that is being watched again is unfinished until it is at the end once more. */
    fun shows(show: Show, key: String) = when (show) {
        Show.ALL -> true
        Show.UNFINISHED -> Memory.position(key) > 0
        Show.WATCHED -> Memory.isDone(key) && Memory.position(key) == 0L
        Show.FAVOURITES -> Memory.isFavourite(key)
    }

    /** A video that is gone for good is on no list. */
    fun forget(key: String) {
        Memory.setFavourite(key, false)
        Memory.setDone(key, false)
        Memory.setChoices(key, Choices())
        if (Memory.playlists.any { key in it.keys }) Memory.playlists = Memory.playlists.map { it.copy(keys = it.keys - key) }
    }

    private fun tidy(name: String) = name.trim().replace(Regex("""\s+"""), " ").take(60)

    /** Null where the name is empty or another list has it. */
    fun create(name: String): String? {
        val tidy = tidy(name)
        if (tidy.isEmpty() || Memory.playlists.any { it.name.equals(tidy, true) }) return null
        Memory.playlists = Memory.playlists + Playlist(tidy, emptyList())
        return tidy
    }

    fun rename(name: String, to: String): String? {
        val tidy = tidy(to)
        if (tidy.isEmpty() || Memory.playlists.any { it.name != name && it.name.equals(tidy, true) }) return null
        Memory.playlists = Memory.playlists.map { if (it.name == name) it.copy(name = tidy) else it }
        return tidy
    }

    private fun change(name: String, keys: (List<String>) -> List<String>) { Memory.playlists = Memory.playlists.map { if (it.name == name) it.copy(keys = keys(it.keys)) else it } }

    fun toggle(name: String, key: String) = change(name) { if (key in it) it - key else it + key }

    /** One place earlier (-1) or later (+1). */
    fun move(name: String, key: String, by: Int) = change(name) { keys ->
        val from = keys.indexOf(key)
        if (from < 0 || from + by !in keys.indices) keys else keys.toMutableList().apply { add(from + by, removeAt(from)) }
    }

    /** The two rows that every video's menu has. [changed] draws the list again. */
    fun rows(activity: Activity, key: String, menu: Sheet, changed: () -> Unit): List<Row> {
        val isFavourite = Memory.isFavourite(key)
        val inLists = Memory.playlists.filter { key in it.keys }.joinToString(", ") { it.name }
        return listOf(
            Row(if (isFavourite) "Remove from favourites" else "Add to favourites", icon = if (isFavourite) R.drawable.ic_heart_on else R.drawable.ic_heart,
                onClick = { menu.close(); Memory.setFavourite(key, !isFavourite); changed() }),
            Row("Add to playlist", inLists, R.drawable.ic_list, onClick = { menu.close(); choosePlaylist(activity, key, changed) }),
        )
    }

    private fun choosePlaylist(activity: Activity, key: String, changed: () -> Unit) {
        val sheet = Sheet(activity, "Add to playlist")
        fun fill() {
            sheet.show(Memory.playlists.map { list ->
                Row(list.name, videosWord(list.keys.size), R.drawable.ic_list, isOn = key in list.keys, onClick = { toggle(list.name, key); changed(); fill() })
            } + Row("New playlist", icon = R.drawable.ic_add, onClick = { name(activity, "New playlist", "") { typed -> create(typed)?.also { toggle(it, key); changed(); fill() } != null } }))
        }
        fill()
    }

    /** A field for a name. [take] says whether it could be used. */
    private fun name(activity: Activity, title: String, now: String, take: (String) -> Boolean) {
        val sheet = Sheet(activity, title)
        val view = RenameBinding.inflate(activity.layoutInflater)
        view.name.hint = activity.getString(R.string.playlist_name)
        view.name.setText(now)
        view.name.selectAll()
        fun save() {
            if (take(view.name.text.toString())) sheet.close() else sheet.setNote("Type a name that no other playlist has.")
        }
        view.save.setOnClickListener { save() }
        view.name.setOnEditorActionListener { _, _, _ -> save(); true }
        sheet.add(view.root).show(emptyList())
        view.name.requestFocus()
        view.name.post { activity.getSystemService(InputMethodManager::class.java).showSoftInput(view.name, 0) }
    }

    /** All playlists. [found] gives the videos of one that are there now, and [play] plays them from the one with a key. */
    /** [gone] is a playlist that was just deleted, with where it stood, for the way back. */
    fun showPlaylists(activity: Activity, found: (List<String>) -> List<Pair<String, String>>, play: (keys: List<String>, from: String) -> Unit, changed: () -> Unit, gone: Pair<Int, Playlist>? = null) {
        val sheet = Sheet(activity, "Playlists", "Add videos from their menu.")
        fun fill() {
            sheet.show(Memory.playlists.map { list ->
                Row(list.name, videosWord(found(list.keys).size), R.drawable.ic_list, onClick = { sheet.close(); showPlaylist(activity, list.name, found, play, changed) })
            }.ifEmpty { listOf(Row("No playlists yet", "Open a video's menu and tap Add to playlist.", kind = Row.Kind.WELCOME)) })
        }
        fill()
        gone?.let { (at, list) ->
            sheet.offerUndo("Deleted ${list.name}") {
                Memory.playlists = Memory.playlists.toMutableList().apply { add(at.coerceAtMost(size), list) }
                changed()
                fill()
            }
        }
    }

    private fun showPlaylist(activity: Activity, name: String, found: (List<String>) -> List<Pair<String, String>>, play: (List<String>, String) -> Unit, changed: () -> Unit) {
        var title = name
        val sheet = Sheet(activity, title)
        fun list() = Memory.playlists.firstOrNull { it.name == title }
        fun fill() {
            val keys = list()?.keys ?: return sheet.close()
            val videos = found(keys)
            val all = videos.map { it.first }
            sheet.show(listOfNotNull(videos.firstOrNull()?.let { first -> Row("Play all", videosWord(videos.size), R.drawable.ic_play, onClick = { sheet.close(); play(all, first.first) }) }) +
                videos.mapIndexed { at, (key, video) ->
                    val more = {
                        val menu = Sheet(activity, video)
                        menu.show(listOfNotNull(
                            if (at > 0) Row("Move up", icon = R.drawable.ic_up, onClick = { menu.close(); move(title, key, keys.indexOf(all[at - 1]) - keys.indexOf(key)); fill() }) else null,
                            if (at < videos.lastIndex) Row("Move down", icon = R.drawable.ic_down, onClick = { menu.close(); move(title, key, keys.indexOf(all[at + 1]) - keys.indexOf(key)); fill() }) else null,
                            Row("Remove from this playlist", "The video stays", R.drawable.ic_close, onClick = { menu.close(); toggle(title, key); changed(); fill() }),
                        ))
                        Unit
                    }
                    Row(video, icon = R.drawable.ic_film, action = R.drawable.ic_more, actionLabel = "More for $video", onAction = more, onHold = more, onClick = { sheet.close(); play(all, key) })
                } +
                (if (videos.isEmpty()) listOf(Row("Nothing in it yet", "Open a video's menu and tap Add to playlist.", kind = Row.Kind.WELCOME)) else emptyList()) +
                listOf(
                    Row("Rename playlist", icon = R.drawable.ic_text, onClick = { name(activity, "Rename playlist", title) { typed -> rename(title, typed)?.also { title = it; sheet.close(); showPlaylist(activity, it, found, play, changed) } != null } }),
                    Row("Delete playlist", "The videos stay", R.drawable.ic_delete, onClick = {
                        val before = Memory.playlists
                        val at = before.indexOfFirst { it.name == title }
                        Memory.playlists = before.filter { it.name != title }
                        sheet.close()
                        changed()
                        showPlaylists(activity, found, play, changed, before.getOrNull(at)?.let { at to it })
                    }),
                ))
        }
        fill()
    }
}

/** A video in a list, whether it lies there as a row or as a card with a large picture. */
class VideoCard(val root: View) {
    val frame: View = root.findViewById(R.id.frame)
    val sign: ImageView? = root.findViewById(R.id.sign)
    val picture: ImageView = root.findViewById(R.id.picture)
    val progress: ProgressBar = root.findViewById(R.id.progress)
    val length: TextView? = root.findViewById(R.id.length)
    val fresh: TextView = root.findViewById(R.id.fresh)
    val title: TextView = root.findViewById(R.id.title)
    val detail: TextView = root.findViewById(R.id.detail)
    /** Only on the card of a saved video. */
    val bar: View? = root.findViewById(R.id.bar)
    val more: ImageButton = root.findViewById(R.id.more)
}

/** Small signs before the words of a video: that it is private, and that it is a favourite. */
fun TextView.signs(colour: Int, isPrivate: Boolean, isFavourite: Boolean) {
    val size = (14 * resources.displayMetrics.density).toInt()
    fun sign(of: Int) = context.getDrawable(of)!!.mutate().apply { setTint(colour); setBounds(0, 0, size, size) }
    val drawn = listOfNotNull(if (isFavourite) sign(R.drawable.ic_heart_on) else null, if (isPrivate) sign(R.drawable.ic_private) else null)
    val both = if (drawn.size < 2) drawn.firstOrNull() else android.graphics.drawable.LayerDrawable(drawn.toTypedArray()).apply {
        setLayerInset(1, size + size / 4, 0, 0, 0)
        setLayerSize(0, size, size)
        setLayerSize(1, size, size)
        setBounds(0, 0, size * 2 + size / 4, size)
    }
    compoundDrawablePadding = size * 3 / 7
    setCompoundDrawablesRelative(both, null, null, null)
}

/** A picture as wide as its place and as high as a film is for that width. */
class WideFrame @JvmOverloads constructor(context: android.content.Context, attributes: android.util.AttributeSet? = null) : android.widget.FrameLayout(context, attributes) {
    override fun onMeasure(width: Int, height: Int) =
        super.onMeasure(width, View.MeasureSpec.makeMeasureSpec(View.MeasureSpec.getSize(width) * 9 / 16, View.MeasureSpec.EXACTLY))
}
