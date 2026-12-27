package app.visor

import android.app.Activity
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.net.toUri
import app.visor.databinding.LaterRowBinding

/**
 * Videos kept to watch later. Only the page, its name and a picture are kept, not the video: links to videos expire,
 * so what is kept opens the page again, where a fresh one waits. Nothing from a private tab comes here.
 */
object Later {
    fun has(page: String) = Memory.later.any { it.url == page }

    /** The newest first. */
    fun add(page: String, title: String) { Memory.later = listOf(Memory.Visit(page, title, System.currentTimeMillis())) + Memory.later.filter { it.url != page } }

    fun remove(page: String) { Memory.later = Memory.later.filter { it.url != page } }

    /** Back in its old place, for whoever changes their mind. */
    fun restore(before: List<Memory.Visit>) { Memory.later = (before + Memory.later).distinctBy { it.url }.sortedByDescending { it.time } }

    /** Where the picture of the page is kept, apart from the still that watching the film brings. */
    fun pictureKey(page: String) = "later $page"

    /** A still of the film, once it was watched. Until then, the page as it looked when it was kept. */
    fun picture(page: String) = Pictures.of(page) ?: Pictures.of(pictureKey(page))

    /** All of them. A tap opens the page, a hold offers more, and the cross takes one out. */
    fun show(activity: Activity, open: (String) -> Unit, hold: (Memory.Visit) -> Unit, changed: () -> Unit) {
        val sheet = Sheet(activity, activity.getString(R.string.later_title), "Tap one to open its page, then Play or Save.")
        val list = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        sheet.addAbove(list)
        // The pictures of what was taken out go once Undo is no longer offered.
        val removed = mutableSetOf<String>()
        sheet.onClose { removed.filterNot(::has).forEach { Pictures.forget(pictureKey(it)) } }
        fun fill() {
            list.removeAllViews()
            Memory.later.forEach { kept ->
                LaterRowBinding.inflate(activity.layoutInflater, list as ViewGroup, true).run {
                    picture.clipToOutline = true
                    picture.setImageBitmap(picture(kept.url))
                    title.text = kept.title
                    site.text = kept.url.toUri().host.orEmpty().removePrefix("www.")
                    root.contentDescription = "${kept.title}, ${site.text}"
                    root.setOnClickListener { sheet.close(); open(kept.url) }
                    root.setOnLongClickListener { sheet.close(); hold(kept); true }
                    remove.contentDescription = "Remove ${kept.title} from Watch later"
                    remove.setOnClickListener {
                        val before = Memory.later
                        remove(kept.url)
                        removed += kept.url
                        changed()
                        fill()
                        sheet.offerUndo(activity.getString(R.string.later_removed)) { restore(before); changed(); fill() }
                    }
                }
            }
            sheet.show(if (Memory.later.isEmpty()) listOf(Row("Nothing here yet", "Tap the bookmark on the orange card to keep a video for later.", kind = Row.Kind.WELCOME)) else emptyList())
        }
        fill()
    }
}
