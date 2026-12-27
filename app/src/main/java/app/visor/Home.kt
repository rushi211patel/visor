package app.visor

import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.view.setPadding
import androidx.core.view.updateLayoutParams
import app.visor.History.Companion.toRow
import app.visor.databinding.HomeBinding
import app.visor.databinding.HomeFilmBinding
import app.visor.databinding.SiteBinding
import app.visor.databinding.WebsitesBinding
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
        fun showLater() {}
    }

    private val visits = view.visits.showRows(asCards = true)
    private var shownSites: Triple<List<Memory.Visit>, Int, List<Bitmap?>>? = null
    private var shownFilms: List<Pair<Memory.Film, Bitmap?>>? = null

    init {
        view.searchOpen.setOnClickListener { actions.play(null) }
        view.homePaste.setOnClickListener { actions.paste() }
        view.visor.clipToOutline = true
        view.invite.clipToOutline = true
        view.invite.setOnClickListener { actions.play(null) }
        view.visitedAll.setOnClickListener { actions.showHistory() }
        view.visitedClear.setOnClickListener { actions.clearVisits() }
        view.watchingClear.setOnClickListener { actions.clearFilms() }
        view.status.setOnClickListener { actions.showProtection() }
        view.later.setOnClickListener { actions.showLater() }
        listOf(view.later1, view.later2, view.later3).forEach { it.clipToOutline = true }
    }

    fun show(films: List<Memory.Film>, sites: List<Memory.Visit>, visited: List<Memory.Visit>, later: List<Memory.Visit> = emptyList()) {
        val context = view.root.context
        fitWidth()
        // Where the words have little room they are a little smaller, so that no word is broken.
        view.title.textSize = if (context.resources.configuration.isNarrow) 30f else 36f
        view.title.text = context.headline(context.getString(R.string.ask_light), context.getString(R.string.ask_heavy), "\n")
        view.note.isVisible = false
        // A part that the user left out stays out. What they have still decides whether they are new here.
        val watching = if (Memory.shows(Memory.HomePart.WATCHING)) films else emptyList()
        val pages = if (Memory.shows(Memory.HomePart.VISITED)) visited else emptyList()
        fillHero(watching.firstOrNull())
        // Whoever has been to a page knows what Oriel does. Then the pages visited lately matter more than the large picture.
        // What the user kept for later is a better invitation than any picture.
        fillInvite(isShown = films.isEmpty() && later.isEmpty(), isSmall = visited.isNotEmpty())
        fillLater(if (Memory.shows(Memory.HomePart.LATER)) later else emptyList())
        fillSites(sites)
        view.sites.isVisible = Memory.shows(Memory.HomePart.SITES)
        fillFilms(watching.drop(1))
        view.visited.isVisible = pages.isNotEmpty()
        visits.submitList(pages.map { page -> page.toRow({ actions.open(page.url) }, { actions.hold(page.title, page.url) }) { actions.forget(page) } })
    }

    /** The start screen of a private tab shows nothing of what was watched or visited before. */
    fun showPrivate(sites: List<Memory.Visit>) {
        show(emptyList(), sites, emptyList())
        val context = view.root.context
        view.title.text = context.headline(context.getString(R.string.private_light), context.getString(R.string.private_heavy), "\n")
        view.note.setText(R.string.private_note)
        view.note.isVisible = true
        view.invite.isVisible = false
    }

    /** A quiet shield while all is well. Without protection it turns orange, to be seen at once. */
    fun showShield(shield: Engine.Shield) = view.status.run {
        val isOff = shield != Engine.Shield.ON && shield != Engine.Shield.GETTING
        contentDescription = context.getString(when (shield) { Engine.Shield.ON -> R.string.protected_now; Engine.Shield.GETTING -> R.string.setting_up; else -> R.string.not_protected })
        tooltipText = contentDescription
        setImageResource(if (shield == Engine.Shield.ON) R.drawable.ic_shield else R.drawable.ic_shield_off)
        setBackgroundResource(if (isOff) R.drawable.round_accent else R.drawable.round_card)
        imageTintList = ColorStateList.valueOf(context.getColor(if (isOff) R.color.on_accent else R.color.text))
    }

    /** On a wide screen the page keeps the width of a hand, in the middle. */
    private fun fitWidth() {
        val resources = view.root.resources
        val width = if (resources.configuration.screenWidthDp > WIDEST) (WIDEST * resources.displayMetrics.density).toInt() else ViewGroup.LayoutParams.MATCH_PARENT
        if (view.content.layoutParams.width != width) view.content.updateLayoutParams { this.width = width }
    }

    /** One line: the newest three pictures, and how many there are. */
    private fun fillLater(later: List<Memory.Visit>) {
        view.later.isVisible = later.isNotEmpty()
        listOf(view.later1, view.later2, view.later3).forEachIndexed { index, picture ->
            val kept = later.getOrNull(index)
            picture.isVisible = kept != null
            picture.setImageBitmap(kept?.let { Later.picture(it.url) })
        }
        view.laterCount.text = videosWord(later.size)
        view.later.contentDescription = "${view.root.context.getString(R.string.later_title)}, ${view.laterCount.text}"
    }

    /** The film watched last. */
    private fun fillHero(film: Memory.Film?) {
        view.watching.isVisible = film != null
        view.visor.isVisible = film != null
        if (film == null) return
        val still = Pictures.of(film.key)
        if (still != null) view.heroPicture.setImageBitmap(still) else view.heroPicture.setImageDrawable(null)
        view.heroTitle.text = film.title
        view.left.text = film.left
        view.left.isVisible = film.left.isNotEmpty()
        view.heroProgress.isVisible = film.part > 0
        view.heroProgress.progress = (film.part * 100).toInt()
        view.visor.contentDescription = listOf("Continue ${film.title}", film.left).filter { it.isNotEmpty() }.joinToString(", ")
        view.visor.setOnClickListener { actions.play(film) }
        view.visor.setOnLongClickListener { actions.hold(film); true }
        view.remove.contentDescription = "Remove ${film.title}"
        view.remove.setOnClickListener { actions.forget(film) }
    }

    private fun fillInvite(isShown: Boolean, isSmall: Boolean) {
        val context = view.root.context
        view.invite.isVisible = isShown
        view.invitePicture.isVisible = !isSmall
        view.inviteDetail.isVisible = !isSmall
        // A short screen gives the picture less room, and a narrow one the words all of the button.
        val configuration = context.resources.configuration
        val height = ((if (configuration.isShort) 128 else 184) * context.resources.displayMetrics.density).toInt()
        if (view.invitePicture.layoutParams.height != height) view.invitePicture.updateLayoutParams { this.height = height }
        view.inviteAction.setCompoundDrawablesRelativeWithIntrinsicBounds(if (configuration.isNarrow) 0 else R.drawable.ic_search, 0, 0, 0)
        view.invite.contentDescription = listOf(context.getString(R.string.first_title), context.getString(R.string.first_action)).joinToString(". ")
    }

    private fun fillFilms(films: List<Memory.Film>) {
        view.filmsLine.isVisible = films.isNotEmpty()
        // A still may arrive later than its film, and a newer one takes the place of the one before.
        val next = films.map { it to Pictures.of(it.key) }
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
        // With large text on a small phone, four in a line leave the names room.
        val inLine = if (screen >= 576) 8 else if (view.root.resources.configuration.isNarrow) 4 else 5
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
