package app.visor

import android.graphics.Bitmap
import android.net.Uri
import android.view.LayoutInflater
import android.widget.LinearLayout
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import app.visor.databinding.HomeBinding
import app.visor.databinding.SiteBinding
import java.util.Locale

/** The start screen: the film to continue, the user's websites and the pages visited lately. */
class Home(private val view: HomeBinding, private val open: (String) -> Unit, private val addSite: () -> Unit) {
    private val visits = view.visits.showRows()
    private var shownSites: Pair<List<Memory.Visit>, Int>? = null

    fun show(film: Memory.Film?, picture: Bitmap?, sites: List<Memory.Visit>, visited: List<Memory.Visit>) {
        val left = if (film != null && film.length > 0) readableTime(film.length - film.position) + " left" else ""
        view.visor.show(if (film == null) null else picture, if (film != null && film.length > 0) film.position.toFloat() / film.length else 0f, if (film == null) R.drawable.ic_search else R.drawable.ic_play)
        view.visor.contentDescription = if (film == null) "Search for something to watch" else "Continue ${film.title}" + if (left.isEmpty()) "" else ", $left"
        view.title.text = film?.title ?: "What shall we watch?"
        view.left.text = left
        view.left.isVisible = left.isNotEmpty()
        placeTitle()
        fillSites(sites)
        view.visited.isVisible = visited.isNotEmpty()
        visits.submitList(visited.map { Row(it.title, Uri.parse(it.url).host.orEmpty().removePrefix("www."), R.drawable.ic_clock, onClick = { open(it.url) }) })
    }

    /** The start screen of a private tab shows nothing of what was watched or visited before. */
    fun showPrivate(sites: List<Memory.Visit>) {
        show(null, null, sites, emptyList())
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
        val besideButton = screen / 2 - 78 * density
        val isShort = maxOf(view.title.paint.measureText(view.title.text.toString()), view.left.paint.measureText(view.left.text.toString())) <= besideButton
        view.film.layoutParams = (view.film.layoutParams as LinearLayout.LayoutParams).apply { topMargin = ((if (isShort) -38 else 8) * density).toInt() }
    }

    private fun fillSites(sites: List<Memory.Visit>) {
        val inLine = if (view.root.resources.configuration.screenWidthDp >= 600) 6 else 4
        if (shownSites == sites to inLine) return
        shownSites = sites to inLine
        view.sites.removeAllViews()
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
                tile.tile.setBackgroundResource(when { site == null || index > 1 -> R.drawable.button_bar; index == 0 -> R.drawable.button_strong; else -> R.drawable.button_second })
                tile.letters.setTextColor(view.root.context.getColor(when (index) { 0 -> R.color.on_strong; 1 -> R.color.ink; else -> R.color.text }))
                tile.tile.contentDescription = tile.name.text
                tile.name.importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                listOf(tile.tile, tile.root).forEach { it.setOnClickListener { if (site == null) addSite() else open(site.url) } }
                tile.root.isFocusable = false
            }
        }
    }

    companion object {
        /** Up to three letters that stand for a website, such as "MX" or "Km". */
        fun letters(name: String): String = when (name) {
            "MX Player" -> "MX"
            "YouTube" -> "You"
            "Archive" -> "IA"
            else -> name.filter { it.isLetterOrDigit() }.take(2).replaceFirstChar { it.titlecase(Locale.getDefault()) }
        }

        /** "Kmmovies" for "www.kmmovies.homes". */
        fun siteName(url: String): String = Network.site(Uri.parse(url).host.orEmpty()).substringBefore('.').replaceFirstChar { it.titlecase(Locale.getDefault()) }
    }
}
