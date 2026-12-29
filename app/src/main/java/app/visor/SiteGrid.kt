package app.visor

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import app.visor.databinding.SiteBinding
import java.util.Collections
import kotlin.math.abs

/**
 * The user's websites on the start screen, with "Add site" last. A tap opens one. One that is held lifts:
 * dragged, it takes another place; let go where it was, it shows what else can be done with it.
 */
class SiteGrid(private val list: RecyclerView, private val actions: Home.Actions) {
    private val tiles = object : RecyclerView.Adapter<Tile>() {
        override fun getItemCount() = sites.size + 1
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = SiteBinding.inflate(LayoutInflater.from(parent.context), parent, false).let { view ->
            view.root.layoutParams = RecyclerView.LayoutParams(view.root.layoutParams as ViewGroup.MarginLayoutParams).apply { width = ViewGroup.LayoutParams.MATCH_PARENT }
            Tile(view)
        }
        override fun onBindViewHolder(holder: Tile, position: Int) = holder.fill(sites.getOrNull(position))
    }
    private val sites = mutableListOf<Memory.Visit>()
    private val layout = GridLayoutManager(list.context, 4)
    private var held: RecyclerView.ViewHolder? = null
    private var isMoved = false

    private val drag = ItemTouchHelper(object : ItemTouchHelper.Callback() {
        /** Holding is noticed by the tile itself, which a screen reader can ask for too. */
        override fun isLongPressDragEnabled() = false
        override fun getMovementFlags(list: RecyclerView, holder: RecyclerView.ViewHolder) =
            makeMovementFlags(if (holder.bindingAdapterPosition in sites.indices) ItemTouchHelper.UP or ItemTouchHelper.DOWN or ItemTouchHelper.START or ItemTouchHelper.END else 0, 0)
        override fun canDropOver(list: RecyclerView, current: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder) = target.bindingAdapterPosition in sites.indices
        override fun onMove(list: RecyclerView, holder: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder): Boolean {
            val from = holder.bindingAdapterPosition
            val to = target.bindingAdapterPosition
            if (from !in sites.indices || to !in sites.indices) return false
            sites.add(to, sites.removeAt(from))
            tiles.notifyItemMoved(from, to)
            return true
        }
        override fun onSwiped(holder: RecyclerView.ViewHolder, direction: Int) {}

        override fun onSelectedChanged(holder: RecyclerView.ViewHolder?, state: Int) {
            super.onSelectedChanged(holder, state)
            if (state != ItemTouchHelper.ACTION_STATE_DRAG || holder == null) return
            held = holder
            isMoved = false
            holder.itemView.animate().scaleX(LIFTED).scaleY(LIFTED)
        }

        override fun onChildDraw(canvas: android.graphics.Canvas, list: RecyclerView, holder: RecyclerView.ViewHolder, dX: Float, dY: Float, state: Int, isActive: Boolean) {
            super.onChildDraw(canvas, list, holder, dX, dY, state, isActive)
            val slop = ViewConfiguration.get(list.context).scaledTouchSlop
            if (isActive && (abs(dX) > slop || abs(dY) > slop)) isMoved = true
        }

        override fun clearView(list: RecyclerView, holder: RecyclerView.ViewHolder) {
            super.clearView(list, holder)
            holder.itemView.animate().scaleX(1f).scaleY(1f)
            if (held !== holder) return
            held = null
            val site = sites.getOrNull(holder.bindingAdapterPosition) ?: return
            if (!isMoved) actions.hold(site.title, site.url)
            else if (sites != Memory.sites) actions.arrange(sites.toList())
        }
    })

    init {
        list.layoutManager = layout
        list.adapter = tiles
        drag.attachToRecyclerView(list)
    }

    /** A website's picture may arrive while one is being dragged. The new order is saved first, and then all is drawn. */
    val isBusy get() = held != null

    @SuppressLint("NotifyDataSetChanged")
    fun show(next: List<Memory.Visit>, inLine: Int) {
        layout.spanCount = inLine
        sites.clear()
        sites.addAll(next)
        tiles.notifyDataSetChanged()
    }

    private inner class Tile(private val view: SiteBinding) : RecyclerView.ViewHolder(view.root) {
        @SuppressLint("ClickableViewAccessibility")
        fun fill(site: Memory.Visit?) {
            // What a picture changed about a tile stays with it, so none is used for another website.
            setIsRecyclable(false)
            view.name.text = site?.title ?: "Add site"
            view.name.squeezeToFit()
            if (site == null) view.tile.setBackgroundResource(R.drawable.round_card) else view.showSite(site)
            view.tile.contentDescription = view.name.text
            view.name.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            var isTouched = false
            listOf(view.tile, view.root).forEach { part ->
                part.setOnClickListener { if (site == null) actions.addSite() else actions.open(site.url) }
                if (site == null) return@forEach
                part.setOnTouchListener { _, event ->
                    isTouched = event.actionMasked != MotionEvent.ACTION_UP && event.actionMasked != MotionEvent.ACTION_CANCEL
                    false
                }
                // Without a finger on it, as from a screen reader, there is nothing to drag.
                part.setOnLongClickListener {
                    if (isTouched) drag.startDrag(this) else actions.hold(site.title, site.url)
                    true
                }
            }
            view.root.isFocusable = false
        }
    }

    private companion object {
        const val LIFTED = 1.12f
    }
}
