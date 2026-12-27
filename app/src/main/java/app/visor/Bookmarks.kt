package app.visor

import android.app.Activity
import android.view.LayoutInflater
import android.widget.FrameLayout
import androidx.core.net.toUri
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import app.visor.databinding.BookmarkEditBinding
import app.visor.databinding.ChipBinding
import app.visor.databinding.SearchBinding

/** A page that the user keeps, in a folder or in none. */
data class Bookmark(val url: String, val title: String, val folder: String = "")

/**
 * Pages kept by the user's own tap. Unlike the history they stay when the history is cleared, and they can be kept from a private
 * tab too, as keeping one is asked for.
 */
object Bookmarks {
    fun find(url: String) = Memory.bookmarks.firstOrNull { it.url == url }

    /** The newest first. */
    fun add(url: String, title: String, folder: String = "") { Memory.bookmarks = listOf(Bookmark(url, title.ifBlank { url }, folder)) + Memory.bookmarks.filter { it.url != url } }

    /** Returns the list as it was, for whoever changes their mind. */
    fun remove(url: String): List<Bookmark> = Memory.bookmarks.also { all -> Memory.bookmarks = all.filter { it.url != url } }

    /** [mark] with another name or folder, in its place. */
    fun change(mark: Bookmark, title: String, folder: String) {
        val next = mark.copy(title = tidy(title).ifEmpty { mark.title }, folder = tidy(folder))
        Memory.bookmarks = Memory.bookmarks.map { if (it.url == mark.url) next else it }
    }

    private fun tidy(typed: String) = typed.trim().replace(Regex("""\s+"""), " ").take(80)

    /** In the order of the alphabet. */
    fun folders(): List<String> = Memory.bookmarks.map { it.folder }.filter { it.isNotEmpty() }.distinct().sortedBy { it.lowercase() }

    /** Those without a folder first, then folder by folder, each as [Memory] has them. */
    fun arranged(typed: String): List<Pair<String, List<Bookmark>>> {
        val found = Memory.bookmarks.filter { typed.isBlank() || it.title.contains(typed.trim(), true) || it.url.contains(typed.trim(), true) || it.folder.contains(typed.trim(), true) }
        return (listOf("") + folders()).map { folder -> folder to found.filter { it.folder == folder } }.filter { it.second.isNotEmpty() }
    }

    /** All of them. A tap opens a page, and the dots or a hold offer more. */
    fun show(activity: Activity, open: (String) -> Unit, openBeside: (String) -> Unit, changed: () -> Unit) {
        val sheet = Sheet(activity, "Bookmarks")
        val search = SearchBinding.inflate(activity.layoutInflater, FrameLayout(activity), false)
        search.root.setBackgroundResource(R.drawable.field)
        search.text.setHint(R.string.search_bookmarks)
        fun fill() {
            val typed = search.text.text.toString().trim()
            val groups = arranged(typed)
            search.root.isVisible = Memory.bookmarks.isNotEmpty()
            search.empty.isVisible = typed.isNotEmpty()
            sheet.show(if (groups.isEmpty()) listOf(Row(if (typed.isEmpty()) "No bookmarks yet" else "Nothing with \"$typed\"", if (typed.isEmpty()) "On a page, open the menu and switch on Bookmark." else "", kind = Row.Kind.WELCOME))
            else groups.flatMap { (folder, marks) ->
                listOfNotNull(if (folder.isEmpty()) null else Row(folder, kind = Row.Kind.HEADING)) + marks.map { mark ->
                    val more = { more(activity, sheet, mark, openBeside, { fill(); changed() }) }
                    Row(mark.title, mark.url.toUri().host.orEmpty().removePrefix("www."), letter = Home.letters(Home.siteName(mark.url)),
                        action = R.drawable.ic_more, actionLabel = "More for ${mark.title}", onAction = more, onHold = more, onClick = { sheet.close(); open(mark.url) })
                }
            })
        }
        search.text.doAfterTextChanged { fill() }
        search.empty.setOnClickListener { search.text.text.clear() }
        sheet.add(search.root)
        fill()
    }

    private fun more(activity: Activity, list: Sheet, mark: Bookmark, openBeside: (String) -> Unit, changed: () -> Unit) {
        val sheet = Sheet(activity, mark.title, mark.url.toUri().host.orEmpty().removePrefix("www."))
        sheet.show(listOf(
            Row("Open in a new tab", icon = R.drawable.ic_tabs, onClick = { sheet.close(); list.close(); openBeside(mark.url) }),
            Row("Name and folder", icon = R.drawable.ic_text, onClick = { sheet.close(); edit(activity, mark, changed) }),
            Row("Delete", icon = R.drawable.ic_delete, onClick = {
                sheet.close()
                val before = remove(mark.url)
                changed()
                list.offerUndo("Bookmark deleted") { Memory.bookmarks = before; changed() }
            }),
        ))
    }

    private fun edit(activity: Activity, mark: Bookmark, changed: () -> Unit) {
        val sheet = Sheet(activity, "Bookmark")
        val view = BookmarkEditBinding.inflate(activity.layoutInflater)
        view.name.setText(mark.title)
        view.folder.setText(mark.folder)
        val folders = folders()
        view.foldersLine.isVisible = folders.isNotEmpty()
        fun mark() {
            val typed = view.folder.text.toString().trim()
            for (at in 0 until view.folders.childCount) view.folders.getChildAt(at).run { isActivated = folders[at] == typed; isSelected = isActivated }
        }
        folders.forEach { name ->
            ChipBinding.inflate(LayoutInflater.from(view.root.context), view.folders, true).root.run {
                text = name
                setOnClickListener { view.folder.setText(if (isActivated) "" else name) }
            }
        }
        view.folder.doAfterTextChanged { mark() }
        mark()
        fun save() { change(mark, view.name.text.toString(), view.folder.text.toString()); sheet.close(); changed() }
        view.save.setOnClickListener { save() }
        view.folder.setOnEditorActionListener { _, _, _ -> save(); true }
        sheet.add(view.root).show(emptyList())
    }
}
