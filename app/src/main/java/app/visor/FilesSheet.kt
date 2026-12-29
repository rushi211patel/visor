package app.visor

import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import android.text.format.DateFormat
import android.widget.FrameLayout
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import app.visor.databinding.QuestionFieldBinding
import app.visor.databinding.SearchBinding
import java.util.Date

/** With this many files, finding one by its name is quicker than looking. */
private const val SEARCH_FROM = 8

/** The files that websites handed over: what is on its way with how far it is, then what is there, and the way to the videos. */
fun showFiles(activity: Activity, isPrivate: Boolean = false, showVideos: () -> Unit = {}, tell: (String) -> Unit): Sheet = FilesSheet(activity, isPrivate, showVideos, tell).sheet

private class FilesSheet(private val activity: Activity, private val isPrivate: Boolean, private val showVideos: () -> Unit, private val tell: (String) -> Unit) {
    private val where = "Finished files are in your phone's Downloads folder."
    private val watch: () -> Unit = ::fill
    val sheet: Sheet = Sheet(activity, "Downloads", where).onClose { Work.listeners -= watch }
    private val search = SearchBinding.inflate(activity.layoutInflater, FrameLayout(activity), false)

    /** The files that are picked, by where they are, or null while none are being picked. */
    private var picked: MutableSet<String>? = null

    init {
        search.root.setBackgroundResource(R.drawable.field)
        search.text.hint = "Search downloads"
        search.text.doAfterTextChanged { fill() }
        search.empty.setOnClickListener { search.text.text.clear() }
        sheet.add(search.root)
        Work.listeners += watch
        fill()
    }

    private fun fill() {
        val typed = search.text.text.toString().trim()
        fun fits(name: String) = typed.isEmpty() || name.contains(typed, true)
        val files = Memory.files
        val shown = files.filter { fits(it.name) }
        picked?.retainAll(files.map { it.uri }.toSet())
        if (files.isEmpty()) picked = null
        val chosen = picked
        search.root.isVisible = files.size >= SEARCH_FROM || typed.isNotEmpty()
        search.empty.isVisible = typed.isNotEmpty()

        sheet.setTitle(if (chosen == null) "Downloads" else "${chosen.size} selected")
        sheet.setNote(if (chosen != null) "" else if (hasFiles(isPrivate)) where else "Nothing here.")
        val isAll = chosen != null && shown.all { it.uri in chosen }
        sheet.setWord(if (files.isEmpty()) "" else if (chosen == null) "Select" else if (isAll) "Select none" else "Select all") {
            if (chosen == null) picked = mutableSetOf() else if (isAll) chosen.clear() else chosen += shown.map { it.uri }
            fill()
        }

        val there = shown.map { file ->
            val about = listOf(readableSize(file.size), DateFormat.getMediumDateFormat(activity).format(Date(file.time))).joinToString(" · ")
            if (chosen == null) Row(file.name, about, signOf(file.name), action = R.drawable.ic_more, actionLabel = "Options for ${file.name}", onAction = { options(file) },
                onHold = { picked = mutableSetOf(file.uri); fill() }, onClick = { open(file) })
            else Row(file.name, about, signOf(file.name), isChosen = file.uri in chosen, onClick = { if (!chosen.remove(file.uri)) chosen += file.uri; fill() })
        }
        fun part(name: String, rows: List<Row>) = if (rows.isEmpty()) rows else listOf(Row(name, kind = Row.Kind.HEADING)) + rows
        val nothing = if (typed.isNotEmpty() && there.isEmpty()) listOf(Row("Nothing with \"$typed\"", kind = Row.Kind.WELCOME)) else emptyList()

        if (chosen != null) {
            val those = files.filter { it.uri in chosen }
            val count = if (those.size == 1) "1 file" else "${those.size} files"
            val actions = if (those.isEmpty()) emptyList() else listOf(
                Row("Share $count", icon = R.drawable.ic_share, onClick = { share(those) }),
                Row("Delete $count", "Frees ${readableSize(those.sumOf { it.size })}", R.drawable.ic_delete, onClick = { askToDelete(those) }),
            )
            sheet.show(actions + Row("Cancel selection", icon = R.drawable.ic_close, onClick = { picked = null; fill() }) + there + nothing)
            return
        }

        val coming = coming(isPrivate).filter { fits(it.title) }.map { task ->
            Row(task.title, task.how(), R.drawable.ic_download, percent = task.percent.takeIf { it >= 0 }, action = R.drawable.ic_close, actionLabel = "Cancel ${task.title}", onAction = { Work.cancel(task.key) },
                second = if (task.canPause) R.drawable.ic_pause else 0, secondLabel = "Pause ${task.title}", onSecond = { Work.pause(task.key) })
        } + Unfinished.waiting(isPrivate).filter { fits(it.name) }.map { part ->
            Row(part.name, part.how(), R.drawable.ic_download, percent = part.percent, action = R.drawable.ic_close, actionLabel = "Cancel ${part.name}", onAction = { Unfinished.drop(part); fill() },
                second = R.drawable.ic_play, secondLabel = "Resume ${part.name}", onSecond = { Unfinished.resume(part.id, tell); fill() })
        }
        // Saved videos have a place of their own, and are looked for here too.
        val videos = Row("Saved videos", "In Videos", R.drawable.ic_film, onClick = { sheet.close(); showVideos() })
        sheet.show(part("Downloading", coming) + part("Done", there) + (if (coming.isEmpty()) nothing else emptyList()) + videos)
    }

    private fun options(file: Memory.Kept) {
        val menu = Sheet(activity, file.name)
        fun choose(action: () -> Unit) = { menu.close(); action() }
        menu.show(listOf(
            Row("Open", icon = R.drawable.ic_play, onClick = choose { open(file) }),
            Row("Share", icon = R.drawable.ic_share, onClick = choose { share(listOf(file)) }),
            Row("Rename", icon = R.drawable.ic_text, onClick = choose { rename(file) }),
            Row("Remove from this list", "The file stays on your phone", R.drawable.ic_close, onClick = choose {
                val before = Memory.files
                Memory.keepFiles(before - file)
                fill()
                sheet.offerUndo("Removed from the list", { Memory.keepFiles(before); fill() })
            }),
            Row("Delete from phone", "Frees ${readableSize(file.size)}", R.drawable.ic_delete, onClick = choose { askToDelete(listOf(file)) }),
        ))
    }

    private fun typeOf(file: Memory.Kept) = runCatching { activity.contentResolver.getType(Uri.parse(file.uri)) }.getOrNull()

    private fun open(file: Memory.Kept) {
        val type = typeOf(file)
        // An app's installer is left to the phone's own files, never one tap from a website.
        if (type == "application/vnd.android.package-archive") return tell("Open it from your phone's Files app.")
        sheet.close()
        runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(file.uri), type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }.onFailure { tell("No app on this phone can open it.") }
    }

    private fun share(files: List<Memory.Kept>) {
        val places = ArrayList(files.map { Uri.parse(it.uri) })
        val send = if (places.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, places[0]) else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, places)
        send.type = files.map { typeOf(it) ?: "*/*" }.distinct().singleOrNull() ?: "*/*"
        // Without this, the app that is picked may not read the files.
        send.clipData = android.content.ClipData.newRawUri("", places[0]).apply { places.drop(1).forEach { addItem(android.content.ClipData.Item(it)) } }
        runCatching { activity.startActivity(Intent.createChooser(send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null)) }.onFailure { tell("No app on this phone can take it.") }
    }

    private fun askToDelete(files: List<Memory.Kept>) {
        val words = if (files.size == 1) "${files[0].name} will be deleted from your phone." else "${files.size} files will be deleted from your phone."
        Sheet(activity, "Delete?").question(activity, "$words This cannot be undone.", "Delete", "Cancel") {
            // Android refuses for a file that Oriel did not make, such as one from before it was installed anew.
            val gone = files.filter { runCatching { activity.contentResolver.delete(Uri.parse(it.uri), null, null) }.isSuccess }
            Memory.keepFiles(Memory.files - gone.toSet())
            picked = null
            fill()
            if (gone.size < files.size) tell("Delete the rest in your phone's Files app.")
        }
    }

    private fun rename(file: Memory.Kept) {
        val field = QuestionFieldBinding.inflate(activity.layoutInflater).root
        field.hint = "Name"
        field.setText(file.name)
        // The ending says what kind of file it is, so typing replaces only what is before it.
        field.setSelection(0, file.name.lastIndexOf('.').takeIf { it > 0 } ?: file.name.length)
        Sheet(activity, "Rename").question(activity, null, "Save", "Cancel", listOf(field)) {
            val name = renamed(file.name, field.text.toString()) ?: return@question
            val place = Uri.parse(file.uri)
            val isDone = runCatching { activity.contentResolver.update(place, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, name) }, null, null) == 1 }.getOrDefault(false)
            if (!isDone) return@question tell("Rename it in your phone's Files app.")
            Memory.keepFiles(Memory.files.map { if (it.uri == file.uri) it.copy(name = Export.nameAt(place, name)) else it })
            fill()
        }
    }
}

/** The picture beside a file, after what its ending says it is. */
private fun signOf(name: String): Int = when (name.substringAfterLast('.', "").lowercase()) {
    "mp4", "mkv", "webm", "mov", "avi", "m4v" -> R.drawable.ic_film
    "mp3", "m4a", "aac", "flac", "ogg", "opus", "wav" -> R.drawable.ic_audio
    "jpg", "jpeg", "png", "gif", "webp", "heic" -> R.drawable.ic_picture
    else -> R.drawable.ic_folder
}

/** What [typed] makes of [old]: fit for a file, and with the same ending, or the phone would not know what it is. Null where nothing was typed. */
fun renamed(old: String, typed: String): String? {
    val ending = old.substringAfterLast('.', "")
    val words = typed.trim().let { if (ending.isEmpty()) it else it.removeSuffix(".$ending") }.trim()
    if (words.trim('.').isEmpty()) return null
    return if (ending.isEmpty()) Export.fileName(words, "x").removeSuffix(".x") else Export.fileName(words, ending)
}
