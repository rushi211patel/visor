package app.visor

import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.widget.LinearLayout
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import app.visor.History.Companion.toRow
import app.visor.databinding.HomeBinding
import app.visor.databinding.HomeFilmBinding
import app.visor.databinding.SiteBinding
import java.util.Locale

/** The start screen: the films to continue, the user's websites and the pages visited lately. */
class Home(private val view: HomeBinding, private val actions: Actions) {
    interface Actions {
        fun open(url: String) {}
        /** A link was held: open it elsewhere, copy it, share it. */
        fun hold(title: String, url: String) {}
        fun addSite() {}
        /** Without a film, the large button starts a search. */
        fun play(film: Memory.Film?) {}
        fun hold(film: Memory.Film) {}
        fun forget(film: Memory.Film) {}
        /** All of them, with the large one at the top. */
        fun clearFilms() {}
        fun showHistory() {}
        fun clearVisits() {}
        fun forget(visit: Memory.Visit) {}
        fun showProtection() {}
    }

    private val visits = view.visits.showRows()
    private var shownSites: Pair<List<Memory.Visit>, Int>? = null
    private var shownFilms: List<Pair<Memory.Film, Boolean>>? = null

    init {
        view.visitedAll.setOnClickListener { actions.showHistory() }
        view.visitedClear.setOnClickListener { actions.clearVisits() }
        view.watchingClear.setOnClickListener { actions.clearFilms() }
        view.status.setOnClickListener { actions.showProtection() }
        // How wide the screen is after a turn is known only once it is laid out anew. The title moves right after that.
        view.root.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ -> if (right - left != oldRight - oldLeft) Handler(Looper.getMainLooper()).post(::placeTitle) }
    }

    fun show(films: List<Memory.Film>, sites: List<Memory.Visit>, visited: List<Memory.Visit>) {
        val film = films.firstOrNull()
        view.visor.show(film?.let { Pictures.of(it.key) }, film?.part ?: 0f, if (film == null) R.drawable.ic_search else R.drawable.ic_play)
        view.visor.contentDescription = if (film == null) "Search for something to watch" else listOf("Continue ${film.title}", film.left).filter { it.isNotEmpty() }.joinToString(", ")
        view.visor.setOnClickListener { actions.play(film) }
        view.visor.setOnLongClickListener(film?.let { android.view.View.OnLongClickListener { _ -> actions.hold(it); true } })
        view.title.text = film?.title ?: "What shall we watch?"
        view.left.text = film?.left.orEmpty()
        view.left.isVisible = view.left.text.isNotEmpty()
        view.remove.isVisible = film != null
        view.remove.contentDescription = film?.let { "Remove ${it.title}" }
        view.remove.setOnClickListener { film?.let(actions::forget) }
        placeTitle()
        fillSites(sites)
        fillFilms(films.drop(1))
        view.visited.isVisible = visited.isNotEmpty()
        visits.submitList(visited.map { page -> page.toRow({ actions.open(page.url) }, { actions.hold(page.title, page.url) }, { actions.forget(page) }) })
    }

    /** The start screen of a private tab shows nothing of what was watched or visited before. */
    fun showPrivate(sites: List<Memory.Visit>) {
        show(emptyList(), sites, emptyList())
        view.title.text = "Private tab"
        view.left.text = "Nothing here is kept"
        view.left.isVisible = true
        placeTitle()
    }

    fun showShield(shield: Engine.Shield) = view.status.run {
        setText(when (shield) { Engine.Shield.ON -> R.string.protected_now; Engine.Shield.GETTING -> R.string.setting_up; else -> R.string.not_protected })
        setCompoundDrawablesRelativeWithIntrinsicBounds(if (shield == Engine.Shield.ON) R.drawable.ic_shield else R.drawable.ic_shield_off, 0, 0, 0)
    }

    /** A short title fits beside the play button. A longer one goes below it. */
    private fun placeTitle() {
        val density = view.root.resources.displayMetrics.density
        val screen = view.root.width.takeIf { it > 0 } ?: view.root.resources.displayMetrics.widthPixels
        val besideButton = screen / 2 - 58 * density
        val left = view.left.paint.measureText(view.left.text.toString()) + if (view.remove.isVisible) 30 * density else 0f
        val isShort = maxOf(view.title.paint.measureText(view.title.text.toString()), left) <= besideButton
        view.film.layoutParams = (view.film.layoutParams as LinearLayout.LayoutParams).apply { topMargin = ((if (isShort) -38 else -7) * density).toInt() }
    }

    private fun fillFilms(films: List<Memory.Film>) {
        view.watching.isVisible = films.isNotEmpty()
        view.filmsLine.isVisible = films.isNotEmpty()
        // A still may arrive later than its film.
        val next = films.map { it to (Pictures.of(it.key) != null) }
        if (shownFilms == next) return
        shownFilms = next
        view.films.removeAllViews()
        films.forEach { film ->
            HomeFilmBinding.inflate(LayoutInflater.from(view.root.context), view.films, true).run {
                val still = Pictures.of(film.key)
                frame.clipToOutline = true
                picture.setImageBitmap(still)
                picture.isVisible = still != null
                progress.progress = (film.part * 100).toInt()
                title.text = film.title
                left.text = film.left
                root.contentDescription = "Continue ${film.title}, ${film.left}"
                root.setOnClickListener { actions.play(film) }
                root.setOnLongClickListener { actions.hold(film); true }
                remove.contentDescription = "Remove ${film.title}"
                remove.setOnClickListener { actions.forget(film) }
            }
        }
    }

    private fun fillSites(sites: List<Memory.Visit>) {
        val inLine = if (view.root.resources.configuration.screenWidthDp >= 600) 8 else 5
        if (shownSites == sites to inLine) return
        shownSites = sites to inLine
        view.sites.removeAllViews()
        // The first and the last tile stand on the same edges as everything else.
        val screen = view.root.resources.configuration.screenWidthDp
        val edge = ((16 + TILE / 2 - screen / (2f * inLine)) * inLine / (inLine - 1)).coerceAtLeast(0f) * view.root.resources.displayMetrics.density
        view.sites.setPadding(edge.toInt(), 0, edge.toInt(), 0)
        val inflater = LayoutInflater.from(view.root.context)
        // The last tile of all adds another website.
        (sites + null).withIndex().chunked(inLine).forEach { part ->
            val line = LinearLayout(view.root.context).also(view.sites::addView)
            repeat(inLine) { place ->
                val tile = SiteBinding.inflate(inflater, line, true)
                val (index, site) = part.getOrNull(place) ?: run { tile.root.isInvisible = true; return@repeat }
                tile.letters.text = site?.let { letters(it.title) }
                tile.icon.isVisible = site == null
                tile.name.text = site?.title ?: "Add site"
                tile.name.squeezeToFit()
                tile.tile.setBackgroundResource(when { site == null || index > 1 -> R.drawable.button_bar; index == 0 -> R.drawable.button_strong; else -> R.drawable.button_second })
                tile.letters.setTextColor(view.root.context.getColor(when (index) { 0 -> R.color.on_strong; 1 -> R.color.ink; else -> R.color.text }))
                tile.tile.contentDescription = tile.name.text
                tile.name.importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                listOf(tile.tile, tile.root).forEach {
                    it.setOnClickListener { if (site == null) actions.addSite() else actions.open(site.url) }
                    if (site != null) it.setOnLongClickListener { actions.hold(site.title, site.url); true }
                }
                tile.root.isFocusable = false
            }
        }
    }

    companion object {
        /** The width of a website's tile in the layout. */
        private const val TILE = 54f

        /** Up to three letters that stand for a website, such as "MX" or "Km". */
        fun letters(name: String): String = when (name) {
            "MX Player" -> "MX"
            "YouTube" -> "You"
            "Archive" -> "IA"
            else -> name.filter { it.isLetterOrDigit() }.take(2).replaceFirstChar { it.titlecase(Locale.getDefault()) }
        }

        /** "Archive" for "www.archive.org". */
        fun siteName(url: String): String = Network.site(Uri.parse(url).host.orEmpty()).substringBefore('.').replaceFirstChar { it.titlecase(Locale.getDefault()) }
    }
}
