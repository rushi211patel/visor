package app.visor

import android.view.View
import android.widget.TextView
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager

/**
 * The Save button of the orange card. It tells how far saving is, so that nobody has to tap it again to find out,
 * and a tap on it then does what fits: it shows the way to the list, goes on with a paused one or tries a failed one again.
 */
class SaveButton(
    private val button: View, private val label: TextView,
    /** Whether the card is on the screen. Without it nothing needs to be counted. */
    private val isSeen: () -> Boolean,
    private val save: (Video, Wish) -> Unit,
    /** Says something, with the way to the list of saved videos where [isInList]. */
    private val tell: (words: String, isInList: Boolean) -> Unit,
) {
    private val context = button.context
    /** What was asked for, for each video that was saved with a choice of its own. */
    private val wishes = HashMap<String, Wish>()
    /** Tapped, and not on the list of downloads yet. A stream is looked into first, which takes a moment. */
    private val starting = HashSet<String>()
    /** The video that the button is about, and the download that it speaks of. */
    private var shown = ""
    private var id = ""
    /** What [id] was looked up for. Looking reads the whole list of downloads, and the screen asks often while a page loads. */
    private var looked: Pair<Video, Int>? = null
    private val tick = Runnable { draw() }
    private val changes = object : DownloadManager.Listener {
        override fun onDownloadChanged(manager: DownloadManager, download: Download, finalException: Exception?) = changed(download.request.id)
        override fun onDownloadRemoved(manager: DownloadManager, download: Download) = changed(download.request.id)
        private fun changed(of: String) {
            starting -= of
            looked = null
            if (of == id) draw()
        }
    }

    fun start() {
        // What changed while nobody listened is looked up anew.
        looked = null
        Downloads.manager.addListener(changes)
    }

    fun stop() {
        Downloads.manager.removeListener(changes)
        button.removeCallbacks(tick)
    }

    /** Whether the button stands for something else at the moment, such as recording a live stream. */
    private var isAway = false

    fun leave() {
        isAway = true
        button.removeCallbacks(tick)
    }

    /** From now on the button is about [video]. */
    fun show(video: Video) {
        isAway = false
        shown = video.url
        val asked = video to (wishes[video.url]?.heightForSaving ?: Memory.downloadHeight)
        if (asked != looked) { id = Downloads.idOf(video, asked.second); looked = asked }
        draw()
    }

    /** [video] is about to be saved. Returns what is to hear the answer. */
    fun saving(video: Video, wish: Wish): (String) -> Unit {
        val of = Downloads.idOf(video, wish.heightForSaving)
        wishes[video.url] = wish
        looked = null
        starting += of
        // Another quality is another download.
        if (video.url == shown) id = of
        draw()
        return { answer ->
            if (answer != SAVING && answer != SAVING_LATER) starting -= of
            draw()
        }
    }

    fun draw() {
        button.removeCallbacks(tick)
        if (isAway) return
        val now = if (id in starting) null else Downloads.of(id)
        val known = now?.knownPercent()
        val percent = known ?: 0
        // The working copy is gone once the video is on the phone, and the button still says that it is saved.
        val state = now?.state ?: Download.STATE_COMPLETED.takeIf { id !in starting && Moving.savedAs(id) != null }
        val soFar = readableSize(now?.bytesDownloaded ?: 0)
        val words = when (state) {
            Download.STATE_QUEUED -> context.getString(R.string.save_queued)
            Download.STATE_STOPPED -> context.getString(if (now?.stopReason == NO_WIFI) R.string.save_queued else R.string.save_continue)
            Download.STATE_FAILED -> context.getString(R.string.retry)
            Download.STATE_COMPLETED -> context.getString(R.string.save_done)
            else -> context.getString(if (id in starting) R.string.save_starting else R.string.save)
        }
        // There is no room for a number beside "Continue", where the fill shows how far it got. A screen reader is told.
        val spoken = if (now?.state == Download.STATE_STOPPED) if (now.stopReason == NO_WIFI) context.getString(R.string.save_for_wifi) else if (known == null) words else context.getString(R.string.save_paused, percent) else if (now?.state == Download.STATE_DOWNLOADING || now?.state == Download.STATE_RESTARTING) if (known == null) context.getString(R.string.save_running_unknown, soFar) else context.getString(R.string.save_running, percent) else words
        showSaveState(button, label, R.color.white_fill, state, id in starting, percent, words, spoken, if (now != null && known == null) soFar else context.getString(R.string.save_part, percent))
        val isMoving = now?.state == Download.STATE_DOWNLOADING || now?.state == Download.STATE_QUEUED || now?.state == Download.STATE_RESTARTING
        if (isMoving && isSeen()) button.postDelayed(tick, 1000)
    }

    fun tap(video: Video) {
        if (id in starting) return tell("Getting ready to save", false)
        val now = Downloads.of(id)
        when (now?.state) {
            Download.STATE_DOWNLOADING, Download.STATE_QUEUED, Download.STATE_RESTARTING -> tell(context.getString(R.string.save_in_videos), true)
            // Waiting for Wi-Fi: saving again asks whether it should use mobile data after all.
            Download.STATE_STOPPED -> if (now.stopReason == NO_WIFI) save(video, wishes[video.url] ?: Wish()) else if (now.stopReason == NO_SPACE && !Downloads.hasRoom) tell("There is still too little free space.", false) else Downloads.resume(now.request.id)
            // Also when saved already: a better quality may be wanted by now.
            else -> save(video, wishes[video.url] ?: Wish())
        }
    }
}
