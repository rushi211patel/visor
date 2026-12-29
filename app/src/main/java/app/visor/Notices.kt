package app.visor

/** A message above the bar. [otherwise] happens when it goes and [action] was not taken. */
class Notice(val text: String, val action: String = "", val isUndo: Boolean = false, val otherwise: () -> Unit = {}, val onAction: () -> Unit = {})

/** How long a message stays, in milliseconds: longer where there is a button to reach or much to read. */
fun messageTime(notice: Notice) = if (notice.action.isEmpty() && notice.text.length <= 60) 3000 else 5000

/**
 * One message at a time. An "Undo" is not pushed away by news: that waits until the way back has gone.
 * Another "Undo" does take its place, and what was waiting for an answer is then carried out.
 */
class Notices(private val show: (Notice) -> Unit, private val hide: () -> Unit) {
    private var current: Notice? = null
    private var waiting: Notice? = null

    fun say(notice: Notice) {
        if (current?.isUndo == true && !notice.isUndo) {
            // Only the newest piece of news is worth showing afterwards.
            waiting?.otherwise?.invoke()
            waiting = notice
            return
        }
        end()?.otherwise?.invoke()
        put(notice)
    }

    /** The message's button was tapped. */
    fun take() {
        val taken = end() ?: return
        taken.onAction()
        next()
    }

    /** The message's time is up. */
    fun expire() {
        val gone = end() ?: return
        gone.otherwise()
        next()
    }

    /** The screen is left: what was not taken back happens now. */
    fun leave() {
        val news = waiting
        waiting = null
        news?.otherwise?.invoke()
        end()?.otherwise?.invoke()
    }

    private fun end() = current?.also { current = null; hide() }

    private fun put(notice: Notice) {
        current = notice
        show(notice)
    }

    private fun next() {
        val news = waiting ?: return
        if (current != null) return
        waiting = null
        put(news)
    }
}
