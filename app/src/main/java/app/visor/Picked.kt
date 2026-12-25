package app.visor

import android.content.res.ColorStateList
import android.view.View
import android.widget.ImageButton

/** What is picked in a list, for doing one thing with many. Picking starts with a hold and ends when the last one is let go. */
class Picked(private val changed: () -> Unit) {
    private val ids = LinkedHashSet<String>()
    val size get() = ids.size
    val isOn get() = ids.isNotEmpty()
    operator fun contains(id: String) = id in ids
    fun toggle(id: String) { if (!ids.remove(id)) ids += id; changed() }
    fun set(all: Collection<String>) { ids.clear(); ids += all; changed() }
    fun clear() { if (isOn) set(emptyList()) }
    /** What is no longer there cannot stay picked. */
    fun keepOnly(there: Set<String>) { if (ids.retainAll(there)) changed() }
}

/** "1 video", "3 videos". */
fun videosWord(count: Int) = if (count == 1) "1 video" else "$count videos"

/** The end of a video's row: its menu, or while picking a ring that is filled for the ones picked. The row itself says which are. */
fun ImageButton.showPick(card: View, isPicking: Boolean, isPicked: Boolean) {
    setImageResource(if (!isPicking) R.drawable.ic_menu else if (isPicked) R.drawable.ic_check else 0)
    setBackgroundResource(if (!isPicking) R.drawable.round_well_inset else if (isPicked) R.drawable.round_picked else R.drawable.round_ring)
    imageTintList = ColorStateList.valueOf(context.getColor(if (isPicking && isPicked) R.color.on_accent else R.color.soft))
    isClickable = !isPicking
    isFocusable = !isPicking
    importantForAccessibility = if (isPicking) View.IMPORTANT_FOR_ACCESSIBILITY_NO else View.IMPORTANT_FOR_ACCESSIBILITY_YES
    card.isSelected = isPicked
    card.foreground = if (isPicked) context.getDrawable(R.drawable.card_picked) else null
}
