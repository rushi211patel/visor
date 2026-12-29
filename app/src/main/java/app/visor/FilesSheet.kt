package app.visor

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.os.SystemClock
import android.provider.MediaStore
import android.text.format.DateFormat
import android.widget.FrameLayout
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import app.visor.databinding.QuestionFieldBinding
import app.visor.databinding.SearchBinding
import java.util.Date

/** With this many files, finding one by its name is quicker than looking. */
private const val SEARCH_FROM = 8

/** Everything that was downloaded, videos and files alike: what is on its way with how far it is, then what is there, the newest first. */
fun showFiles(activity: Activity, openPage: (url: String) -> Unit = {}, chooseFolder: () -> Unit = {}, tell: (String) -> Unit): FilesSheet = FilesSheet(activity, openPage, chooseFolder, tell)

class FilesSheet(private val activity: Activity, private val openPage: (String) -> Unit, private val chooseFolder: () -> Unit, private val tell: (String) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val redraw = Runnable { fill() }
    private val watch: () -> Unit = { later() }
    private val changes = object : DownloadManager.Listener {
        override fun onDownloadChanged(manager: DownloadManager, download: Download, finalException: Exception?) = later()
        override fun onDownloadRemoved(manager: DownloadManager, download: Download) = later()
    }
    val sheet: Sheet = Sheet(activity, "Downloads", isWhole = true).setSign(R.drawable.ic_settings, "Download settings") { settings() }.onClose {
        Work.listeners -= watch
        ListSaving.listeners -= watch
        Downloads.manager.removeListener(changes)
        main.removeCallbacks(redraw)
    }
    private val search = SearchBinding.inflate(activity.layoutInflater, FrameLayout(activity), false)

    /** The files that are picked, by where they are, or null while none are being picked. */
    private var picked: MutableSet<String>? = null
    /** How fast each download was in the last moments. */
    private val paces = HashMap<String, Pace>()
    /** Whether a file is still there. Looked up once: it may have been deleted in another app. */
    private val there = HashMap<String, Boolean>()

    init {
        search.root.setBackgroundResource(R.drawable.field)
        search.text.hint = "Search downloads"
        search.text.doAfterTextChanged { fill() }
        search.empty.setOnClickListener { search.text.text.clear() }
        sheet.add(search.root)
        Work.listeners += watch
        ListSaving.listeners += watch
        Downloads.continueUnfinished()
        Downloads.manager.addListener(changes)
        fill()
    }

    /** Several changes at once are drawn once. */
    private fun later() {
        main.removeCallbacks(redraw)
        main.post(redraw)
    }

    private fun isThere(file: Memory.Kept) = there.getOrPut(file.uri) {
        val place = Uri.parse(file.uri)
        val opens = runCatching { activity.contentResolver.openFileDescriptor(place, "r")!!.close() }.isSuccess && !Export.isBinned(place)
        // Renamed under Videos or in another app, it is listed by the name it has now.
        val name = if (opens) Export.nameAt(place, file.name) else file.name
        if (name != file.name) Memory.keepFiles(Memory.files.map { if (it.uri == file.uri) it.copy(name = name) else it })
        opens
    }

    private fun fill() {
        val typed = search.text.text.toString().trim()
        fun fits(name: String) = typed.isEmpty() || name.contains(typed, true)
        Memory.files.forEach { isThere(it) }
        val files = Memory.files.filter(::isThere)
        val shown = files.filter { fits(it.name) }
        picked?.retainAll(files.map { it.uri }.toSet())
        if (files.isEmpty()) picked = null
        val chosen = picked
        search.root.isVisible = files.size >= SEARCH_FROM || typed.isNotEmpty()
        search.empty.isVisible = typed.isNotEmpty()

        val done = shown.map { file ->
            val about = listOf(readableSize(file.size), DateFormat.getMediumDateFormat(activity).format(Date(file.time))).joinToString(" · ")
            // Android makes a small picture of what can be seen or heard. The rest keeps its sign, in a frame of the same size.
            val seen = file.uri.takeIf { signOf(file.name) != R.drawable.ic_folder }
            if (chosen == null) Row(file.name, about, signOf(file.name), hasPicture = true, thumbnail = seen, action = R.drawable.ic_more, actionLabel = "Options for ${file.name}", onAction = { options(file) },
                onHold = { picked = mutableSetOf(file.uri); fill() }, onClick = { open(file) })
            else Row(file.name, about, signOf(file.name), hasPicture = true, thumbnail = seen, isChosen = file.uri in chosen, onClick = { if (!chosen.remove(file.uri)) chosen += file.uri; fill() })
        }

        sheet.setTitle(if (chosen == null) "Downloads" else "${chosen.size} selected")
        val isAll = chosen != null && shown.all { it.uri in chosen }
        sheet.setWord(if (files.isEmpty()) "" else if (chosen == null) "Select" else if (isAll) "Select none" else "Select all") {
            if (chosen == null) picked = mutableSetOf() else if (isAll) chosen.clear() else chosen += shown.map { it.uri }
            fill()
        }
        if (chosen != null) {
            sheet.setNote("")
            val those = files.filter { it.uri in chosen }
            val count = if (those.size == 1) "1 file" else "${those.size} files"
            val actions = if (those.isEmpty()) emptyList() else listOf(
                Row("Share $count", icon = R.drawable.ic_share, onClick = { share(those) }),
                Row("Delete $count", "Frees ${readableSize(those.sumOf { it.size })}", R.drawable.ic_delete, onClick = { askToDelete(those) }),
            )
            return show(actions + Row("Cancel selection", icon = R.drawable.ic_close, onClick = { picked = null; fill() }) + done)
        }

        val downloads = Downloads.all().filter { Moving.savedAs(it.request.id) == null }
        paces.keys.retainAll(downloads.map { it.request.id }.toSet())
        val videos = downloads.filter { fits(Downloads.video(it.request).title) }.map(::videoRow)
        val tasks = coming().filter { fits(it.title) }.map { task ->
            Row(task.title, task.how(), R.drawable.ic_download, percent = task.percent.takeIf { it >= 0 }, action = R.drawable.ic_close, actionLabel = "Cancel ${task.title}", onAction = { Work.cancel(task.key) },
                second = if (task.canPause) R.drawable.ic_pause else 0, secondLabel = "Pause ${task.title}", onSecond = { Work.pause(task.key) })
        } + Unfinished.waiting().filter { fits(it.name) }.map { part ->
            Row(part.name, part.how(), R.drawable.ic_download, percent = part.percent, action = R.drawable.ic_close, actionLabel = "Cancel ${part.name}", onAction = { Unfinished.drop(part); fill() },
                second = R.drawable.ic_play, secondLabel = "Resume ${part.name}", onSecond = { Unfinished.resume(part.id, tell); fill() })
        }

        val used = files.sumOf { it.size } + downloads.sumOf { it.bytesDownloaded }
        val total = runCatching { StatFs(activity.filesDir.path).totalBytes }.getOrDefault(0)
        sheet.setNote(if (total > 0 && used > 0) "Using ${readableSize(used)} of ${readableSize(total)}" else "")
        val all = listOfNotNull(listRow().takeIf { typed.isEmpty() }) + videos + tasks + done
        show(all.ifEmpty {
            listOf(if (typed.isNotEmpty()) Row("Nothing with \"$typed\"", kind = Row.Kind.WELCOME) else Row(activity.getString(R.string.downloads_empty), "Videos and files are saved to ${Folder.name}.", kind = Row.Kind.WELCOME))
        })
        // While something is on its way, how far it is changes every second.
        main.removeCallbacks(redraw)
        if (downloads.any { it.state == Download.STATE_DOWNLOADING || it.state == Download.STATE_QUEUED || it.state == Download.STATE_RESTARTING }) main.postDelayed(redraw, 1000)
    }

    private fun show(rows: List<Row>) { sheet.show(rows) }

    /** A whole list that is being saved, or was stopped. Its videos join the rows below, one after the other. */
    private fun listRow(): Row? {
        val list = ListSaving.run ?: return null
        val detail = if (list.isRunning) "Looking up ${list.place}" else listOf("Stopped at ${list.place}.", list.why).joinToString(" ").trim()
        return Row("Saving a list of videos", detail, R.drawable.ic_list, hasPicture = true, percent = list.at * 100 / list.entries.size,
            action = if (list.isRunning) R.drawable.ic_stop else R.drawable.ic_close, actionLabel = if (list.isRunning) "Stop saving the list" else "Forget the rest of the list",
            onAction = { if (list.isRunning) ListSaving.stop() else ListSaving.forget() },
            second = if (list.isRunning) 0 else R.drawable.ic_play, secondLabel = "Continue saving the list", onSecond = { ListSaving.resume() })
    }

    // A video that is being downloaded

    private fun videoRow(download: Download): Row {
        val id = download.request.id
        val video = Downloads.video(download.request)
        val percent = download.percentDownloaded.coerceAtLeast(0f)
        // A size that is not known gives no percentage, so none is written.
        val at = if (download.percentDownloaded < 0) "" else " at ${percent.toInt()}%"
        val still = Pictures.shelf(id)
        fun row(detail: String, sign: Int, label: String, action: (() -> Unit)?) = Row(video.title, detail, if (video.isAudio) R.drawable.ic_audio else R.drawable.ic_film, hasPicture = true, picture = still, percent = percent.toInt(),
            action = R.drawable.ic_more, actionLabel = "More for ${video.title}", onAction = { more(download, video) },
            second = if (action == null) 0 else sign, secondLabel = "$label ${video.title}", onSecond = { action?.invoke(); later() },
            onClick = { if (download.state == Download.STATE_FAILED) more(download, video) else play(download) })
        return when (download.state) {
            // Downloaded, and on its way to the folder.
            Download.STATE_COMPLETED -> {
                val task = Work.of(id)
                if (task != null) row("Saving to your phone", 0, "", null)
                else row(Memory.unmoved(id) ?: "Waiting to be saved to your phone", R.drawable.ic_reload, "Try again to save") { Moving.start(download) }
            }
            Download.STATE_FAILED -> {
                val trouble = Memory.trouble(id)
                if (trouble == Downloads.Trouble.LINK && video.page.startsWith("http"))
                    row("Link expired. Open the page, play the video, then Save." + if (percent < 1) "" else if (video.kind == "file") " Tries to go on from ${percent.toInt()}%." else " Starts over.", R.drawable.ic_globe, "Open the page of") { sheet.close(); openPage(video.page) }
                else row("Stopped$at. " + reason(trouble), R.drawable.ic_reload, "Try again to save") { paces -= id; Downloads.start(download.request) }
            }
            Download.STATE_STOPPED -> if (download.stopReason == NO_WIFI) row("Waiting for Wi-Fi" + if (percent >= 1) ", ${percent.toInt()}% saved" else "", R.drawable.ic_download, "Save now on mobile data") { askAboutData(activity, video.sizeIn(video.height) - download.bytesDownloaded) { waits -> if (!waits) Downloads.resume(id) } }
                else if (download.stopReason == NO_SPACE) row("Paused$at. Your phone is almost full. Free some space, then continue.", R.drawable.ic_play, "Resume saving") { paces -= id; if (Downloads.hasRoom) Downloads.resume(id) else tell("There is still too little free space.") }
                else row("Paused$at", R.drawable.ic_play, "Resume saving") { paces -= id; Downloads.resume(id) }
            Download.STATE_QUEUED -> row(Downloads.waitingFor(), R.drawable.ic_pause, "Pause saving") { Downloads.pause(id) }
            else -> {
                val pace = paces.getOrPut(id) { Pace() }.apply { add(SystemClock.elapsedRealtime(), download.bytesDownloaded, percent) }
                val soFar = "${readableSize(download.bytesDownloaded)} so far"
                val progress = if (at.isEmpty()) listOfNotNull(soFar, pace.describe()).joinToString(", ") else "${percent.toInt()}%, " + (pace.describe() ?: soFar)
                row(if (id in Downloads.startedAgain) "Started over, as the website changed it. $progress" else progress, R.drawable.ic_pause, "Pause saving") { Downloads.pause(id) }
            }
        }
    }

    private fun reason(trouble: Downloads.Trouble) = when (trouble) {
        Downloads.Trouble.LINK -> "The website no longer hands it over. Save it once more from its page."
        Downloads.Trouble.SPACE -> "Your phone is full. Free some space, then try again."
        Downloads.Trouble.CONNECTION -> "The website or your internet did not answer. Oriel tries again by itself when the internet is back."
        else -> "Try again, or save it once more from its page."
    }

    /** Also while it is being saved, from what is here and the rest from the website. */
    private fun play(download: Download) = PlayerActivity.open(activity, PlayerActivity.Item(Downloads.video(download.request), download.request))

    private fun more(download: Download, video: Video) {
        val isDone = download.state == Download.STATE_COMPLETED
        val lower = if (download.state == Download.STATE_FAILED || download.stopReason == NO_SPACE) Downloads.lowerThan(video) else 0
        val quality = video.height.takeIf { it > 0 }?.let { "${it}p" }
        val facts = listOfNotNull(quality, readableSize(download.bytesDownloaded), video.languages.map(::languageName).distinct().joinToString(", ").ifEmpty { null }).joinToString(" · ")
        val menu = Sheet(activity, video.title, facts)
        fun choose(action: () -> Unit) = { menu.close(); action() }
        menu.show(listOfNotNull(
            // Not once it has failed, as its link may be gone, nor on a full phone.
            if (download.state != Download.STATE_FAILED && download.stopReason != NO_SPACE) Row("Play", if (isDone) "" else "The part that is not saved yet comes from the internet", R.drawable.ic_play, onClick = choose { play(download) }) else null,
            if (lower > 0) Row("Save in ${lower}p instead", "Starts again, smaller and less sharp" + if (quality != null) " than $quality" else "", R.drawable.ic_download, onClick = choose { paces -= download.request.id; Downloads.saveLower(download) { if (!activity.isDestroyed) tell(it) } }) else null,
            if (!isDone && video.page.startsWith("http")) Row("Open its page", icon = R.drawable.ic_globe, onClick = choose { sheet.close(); openPage(video.page) }) else null,
            Row(if (isDone) "Delete" else "Cancel", if (isDone) "It is not on your phone yet" else "Stops saving and removes the part that is here", R.drawable.ic_delete, onClick = choose { askToCancel(download, video) }),
        ))
    }

    /** Next to nothing is lost by a cancel at the start. Later on it is asked about. */
    private fun askToCancel(download: Download, video: Video) {
        val id = download.request.id
        fun drop() {
            Work.cancel(id)
            Downloads.remove(id)
            later()
        }
        if (download.state != Download.STATE_COMPLETED && download.percentDownloaded < 1) return drop()
        Sheet(activity, if (download.state == Download.STATE_COMPLETED) "Delete?" else "Cancel this download?").question(activity, "What is saved of “${video.title}” is removed.", "Delete", "Keep") { drop() }
    }

    // A file that is there

    private fun options(file: Memory.Kept) {
        val menu = Sheet(activity, file.name)
        fun choose(action: () -> Unit) = { menu.close(); action() }
        menu.show(listOf(
            Row("Share", icon = R.drawable.ic_share, onClick = choose { share(listOf(file)) }),
            Row("Rename", icon = R.drawable.ic_text, onClick = choose { rename(file) }),
            Row("Delete", "Frees ${readableSize(file.size)}", R.drawable.ic_delete, onClick = choose { askToDelete(listOf(file)) }),
        ))
    }

    private fun typeOf(file: Memory.Kept) = runCatching { activity.contentResolver.getType(Uri.parse(file.uri)) }.getOrNull()

    private fun open(file: Memory.Kept) {
        val type = typeOf(file)
        val uri = Uri.parse(file.uri)
        // An app's installer is left to the phone's own files, never one tap from a website.
        if (type == "application/vnd.android.package-archive") return tell("Open it from your phone's Files app.")
        // Videos and sound play in Oriel's own player.
        val sign = signOf(file.name)
        if (sign == R.drawable.ic_film || sign == R.drawable.ic_audio) itemFor(activity, uri)?.let { return PlayerActivity.open(activity, it) }
        runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }.onFailure { tell("No app on this phone can open it.") }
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
            val gone = files.filter { Folder.delete(Uri.parse(it.uri)) }
            Memory.keepFiles(Memory.files - gone.toSet())
            // Gone from the lists of videos too.
            gone.forEach { Library.forget(it.uri); Memory.forgetFilm(it.uri); Memory.setPosition(it.uri, 0); Memory.setBeside(it.uri, emptyList()) }
            PlayerActivity.gone(gone.map { it.uri }.toSet())
            picked = null
            fill()
            if (gone.size < files.size) tell("Delete the rest in your phone's Files app.")
            else sheet.say((if (gone.size == 1) "Deleted" else "${gone.size} files deleted") + " · ${readableSize(gone.sumOf { it.size })} freed")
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
            val place = Folder.rename(Uri.parse(file.uri), name) ?: return@question tell("Rename it in your phone's Files app.")
            Memory.keepFiles(Memory.files.map { if (it.uri == file.uri) it.copy(name = Export.nameAt(place, name), uri = place.toString()) else it })
            Memory.renameFilm(file.uri, PhoneVideos.title(name))
            fill()
        }
    }

    // Settings

    private fun settings() {
        val menu = Sheet(activity, "Download settings")
        fun fill() {
            menu.show(listOf(
                Row("Save to", Folder.name, R.drawable.ic_folder, onClick = { menu.close(); chooseFolder() }),
                Row("Ask before saving on mobile data", icon = R.drawable.ic_download, isOn = Memory.asksOnData, onClick = { Memory.asksOnData = !Memory.asksOnData; Downloads.followNetwork(); fill() }),
            ) + if (Memory.saveFolder == null) emptyList() else listOf(Row("Use Download/Oriel again", icon = R.drawable.ic_reload, onClick = { Memory.saveFolder = null; fill(); later() })))
        }
        fill()
    }

    /** After the folder was chosen anew. */
    fun refresh() = fill()
}

/** The picture beside a file, after what its ending says it is. */
private fun signOf(name: String): Int = when (name.substringAfterLast('.', "").lowercase()) {
    "mp4", "mkv", "webm", "mov", "avi", "m4v", "ts" -> R.drawable.ic_film
    "mp3", "m4a", "mka", "aac", "flac", "ogg", "opus", "wav" -> R.drawable.ic_audio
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
