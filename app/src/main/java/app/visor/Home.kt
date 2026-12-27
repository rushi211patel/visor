package app.visor

import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.view.setPadding
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import app.visor.History.Companion.toRow
import app.visor.databinding.HomeBinding
import app.visor.databinding.HomeFilmBinding
import app.visor.databinding.SiteBinding
import app.visor.databinding.WebsitesBinding
import java.time.LocalTime
import java.util.Locale

/** Up to four of the user's websites in one line, on screens that would be empty without them. Without any, the whole part goes. */
fun WebsitesBinding.showSites(sites: List<Memory.Visit>, open: (url: String) -> Unit) {
    root.isVisible = sites.isNotEmpty()
    line.removeAllViews()
    sites.take(4).forEach { site ->
        val tile = SiteBinding.inflate(LayoutInflater.from(line.context), line, true)
        tile.name.text = site.title
        tile.name.squeezeToFit()
        tile.showSite(site)
        tile.tile.contentDescription = site.title
        tile.name.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        listOf(tile.tile, tile.root).forEach { it.setOnClickListener { open(site.url) } }
        tile.root.isFocusable = false
    }
}

/** A website's own picture on a light circle, once it has been visited. Until then its letters, on its colour. */
fun SiteBinding.showSite(site: Memory.Visit) {
    val context = root.context
    val picture = SiteIcons.of(site.url)
    letters.text = if (picture == null) Home.letters(site.title) else ""
    letters.isVisible = picture == null
    icon.isVisible = picture != null
    if (picture == null) {
        tile.background = SiteColour.circle(context, SiteColour.of(site.url))
        return
    }
    val density = context.resources.displayMetrics.density
    tile.background = RippleDrawable(ColorStateList.valueOf(context.getColor(R.color.ripple)), GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(context.getColor(R.color.site_ground)) }, null)
    icon.updateLayoutParams { width = (32 * density).toInt(); height = width }
    icon.imageTintList = null
    icon.setImageBitmap(picture)
    // Square pictures get soft corners, as the rest of the app has.
    icon.background = GradientDrawable().apply { cornerRadius = 8 * density; setColor(0) }
    icon.clipToOutline = true
}

/** The start screen: the films to continue, the user's websites and the pages visited lately. */
class Home(private val view: HomeBinding, private val actions: Actions) {
    interface Actions {
        fun open(url: String) {}
        /** A link was held: open it elsewhere, copy it, share it. */
        fun hold(title: String, url: String) {}
        fun addSite() {}
        /** Without a film, the large card and the search line start a search. */
        fun play(film: Memory.Film?) {}
        /** The link that was copied is opened. */
        fun paste() {}
        fun hold(film: Memory.Film) {}
        fun forget(film: Memory.Film) {}
        /** All of them, with the large one at the top. */
        fun clearFilms() {}
        fun showHistory() {}
        fun clearVisits() {}
        fun forget(visit: Memory.Visit) {}
        fun showProtection() {}
    }

    private val visits = view.visits.showRows(asCards = true)
    private var shownSites: Triple<List<Memory.Visit>, Int, List<Bitmap?>>? = null
    private var shownFilms: List<Pair<Memory.Film, Boolean>>? = null

    init {
        view.searchOpen.setOnClickListener { actions.play(null) }
        view.homePaste.setOnClickListener { actions.paste() }
        view.visor.clipToOutline = true
        view.visitedAll.setOnClickListener { actions.showHistory() }
        view.visitedClear.setOnClickListener { actions.clearVisits() }
        view.watchingClear.setOnClickListener { actions.clearFilms() }
        view.status.setOnClickListener { actions.showProtection() }
    }

    fun show(films: List<Memory.Film>, sites: List<Memory.Visit>, visited: List<Memory.Visit>) {
        val context = view.root.context
        fitWidth()
        val hour = LocalTime.now().hour
        view.greeting.setText(if (hour < 12) R.string.good_morning else if (hour < 18) R.string.good_afternoon else R.string.good_evening)
        view.title.text = context.headline(context.getString(R.string.ask_light), context.getString(R.string.ask_heavy), "\n")
        view.note.isVisible = false
        view.visor.isVisible = true
        // Whoever has been to a page knows what Visor does. Then the pages visited lately matter more than the large picture.
        fillHero(films.firstOrNull(), isUsed = visited.isNotEmpty())
        fillSites(sites)
        fillFilms(films.drop(1))
        view.visited.isVisible = visited.isNotEmpty()
        visits.submitList(visited.map { page -> page.toRow({ actions.open(page.url) }, { actions.hold(page.title, page.url) }) { actions.forget(page) } })
    }

    /** The start screen of a private tab shows nothing of what was watched or visited before. */
    fun showPrivate(sites: List<Memory.Visit>) {
        show(emptyList(), sites, emptyList())
        val context = view.root.context
        view.greeting.setText(R.string.hello_private)
        view.title.text = context.headline(context.getString(R.string.private_light), context.getString(R.string.private_heavy), "\n")
        view.note.setText(R.string.private_note)
        view.note.isVisible = true
        view.visor.isVisible = false
    }

    fun showShield(shield: Engine.Shield) = view.status.run {
        val words = context.getString(when (shield) { Engine.Shield.ON -> R.string.protected_now; Engine.Shield.GETTING -> R.string.setting_up; else -> R.string.not_protected })
        // Where the words would push the greeting away, the shield says it alone.
        val isNarrow = resources.configuration.isNarrow
        text = if (isNarrow) "" else words
        contentDescription = words
        compoundDrawablePadding = if (isNarrow) 0 else (6 * resources.displayMetrics.density).toInt()
        setCompoundDrawablesRelativeWithIntrinsicBounds(if (shield == Engine.Shield.ON) R.drawable.ic_shield else R.drawable.ic_shield_off, 0, 0, 0)
    }

    /** On a wide screen the page keeps the width of a hand, in the middle. */
    private fun fitWidth() {
        val resources = view.root.resources
        val width = if (resources.configuration.screenWidthDp > WIDEST) (WIDEST * resources.displayMetrics.density).toInt() else ViewGroup.LayoutParams.MATCH_PARENT
        if (view.content.layoutParams.width != width) view.content.updateLayoutParams { this.width = width }
    }

    /** The film watched last. Without one, a word about what Visor does. */
    private fun fillHero(film: Memory.Film?, isUsed: Boolean) {
        val isSmall = film == null && isUsed
        shapeHero(isSmall)
        val context = view.root.context
        val still = film?.let { Pictures.of(it.key) }
        if (still != null) view.heroPicture.setImageBitmap(still) else view.heroPicture.setImageResource(R.drawable.scene)
        view.heroTitle.text = film?.title ?: context.getString(R.string.first_title)
        view.left.text = film?.left ?: if (isSmall) "" else context.getString(R.string.first_detail)
        view.left.isVisible = view.left.text.isNotEmpty()
        view.heroProgress.isVisible = film != null && film.part > 0
        view.heroProgress.progress = ((film?.part ?: 0f) * 100).toInt()
        view.heroPlay.setImageResource(if (film == null) R.drawable.ic_search else R.drawable.ic_play)
        view.visor.contentDescription = if (film == null) "Search for something to watch" else listOf("Continue ${film.title}", film.left).filter { it.isNotEmpty() }.joinToString(", ")
        view.visor.setOnClickListener { actions.play(film) }
        view.visor.setOnLongClickListener(film?.let { View.OnLongClickListener { _ -> actions.hold(it); true } })
        view.watching.isVisible = film != null
        view.remove.isVisible = film != null
        view.remove.contentDescription = film?.let { "Remove ${it.title}" }
        view.remove.setOnClickListener { film?.let(actions::forget) }
    }

    /** As large as a poster, or a narrow band that still opens the search. */
    private fun shapeHero(isSmall: Boolean) {
        val density = view.root.resources.displayMetrics.density
        fun dp(size: Int) = (size * density).toInt()
        val height = dp(if (isSmall) 104 else 224)
        if (view.visor.layoutParams.height == height) return
        view.visor.updateLayoutParams { this.height = height }
        val place = Gravity.END or if (isSmall) Gravity.CENTER_VERTICAL else Gravity.BOTTOM
        view.heroPlay.updateLayoutParams<FrameLayout.LayoutParams> { width = dp(if (isSmall) 52 else 64); this.height = width; gravity = place; setMargins(dp(18), dp(18), dp(18), dp(18)) }
        view.heroPlay.setPadding(dp(if (isSmall) 14 else 19))
        view.heroWords.updateLayoutParams<FrameLayout.LayoutParams> { gravity = if (isSmall) Gravity.CENTER_VERTICAL else Gravity.BOTTOM }
        view.heroWords.updatePadding(bottom = if (isSmall) 0 else dp(20))
        view.heroTitle.textSize = if (isSmall) 19f else 25f
    }

    private fun fillFilms(films: List<Memory.Film>) {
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
        val screen = minOf(view.root.resources.configuration.screenWidthDp, WIDEST)
        val inLine = if (screen >= 576) 8 else 5
        // A website's picture may arrive later than the screen.
        val next = Triple(sites, inLine, sites.map { SiteIcons.of(it.url) })
        if (shownSites == next) return
        shownSites = next
        view.sites.removeAllViews()
        // The first and the last tile stand on the same edges as everything else.
        val edge = ((20 + TILE / 2 - screen / (2f * inLine)) * inLine / (inLine - 1)).coerceAtLeast(0f) * view.root.resources.displayMetrics.density
        view.sites.setPadding(edge.toInt(), 0, edge.toInt(), 0)
        val inflater = LayoutInflater.from(view.root.context)
        // The last tile of all adds another website.
        (sites + null).chunked(inLine).forEach { part ->
            val line = LinearLayout(view.root.context).also(view.sites::addView)
            repeat(inLine) { place ->
                val tile = SiteBinding.inflate(inflater, line, true)
                if (place >= part.size) { tile.root.isInvisible = true; return@repeat }
                val site = part[place]
                tile.name.text = site?.title ?: "Add site"
                tile.name.squeezeToFit()
                if (site == null) tile.tile.setBackgroundResource(R.drawable.round_card) else tile.showSite(site)
                tile.tile.contentDescription = tile.name.text
                tile.name.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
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
        private const val TILE = 58f
        private const val WIDEST = 576

        /** Up to three letters that stand for a website, such as "MX" or "Km". */
        fun letters(name: String): String = when (name) {
            "MX Player" -> "MX"
            "YouTube" -> "YT"
            "Archive" -> "IA"
            else -> name.filter { it.isLetterOrDigit() }.take(2).replaceFirstChar { it.titlecase(Locale.getDefault()) }
        }

        /** "Archive" for "www.archive.org". An address in numbers, such as a router's, has no name, so it stays whole. */
        fun siteName(url: String): String {
            val site = Network.site(Uri.parse(url).host.orEmpty())
            return if (':' in site || site.split('.').let { parts -> parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 } }) site
            else site.substringBefore('.').replaceFirstChar { it.titlecase(Locale.getDefault()) }
        }
    }
}
