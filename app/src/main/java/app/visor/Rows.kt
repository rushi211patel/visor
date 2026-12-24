package app.visor

import android.app.Activity
import android.app.Dialog
import android.graphics.Bitmap
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import app.visor.databinding.HeadingBinding
import app.visor.databinding.RowBinding
import app.visor.databinding.SheetBinding
import app.visor.databinding.WelcomeBinding

/** One line of any list in the app. Every list and sheet is made of these, so they all look and behave the same. */
class Row(
    val title: String,
    val detail: String = "",
    val icon: Int = 0,
    val kind: Kind = Kind.ITEM,
    /** Marks the choice in use, for example the language that is playing. */
    val isChosen: Boolean = false,
    val action: Int = 0,
    val actionLabel: String = "",
    val onAction: () -> Unit = {},
    val onClick: (() -> Unit)? = null,
) {
    enum class Kind { ITEM, HEADING, WELCOME }
}

class Rows : ListAdapter<Row, RecyclerView.ViewHolder>(Difference) {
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
            Row.Kind.ITEM -> RowBinding.inflate(inflater, parent, false).root
            Row.Kind.HEADING -> HeadingBinding.inflate(inflater, parent, false).root
            Row.Kind.WELCOME -> WelcomeBinding.inflate(inflater, parent, false).root
        })
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val row = getItem(position)
        when (row.kind) {
            Row.Kind.HEADING -> HeadingBinding.bind(holder.itemView).root.text = row.title
            Row.Kind.WELCOME -> WelcomeBinding.bind(holder.itemView).run { title.text = row.title; detail.text = row.detail }
            Row.Kind.ITEM -> RowBinding.bind(holder.itemView).run {
                title.text = row.title
                detail.text = row.detail
                detail.isVisible = row.detail.isNotEmpty()
                tile.isVisible = row.icon != 0
                if (row.icon != 0) icon.setImageResource(row.icon)
                // The icon inside follows its tile.
                tile.isActivated = row.isChosen
                val hasAction = row.action != 0
                // Colour alone would not show everyone which choice is in use, so it also gets a check mark.
                action.isVisible = hasAction || row.isChosen
                action.setImageResource(if (hasAction) row.action else R.drawable.ic_check)
                action.contentDescription = row.actionLabel
                action.importantForAccessibility = if (hasAction) View.IMPORTANT_FOR_ACCESSIBILITY_YES else View.IMPORTANT_FOR_ACCESSIBILITY_NO
                action.setOnClickListener { row.onAction() }
                action.isClickable = hasAction
                root.minimumHeight = ((if (row.icon == 0 && row.detail.isEmpty()) 56 else 68) * root.resources.displayMetrics.density).toInt()
                root.isSelected = row.isChosen
                root.setOnClickListener(row.onClick?.let { click -> View.OnClickListener { click() } })
                root.isClickable = row.onClick != null
            }
        }
    }
}

/** With [fromBottom], the first row is the lowest one, next to the thumb and the text field. */
fun RecyclerView.showRows(fromBottom: Boolean = false): Rows {
    layoutManager = LinearLayoutManager(context, LinearLayoutManager.VERTICAL, fromBottom)
    itemAnimator = null
    return Rows().also { adapter = it }
}

/** Slides up from the bottom, within reach of the thumb: a title, then a panel of its own or a list, or both. */
class Sheet(private val activity: Activity, title: String, note: String = "") {
    private val dialog = Dialog(activity, R.style.Theme_Visor_Sheet)
    private val view = SheetBinding.inflate(activity.layoutInflater)
    private val rows = view.list.showRows()
    val isOpen get() = dialog.isShowing

    init {
        view.title.text = title
        setNote(note)
        view.close.setOnClickListener { close() }
        dialog.setContentView(view.root)
        dialog.setCanceledOnTouchOutside(true)
        dialog.window!!.run {
            setGravity(Gravity.BOTTOM)
            val screen = activity.resources.displayMetrics
            setLayout(minOf(screen.widthPixels, (576 * screen.density).toInt()), WindowManager.LayoutParams.WRAP_CONTENT)
            setWindowAnimations(R.style.SheetMotion)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        // The screen may be built anew, for example when the phone turns dark in the evening.
        (activity as? ComponentActivity)?.lifecycle?.addObserver(LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_DESTROY) dialog.dismiss() })
        ViewCompat.setOnApplyWindowInsetsListener(view.root) { root, insets ->
            val edge = (8 * activity.resources.displayMetrics.density).toInt()
            root.setPadding(edge, edge, edge, edge + insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()).bottom)
            insets
        }
    }

    fun setNote(note: String) {
        view.note.text = note
        view.note.isVisible = note.isNotEmpty()
    }

    fun setPicture(picture: Bitmap?): Sheet {
        view.frame.isVisible = picture != null
        view.picture.setImageBitmap(picture)
        view.frame.clipToOutline = true
        return this
    }

    /** Puts [content] between the title and the list. */
    fun add(content: View): Sheet { view.content.addView(content); return this }

    fun show(list: List<Row>): Sheet {
        rows.submitList(list)
        // A long list scrolls inside the sheet, so its title and close button always stay in view.
        view.list.post {
            val limit = (activity.resources.displayMetrics.heightPixels * 7 / 10 - view.content.height).coerceAtLeast((72 * activity.resources.displayMetrics.density).toInt())
            if (view.list.height > limit) view.list.layoutParams = view.list.layoutParams.apply { height = limit }
        }
        if (!dialog.isShowing && !activity.isFinishing) dialog.show()
        return this
    }

    fun show(content: View, height: Int): Sheet {
        view.list.isVisible = false
        view.content.addView(content, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height))
        if (!activity.isFinishing) dialog.show()
        return this
    }

    fun onClose(action: () -> Unit): Sheet { dialog.setOnDismissListener { action() }; return this }

    fun close() = dialog.dismiss()
}
