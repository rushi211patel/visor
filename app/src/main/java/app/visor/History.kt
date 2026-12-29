package app.visor

import android.app.Activity
import android.net.Uri
import android.text.format.DateFormat
import android.widget.FrameLayout
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import app.visor.databinding.SearchBinding
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date

/** The pages visited lately: find one again, take one out, or clear them. */
class History(private val activity: Activity, private val actions: Actions) {
    interface Actions {
        fun open(url: String)
        fun hold(title: String, url: String)
        /** Shows a sentence with a way back. */
        fun offerUndo(text: String, undo: () -> Unit)
        /** Also tabs, cookies and what was watched. */
        fun clearEverything()
        fun changed()
        /** Pages were cleared, so no tab may lead back to them. */
        fun cleared()
    }

    fun show() {
        val sheet = Sheet(activity, "History")
        val search = SearchBinding.inflate(activity.layoutInflater, FrameLayout(activity), false)
        // On a sheet, which is a card itself, the field is set into it.
        search.root.setBackgroundResource(R.drawable.field)
        fun fill() {
            val typed = search.text.text.toString().trim()
            val pages = Memory.visits.filter { typed.isEmpty() || it.url.contains(typed, true) || it.title.contains(typed, true) }
            search.empty.isVisible = typed.isNotEmpty()
            sheet.setWord(if (Memory.visits.isEmpty()) "" else "Clear") { sheet.close(); chooseClear() }
            val now = System.currentTimeMillis()
            sheet.show(if (pages.isEmpty()) listOf(Row(if (typed.isEmpty()) "Nothing here yet" else "Nothing with \"$typed\"", if (typed.isEmpty()) "The pages you visit appear here. Searches and private tabs never do." else "", kind = Row.Kind.WELCOME))
            else pages.groupBy { day(it.time, now) }.flatMap { (day, list) ->
                listOf(Row(day, kind = Row.Kind.HEADING)) + list.map { page ->
                    // The time tells pages of one name apart.
                    val time = if (page.time > 0) DateFormat.getTimeFormat(activity).format(Date(page.time)) else ""
                    page.toRow({ sheet.close(); actions.open(page.url) }, { sheet.close(); actions.hold(page.title, page.url) }, time) {
                        val gone = Memory.forgetVisits { it.url == page.url }
                        actions.changed()
                        fill()
                        sheet.offerUndo("Removed from the history") { Memory.returnVisits(gone); actions.changed(); fill() }
                    }
                }
            })
        }
        search.text.setHint(R.string.search_history)
        search.text.doAfterTextChanged { fill() }
        search.empty.setOnClickListener { search.text.text.clear() }
        sheet.add(search.root)
        fill()
    }

    /** How much to clear. What was visited can come back for a moment, so that needs no second question. */
    fun chooseClear() {
        val now = System.currentTimeMillis()
        val pages = Memory.visits
        val hour = pages.count { it.time > now - HOUR }
        val today = pages.count { day(it.time, now) == TODAY }
        val sheet = Sheet(activity, "Clear history", "Downloaded videos and the videos on your phone stay.")
        fun row(title: String, count: Int, which: (Memory.Visit) -> Boolean) = Row(title, count(count), R.drawable.ic_clock, onClick = { sheet.close(); clear(which) }).takeIf { count > 0 }
        sheet.show(listOfNotNull(
            row("The last hour", hour) { it.time > now - HOUR },
            row("Today", today) { day(it.time, now) == TODAY },
            row("All visited pages", pages.size) { true },
            Row("Everything", "Also closes your tabs, signs you out of websites and forgets what you watched and kept for later", R.drawable.ic_delete, onClick = { sheet.close(); confirmEverything() }),
        ))
    }

    fun clear(which: (Memory.Visit) -> Boolean) {
        val gone = Memory.forgetVisits(which)
        actions.cleared()
        actions.changed()
        if (gone.isNotEmpty()) actions.offerUndo("Cleared ${count(gone.size)}") { Memory.returnVisits(gone); actions.changed() }
    }

    private fun confirmEverything() {
        val sheet = Sheet(activity, "Clear everything?", "Your tabs close and websites forget you. Oriel forgets what you watched, your Watch later list, its list of downloads and which sites may play protected video. Downloaded videos, bookmarks and the files themselves stay. This cannot be undone.")
        sheet.show(listOf(Row("Clear everything", icon = R.drawable.ic_delete, onClick = { sheet.close(); actions.clearEverything() })))
    }

    companion object {
        const val TODAY = "Today"
        private const val HOUR = 60 * 60 * 1000L

        private fun count(pages: Int) = if (pages == 1) "1 page" else "$pages pages"

        fun day(time: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
            fun date(of: Long): LocalDate = Instant.ofEpochMilli(of).atZone(zone).toLocalDate()
            val days = date(now).toEpochDay() - date(time).toEpochDay()
            return if (days <= 0) TODAY else if (days == 1L) "Yesterday" else "Earlier"
        }

        /** A page in a list, the same everywhere: its website's letters, its name and a cross to forget it. */
        fun Memory.Visit.toRow(open: () -> Unit, hold: () -> Unit, time: String = "", forget: () -> Unit) = Row(title, listOf(Uri.parse(url).host.orEmpty().removePrefix("www."), time).filter { it.isNotEmpty() }.joinToString(" · "), letter = Home.letters(Home.siteName(url)),
            action = R.drawable.ic_close, actionLabel = "Remove $title from the history", onAction = forget, onHold = hold, onClick = open)
    }
}
