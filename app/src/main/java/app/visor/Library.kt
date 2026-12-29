package app.visor

import android.app.Activity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import app.visor.databinding.PlaylistActionsBinding
import app.visor.databinding.RenameBinding
import androidx.core.view.isVisible

/** A list of videos that the user put together. Each is known by the number of its download or by its place on the phone. */
data class Playlist(val name: String, val keys: List<String>)

/** What the user makes of their videos: favourites and playlists. */
object Library {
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
                Row(list.name, videosWord(list.keys.size), R.drawable.ic_list, isTicked = key in list.keys, onClick = { toggle(list.name, key); changed(); fill() })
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

    /** Takes a playlist away and gives back the way to have it again, where it stood. */
    fun delete(name: String): () -> Unit {
        val at = Memory.playlists.indexOfFirst { it.name == name }
        val gone = Memory.playlists.getOrNull(at) ?: return {}
        Memory.playlists = Memory.playlists - gone
        var isBack = false
        return {
            if (!isBack) {
                isBack = true
                // Another list may have taken the name meanwhile. This one comes back all the same, with a number behind it.
                var back = gone.name
                var number = 2
                while (Memory.playlists.any { it.name.equals(back, ignoreCase = true) }) back = "${gone.name} ${number++}"
                Memory.playlists = Memory.playlists.toMutableList().apply { add(at.coerceAtMost(size), gone.copy(name = back)) }
            }
        }
    }

    fun newPlaylist(activity: Activity, made: () -> Unit) = name(activity, "New playlist", "") { typed -> create(typed)?.also { made() } != null }

    fun renamePlaylist(activity: Activity, now: String, renamed: (String) -> Unit) = name(activity, "Rename playlist", now) { typed -> rename(now, typed)?.also(renamed) != null }

    /** How many videos, and how long they are together. */
    fun summary(videos: List<Clip>) = videosWord(videos.size) + videos.sumOf { it.length }.let { if (it > 0) " · ${clockTime(it)}" else "" }

    /**
     * One playlist on a page of its own: play it all or mixed, and its videos with their pictures. It stays open behind the player.
     * [found] gives the videos that are there now. Returns what fills the page again, for when something has changed meanwhile.
     */
    fun showPlaylist(activity: Activity, name: String, found: (List<String>) -> List<Clip>, play: (videos: List<Clip>, from: Clip, isMixed: Boolean) -> Unit,
        changed: () -> Unit, delete: (String) -> Unit): () -> Unit {
        var title = name
        val sheet = Sheet(activity, title, isWhole = true)
        val actions = PlaylistActionsBinding.inflate(activity.layoutInflater)
        fun now() = Memory.playlists.firstOrNull { it.name == title }
        fun videos() = now()?.let { found(it.keys) }.orEmpty()
        fun fill() {
            val keys = now()?.keys ?: return sheet.close()
            val videos = videos()
            sheet.setTitle(title)
            sheet.setNote(summary(videos))
            actions.root.isVisible = videos.isNotEmpty()
            actions.shuffle.isVisible = videos.size > 1
            sheet.show(videos.mapIndexed { at, video ->
                val more = {
                    val menu = Sheet(activity, video.title)
                    fun move(by: Int) { menu.close(); move(title, video.key, keys.indexOf(videos[at + by].key) - keys.indexOf(video.key)); fill(); changed() }
                    menu.show(listOfNotNull(
                        if (at > 0) Row("Move up", icon = R.drawable.ic_up, onClick = { move(-1) }) else null,
                        if (at < videos.lastIndex) Row("Move down", icon = R.drawable.ic_down, onClick = { move(1) }) else null,
                        Row("Remove from this playlist", "The video stays", R.drawable.ic_close, onClick = { menu.close(); toggle(title, video.key); changed(); fill() }),
                    ))
                    Unit
                }
                Row(video.title, if (video.length > 0) clockTime(video.length) else "", R.drawable.ic_film, hasPicture = true, thumbnail = video.key,
                    percent = watchedPercent(video.key, video.length).takeIf { it > 0 },
                    action = R.drawable.ic_more, actionLabel = "More for ${video.title}", onAction = more, onHold = more, onClick = { play(videos, video, false) })
            }.ifEmpty { listOf(Row("Nothing in it yet", "Open a video's menu and tap Add to playlist.", kind = Row.Kind.WELCOME)) })
        }
        actions.playAll.setOnClickListener { videos().let { list -> list.firstOrNull()?.let { play(list, it, false) } } }
        actions.shuffle.setOnClickListener { videos().let { list -> if (list.isNotEmpty()) play(list, list.random(), true) } }
        sheet.add(actions.root)
        sheet.setSign(R.drawable.ic_more, "More for this playlist") {
            val menu = Sheet(activity, title)
            menu.show(listOf(
                Row("Rename playlist", icon = R.drawable.ic_text, onClick = { menu.close(); renamePlaylist(activity, title) { title = it; fill(); changed() } }),
                Row("Delete playlist", "The videos stay", R.drawable.ic_delete, onClick = { menu.close(); sheet.close(); delete(title) }),
            ))
        }
        fill()
        return { if (sheet.isOpen) fill() }
    }
}

/** A length as it stands on a picture, such as "1:26" or "3:00:22". */
fun clockTime(time: Long): String = android.text.format.DateUtils.formatElapsedTime(time / 1000).removePrefix("0")

/** How far a video was watched, of 100. One that was watched to its end is full. */
fun watchedPercent(key: String, length: Long): Int = Memory.position(key).let { at -> if (at == 0L && Memory.isDone(key)) 100 else if (length > 0) (at * 100 / length).toInt() else 0 }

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

/** The sign of a favourite, before the words of a video. */
fun TextView.signs(colour: Int, isFavourite: Boolean) {
    val size = (14 * resources.displayMetrics.density).toInt()
    val sign = if (!isFavourite) null else context.getDrawable(R.drawable.ic_heart_on)!!.mutate().apply { setTint(colour); setBounds(0, 0, size, size) }
    compoundDrawablePadding = size * 3 / 7
    setCompoundDrawablesRelative(sign, null, null, null)
}

/** A picture as wide as its place and as high as a film is for that width. */
class WideFrame @JvmOverloads constructor(context: android.content.Context, attributes: android.util.AttributeSet? = null) : android.widget.FrameLayout(context, attributes) {
    override fun onMeasure(width: Int, height: Int) =
        super.onMeasure(width, View.MeasureSpec.makeMeasureSpec(View.MeasureSpec.getSize(width) * 9 / 16, View.MeasureSpec.EXACTLY))
}
