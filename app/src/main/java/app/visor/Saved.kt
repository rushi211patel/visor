package app.visor

import android.graphics.Bitmap
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.core.view.isVisible
import androidx.media3.exoplayer.offline.Download
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import app.visor.databinding.HeadingBinding
import app.visor.databinding.SavedCardBinding
import app.visor.databinding.SavedFilmBinding
import app.visor.databinding.WelcomeBinding

/** Saved videos: what is being saved now on top, then the films that are ready, with a picture each. */
class Saved(private val list: RecyclerView, private val activity: ComponentActivity, private val tell: (String) -> Unit, private val offerUndo: (text: String, undo: () -> Unit, otherwise: () -> Unit) -> Unit) {
    private enum class Kind { NOW, WAITING, HEADING, FILM, EMPTY }
    private class Item(val kind: Kind, val title: String = "", val detail: String = "", val download: Download? = null, val percent: Int = 0, val sign: Int = 0, val label: String = "", val onAction: () -> Unit = {}) {
        val id get() = download?.request?.id ?: title
    }

    private val items = Items()
    private val grid = GridLayoutManager(activity, 2)
    private val tick = object : Runnable { override fun run() { fill(Downloads.all()); list.postDelayed(this, 1000) } }
    /** Copies in progress, by download, in percent. */
    private val copies = HashMap<String, Int>()
    /** Deleted, but for a moment they can still come back. */
    private val leaving = mutableSetOf<String>()
    /** When each running download was first seen, and how far it was, to say how long it still takes. */
    private val starts = HashMap<String, Pair<Long, Float>>()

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
        grid.spanCount = (activity.resources.configuration.screenWidthDp / 190).coerceAtLeast(2)
        val (ready, unfinished) = downloads.partition { it.state == Download.STATE_COMPLETED }
        starts.keys.retainAll(unfinished.map { it.request.id }.toSet())
        items.submitList(buildList {
            if (downloads.isEmpty()) add(Item(Kind.EMPTY, "Nothing saved yet", "Open a page with a video. When the orange line appears, tap Save."))
            unfinished.forEach { add(unfinished(it)) }
            if (ready.isNotEmpty()) add(Item(Kind.HEADING, "Ready offline"))
            ready.forEach { add(film(it)) }
        })
        ready.forEach { Pictures.prepare(it) { if (list.isAttachedToWindow) items.notifyItemRangeChanged(0, items.itemCount, Unit) } }
    }

    private fun unfinished(download: Download): Item {
        val id = download.request.id
        val percent = download.percentDownloaded.coerceAtLeast(0f)
        val title = Video.from(download.request.data).title
        fun item(kind: Kind, detail: String, sign: Int, label: String, action: () -> Unit) = Item(kind, title, detail, download, percent.toInt(), sign, "$label $title", action)
        return when (download.state) {
            Download.STATE_FAILED -> item(Kind.WAITING, "Stopped. Its link may have expired. Try again, or save it once more from its page.", R.drawable.ic_reload, "Try again to save") { Downloads.start(download.request) }
            Download.STATE_STOPPED -> item(Kind.WAITING, "Paused at ${percent.toInt()}%", R.drawable.ic_download, "Continue saving") { starts -= id; Downloads.resume(id) }
            Download.STATE_QUEUED -> item(Kind.WAITING, "Waiting for its turn or for a connection", R.drawable.ic_pause, "Pause saving") { Downloads.pause(id) }
            else -> item(Kind.NOW, listOf("${percent.toInt()}%", timeLeft(id, percent) ?: "${readableSize(download.bytesDownloaded)} so far").joinToString(", "), R.drawable.ic_pause, "Pause saving") { Downloads.pause(id) }
        }
    }

    private fun timeLeft(id: String, percent: Float): String? {
        val now = System.currentTimeMillis()
        val (since, from) = starts.getOrPut(id) { now to percent }
        // The first moments say little about the speed.
        if (now - since < 6000 || percent - from < 0.5f) return null
        return "about ${readableTime(((100 - percent) * (now - since) / (percent - from)).toLong().coerceAtLeast(1000))} left"
    }

    private fun film(download: Download): Item {
        val id = download.request.id
        val video = Video.from(download.request.data)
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

    /** The other films that are ready come after it by name, so the episodes of a series follow each other. */
    fun play(download: Download) {
        val list = Downloads.all().filter { it.state == Download.STATE_COMPLETED && it.request.id !in leaving }.map { PlayerActivity.Item(Video.from(it.request.data), it.request) }.sortedBy { PhoneVideos.inOrder(it.video.title) }
        PlayerActivity.open(activity, (list.firstOrNull { it.key == download.request.id } ?: PlayerActivity.Item(Video.from(download.request.data), download.request)).apply { list.forEach { it.list = list } })
    }

    private fun more(download: Download) {
        val video = Video.from(download.request.data)
        val isDone = download.state == Download.STATE_COMPLETED
        val names = video.languages.map(::languageName).distinct()
        val sheet = Sheet(activity, video.title, listOfNotNull(readableSize(download.bytesDownloaded), names.joinToString(", ").ifEmpty { null }).joinToString(" · ")).setPicture(Pictures.of(download.request.id))
        sheet.show(listOfNotNull(
            if (isDone) Row("Play", icon = R.drawable.ic_play, onClick = { sheet.close(); play(download) }) else null,
            if (isDone) Row("Copy to phone", "Puts it in your gallery, for other apps and sharing", R.drawable.ic_phone, onClick = { sheet.close(); chooseLanguage(download, video) }) else null,
            Row("Delete", if (isDone) "Frees ${readableSize(download.bytesDownloaded)}" else "Stops saving and removes the part that is here", R.drawable.ic_delete, onClick = { sheet.close(); remove(download, video.title) }),
        ))
    }

    /** The film leaves the list at once and the phone a moment later, so a wrong tap costs nothing. */
    private fun remove(download: Download, title: String) {
        val id = download.request.id
        leaving += id
        fill(Downloads.all())
        offerUndo("Deleted $title", { leaving -= id; fill(Downloads.all()) }) { leaving -= id; Downloads.remove(id) }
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
        Export.toPhone(download.request, language, { copies[id] = it }) { message -> copies.remove(id); if (!activity.isDestroyed) tell(message) }
    }

    private inner class Items : ListAdapter<Item, RecyclerView.ViewHolder>(object : DiffUtil.ItemCallback<Item>() {
        override fun areItemsTheSame(old: Item, new: Item) = old.kind == new.kind && old.id == new.id
        override fun areContentsTheSame(old: Item, new: Item) = false
        override fun getChangePayload(old: Item, new: Item) = Unit
    }) {
        override fun getItemViewType(position: Int) = getItem(position).kind.ordinal

        override fun onCreateViewHolder(parent: ViewGroup, type: Int): RecyclerView.ViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            return object : RecyclerView.ViewHolder(when (Kind.entries[type]) {
                Kind.NOW, Kind.WAITING -> SavedCardBinding.inflate(inflater, parent, false).root
                Kind.HEADING -> HeadingBinding.inflate(inflater, parent, false).root.apply { fullWidth(parent) }
                Kind.FILM -> SavedFilmBinding.inflate(inflater, parent, false).root
                Kind.EMPTY -> WelcomeBinding.inflate(inflater, parent, false).root.apply { fullWidth(parent) }
            }) {}
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val item = getItem(position)
            when (item.kind) {
                Kind.HEADING -> HeadingBinding.bind(holder.itemView).title.text = item.title
                Kind.EMPTY -> WelcomeBinding.bind(holder.itemView).run { title.text = item.title; detail.text = item.detail }
                Kind.NOW, Kind.WAITING -> SavedCardBinding.bind(holder.itemView).fill(item)
                Kind.FILM -> SavedFilmBinding.bind(holder.itemView).fill(item)
            }
        }
    }

    private fun SavedCardBinding.fill(item: Item) {
        val isNow = item.kind == Kind.NOW
        val ink = root.context.getColor(if (isNow) R.color.ink else R.color.text)
        root.setBackgroundResource(if (isNow) R.drawable.card_now else R.drawable.card)
        showPicture(frame, picture, Pictures.of(item.id))
        title.text = item.title
        title.setTextColor(ink)
        detail.text = item.detail
        detail.setTextColor(ink)
        action.setImageResource(item.sign)
        action.setBackgroundResource(if (isNow) R.drawable.small_ink else R.drawable.small_strong)
        action.setColorFilter(root.context.getColor(if (isNow) R.color.white else R.color.on_strong))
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
