package app.visor

import android.graphics.Color
import android.graphics.Typeface
import android.app.Activity
import android.app.Dialog
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.text.Layout
import android.text.TextUtils
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.Space
import android.view.accessibility.AccessibilityManager
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import app.visor.databinding.BannerBinding
import app.visor.databinding.CardTileBinding
import app.visor.databinding.HeadingBinding
import app.visor.databinding.PairBinding
import app.visor.databinding.RowBinding
import app.visor.databinding.SheetBinding
import app.visor.databinding.ToolBinding
import app.visor.databinding.WelcomeBinding

/** One line of any list in the app. Every list and sheet is made of these, so they all look and behave the same. */
class Row(
    val title: String,
    val detail: String = "",
    val icon: Int = 0,
    /** Stands for a website, in place of an icon. */
    val letter: String = "",
    val kind: Kind = Kind.ITEM,
    /** Marks the choice in use, for example the language that is playing. */
    val isChosen: Boolean = false,
    /** Puts a switch at the end of the row. A tap anywhere on the row turns it. */
    val isOn: Boolean? = null,
    /** Puts a round mark at the end of the row, for one of several that can be picked: filled and ticked, or empty. */
    val isTicked: Boolean? = null,
    val action: Int = 0,
    val actionLabel: String = "",
    val onAction: () -> Unit = {},
    val onHold: (() -> Unit)? = null,
    val onClick: (() -> Unit)? = null,
    /** For [Kind.PAIR]: two large tiles that stand side by side. */
    val pair: List<Row> = emptyList(),
    /** A bar under the words, for something that is on its way. */
    val percent: Int? = null,
    /** A button before [action], for a row that can be paused as well as given up. */
    val second: Int = 0,
    val secondLabel: String = "",
    /** The saved file whose small picture stands in the sign's place, once Android has made one. */
    val thumbnail: String? = null,
    val onSecond: () -> Unit = {},
    /** Room for a picture in place of the small tile, so that the words of such rows stand in one line with or without one. */
    val hasPicture: Boolean = false,
    val picture: Bitmap? = null,
) {
    enum class Kind { ITEM, HEADING, WELCOME, PAIR, BANNER }
}

/** With [asCards], every row is a card of its own, for a list that lies on the background and not on a sheet. */
class Rows(private val asCards: Boolean = false) : ListAdapter<Row, RecyclerView.ViewHolder>(Difference) {
    private object Difference : DiffUtil.ItemCallback<Row>() {
        override fun areItemsTheSame(old: Row, new: Row) = old.title == new.title && old.kind == new.kind
        // What a tap does can change while a row looks the same, so every row is filled in again.
        override fun areContentsTheSame(old: Row, new: Row) = false
        override fun getChangePayload(old: Row, new: Row) = Unit
    }

    private class Holder(view: View) : RecyclerView.ViewHolder(view)

    override fun getItemViewType(position: Int) = getItem(position).kind.ordinal

    override fun onCreateViewHolder(parent: ViewGroup, type: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return Holder(when (Row.Kind.entries[type]) {
            Row.Kind.ITEM -> RowBinding.inflate(inflater, parent, false).root.apply { if (asCards) asCard((20 * resources.displayMetrics.density).toInt()) }
            Row.Kind.HEADING -> HeadingBinding.inflate(inflater, parent, false).root
            Row.Kind.WELCOME -> WelcomeBinding.inflate(inflater, parent, false).root
            Row.Kind.PAIR -> PairBinding.inflate(inflater, parent, false).root
            Row.Kind.BANNER -> BannerBinding.inflate(inflater, parent, false).root
        })
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val row = getItem(position)
        when (row.kind) {
            Row.Kind.HEADING -> HeadingBinding.bind(holder.itemView).run {
                title.text = row.title
                word.isVisible = row.actionLabel.isNotEmpty()
                word.text = row.actionLabel
                word.setOnClickListener { row.onAction() }
            }
            Row.Kind.WELCOME -> WelcomeBinding.bind(holder.itemView).run { title.text = row.title; detail.text = row.detail }
            Row.Kind.ITEM -> RowBinding.bind(holder.itemView).fill(row)
            Row.Kind.PAIR -> PairBinding.bind(holder.itemView).run { first.fill(row.pair[0]); second.fill(row.pair[1]) }
            Row.Kind.BANNER -> BannerBinding.bind(holder.itemView).run {
                count.text = row.title
                detail.text = row.detail
                sign.setImageResource(if (row.icon != 0) row.icon else R.drawable.ic_shield)
                root.contentDescription = "${row.title} ${row.detail}"
                root.setOnClickListener { row.onClick?.invoke() }
            }
        }
    }

    private fun CardTileBinding.fill(row: Row) {
        sign.setImageResource(row.icon)
        title.text = row.title
        detail.text = row.detail
        root.contentDescription = "${row.title}, ${row.detail}"
        root.setOnClickListener { row.onClick?.invoke() }
    }
}

/** A row that stands for itself on the background, [edge] pixels from the sides of the screen. */
fun View.asCard(edge: Int) {
    val start = paddingStart
    val end = paddingEnd
    setBackgroundResource(R.drawable.card_row)
    // The gap that the background leaves above and below must not take away the room at the sides.
    setPaddingRelative(start, paddingTop, end, paddingBottom)
    updateLayoutParams<ViewGroup.MarginLayoutParams> { marginStart = edge; marginEnd = edge }
}

fun RowBinding.fill(row: Row) {
    title.text = row.title
    title.maxLines = if (row.letter.isEmpty()) 2 else 1
    detail.text = row.detail
    detail.isVisible = row.detail.isNotEmpty()
    detail.maxLines = if (row.letter.isEmpty()) 6 else 1
    along.isVisible = row.percent != null
    row.percent?.let { along.background.level = it * 100 }
    tile.isVisible = row.icon != 0 || row.letter.isNotEmpty() || row.hasPicture
    icon.isVisible = row.icon != 0 && row.picture == null
    if (row.icon != 0) icon.setImageResource(row.icon)
    letter.isVisible = row.letter.isNotEmpty()
    letter.text = row.letter
    val density = root.resources.displayMetrics.density
    tile.updateLayoutParams {
        width = ((if (row.hasPicture) 72 else 42) * density).toInt()
        height = ((if (row.hasPicture) 48 else 42) * density).toInt()
    }
    // A row is filled in again for another file, and a picture that arrives late belongs to the one before.
    still.tag = row.thumbnail
    val picture = row.picture ?: row.thumbnail?.let { place -> FileStills.of(place) { if (still.tag == place) { still.setImageBitmap(it); still.isVisible = true; icon.isVisible = false } } }
    still.isVisible = picture != null
    still.setImageBitmap(picture)
    if (picture != null) icon.isVisible = false
    tile.clipToOutline = row.hasPicture
    tile.setBackgroundResource(if (row.hasPicture) R.drawable.picture_small else R.drawable.tile)
    tile.isActivated = row.isChosen
    icon.isActivated = row.isChosen
    letter.isActivated = row.isChosen
    val hasAction = row.action != 0
    // Colour alone would not show everyone which choice is in use, so it also gets a check mark.
    action.isVisible = hasAction || row.isChosen || row.isTicked != null
    action.setImageResource(if (hasAction) row.action else if (row.isTicked == false) 0 else R.drawable.ic_check)
    // The same mark as a picked video has.
    row.isTicked?.let { action.setBackgroundResource(if (it) R.drawable.round_picked else R.drawable.round_unpicked) }
    action.isActivated = row.isChosen && !hasAction
    action.imageTintList = ColorStateList.valueOf(root.context.getColor(if (hasAction) R.color.soft else R.color.on_accent))
    action.contentDescription = row.actionLabel
    action.importantForAccessibility = if (hasAction) View.IMPORTANT_FOR_ACCESSIBILITY_YES else View.IMPORTANT_FOR_ACCESSIBILITY_NO
    action.setOnClickListener { row.onAction() }
    action.isClickable = hasAction
    extra.isVisible = row.second != 0
    if (row.second != 0) extra.setImageResource(row.second)
    extra.contentDescription = row.secondLabel
    extra.setOnClickListener { row.onSecond() }
    toggle.isVisible = row.isOn != null
    toggle.isChecked = row.isOn == true
    // A screen reader reads the row as one thing, and this with it.
    ViewCompat.setStateDescription(root, row.isOn?.let { if (it) "On" else "Off" } ?: row.isTicked?.let { if (it) "Checked" else "Not checked" })
    root.isSelected = row.isChosen
    root.setOnClickListener(row.onClick?.let { click -> View.OnClickListener { click() } })
    root.isClickable = row.onClick != null
    root.setOnLongClickListener(row.onHold?.let { hold -> View.OnLongClickListener { hold(); true } })
    root.isLongClickable = row.onHold != null
}

/** In a grid with a distance to the edge, a line of text reaches over the full width and keeps its own distance. */
fun View.fullWidth(grid: View) = updateLayoutParams<ViewGroup.MarginLayoutParams> { marginStart = -grid.paddingLeft; marginEnd = -grid.paddingRight }

/** Makes the letters a little narrower where a word would not fit, on a small phone or with large text. */
fun TextView.squeezeToFit(/** How narrow the letters may get, where 1 is as they are drawn. */ least: Float = 0.9f) {
    val fit = Runnable {
        val now = textScaleX
        paint.textScaleX = 1f
        // The longest line, with any sign in the text, which does not get narrower. So a little more is taken off the letters.
        val longest = Layout.getDesiredWidth(text, paint)
        paint.textScaleX = now
        // A text that is only as wide as its words takes its room from what is around it, or it would shrink after itself.
        val around = (parent as? View)?.takeIf { layoutParams.width == ViewGroup.LayoutParams.WRAP_CONTENT }
        val room = (around?.run { width - paddingLeft - paddingRight } ?: width) - compoundPaddingLeft - compoundPaddingRight
        val scale = if (longest <= room) 1f else (room / longest * 0.96f).coerceAtLeast(least)
        if (width > 0 && kotlin.math.abs(scale - now) > 0.01f) textScaleX = scale
    }
    // Not in the middle of a layout, and only once for several changes.
    val main = Handler(Looper.getMainLooper())
    fun fitSoon() { main.removeCallbacks(fit); main.post(fit) }
    // This also runs after new words, whenever the view is as wide as they are.
    addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitSoon() }
    // Watching the words makes Android treat them as typed text, and typed text is never cut at its start, as an address has to be.
    if (ellipsize != TextUtils.TruncateAt.START) doAfterTextChanged { fitSoon() }
}

/** An address as people read it. What is not encrypted keeps its "http". */
fun shortAddress(url: String) = url.removePrefix("https://").removePrefix("www.").trimEnd('/').take(140)

/** With [fromBottom], the first row is the lowest one, next to the thumb and the text field. */
fun RecyclerView.showRows(fromBottom: Boolean = false, asCards: Boolean = false): Rows {
    layoutManager = LinearLayoutManager(context, LinearLayoutManager.VERTICAL, fromBottom)
    itemAnimator = null
    return Rows(asCards).also { adapter = it }
}

/** Slides up from the bottom, within reach of the thumb: a title, then a panel of its own or a list, or both. */
class Sheet(private val activity: Activity, title: String, note: String = "", /** Dark whatever the phone's theme, as full screen is. */ isDark: Boolean = false,
    /** A panel at the side, which leaves the video beside it in view. */ private val isSide: Boolean = false,
    /** A page of its own, over all of the screen, with a way back at the top. For what has more than a panel should hold. */ private val isWhole: Boolean = false) {
    /** What everything on this sheet is made with, so that it all has the same colours. */
    val context: Context = if (!isDark) activity else ContextThemeWrapper(activity, R.style.Theme_Visor).apply {
        // Only dark. A size of the text of 0 leaves that as the phone has it.
        applyOverrideConfiguration(Configuration().apply { fontScale = 0f; uiMode = Configuration.UI_MODE_NIGHT_YES })
    }
    val inflater: LayoutInflater = if (isDark) LayoutInflater.from(context) else activity.layoutInflater
    private val dialog = Dialog(context, if (isWhole) R.style.Theme_Visor else R.style.Theme_Visor_Sheet)
    private val view = SheetBinding.inflate(inflater)
    private val rows = view.list.showRows()
    val isOpen get() = dialog.isShowing
    private val screen = (activity as? ComponentActivity)?.lifecycle
    /** The screen may be built anew, for example when the phone turns dark in the evening. */
    private val goesWithScreen = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_DESTROY) dialog.dismiss() }
    private var closed = {}
    /** Large text on a small phone, or in a panel at the side, which is narrower than the screen. */
    private val isCramped = activity.resources.configuration.run { fontScale >= 1.3f && (isNarrow || isSide) }

    init {
        view.title.text = title
        setNote(note)
        // With large text there is no room beside the name: the word goes under it.
        if (isCramped) {
            (view.word.parent as ViewGroup).removeView(view.word)
            (view.title.parent as ViewGroup).addView(view.word, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            view.word.setPaddingRelative(0, view.word.paddingTop, view.word.paddingEnd, view.word.paddingBottom)
        }
        view.close.setOnClickListener { close() }
        dialog.setContentView(view.root)
        dialog.window?.showKeyboardFocus(if (isDark) Color.WHITE else null)
        dialog.setCanceledOnTouchOutside(true)
        dialog.window!!.run {
            setGravity(if (isSide) Gravity.END else Gravity.BOTTOM)
            val screen = activity.resources.displayMetrics
            if (isSide) {
                // Wide enough to read, and never more than half of a small screen leaves.
                val width = (screen.widthPixels * 45 / 100).coerceIn((300 * screen.density).toInt(), (400 * screen.density).toInt())
                setLayout(minOf(width, screen.widthPixels), WindowManager.LayoutParams.MATCH_PARENT)
                // The video beside it stays as bright as it was. The panel is nearly solid, so that it stays dark over a bright scene.
                setDimAmount(0f)
                view.panel.background = view.panel.background.mutate().apply { alpha = 0xF5 }
                attributes = attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
                view.panel.layoutParams = view.panel.layoutParams.apply { height = ViewGroup.LayoutParams.MATCH_PARENT }
                view.list.layoutParams = (view.list.layoutParams as LinearLayout.LayoutParams).apply { height = 0; weight = 1f }
            } else if (isWhole) {
                setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
                becomePage()
            } else setLayout(minOf(screen.widthPixels, (576 * screen.density).toInt()), WindowManager.LayoutParams.WRAP_CONTENT)
            setWindowAnimations(if (isSide) R.style.SideMotion else R.style.SheetMotion)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        // The screen keeps watch over a sheet only while it is open, or every sheet ever shown would stay in memory.
        dialog.setOnShowListener { screen?.addObserver(goesWithScreen) }
        dialog.setOnDismissListener { screen?.removeObserver(goesWithScreen); closed() }
        ViewCompat.setOnApplyWindowInsetsListener(view.root) { root, insets ->
            val edge = if (isWhole) 0 else (8 * activity.resources.displayMetrics.density).toInt()
            val taken = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            // At the side, and as a page, it also keeps clear of the camera.
            val camera = if (isSide || isWhole) insets.getInsets(WindowInsetsCompat.Type.displayCutout()) else Insets.NONE
            if (isWhole) root.setPadding(maxOf(taken.left, camera.left), maxOf(taken.top, camera.top), maxOf(taken.right, camera.right), taken.bottom)
            else root.setPadding(edge, edge + if (isSide) maxOf(taken.top, camera.top) else 0, edge + maxOf(camera.right, if (isSide) taken.right else 0), edge + taken.bottom)
            insets
        }
    }

    /** Turns the panel into a page: no card around it, a large name, and the way back where every Android page has it. */
    private fun becomePage() {
        val density = activity.resources.displayMetrics.density
        view.root.setPadding(0, 0, 0, 0)
        view.panel.background = null
        // On a wide screen the page keeps a width that can be read, in the middle.
        view.panel.layoutParams = (view.panel.layoutParams as android.widget.FrameLayout.LayoutParams).apply {
            width = if (activity.resources.configuration.screenWidthDp > 640) (640 * density).toInt() else ViewGroup.LayoutParams.MATCH_PARENT
            height = ViewGroup.LayoutParams.MATCH_PARENT
            gravity = Gravity.CENTER_HORIZONTAL
        }
        view.list.layoutParams = (view.list.layoutParams as LinearLayout.LayoutParams).apply { height = 0; weight = 1f }
        view.title.setTextAppearance(R.style.Text_Screen)
        // Heavy, as every screen's important word is.
        view.title.typeface = Typeface.create(view.title.typeface, 800, false)
        val header = view.close.parent as LinearLayout
        header.setPaddingRelative((14 * density).toInt(), (8 * density).toInt(), (14 * density).toInt(), header.paddingBottom)
        header.removeView(view.close)
        header.addView(view.close, 0, (view.close.layoutParams as LinearLayout.LayoutParams).apply { gravity = Gravity.CENTER_VERTICAL; marginEnd = (12 * density).toInt() })
        view.close.setImageResource(R.drawable.ic_back)
        view.close.setBackgroundResource(R.drawable.round_card)
        // A button of the page's own stands level with the way back.
        (view.sign.layoutParams as LinearLayout.LayoutParams).gravity = Gravity.CENTER_VERTICAL
        view.close.contentDescription = activity.getString(R.string.back)
    }

    private val withdraw = Runnable { view.removed.isVisible = false }

    /** Says what was just removed from the list, with a way back, for as long as such a message stays on a screen. */
    fun offerUndo(text: String, undo: () -> Unit) {
        view.removed.removeCallbacks(withdraw)
        view.removedText.text = text
        view.removedUndo.isVisible = true
        view.removedUndo.setOnClickListener { view.removed.removeCallbacks(withdraw); withdraw.run(); undo() }
        view.removed.isVisible = true
        val time = activity.getSystemService(AccessibilityManager::class.java).getRecommendedTimeoutMillis(7000, AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_CONTROLS)
        view.removed.postDelayed(withdraw, time.toLong())
    }

    /** Says that something was done, in the same place, where there is nothing to take back. */
    fun say(text: String) {
        view.removed.removeCallbacks(withdraw)
        view.removedText.text = text
        view.removedUndo.isVisible = false
        view.removed.isVisible = true
        val time = activity.getSystemService(AccessibilityManager::class.java).getRecommendedTimeoutMillis(3000, AccessibilityManager.FLAG_CONTENT_TEXT)
        view.removed.postDelayed(withdraw, time.toLong())
    }

    /** A picture of the page as it is now, for [done]. Null where the phone cannot give one. */
    fun picture(done: (Bitmap?) -> Unit) {
        val window = dialog.window!!
        val width = window.decorView.width
        val height = window.decorView.height
        if (width <= 0 || height <= 0) return done(null)
        val shot = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        PixelCopy.request(window, shot, { done(shot.takeIf { _ -> it == PixelCopy.SUCCESS }) }, Handler(Looper.getMainLooper()))
    }

    val scrolled get() = view.list.computeVerticalScrollOffset()

    /** Whether the page slides in and out, or is simply there and gone. */
    fun setSliding(on: Boolean) = dialog.window!!.setWindowAnimations(if (!on) 0 else if (isSide) R.style.SideMotion else R.style.SheetMotion)

    /** [done] once the page, as it is now, is on the screen. */
    fun whenDrawn(done: () -> Unit) {
        val page = dialog.window!!.decorView
        page.viewTreeObserver.registerFrameCommitCallback { page.post(done) }
        page.invalidate()
    }

    /** For a page that was built anew in other colours, right after [show]: it stands where it was scrolled to. [done] once it is drawn so. */
    fun comeBack(scrolledTo: Int, done: () -> Unit) {
        view.list.post {
            view.list.scrollBy(0, scrolledTo)
            setSliding(true)
            view.list.post { whenDrawn(done) }
        }
    }

    fun setTitle(title: String) { view.title.text = title }

    fun setNote(note: String) {
        view.note.text = note
        view.note.isVisible = note.isNotEmpty()
    }

    /** A word beside the close button, for something that is about the whole list. */
    fun setWord(word: String, onClick: () -> Unit): Sheet {
        view.word.text = word
        view.word.isVisible = word.isNotEmpty()
        view.word.setOnClickListener { onClick() }
        return this
    }

    /** A button beside the close button, such as for the settings of this list. */
    fun setSign(icon: Int, label: String, onClick: () -> Unit): Sheet {
        view.sign.isVisible = true
        view.sign.setImageResource(icon)
        view.sign.contentDescription = label
        view.sign.setOnClickListener { onClick() }
        return this
    }

    /** What is used most, in one line above the list: an icon, its name, and whether it can be used now. */
    fun setTools(vararg tools: Tool): Sheet {
        view.tools.isVisible = true
        // With large text there is no room for them side by side without breaking a word: three to a line then.
        val inLine = if (isCramped && tools.size > 3) 3 else tools.size
        if (tools.size > inLine) view.tools.orientation = LinearLayout.VERTICAL
        var line: ViewGroup = view.tools
        tools.forEachIndexed { index, tool ->
            if (tools.size > inLine && index % inLine == 0) line = LinearLayout(context).apply { isBaselineAligned = false }.also(view.tools::addView)
            ToolBinding.inflate(inflater, line, true).root.run {
                text = tool.name
                setCompoundDrawablesWithIntrinsicBounds(0, tool.icon, 0, 0)
                contentDescription = tool.name
                isEnabled = tool.isOn
                alpha = if (tool.isOn) 1f else 0.4f
                setOnClickListener { close(); tool.onClick() }
            }
        }
        // The last line keeps the same columns as the others.
        if (tools.size > inLine) repeat((inLine - tools.size % inLine) % inLine) { line.addView(Space(context), LinearLayout.LayoutParams(0, 0, 1f)) }
        // A panel at the side is low, so there they scroll away with the rows and leave them the room.
        if (isSide) { (view.tools.parent as ViewGroup).removeView(view.tools); addAbove(view.tools) }
        return this
    }

    class Tool(val name: CharSequence, val icon: Int, val isOn: Boolean = true, val onClick: () -> Unit)

    /** With [isComing], its room is there already, so that nothing moves when it arrives. */
    fun setPicture(picture: Bitmap?, isComing: Boolean = false): Sheet {
        view.frame.isVisible = picture != null || isComing
        view.picture.setImageBitmap(picture)
        view.frame.clipToOutline = true
        return this
    }

    /** Puts [content] between the title and the list. */
    fun add(content: View): Sheet { view.content.addView(content); return this }

    /** Puts [content] above the rows, where it scrolls with them. For a sheet that can be taller than the screen. */
    fun addAbove(content: View): Sheet {
        content.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        view.list.adapter = ConcatAdapter(object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = 1
            override fun onCreateViewHolder(parent: ViewGroup, type: Int) = object : RecyclerView.ViewHolder(content) {}
            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {}
        }, rows)
        return this
    }

    fun show(list: List<Row>): Sheet {
        rows.submitList(list)
        // A long list scrolls inside the sheet, so its title and close button always stay in view. A side panel has its height already.
        if (!isSide && !isWhole) view.list.post {
            val limit = (activity.resources.displayMetrics.heightPixels * 7 / 10 - view.content.height).coerceAtLeast((72 * activity.resources.displayMetrics.density).toInt())
            if (view.list.height > limit) view.list.layoutParams = view.list.layoutParams.apply { height = limit }
        }
        // Not on a screen that is being taken down, for example while it is built anew in another theme.
        if (!dialog.isShowing && !activity.isFinishing && (activity as? ComponentActivity)?.lifecycle?.currentState != Lifecycle.State.DESTROYED) {
            dialog.show()
            // A window of its own would bring the phone's bars back over the film.
            if (isSide) dialog.window!!.let { WindowInsetsControllerCompat(it, it.decorView) }.run {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.systemBars())
            }
        }
        return this
    }

    fun show(content: View, height: Int): Sheet {
        view.list.isVisible = false
        view.content.addView(content, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height))
        if (!activity.isFinishing) dialog.show()
        return this
    }

    fun onClose(action: () -> Unit): Sheet { closed = action; return this }

    /** Brings the row at [index] into view, such as the choice in use far down a long list. */
    fun reveal(index: Int) { if (index > 0) view.list.post { view.list.scrollToPosition(index) } }

    fun close() = dialog.dismiss()
}
