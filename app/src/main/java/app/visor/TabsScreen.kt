package app.visor

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.ImageView
import androidx.core.graphics.scale
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import app.visor.databinding.EmptyTabsBinding
import app.visor.databinding.HeadingBinding
import app.visor.databinding.RowBinding
import app.visor.databinding.TabCardBinding
import app.visor.databinding.WelcomeBinding

/** All open tabs with a picture each, and below them the ones that were closed. A tab closes with its cross or by sliding it away.
 *  With neither, [empty] takes the screen. */
class TabsScreen(private val list: RecyclerView, private val empty: EmptyTabsBinding, private val actions: Actions) {
    interface Actions {
        fun open(tab: Tab) {}
        fun close(tabs: List<Tab>) {}
        fun reopen(tab: Tab) {}
        fun forgetClosed() {}
        /** [tab] is dragged to where [onto] is. */
        fun move(tab: Tab, onto: Tab) {}
        /** To look for one by name. */
        fun find() {}
        /** A website in a new tab. */
        fun openSite(url: String) {}
    }

    private enum class Kind { TITLE, HEADING, TAB, EMPTY, CLOSED }
    /** The title is read as two parts: [count] light, then [title] heavy. */
    private class Item(val kind: Kind, val title: String = "", val tab: Tab? = null, val word: String = "", val onWord: () -> Unit = {}, val count: String = "")

    private val items = Items()
    private val grid = GridLayoutManager(list.context, 2)
    private var current: Tab? = null
    private var isArriving = false
    private var isSearchable = false
    /** One open tab on an upright phone: its card takes the whole width, with a picture as large as fits. */
    private var isSingle = false

    init {
        grid.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() { override fun getSpanSize(position: Int) = if (items.getItemViewType(position) == Kind.TAB.ordinal && !isSingle) 1 else grid.spanCount }
        list.layoutManager = grid
        list.itemAnimator = DefaultItemAnimator().apply { removeDuration = 90; moveDuration = 150; addDuration = 90; supportsChangeAnimations = false }
        list.adapter = items
        ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.START or ItemTouchHelper.END) {
            override fun getSwipeDirs(list: RecyclerView, holder: RecyclerView.ViewHolder) = if (holder.itemViewType == Kind.TAB.ordinal) super.getSwipeDirs(list, holder) else 0
            // Held and dragged, a tab changes its place.
            override fun getDragDirs(list: RecyclerView, holder: RecyclerView.ViewHolder) = if (holder.itemViewType == Kind.TAB.ordinal) ItemTouchHelper.UP or ItemTouchHelper.DOWN or ItemTouchHelper.START or ItemTouchHelper.END else 0
            override fun onMove(list: RecyclerView, from: RecyclerView.ViewHolder, to: RecyclerView.ViewHolder): Boolean {
                val moved = items.tabAt(from.bindingAdapterPosition) ?: return false
                val onto = items.tabAt(to.bindingAdapterPosition) ?: return false
                actions.move(moved, onto)
                return true
            }
            override fun onSwiped(holder: RecyclerView.ViewHolder, direction: Int) { items.tabAt(holder.bindingAdapterPosition)?.let { actions.close(listOf(it)) } }
            override fun onChildDraw(canvas: Canvas, list: RecyclerView, holder: RecyclerView.ViewHolder, x: Float, y: Float, state: Int, isHeld: Boolean) {
                super.onChildDraw(canvas, list, holder, x, y, state, isHeld)
                holder.itemView.alpha = 1 - (kotlin.math.abs(x) / holder.itemView.width).coerceAtMost(0.8f)
            }
            override fun clearView(list: RecyclerView, holder: RecyclerView.ViewHolder) { super.clearView(list, holder); holder.itemView.alpha = 1f }
        }).attachToRecyclerView(list)
    }

    /** The screen is being opened: the next fill brings the tab in use into view, among however many there are. */
    fun arrive() { isArriving = true }

    private fun reveal() {
        // From a start screen, which has no card, the newest tabs are the ones in question.
        val at = items.currentList.indexOfFirst { it.kind == Kind.TAB && it.tab === current }.takeIf { it >= 0 } ?: items.currentList.indexOfLast { it.kind == Kind.TAB }
        grid.scrollToPositionWithOffset(0, 0)
        // With few tabs it is in view from the top, under the title. Otherwise it goes near the middle.
        if (at >= 0) list.post { if (grid.findLastCompletelyVisibleItemPosition() < at) grid.scrollToPositionWithOffset(at, list.height / 5) }
    }

    fun show(open: List<Tab>, closed: List<Tab>, current: Tab?, screenWidth: Int, sites: List<Memory.Visit> = emptyList()) {
        grid.spanCount = (screenWidth / 190).coerceAtLeast(2)
        this.current = current
        isSingle = open.size == 1 && grid.spanCount == 2
        val isBare = open.isEmpty() && closed.isEmpty()
        empty.root.isVisible = isBare
        if (isBare) {
            empty.heading.text = empty.root.context.headline("Your", "tabs")
            // On a short screen the websites and the button matter more than the drawing.
            empty.art.isVisible = !empty.root.resources.configuration.isShort
            empty.websites.showSites(sites, actions::openSite)
        }
        items.submitList(if (isBare) emptyList() else buildList {
            add(Item(Kind.TITLE, when (open.size) { 0 -> "tabs"; 1 -> "tab"; else -> "tabs" }, count = when (open.size) { 0 -> "Your"; else -> "${open.size} open" }, word = if (open.size > 1) "Close all" else "", onWord = { actions.close(open) }))
            // With only a few, all of them are on the screen anyway.
            isSearchable = open.size + closed.size > 4
            if (open.isEmpty()) add(Item(Kind.EMPTY, "No open tabs"))
            open.forEach { add(Item(Kind.TAB, tab = it)) }
            if (closed.isNotEmpty()) add(Item(Kind.HEADING, "Closed lately", word = "Clear", onWord = actions::forgetClosed))
            closed.forEach { add(Item(Kind.CLOSED, tab = it)) }
        }) { if (isArriving) { isArriving = false; reveal() } }
    }

    private inner class Items : ListAdapter<Item, RecyclerView.ViewHolder>(object : DiffUtil.ItemCallback<Item>() {
        override fun areItemsTheSame(old: Item, new: Item) = old.kind == new.kind && old.tab === new.tab
        // A tab changes while its card stays the same object, so every card is filled in again.
        @SuppressLint("DiffUtilEquals") override fun areContentsTheSame(old: Item, new: Item) = false
        override fun getChangePayload(old: Item, new: Item) = Unit
    }) {
        fun tabAt(position: Int) = currentList.getOrNull(position)?.tab

        override fun getItemViewType(position: Int) = getItem(position).kind.ordinal

        override fun onCreateViewHolder(parent: ViewGroup, type: Int): RecyclerView.ViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            return object : RecyclerView.ViewHolder(when (Kind.entries[type]) {
                // As tall and as wide as the title of the other screens.
                Kind.TITLE -> HeadingBinding.inflate(inflater, parent, false).run {
                    val space = parent.resources.displayMetrics.density
                    title.setTextAppearance(R.style.Text_Screen)
                    title.setPadding(0, 0, 0, 0)
                    word.setBackgroundResource(R.drawable.pill_card)
                    word.setTextColor(parent.context.getColor(R.color.text))
                    word.setPadding((18 * space).toInt(), 0, (18 * space).toInt(), 0)
                    root.apply { minimumHeight = (60 * space).toInt(); setPadding(paddingLeft, 0, paddingRight, (8 * space).toInt()); fullWidth(parent) }
                }
                Kind.HEADING -> HeadingBinding.inflate(inflater, parent, false).root.apply { fullWidth(parent) }
                Kind.EMPTY -> WelcomeBinding.inflate(inflater, parent, false).root.apply { fullWidth(parent) }
                Kind.TAB -> TabCardBinding.inflate(inflater, parent, false).apply {
                    val round = 20 * parent.resources.displayMetrics.density
                    frame.outlineProvider = object : ViewOutlineProvider() { override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, round) }
                    frame.clipToOutline = true
                    picture.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> picture.showTop() }
                }.root
                Kind.CLOSED -> RowBinding.inflate(inflater, parent, false).root.apply { asCard((7 * resources.displayMetrics.density).toInt()) }
            }) {}
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val item = getItem(position)
            when (item.kind) {
                Kind.TITLE, Kind.HEADING -> HeadingBinding.bind(holder.itemView).run {
                    title.text = if (item.kind == Kind.TITLE) title.context.headline(item.count, item.title) else item.title
                    word.text = item.word; word.isVisible = item.word.isNotEmpty(); word.setOnClickListener { item.onWord() }
                    find.isVisible = item.kind == Kind.TITLE && isSearchable
                    find.setOnClickListener { actions.find() }
                }
                Kind.EMPTY -> WelcomeBinding.bind(holder.itemView).run { title.text = item.title; detail.text = "Hold a link on any page to open it here, in the background." }
                Kind.TAB -> TabCardBinding.bind(holder.itemView).fill(item.tab!!)
                Kind.CLOSED -> item.tab!!.let { tab -> RowBinding.bind(holder.itemView).fill(Row(tab.name, tab.host, letter = Home.letters(Home.siteName(tab.url)), action = R.drawable.ic_undo, actionLabel = "Open ${tab.name} again", onAction = { actions.reopen(tab) }, onClick = { actions.reopen(tab) })) }
            }
        }
    }

    private fun TabCardBinding.fill(tab: Tab) {
        val isReady = Found.isReady(tab)
        val context = root.context
        // Without a picture, the window has the colour of the website. A private one is always the same.
        frame.background = SiteColour.card(context, if (tab.isPrivate) context.getColor(R.color.private_card) else SiteColour.of(tab.url))
        val density = context.resources.displayMetrics.density
        // As large as leaves the title of the screen and the button below in view.
        val tall = if (isSingle) (context.resources.configuration.screenHeightDp - 340).coerceIn(180, 470) else 180
        if (frame.layoutParams.height != (tall * density).toInt()) frame.updateLayoutParams { height = (tall * density).toInt() }
        title.text = tab.name
        title.maxLines = if (isSingle) 1 else 2
        host.text = tab.host
        host.isVisible = isSingle
        picture.setImageBitmap(tab.picture)
        picture.isVisible = tab.picture != null
        picture.showTop()
        letter.text = Home.letters(Home.siteName(tab.url))
        letter.isVisible = tab.picture == null && !tab.isPrivate
        sign.isVisible = tab.isPrivate
        ready.isVisible = isReady
        val isCurrent = tab === current
        root.isActivated = isCurrent
        badge.isVisible = isSingle
        badge.text = letter.text
        badge.setBackgroundResource(if (isCurrent) R.drawable.round_accent else R.drawable.round_well)
        badge.setTextColor(context.getColor(if (isCurrent) R.color.on_accent else R.color.text))
        root.contentDescription = listOfNotNull(tab.name, tab.host, "private".takeIf { tab.isPrivate }, "video ready".takeIf { isReady }, "in use".takeIf { tab === current }).joinToString(", ")
        root.setOnClickListener { actions.open(tab) }
        // For a screen reader, which cannot drag.
        (root.getTag(R.id.moves) as? List<*>)?.forEach { androidx.core.view.ViewCompat.removeAccessibilityAction(root, it as Int) }
        val at = Tabs.pages.indexOf(tab)
        root.setTag(R.id.moves, listOfNotNull(Tabs.pages.getOrNull(at - 1)?.let { "Move earlier" to it }, Tabs.pages.getOrNull(at + 1)?.let { "Move later" to it }).map { (label, onto) ->
            androidx.core.view.ViewCompat.addAccessibilityAction(root, label) { _, _ -> actions.move(tab, onto); true }
        })
        close.contentDescription = "Close ${tab.name}"
        close.setOnClickListener { actions.close(listOf(tab)) }
    }

    /** The page from its top edge, filling the frame, so that a shorter frame cuts off the bottom only. */
    private fun ImageView.showTop() {
        val picture = drawable ?: return
        if (width == 0 || picture.intrinsicWidth <= 0) return
        val scale = maxOf(width.toFloat() / picture.intrinsicWidth, height.toFloat() / picture.intrinsicHeight)
        imageMatrix = Matrix().apply { setScale(scale, scale); postTranslate((width - picture.intrinsicWidth * scale) / 2, 0f) }
    }

    companion object {
        /** The upper part of a page in the tall shape of a tab's card, small enough to keep one of every tab. */
        fun shrink(page: Bitmap): Bitmap {
            val top = Bitmap.createBitmap(page, 0, 0, page.width, minOf(page.height, page.width * 4 / 3))
            return top.scale(540, 540 * top.height / top.width).copy(Bitmap.Config.RGB_565, false)
        }
    }
}

/** The sign for tabs, with their number in it. */
class TabCount(context: Context) : Drawable() {
    private val size = context.resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.9f * size }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = context.resources.getFont(R.font.urbanist_extrabold); textAlign = Paint.Align.CENTER; textSize = 12f * size }
    private var colors = ColorStateList.valueOf(Color.WHITE)
    var count = 0
        set(value) { if (field != value) { field = value; invalidateSelf() } }

    override fun draw(canvas: Canvas) {
        val color = colors.getColorForState(state, colors.defaultColor)
        line.color = color
        text.color = color
        val (x, y) = bounds.exactCenterX() to bounds.exactCenterY()
        val half = 8.2f * size
        canvas.drawRoundRect(x - half, y - half, x + half, y + half, 3.6f * size, 3.6f * size, line)
        // More than two digits do not fit, and nobody counts that far.
        if (count > 0) canvas.drawText(if (count > 99) "∞" else count.toString(), x, y - (text.ascent() + text.descent()) / 2, text)
    }

    override fun getIntrinsicWidth() = (24 * size).toInt()
    override fun getIntrinsicHeight() = (24 * size).toInt()
    override fun setTintList(tint: ColorStateList?) { colors = tint ?: ColorStateList.valueOf(Color.WHITE); invalidateSelf() }
    override fun isStateful() = colors.isStateful
    override fun onStateChange(state: IntArray): Boolean { invalidateSelf(); return true }
    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(filter: ColorFilter?) = Unit
    @Deprecated("Asked for by older versions of Android") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
