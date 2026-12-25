package app.visor

import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.core.view.isVisible
import androidx.media3.exoplayer.offline.Download
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import app.visor.databinding.ConfirmBinding
import app.visor.databinding.HeadingBinding
import app.visor.databinding.RenameBinding
import app.visor.databinding.SavedCardBinding
import app.visor.databinding.SavedFilmBinding

/** Saved videos: what is being saved now on top, then the films that are ready, with a picture each. */
class Saved(private val list: RecyclerView, private val activity: ComponentActivity, private val tell: (String) -> Unit, private val offerUndo: (text: String, undo: () -> Unit, otherwise: () -> Unit) -> Unit) {
    private enum class Kind { NOW, WAITING, HEADING, FILM }
    private companion object {
        /** Copies in progress, by download, in percent. A copy goes on when the screen is built anew, so this outlives the screen. */
        val copies = HashMap<String, Int>()
    }
    private class Item(val kind: Kind, val title: String = "", val detail: String = "", val download: Download? = null, val percent: Int = 0, val sign: Int = 0, val label: String = "", val onAction: () -> Unit = {}) {
        val id get() = download?.request?.id ?: title
    }

    private val items = Items()
    private val grid = GridLayoutManager(activity, 1)
    private val tick = object : Runnable { override fun run() { fill(Downloads.all()); list.postDelayed(this, if (isBusy) 1000 else 3000) } }
    /** Something is unfinished or being copied, so the list may change at any moment. */
    private var isBusy = false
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
    /** Opens the page that a video is from, where a fresh link waits. */
    var openPage: (url: String, isPrivate: Boolean) -> Unit = { _, _ -> }

    init {
        grid.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() { override fun getSpanSize(position: Int) = if (items.getItemViewType(position) == Kind.FILM.ordinal) 1 else grid.spanCount }
        list.layoutManager = grid
        list.itemAnimator = null
        list.adapter = items
    }

    fun start() { stop(); Downloads.continueUnfinished(); tick.run() }
    fun stop() { list.removeCallbacks(tick) }

    fun fill(all: List<Download>) {
        val downloads = all.filter { it.request.id !in leaving }
        grid.spanCount = (activity.resources.configuration.screenWidthDp / 360).coerceAtLeast(1)
        val (ready, unfinished) = downloads.partition { it.state == Download.STATE_COMPLETED }
        paces.keys.retainAll(unfinished.map { it.request.id }.toSet())
        if (isEmpty != downloads.isEmpty()) { isEmpty = downloads.isEmpty(); onEmpty() }
        isBusy = unfinished.isNotEmpty() || copies.isNotEmpty()
        // A card that is new at the top would otherwise wait above the screen, out of sight.
        val now = unfinished.map { it.request.id }.toSet()
        val isNew = waiting?.let { before -> (now - before).isNotEmpty() } == true
        waiting = now
        items.submitList(buildList {
            unfinished.forEach { add(unfinished(it)) }
            if (ready.isNotEmpty()) add(Item(Kind.HEADING, "Ready offline"))
            ready.forEach { add(film(it)) }
        }) { if (isNew) list.scrollToPosition(0) }
        ready.forEach { Pictures.prepare(it) { if (list.isAttachedToWindow) items.notifyItemRangeChanged(0, items.itemCount, Unit) } }
    }

    private fun unfinished(download: Download): Item {
        val id = download.request.id
        val percent = download.percentDownloaded.coerceAtLeast(0f)
        val video = Downloads.video(download.request)
        val title = video.title
        fun item(kind: Kind, detail: String, sign: Int, label: String, action: () -> Unit) = Item(kind, title, detail, download, percent.toInt(), sign, "$label $title", action)
        return when (download.state) {
            Download.STATE_FAILED -> {
                val trouble = Memory.trouble(id)
                if (trouble == Downloads.Trouble.LINK && video.page.startsWith("http"))
                    item(Kind.WAITING, "Its link has expired. Open its page, start the video and tap Save" + if (video.kind == "file" && percent >= 1) ". It goes on from ${percent.toInt()}%." else if (percent >= 1) " again. It starts from the beginning." else " again.", R.drawable.ic_globe, "Open the page of") { openPage(video.page, video.isPrivate) }
                else item(Kind.WAITING, "Stopped at ${percent.toInt()}%. " + reason(trouble), R.drawable.ic_reload, "Try again to save") { paces -= id; Downloads.start(download.request) }
            }
            Download.STATE_STOPPED -> if (download.stopReason == NO_SPACE) item(Kind.WAITING, "Paused at ${percent.toInt()}%. Your phone is almost full. Free some space, then continue.", R.drawable.ic_play, "Continue saving") { paces -= id; if (Downloads.hasRoom) Downloads.resume(id) else tell("There is still too little free space.") }
                else item(Kind.WAITING, "Paused at ${percent.toInt()}%", R.drawable.ic_play, "Continue saving") { paces -= id; Downloads.resume(id) }
            Download.STATE_QUEUED -> item(Kind.WAITING, "Waiting for its turn or for a connection", R.drawable.ic_pause, "Pause saving") { Downloads.pause(id) }
            else -> {
                val pace = paces.getOrPut(id) { Pace() }.apply { add(SystemClock.elapsedRealtime(), download.bytesDownloaded, percent) }
                val progress = "${percent.toInt()}%, " + (pace.describe() ?: "${readableSize(download.bytesDownloaded)} so far")
                item(Kind.NOW, if (id in Downloads.startedAgain) "Started over, as the website changed it. $progress" else progress, R.drawable.ic_pause, "Pause saving") { Downloads.pause(id) }
            }
        }
    }

    private fun reason(trouble: Downloads.Trouble) = when (trouble) {
        Downloads.Trouble.LINK -> "The website no longer hands it over. Save it once more from its page."
        Downloads.Trouble.SPACE -> "Your phone is full. Free some space, then try again."
        Downloads.Trouble.CONNECTION -> "The website or your internet did not answer. Visor tries again by itself when the internet is back."
        else -> "Try again, or save it once more from its page."
    }

    private fun film(download: Download): Item {
        val id = download.request.id
        val video = Downloads.video(download.request)
        val length = Memory.length(id)
        val position = Memory.position(id)
        val detail = when {
            id in copies -> "Copying to your phone, ${copies[id]}%. Keep Visor open."
            length > 0 && position > 0 -> readableTime(length - position) + " left"
            length > 0 -> readableTime(length)
            else -> readableSize(download.bytesDownloaded)
        }
        return Item(Kind.FILM, video.title, detail, download, if (length > 0) (position * 100 / length).toInt() else 0, if (video.isAudio) R.drawable.ic_audio else R.drawable.ic_film)
    }

    /** The other films that are ready come with it, in the order of the screen, for the player's previous and next. */
    fun play(download: Download, /** From "Continue watching", which goes on where the film was. */ continues: Boolean = false) {
        val list = Downloads.all().filter { it.state == Download.STATE_COMPLETED && it.request.id !in leaving }.map { PlayerActivity.Item(Downloads.video(it.request), it.request) }
        val item = list.firstOrNull { it.key == download.request.id } ?: PlayerActivity.Item(Downloads.video(download.request), download.request)
        item.continues = continues
        PlayerActivity.open(activity, item.apply { list.forEach { it.list = list } })
    }

    private fun more(download: Download) {
        val video = Downloads.video(download.request)
        val isDone = download.state == Download.STATE_COMPLETED
        val names = video.languages.map(::languageName).distinct()
        val lower = if (download.state == Download.STATE_FAILED || download.stopReason == NO_SPACE) Downloads.lowerThan(video) else 0
        val quality = video.height.takeIf { it > 0 }?.let { "${it}p" }
        val sheet = Sheet(activity, video.title, listOfNotNull(quality, readableSize(download.bytesDownloaded), names.joinToString(", ").ifEmpty { null }).joinToString(" · ")).setPicture(Pictures.of(download.request.id))
        sheet.show(listOfNotNull(
            if (isDone) Row("Play", icon = R.drawable.ic_play, onClick = { sheet.close(); play(download) }) else null,
            if (isDone) copyRow(download, video, sheet) else null,
            if (isDone) Row("Rename", icon = R.drawable.ic_text, onClick = { sheet.close(); rename(download, video) }) else null,
            if (lower > 0) Row("Save in ${lower}p instead", "Starts again, smaller and less sharp" + if (quality != null) " than $quality" else "", R.drawable.ic_download, onClick = { sheet.close(); paces -= download.request.id; Downloads.saveLower(download) { if (!activity.isDestroyed) tell(it) } }) else null,
            if (!isDone && video.page.startsWith("http")) Row("Open its page", icon = R.drawable.ic_globe, onClick = { sheet.close(); openPage(video.page, video.isPrivate) }) else null,
            Row(if (isDone) "Delete" else "Cancel", if (isDone) "Frees ${readableSize(download.bytesDownloaded)}" else "Stops saving and removes the part that is here", R.drawable.ic_delete, onClick = { sheet.close(); askToRemove(download, video) }),
        ))
    }

    /** Copying twice would only leave the same film twice in the gallery, unless it is another language that is wanted. */
    private fun copyRow(download: Download, video: Video, sheet: Sheet): Row {
        fun copying(title: String, detail: String) = Row(title, detail, R.drawable.ic_phone, onClick = { sheet.close(); chooseLanguage(download, video) })
        return when {
            !Export.hasCopy(download.request.id) -> copying("Copy to phone", "Puts it in your gallery, for other apps and sharing")
            video.kind != "file" && video.languages.distinct().size > 1 -> copying("Copy another language", "One copy is in your gallery already")
            else -> Row("Already on your phone", "In your gallery, in the ${if (video.isAudio) "Music" else "Movies"} folder under Visor", R.drawable.ic_check)
        }
    }

    /** A name of the user's own, for films whose websites call them all alike. The website's name comes back when the field is left empty. */
    private fun rename(download: Download, video: Video) {
        val id = download.request.id
        val sheet = Sheet(activity, "Rename", "Leave it empty to use the website's name again.")
        val view = RenameBinding.inflate(activity.layoutInflater)
        view.name.setText(video.title)
        view.name.selectAll()
        fun save() {
            val own = Video.from(download.request.data).title
            val typed = view.name.text.toString().trim().replace(Regex("""\s+"""), " ")
            Memory.setName(id, typed.takeIf { it != own })
            Memory.renameFilm(id, typed.ifEmpty { own })
            sheet.close()
            fill(Downloads.all())
        }
        view.save.setOnClickListener { save() }
        view.name.setOnEditorActionListener { _, _, _ -> save(); true }
        sheet.add(view.root).show(emptyList())
        view.name.requestFocus()
        view.name.post { activity.getSystemService(InputMethodManager::class.java).showSoftInput(view.name, 0) }
    }

    /** A film with a copy in the gallery goes at once, with Undo. One that is only here would be gone for good, so Visor asks first. */
    private fun askToRemove(download: Download, video: Video) {
        val id = download.request.id
        if (download.state != Download.STATE_COMPLETED) return remove(download, video.title)
        if (id in copies) return tell("It is still being copied to your phone.")
        if (Export.hasCopy(id)) return remove(download, video.title)
        val sheet = Sheet(activity, "Delete this video?", "“${video.title}” is only in Visor. Once deleted, it has to be saved from its website again.").setPicture(Pictures.of(id))
        val buttons = ConfirmBinding.inflate(activity.layoutInflater)
        buttons.keep.setOnClickListener { sheet.close() }
        buttons.delete.setOnClickListener { sheet.close(); remove(download, video.title) }
        sheet.add(buttons.root).show(listOf(Row("Copy it to the phone first", "It then stays in your gallery", R.drawable.ic_phone, onClick = { sheet.close(); chooseLanguage(download, video) })))
    }

    /** The film leaves the list at once and the phone a moment later, so a wrong tap costs nothing. */
    private fun remove(download: Download, title: String) {
        val id = download.request.id
        leaving += id
        fill(Downloads.all())
        offerUndo((if (download.state == Download.STATE_COMPLETED) "Deleted " else "Canceled ") + title, { leaving -= id; fill(Downloads.all()) }) { leaving -= id; Downloads.remove(id) }
    }

    private fun chooseLanguage(download: Download, video: Video) {
        val languages = video.languages.distinct()
        if (video.kind == "file" || languages.size < 2) return copy(download, languages.firstOrNull())
        val sheet = Sheet(activity, "Which language?", "A copy holds one language. The video in Visor keeps them all.")
        sheet.show(languages.map { language -> Row(languageName(language), icon = R.drawable.ic_voice, onClick = { sheet.close(); copy(download, language) }) })
    }

    private fun copy(download: Download, language: String?) {
        val id = download.request.id
        if (id in copies) return
        copies[id] = 0
        var place: Uri? = null
        Export.toPhone(download.request, language, download.bytesDownloaded, { copies[id] = it }, { place = it }) { message -> copies.remove(id); if (!activity.isDestroyed) copied(message, place) }
    }

    private inner class Items : ListAdapter<Item, RecyclerView.ViewHolder>(object : DiffUtil.ItemCallback<Item>() {
        override fun areItemsTheSame(old: Item, new: Item) = old.kind == new.kind && old.id == new.id
        // The list is looked at again and again. Only what differs is drawn again, which also leaves a screen reader in peace.
        override fun areContentsTheSame(old: Item, new: Item) = old.title == new.title && old.detail == new.detail && old.percent == new.percent && old.sign == new.sign && old.label == new.label &&
            old.download?.state == new.download?.state && old.download?.stopReason == new.download?.stopReason
        override fun getChangePayload(old: Item, new: Item) = Unit
    }) {
        override fun getItemViewType(position: Int) = getItem(position).kind.ordinal

        override fun onCreateViewHolder(parent: ViewGroup, type: Int): RecyclerView.ViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            return object : RecyclerView.ViewHolder(when (Kind.entries[type]) {
                Kind.NOW, Kind.WAITING -> SavedCardBinding.inflate(inflater, parent, false).root
                Kind.HEADING -> HeadingBinding.inflate(inflater, parent, false).root.apply { fullWidth(parent) }
                Kind.FILM -> SavedFilmBinding.inflate(inflater, parent, false).root
            }) {}
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val item = getItem(position)
            when (item.kind) {
                Kind.HEADING -> HeadingBinding.bind(holder.itemView).title.text = item.title
                Kind.NOW, Kind.WAITING -> SavedCardBinding.bind(holder.itemView).fill(item)
                Kind.FILM -> SavedFilmBinding.bind(holder.itemView).fill(item)
            }
        }
    }

    private fun SavedCardBinding.fill(item: Item) {
        val isNow = item.kind == Kind.NOW
        val ink = root.context.getColor(if (isNow) R.color.on_accent else R.color.text)
        root.setBackgroundResource(if (isNow) R.drawable.card_accent else R.drawable.card)
        showPicture(frame, picture, Pictures.of(item.id))
        title.text = item.title
        title.setTextColor(ink)
        detail.text = item.detail
        detail.setTextColor(if (isNow) ink else root.context.getColor(R.color.soft))
        action.setImageResource(item.sign)
        action.setBackgroundResource(if (isNow) R.drawable.round_dark else R.drawable.round_solid)
        action.setColorFilter(root.context.getColor(if (isNow) R.color.white else R.color.on_solid))
        action.contentDescription = item.label
        action.setOnClickListener { item.onAction(); start() }
        progress.progressDrawable = root.context.getDrawable(if (isNow) R.drawable.progress_now else R.drawable.progress_paused)
        progress.progress = item.percent
        root.setOnClickListener { more(item.download!!) }
    }

    private fun SavedFilmBinding.fill(item: Item) {
        sign.setImageResource(item.sign)
        showPicture(frame, picture, Pictures.of(item.id))
        progress.isVisible = item.percent > 0
        progress.progress = item.percent
        title.text = item.title
        detail.text = item.detail
        more.contentDescription = "More for ${item.title}"
        more.setOnClickListener { more(item.download!!) }
        root.contentDescription = "Play ${item.title}, ${item.detail}"
        root.setOnClickListener { play(item.download!!) }
        root.setOnLongClickListener { more(item.download!!); true }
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

fun readableSpeed(bytes: Long) = if (bytes >= 1_000_000) String.format(java.util.Locale.US, "%.1f MB/s", bytes / 1e6) else "${(bytes / 1000).coerceAtLeast(1)} KB/s"
