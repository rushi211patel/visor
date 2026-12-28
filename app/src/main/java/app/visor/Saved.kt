package app.visor

import android.graphics.Bitmap
import android.graphics.drawable.LayerDrawable
import android.net.Uri
import android.os.SystemClock
import android.text.format.DateFormat
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.net.toUri
import androidx.core.view.isVisible
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import app.visor.databinding.ConfirmBinding
import app.visor.databinding.HeadingBinding
import app.visor.databinding.LockedCardBinding
import app.visor.databinding.RenameBinding
import app.visor.databinding.SavedCardBinding
import app.visor.databinding.SavedFilmBinding
import java.util.Date

/** Saved videos: what is being saved now on top, then the films that are ready, with a picture each. */
class Saved(private val list: RecyclerView, private val activity: ComponentActivity, private val tell: (String) -> Unit, private val offerUndo: (text: String, undo: () -> Unit, otherwise: () -> Unit) -> Unit) {
    private enum class Kind { NOW, WAITING, HEADING, FILM, LOCKED }
    /** Copies in progress, by download, in percent. They go on in [Work] when the screen is left or built anew. */
    private val copies get() = Work.running.filter { it.isCopy }.associate { it.key to maxOf(it.percent, 0) }
    private val copying: () -> Unit = { reloadSoon() }
    private class Item(val kind: Kind, val title: String = "", val detail: String = "", val download: Download? = null, val percent: Int = 0, val sign: Int = 0, val label: String = "", val isPrivate: Boolean = false, val onAction: () -> Unit = {}, val isNew: Boolean = false) {
        val id get() = download?.request?.id ?: title
        /** What the card says below the name. A video saved from a private tab is named as one. */
        val words get() = if (isPrivate) "Private · $detail" else detail
    }

    private val items = Items()
    /** Films picked for doing one thing with many of them. */
    val picked = Picked { items.notifyItemRangeChanged(0, items.itemCount, Unit); onPicked() }
    var onPicked: () -> Unit = {}
    /** The films that are ready, as last listed, and what they take up. */
    var films = emptyList<Download>()
        private set
    val bytes get() = films.sumOf { it.bytesDownloaded }
    /** The films on the screen: the ones that are ready, as the search and the order leave them. */
    var shown = emptyList<Download>()
        private set
    /** Nothing that is saved or being saved has what was typed in its name. */
    var isNothingFound = false
        private set
    /** Which of them are shown. See [Library]. */
    var show = Library.Show.ALL
        set(value) { if (field != value) { field = value; fill(listed, toTop = true) } }
    /** What was typed into the search. */
    var query = ""
        set(value) { if (field != value) { field = value; fill(listed, toTop = true) } }
    /** Everything that [fill] was last told. */
    private var listed = emptyList<Download>()
    /** The number or the size of the films has changed. */
    var onListed: () -> Unit = {}
    private val grid = GridLayoutManager(activity, 1)
    /** The list on disk as it was last read. It is read again only when something has changed. */
    private var known = emptyList<Download>()
    private val reload = Runnable { known = Downloads.all(); fill(known) }
    /** While something is on its way, how far it is comes from memory, every second. */
    private val tick = Runnable { val running = Downloads.manager.currentDownloads.associateBy { it.request.id }; fill(known.map { running[it.request.id] ?: it }) }
    private val changes = object : DownloadManager.Listener {
        override fun onDownloadChanged(manager: DownloadManager, download: Download, finalException: Exception?) = reloadSoon()
        override fun onDownloadRemoved(manager: DownloadManager, download: Download) = reloadSoon()
    }
    /** The list is on the screen. */
    private var isWatching = false
    /** The unfinished ones of the last time, to notice a new one. */
    private var waiting: Set<String>? = null
    /** Deleted, but for a moment they can still come back. */
    private val leaving = mutableSetOf<String>()
    /** How far each running download was in the last moments, to say how fast it is and how long it still takes. */
    private val paces = HashMap<String, Pace>()
    /** Nothing saved and nothing on its way. The screen then says so in its own way, in place of the list. */
    var isEmpty = false
        private set
    var onEmpty: () -> Unit = {}
    /** A copy has been made for the phone, at [place] when that worked. */
    var copied: (said: String, place: Uri?) -> Unit = { said, _ -> tell(said) }
    /** The private videos were locked or unlocked. */
    var onLock: () -> Unit = {}
    /** Opens the page that a video is from, where a fresh link waits. */
    var openPage: (url: String, isPrivate: Boolean) -> Unit = { _, _ -> }

    init {
        grid.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() { override fun getSpanSize(position: Int) = if (items.getItemViewType(position).let { it == Kind.FILM.ordinal || it == R.layout.video_tile }) 1 else grid.spanCount }
        list.layoutManager = grid
        onNewWidth(list) { grid.spanCount = columns(list) }
        list.itemAnimator = null
        list.adapter = items
    }

    fun start() {
        stop()
        Downloads.continueUnfinished()
        Downloads.manager.addListener(changes)
        Work.listeners += copying
        isWatching = true
        reload.run()
    }

    fun stop() {
        if (isWatching) Downloads.manager.removeListener(changes)
        Work.listeners -= copying
        isWatching = false
        list.removeCallbacks(tick)
        list.removeCallbacks(reload)
    }

    /** Several changes at once are read once. */
    private fun reloadSoon() {
        if (!isWatching) return
        list.removeCallbacks(reload)
        list.post(reload)
    }

    fun fill(all: List<Download>, /** After a new order or search, what is first now has to be seen. */ toTop: Boolean = false) {
        listed = all
        val present = all.filter { it.request.id !in leaving }
        // While they are locked, private videos are not on the list, not counted and not searched.
        val downloads = if (PrivateLock.isLocked) present.filterNot(::isPrivate) else present
        grid.spanCount = columns(list)
        val (ready, unfinished) = downloads.partition { it.state == Download.STATE_COMPLETED }
        val before = films.size to bytes
        films = ready
        picked.keepOnly(ready.map { it.request.id }.toSet())
        if (before != films.size to bytes) onListed()
        paces.keys.retainAll(unfinished.map { it.request.id }.toSet())
        val isHiding = downloads.size != present.size
        // A locked video is still there, so the screen does not say that nothing was saved.
        if (isEmpty != present.isEmpty()) { isEmpty = present.isEmpty(); onEmpty() }
        // With everything saved, the list waits to be told of a change.
        list.removeCallbacks(tick)
        if (isWatching && unfinished.isNotEmpty()) list.postDelayed(tick, 1000)
        // A card that is new at the top would otherwise wait above the screen, out of sight.
        val now = unfinished.map { it.request.id }.toSet()
        val isNew = waiting?.let { before -> (now - before).isNotEmpty() } == true
        waiting = now
        shown = arrange(ready, query)
        // What is on its way is neither watched nor a favourite yet.
        val coming = if (show == Library.Show.ALL) unfinished.filter { matches(it, query) } else emptyList()
        isNothingFound = (query.isNotBlank() || show != Library.Show.ALL && ready.isNotEmpty()) && shown.isEmpty() && coming.isEmpty()
        items.submitList(buildList {
            coming.forEach { add(unfinished(it)) }
            // With the lock on, private videos have a part of their own, which can be locked again from there.
            val (own, others) = shown.partition { PrivateLock.isOn && isPrivate(it) }
            // Alone in the list, the tab says what they are.
            if (others.isNotEmpty() && (coming.isNotEmpty() || own.isNotEmpty())) add(Item(Kind.HEADING, "Ready offline"))
            others.forEach { add(film(it)) }
            if (PrivateLock.isOn && PrivateLock.isOpen && (own.isNotEmpty() || coming.any(::isPrivate))) add(Item(Kind.HEADING, activity.getString(R.string.private_section), label = activity.getString(R.string.lock_now), onAction = ::lockNow))
            own.forEach { add(film(it)) }
            if (isHiding && query.isBlank()) add(Item(Kind.LOCKED))
        }) { if (isNew || toTop) list.scrollToPosition(0) }
        // A still or a length that has just been found: the pictures are drawn again, and the words read again.
        ready.forEach { Pictures.prepare(it) { if (list.isAttachedToWindow) { items.notifyItemRangeChanged(0, items.itemCount, Unit); reloadSoon() } } }
    }

    /** A new order, chosen for this list. */
    fun sortAgain() = fill(listed, toTop = true)

    /** The list turned into a grid, or back. */
    fun layAgain() {
        list.recycledViewPool.clear()
        list.adapter = items
        fill(listed)
    }

    private fun isPrivate(download: Download) = Downloads.video(download.request).isPrivate

    fun lockNow() {
        PrivateLock.lock()
        relist()
    }

    /** Draws the list again after the private videos were locked or unlocked. */
    fun relist() {
        fill(listed)
        // A sign, such as the one for a favourite, may be all that changed.
        items.notifyItemRangeChanged(0, items.itemCount, Unit)
        onLock()
    }

    private fun matches(download: Download, typed: String) = typed.isBlank() || Downloads.video(download.request).title.contains(typed.trim(), true)

    private fun arrange(ready: List<Download>, typed: String): List<Download> {
        val found = ready.filter { matches(it, typed) && Library.shows(show, it.request.id) }
        val inOrder = when (Memory.savedOrder) {
            // They come from the list in the order they were saved, the newest first.
            PhoneVideos.Order.NEWEST -> found
            PhoneVideos.Order.NAME -> found.map { it to PhoneVideos.inOrder(Downloads.video(it.request).title) }.sortedBy { it.second }.map { it.first }
            PhoneVideos.Order.LONGEST -> found.sortedByDescending { Memory.length(it.request.id) }
            PhoneVideos.Order.LARGEST -> found.sortedByDescending { it.bytesDownloaded }
        }.let { if (Memory.isSavedReversed) it.asReversed() else it }
        // As on the screen, where the private ones stand last while the lock is on.
        return if (PrivateLock.isOn) inOrder.sortedBy(::isPrivate) else inOrder
    }

    private fun unfinished(download: Download): Item {
        val id = download.request.id
        val percent = download.percentDownloaded.coerceAtLeast(0f)
        // A size that is not known gives no percentage, so none is written.
        val at = if (download.percentDownloaded < 0) "" else " at ${percent.toInt()}%"
        val video = Downloads.video(download.request)
        val title = video.title
        fun item(kind: Kind, detail: String, sign: Int, label: String, action: () -> Unit) = Item(kind, title, detail, download, percent.toInt(), sign, "$label $title", video.isPrivate, action)
        return when (download.state) {
            Download.STATE_FAILED -> {
                val trouble = Memory.trouble(id)
                if (trouble == Downloads.Trouble.LINK && video.page.startsWith("http"))
                    item(Kind.WAITING, "Link expired. Open the page, play the video, then Save." + if (percent < 1) "" else if (video.kind == "file") " Tries to go on from ${percent.toInt()}%." else " Starts over.", R.drawable.ic_globe, "Open the page of") { openPage(video.page, video.isPrivate) }
                else item(Kind.WAITING, "Stopped$at. " + reason(trouble), R.drawable.ic_reload, "Try again to save") { paces -= id; Downloads.start(download.request) }
            }
            Download.STATE_STOPPED -> if (download.stopReason == NO_WIFI) item(Kind.WAITING, "Waiting for Wi-Fi" + if (percent >= 1) ", ${percent.toInt()}% saved" else "", R.drawable.ic_download, "Save now on mobile data") { askAboutData(activity, video.sizeIn(video.height) - download.bytesDownloaded) { waits -> if (!waits) Downloads.resume(id) } }
                else if (download.stopReason == NO_SPACE) item(Kind.WAITING, "Paused$at. Your phone is almost full. Free some space, then continue.", R.drawable.ic_download, "Resume saving") { paces -= id; if (Downloads.hasRoom) Downloads.resume(id) else tell("There is still too little free space.") }
                else item(Kind.WAITING, "Paused$at", R.drawable.ic_download, "Resume saving") { paces -= id; Downloads.resume(id) }
            Download.STATE_QUEUED -> item(Kind.WAITING, Downloads.waitingFor(), R.drawable.ic_pause, "Pause saving") { Downloads.pause(id) }
            else -> {
                val pace = paces.getOrPut(id) { Pace() }.apply { add(SystemClock.elapsedRealtime(), download.bytesDownloaded, percent) }
                val soFar = "${readableSize(download.bytesDownloaded)} so far"
                val progress = if (at.isEmpty()) listOfNotNull(soFar, pace.describe()).joinToString(", ") else "${percent.toInt()}%, " + (pace.describe() ?: soFar)
                item(Kind.NOW, if (id in Downloads.startedAgain) "Started over, as the website changed it. $progress" else progress, R.drawable.ic_pause, "Pause saving") { Downloads.pause(id) }
            }
        }
    }

    private fun reason(trouble: Downloads.Trouble) = when (trouble) {
        Downloads.Trouble.LINK -> "The website no longer hands it over. Save it once more from its page."
        Downloads.Trouble.SPACE -> "Your phone is full. Free some space, then try again."
        Downloads.Trouble.CONNECTION -> "The website or your internet did not answer. Oriel tries again by itself when the internet is back."
        else -> "Try again, or save it once more from its page."
    }

    private fun film(download: Download): Item {
        val id = download.request.id
        val video = Downloads.video(download.request)
        val length = Memory.length(id)
        val position = Memory.position(id)
        val time = when {
            length > 0 && position > 0 -> readableLength(length - position) + " left"
            length > 0 -> readableLength(length)
            else -> null
        }
        // With the size, as for the videos on the phone.
        val detail = if (id in copies) "Copying to your phone, ${copies[id]}%" else listOfNotNull(time, readableSize(download.bytesDownloaded)).joinToString("\u00a0· ")
        return Item(Kind.FILM, video.title, detail, download, if (length > 0) (position * 100 / length).toInt() else 0, if (video.isAudio) R.drawable.ic_audio else R.drawable.ic_film, isPrivate = video.isPrivate, isNew = Memory.isNew(id, download.startTimeMs))
    }

    /** The other films that are ready come with it, in the order of the screen, for the player's previous and next. */
    fun play(download: Download, /** From "Continue watching", which goes on where the film was. */ continues: Boolean = false, /** "Start over" there. */ startsOver: Boolean = false,
        /** The picture that was tapped, which the player grows out of. */ from: View? = null) {
        val ready = Downloads.all().filter { it.state == Download.STATE_COMPLETED && it.request.id !in leaving && !(PrivateLock.isLocked && isPrivate(it)) }
        // Only what the search shows, from the list itself. From elsewhere, all of them.
        val asShown = arrange(ready, if (continues) "" else query).takeIf { found -> found.any { it.request.id == download.request.id } } ?: arrange(ready, "")
        // "Continue watching" is on the start screen, where private videos stay out of sight, also as the next one.
        val list = asShown.map { PlayerActivity.Item(Downloads.video(it.request), it.request) }.filter { !continues || !it.isPrivate }
        val item = list.firstOrNull { it.key == download.request.id } ?: PlayerActivity.Item(Downloads.video(download.request), download.request)
        item.continues = continues
        item.startsOver = startsOver
        PlayerActivity.open(activity, item.apply { list.forEach { it.list = list } }, from = from)
    }

    private fun more(download: Download) {
        val video = Downloads.video(download.request)
        val isDone = download.state == Download.STATE_COMPLETED
        val names = video.languages.map(::languageName).distinct()
        val lower = if (download.state == Download.STATE_FAILED || download.stopReason == NO_SPACE) Downloads.lowerThan(video) else 0
        val quality = video.height.takeIf { it > 0 }?.let { "${it}p" }
        val facts = listOfNotNull(quality, readableSize(download.bytesDownloaded), names.joinToString(", ").ifEmpty { null }).joinToString(" · ")
        val sheet = Sheet(activity, video.title, if (video.isPrivate) "Private, not on the start screen\n$facts" else facts).setPicture(Pictures.shelf(download.request.id))
        sheet.isPrivate = video.isPrivate
        sheet.show(listOfNotNull(
            // Also while it is being saved. Not once it has failed, as its link may be gone, nor on a full phone.
            if (isDone) Row("Play", icon = R.drawable.ic_play, onClick = { sheet.close(); play(download) })
            else if (download.state != Download.STATE_FAILED && download.stopReason != NO_SPACE) Row("Play", "The part that is not saved yet comes from the internet", R.drawable.ic_play, onClick = { sheet.close(); play(download) }) else null,
            if (download.request.id in copies) Row("Cancel the copy", "The video in Oriel stays", R.drawable.ic_close, onClick = { sheet.close(); Work.cancel(download.request.id) })
            else if (isDone) copyRow(download, video, sheet) else null,
            if (isDone && !video.isAudio && !video.isSilent) Row("Save only the sound", "Puts it in your Music folder, for listening", R.drawable.ic_audio, onClick = { sheet.close(); copy(download, video.languages.distinct().firstOrNull(), isSoundOnly = true) }) else null,
            if (isDone) Row("Rename", icon = R.drawable.ic_text, onClick = { sheet.close(); rename(download, video) }) else null,
            if (isDone) Row("Details", icon = R.drawable.ic_film, onClick = { sheet.close(); details(download, video) }) else null,
            if (isDone) Row("Select", "Pick several, to delete them together", R.drawable.ic_check, onClick = { sheet.close(); picked.toggle(download.request.id) }) else null,
            *(if (isDone) Library.rows(activity, download.request.id, sheet) { onPicked(); relist() } else emptyList()).toTypedArray(),
            if (lower > 0) Row("Save in ${lower}p instead", "Starts again, smaller and less sharp" + if (quality != null) " than $quality" else "", R.drawable.ic_download, onClick = { sheet.close(); paces -= download.request.id; Downloads.saveLower(download) { if (!activity.isDestroyed) tell(it) } }) else null,
            if (!isDone && video.page.startsWith("http")) Row("Open its page", icon = R.drawable.ic_globe, onClick = { sheet.close(); openPage(video.page, video.isPrivate) }) else null,
            Row(if (isDone) "Delete" else "Cancel", if (isDone) "Frees ${readableSize(download.bytesDownloaded)}" else "Stops saving and removes the part that is here", R.drawable.ic_delete, onClick = { sheet.close(); askToRemove(download, video) }),
        ))
    }

    private fun details(download: Download, video: Video) {
        val id = download.request.id
        val sheet = showDetails(activity,
            "Name" to video.title,
            "Length" to Memory.length(id).takeIf { it > 0 }?.let(::readableLength),
            "Size" to readableSize(download.bytesDownloaded),
            "Quality" to video.height.takeIf { it > 0 }?.let { "${it}p" },
            "Format" to if (video.kind == "file") formatName(video.type, video.fileName) else video.kind.uppercase() + " stream",
            "Languages" to video.languages.map(::languageName).distinct().joinToString(", "),
            "Saved on" to DateFormat.getMediumDateFormat(activity).format(Date(download.startTimeMs)),
            "Website" to video.page.toUri().host?.removePrefix("www."),
        )
        sheet.isPrivate = video.isPrivate
    }

    /** As with one film: those that are whole in the gallery go at once, with Undo. Otherwise Oriel asks first. */
    fun deletePicked() {
        val downloads = films.filter { it.request.id in picked }
        val chosen = downloads.map { it.request.id }
        if (chosen.isEmpty()) return
        if (chosen.any { it in copies }) return tell("One of them is still being copied to your phone.")
        fun delete() {
            picked.clear()
            leaving += chosen
            reload.run()
            offerUndo("Deleted ${videosWord(chosen.size)}", { leaving -= chosen.toSet(); reload.run() }) { chosen.forEach { leaving -= it; Downloads.remove(it) } }
        }
        val (copied, only) = downloads.partition { Export.hasCopy(it.request.id) }
        val onlyHere = only.size
        val inPart = copied.count { Export.lacking(it, Downloads.video(it.request)).isNotEmpty() }
        if (onlyHere == 0 && inPart == 0) return delete()
        val which = listOfNotNull(
            when {
                onlyHere == 0 -> null
                chosen.size == 1 -> "it is only in Oriel"
                onlyHere == chosen.size -> "they are only in Oriel"
                else -> "$onlyHere of them ${if (onlyHere == 1) "is" else "are"} only in Oriel"
            },
            when {
                inPart == 0 -> null
                chosen.size == 1 -> "its copy in the gallery does not hold everything"
                else -> "the gallery ${if (inPart == 1) "copy of 1 does" else "copies of $inPart do"} not hold everything"
            },
        ).joinToString(", and ").replaceFirstChar { it.uppercase() }
        val sheet = Sheet(activity, "Delete ${videosWord(chosen.size)}?", "$which. Once deleted, what is only in Oriel has to be saved from the website again.")
        val buttons = ConfirmBinding.inflate(activity.layoutInflater)
        buttons.keep.setOnClickListener { sheet.close() }
        buttons.delete.setOnClickListener { sheet.close(); delete() }
        sheet.add(buttons.root).show(emptyList())
    }

    /** Copying twice would only leave the same film twice in the gallery, unless it is another language that is wanted. */
    private fun copyRow(download: Download, video: Video, sheet: Sheet): Row {
        fun copying(title: String, detail: String) = Row(title, detail, R.drawable.ic_phone, onClick = { sheet.close(); chooseLanguage(download, video) })
        return when {
            !Export.hasCopy(download.request.id) -> copying("Copy to phone", if (video.isPrivate) "Puts it in your gallery, where others can see it" else "Puts it in your gallery, for other apps and sharing")
            video.kind != "file" && video.languages.distinct().size > 1 && !Memory.hasAllSound(download.request.id) -> copying("Copy another language", "One copy is in your gallery already")
            else -> Row("Already on your phone", "In your gallery, in the ${if (video.isAudio) "Music" else "Movies"} folder under Oriel", R.drawable.ic_check)
        }
    }

    /** A name of the user's own, for films whose websites call them all alike. The website's name comes back when the field is left empty. */
    private fun rename(download: Download, video: Video) {
        val id = download.request.id
        val sheet = Sheet(activity, "Rename", "Leave it empty to use the website's name again.")
        sheet.isPrivate = video.isPrivate
        val view = RenameBinding.inflate(activity.layoutInflater)
        view.name.setText(video.title)
        view.name.selectAll()
        fun save() {
            val own = Video.from(download.request.data).title
            val typed = view.name.text.toString().trim().replace(Regex("""\s+"""), " ")
            Memory.setName(id, typed.takeIf { it != own })
            Memory.renameFilm(id, typed.ifEmpty { own })
            sheet.close()
            reload.run()
        }
        view.save.setOnClickListener { save() }
        view.name.setOnEditorActionListener { _, _, _ -> save(); true }
        sheet.add(view.root).show(emptyList())
        view.name.requestFocus()
        view.name.post { activity.getSystemService(InputMethodManager::class.java).showSoftInput(view.name, 0) }
    }

    /** A film that is whole in the gallery goes at once, with Undo. Whatever is only here would be gone for good, so Oriel asks first. */
    private fun askToRemove(download: Download, video: Video) {
        val id = download.request.id
        if (download.state != Download.STATE_COMPLETED) return remove(download, video.title)
        if (id in copies) return tell("It is still being copied to your phone.")
        // Null when there is no copy at all.
        val lacks = if (Export.hasCopy(id)) Export.lacking(download, video) else null
        if (lacks?.isEmpty() == true) return remove(download, video.title)
        val note = if (lacks == null) "“${video.title}” is only in Oriel. Once deleted, it has to be saved from its website again."
            else "The copy of “${video.title}” in your gallery lacks ${if (lacks.size == 1) lacks.first() else lacks.dropLast(1).joinToString() + " and " + lacks.last()}. Once deleted, that has to be saved from the website again."
        val sheet = Sheet(activity, "Delete this video?", note).setPicture(Pictures.shelf(id))
        sheet.isPrivate = video.isPrivate
        val buttons = ConfirmBinding.inflate(activity.layoutInflater)
        buttons.keep.setOnClickListener { sheet.close() }
        buttons.delete.setOnClickListener { sheet.close(); remove(download, video.title) }
        val first = when {
            lacks == null -> "Copy it to the phone first" to "It then stays in your gallery"
            video.languages.distinct().size > 1 && !Memory.hasAllSound(id) -> "Copy the languages first" to "Choose all, to keep every one"
            else -> null
        }
        sheet.add(buttons.root).show(listOfNotNull(first?.let { (title, detail) -> Row(title, detail, R.drawable.ic_phone, onClick = { sheet.close(); chooseLanguage(download, video) }) }))
    }

    /** The film leaves the list at once and the phone a moment later, so a wrong tap costs nothing. */
    private fun remove(download: Download, title: String) {
        val id = download.request.id
        leaving += id
        reload.run()
        offerUndo((if (download.state == Download.STATE_COMPLETED) "Deleted " else "Cancelled ") + title, { leaving -= id; reload.run() }) { leaving -= id; Downloads.remove(id) }
    }

    private fun chooseLanguage(download: Download, video: Video) {
        val languages = video.languages.distinct()
        if (video.kind == "file" || languages.size < 2) return copy(download, languages.firstOrNull())
        val sheet = Sheet(activity, "Which language?", "The video in Oriel keeps them all.")
        sheet.isPrivate = video.isPrivate
        val all = Row("All ${languages.size} languages", "One file, in which players let you choose. It takes longer.", R.drawable.ic_check, onClick = { sheet.close(); copy(download, languages.first(), others = languages.drop(1)) })
        sheet.show(listOf(all) + languages.map { language -> Row(languageName(language), "Only this one", R.drawable.ic_voice, onClick = { sheet.close(); copy(download, language) }) })
    }

    private fun copy(download: Download, language: String?, isSoundOnly: Boolean = false, others: List<String> = emptyList()) {
        val id = download.request.id
        val video = Downloads.video(download.request)
        val task = Work.begin(id, video.title, isCopy = true, isPrivate = video.isPrivate) ?: return
        var place: Uri? = null
        Export.toPhone(download.request, language, download.bytesDownloaded, task, { place = it }, isSoundOnly, others) { message -> Work.end(task); if (!activity.isDestroyed) copied(message, place) }
        // From now on the card says how far the copy is.
        reload.run()
    }

    private inner class Items : ListAdapter<Item, RecyclerView.ViewHolder>(object : DiffUtil.ItemCallback<Item>() {
        override fun areItemsTheSame(old: Item, new: Item) = old.kind == new.kind && old.id == new.id
        // The list is looked at again and again. Only what differs is drawn again, which also leaves a screen reader in peace.
        override fun areContentsTheSame(old: Item, new: Item) = old.title == new.title && old.detail == new.detail && old.percent == new.percent && old.sign == new.sign && old.label == new.label &&
            old.download?.state == new.download?.state && old.download?.stopReason == new.download?.stopReason && old.isPrivate == new.isPrivate && old.isNew == new.isNew
        override fun getChangePayload(old: Item, new: Item) = Unit
    }) {
        override fun getItemViewType(position: Int) = getItem(position).kind.let { if (it == Kind.FILM && Memory.isGrid) R.layout.video_tile else it.ordinal }

        override fun onCreateViewHolder(parent: ViewGroup, type: Int): RecyclerView.ViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            return object : RecyclerView.ViewHolder(if (type == R.layout.video_tile) inflater.inflate(type, parent, false) else when (Kind.entries[type]) {
                Kind.NOW, Kind.WAITING -> SavedCardBinding.inflate(inflater, parent, false).root
                Kind.HEADING -> HeadingBinding.inflate(inflater, parent, false).root.apply { fullWidth(parent) }
                Kind.FILM -> SavedFilmBinding.inflate(inflater, parent, false).root
                Kind.LOCKED -> LockedCardBinding.inflate(inflater, parent, false).root
            }) {}
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val item = getItem(position)
            when (item.kind) {
                Kind.HEADING -> HeadingBinding.bind(holder.itemView).run {
                    title.text = item.title
                    word.isVisible = item.label.isNotEmpty()
                    word.text = item.label
                    word.setOnClickListener { item.onAction() }
                }
                Kind.LOCKED -> holder.itemView.setOnClickListener { PrivateLock.unlock(activity) { if (!activity.isDestroyed) relist() } }
                Kind.NOW, Kind.WAITING -> SavedCardBinding.bind(holder.itemView).fill(item)
                Kind.FILM -> VideoCard(holder.itemView).fill(item)
            }
        }
    }

    /** The bar glides while it is the same video's, and stands at once for another, as rows are used again. */
    private fun fillBar(bar: View, id: String, percent: Int, color: Int) {
        val isNew = bar.tag != id
        bar.tag = id
        bar.filling(color)?.color = bar.context.getColor(color)
        bar.background.level = percent * 100
        if (isNew) bar.filling(color)?.jump()
    }

    private fun SavedCardBinding.fill(item: Item) {
        val isNow = item.kind == Kind.NOW
        fillBar(bar, item.id, item.percent, if (isNow) R.color.mark else R.color.soft)
        val still = Pictures.shelf(item.id)
        showPicture(frame, picture, still)
        // For one that was begun before its picture could be fetched, or before Oriel kept it.
        if (still == null) item.download?.let { Pictures.keepPoster(item.id, Video.from(it.request.data)) { items.notifyItemRangeChanged(0, items.itemCount, Unit) } }
        title.text = item.title
        val isLong = item.download?.run { state == Download.STATE_FAILED || stopReason == NO_SPACE } == true
        detail.isVisible = !isLong
        reason.isVisible = isLong
        detail.text = item.words
        reason.text = item.words
        val quiet = root.context.getColor(if (isNow) R.color.text else R.color.soft)
        // Saving that failed says so in the colour of what went wrong, beside the words and the sign.
        val colour = if (item.download?.state == Download.STATE_FAILED) root.context.getColor(R.color.bad) else quiet
        detail.setTextColor(colour)
        reason.setTextColor(colour)
        mark(if (isLong) reason else detail, item.isPrivate, quiet)
        action.setImageResource(item.sign)
        action.setBackgroundResource(if (isNow) R.drawable.round_accent else R.drawable.round_solid)
        action.setColorFilter(root.context.getColor(if (isNow) R.color.on_accent else R.color.on_solid))
        action.contentDescription = item.label
        action.setOnClickListener { item.onAction(); start() }
        menu.contentDescription = "More for ${item.title}"
        menu.setOnClickListener { more(item.download!!) }
        root.setOnClickListener { more(item.download!!) }
    }

    private fun VideoCard.fill(item: Item) {
        sign?.setImageResource(item.sign)
        showPicture(frame, picture, Pictures.shelf(item.id))
        // A full line is one that was watched to its end.
        val watched = if (item.percent == 0 && Memory.isDone(item.id)) 100 else item.percent
        progress.isVisible = watched > 0
        progress.progress = watched
        title.text = item.title
        detail.text = item.words
        // Also how far a copy to the phone has got.
        val copied = copies[item.id]
        bar?.isVisible = copied != null
        if (copied != null) bar?.let { fillBar(it, item.id, copied, R.color.mark) }
        detail.signs(root.context.getColor(R.color.soft), item.isPrivate, Memory.isFavourite(item.id))
        fresh.isVisible = item.isNew
        more.contentDescription = "More for ${item.title}"
        more.setOnClickListener { more(item.download!!) }
        more.showPick(root, picked.isOn, item.id in picked)
        root.contentDescription = "${if (picked.isOn) "" else "Play "}${item.title}, ${if (item.isNew) "new, " else ""}${item.words}"
        root.setOnClickListener { if (picked.isOn) picked.toggle(item.id) else play(item.download!!, from = frame) }
        root.setOnLongClickListener { picked.toggle(item.id); true }
    }

    /** The sign of private tabs, before the words. */
    private fun mark(view: TextView, isPrivate: Boolean, colour: Int) {
        val size = (14 * view.resources.displayMetrics.density).toInt()
        val sign = if (isPrivate) view.context.getDrawable(R.drawable.ic_private)!!.mutate().apply { setTint(colour); setBounds(0, 0, size, size) } else null
        view.compoundDrawablePadding = size * 3 / 7
        view.setCompoundDrawablesRelative(sign, null, null, null)
    }

    private fun showPicture(frame: View, view: android.widget.ImageView, picture: Bitmap?) {
        frame.clipToOutline = true
        view.isVisible = picture != null
        view.setImageBitmap(picture)
    }
}

/** How fast something is saved. It looks at the last half minute, so a short stop or a fast start does not spoil the guess. */
class Pace {
    private val steps = ArrayDeque<Triple<Long, Long, Float>>()

    fun add(time: Long, bytes: Long, percent: Float) {
        // After a pause or a new start, what was before says nothing any more.
        // The first bytes after a new try count what was saved before, all at once, which says nothing about the speed either.
        if (steps.isNotEmpty() && (time - steps.last().first > 5000 || bytes < steps.last().second || steps.last().second == 0L && bytes > 0)) steps.clear()
        steps += Triple(time, bytes, percent)
        while (time - steps.first().first > 30_000) steps.removeFirst()
    }

    /** "3.4 MB/s, about 4 min left". Null while there is too little to go by. */
    fun describe(): String? {
        val (time, bytes, percent) = steps.lastOrNull() ?: return null
        // The speed is about now, the time that is left about longer.
        val recent = steps.first { time - it.first <= 8000 }
        if (time - recent.first < 2500) return null
        val speed = (bytes - recent.second) * 1000 / (time - recent.first)
        if (speed <= 0) return "waiting for the website"
        val (since, _, from) = steps.first()
        val left = if (time - since < 6000 || percent - from < 0.3f) null else "about ${readableTime(((100 - percent) * (time - since) / (percent - from)).toLong().coerceAtLeast(1000))} left"
        return listOfNotNull(readableSpeed(speed), left).joinToString(", ")
    }
}

fun readableSpeed(bytes: Long) = if (bytes >= 1_000_000) String.format(java.util.Locale.US, "%.1f\u00a0MB/\u2060s", bytes / 1e6) else "${(bytes / 1000).coerceAtLeast(1)}\u00a0KB/\u2060s"
