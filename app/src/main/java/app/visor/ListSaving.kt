package app.visor

import android.app.ActivityManager
import org.mozilla.geckoview.GeckoSession

/** This many videos in a row without an answer, and it is the website that refuses, not the videos. */
private const val GIVES_UP = 3

/**
 * Saving a whole list: the website is asked about one video after the other, and each is handed to the downloads. It is told
 * about in one place, so that the card of the page and the list of downloads say the same. A list that was stopped is kept, to
 * go on from where it was, for as long as Oriel runs and never longer. All of it is read and changed on the screen's thread.
 */
object ListSaving {
    class Run(val entries: List<Extractor.Entry>, val isPrivate: Boolean, val waitsForWifi: Boolean) {
        /** The video that is being asked about, or the next one to be. */
        var at = 0
            internal set
        var saving = 0
            internal set
        var isRunning = true
            internal set
        /** What the website, or the phone, said the last time that a video could not be had. */
        var why = ""
            internal set
        /** It waits only because Oriel was left, and goes on by itself. */
        internal var isAway = false
        /** Videos in a row that the website did not hand over. */
        internal var refused = 0

        val place get() = "video ${minOf(at + 1, entries.size)} of ${entries.size}"
        val result get() = "$saving of ${entries.size} videos are in Downloads."
    }

    /** The list that runs or was stopped, or null. */
    var run: Run? = null
        private set
    /** Told at every step. */
    val listeners = mutableSetOf<() -> Unit>()
    /** Told when a list is through, or has stopped by itself. Not when the user stops it. */
    var ended: ((Run) -> Unit)? = null

    /** Asks about one page, and returns how to give that up. Replaced in tests. */
    var ask: (page: String, done: (Extractor.Answer) -> Unit) -> (() -> Unit) = { page, done ->
        val job = Extractor.ask(page, null, GeckoSession.getDefaultUserAgent(), done = done)
        ({ job.stop() })
    }
    /** Hands one video to the downloads. Replaced in tests. */
    var add: (Video, waitsForWifi: Boolean, done: (String) -> Unit) -> Unit = { video, waits, done -> Downloads.add(video, Memory.downloadHeight, emptySet(), waits, done) }

    /** Android refuses a new download to an app that has been off the screen for a while, and Oriel would crash. Replaced in tests. */
    var isInFront: () -> Boolean = { Moving.isOnScreen(ActivityManager.RunningAppProcessInfo().also(ActivityManager::getMyMemoryState).importance) }

    private var giveUp: () -> Unit = {}
    /** An answer that arrives after a stop belongs to an earlier turn, and is let go. */
    private var turn = 0

    fun start(entries: List<Extractor.Entry>, isPrivate: Boolean, waitsForWifi: Boolean) {
        leave()
        run = Run(entries, isPrivate, waitsForWifi)
        next()
    }

    fun stop() {
        val list = run?.takeIf { it.isRunning } ?: return
        leave()
        list.isRunning = false
        changed()
    }

    /** Goes on with a stopped list, from the video that it was at. */
    fun resume() {
        val list = run?.takeIf { !it.isRunning } ?: return
        list.isRunning = true
        list.isAway = false
        list.why = ""
        list.refused = 0
        next()
    }

    /** Oriel is on the screen again. */
    fun backInFront() { if (run?.isAway == true) resume() }

    fun forget() {
        if (run == null) return
        leave()
        run = null
        changed()
    }

    private fun leave() {
        turn++
        giveUp()
        giveUp = {}
    }

    private fun next() {
        val list = run ?: return
        val entry = list.entries.getOrNull(list.at)
        if (entry == null) {
            run = null
            changed()
            ended?.invoke(list)
            return
        }
        changed()
        val mine = ++turn
        giveUp = ask(entry.page) { answer ->
            if (mine != turn) return@ask
            val video = (answer as? Extractor.Answer.Film)?.video
            if (video == null) {
                if (answer is Extractor.Answer.Problem) { list.why = answer.text; list.refused++ } else list.refused = 0
                // Back to the first of those that were refused, so that going on asks for them again.
                if (list.refused >= GIVES_UP) halt(list, list.at - (GIVES_UP - 1)) else { list.at++; next() }
                return@ask
            }
            list.refused = 0
            if (!isInFront()) {
                leave()
                list.isRunning = false
                list.isAway = true
                changed()
                return@ask
            }
            add(video.copy(title = video.title.ifBlank { entry.title }, isPrivate = list.isPrivate), list.waitsForWifi) add@{ said ->
                if (mine != turn) return@add
                // A full phone stays full for the rest of the list too.
                if (said.startsWith("There is not enough free space")) { list.why = said; halt(list, list.at); return@add }
                if (said in IN_LIST) list.saving++ else list.why = said
                list.at++
                next()
            }
        }
    }

    private fun halt(list: Run, at: Int) {
        leave()
        list.at = at.coerceAtLeast(0)
        list.isRunning = false
        changed()
        ended?.invoke(list)
    }

    private fun changed() = listeners.toList().forEach { it() }
}
