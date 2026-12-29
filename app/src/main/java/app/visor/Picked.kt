package app.visor

import android.animation.ValueAnimator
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

/** The end of a video's row: its menu, or while picking a disc that is ticked for the ones picked. A picked row is tinted, and its picture steps back. */
fun ImageButton.showPick(card: View, isPicking: Boolean, isPicked: Boolean) {
    setImageResource(if (!isPicking) R.drawable.ic_more else if (isPicked) R.drawable.ic_check else 0)
    // In the grid the button lies on the picture, so it is a little disc of its own there.
    val rest = if (card.findViewById<View>(R.id.frame) is WideFrame) R.drawable.round_over else R.drawable.round_well_inset
    setBackgroundResource(if (!isPicking) rest else if (isPicked) R.drawable.round_picked else R.drawable.round_unpicked)
    imageTintList = ColorStateList.valueOf(context.getColor(if (isPicking && isPicked) R.color.on_accent else R.color.soft))
    isClickable = !isPicking
    isFocusable = !isPicking
    importantForAccessibility = if (isPicking) View.IMPORTANT_FOR_ACCESSIBILITY_NO else View.IMPORTANT_FOR_ACCESSIBILITY_YES
    card.isSelected = isPicked
    card.setBackgroundResource(if (isPicked) R.drawable.card_picked else R.drawable.card)
    val picture = card.findViewById<View>(R.id.frame)
    val size = if (isPicked) 0.86f else 1f
    // Rows are filled again every second while something saves, which must not cut the movement short.
    if (picture.tag == size) return
    // Only a change in front of the user's eyes moves. A row that comes onto the screen is simply so.
    val isSeen = picture.tag != null && card.isAttachedToWindow && ValueAnimator.areAnimatorsEnabled()
    picture.tag = size
    picture.animate().cancel()
    if (isSeen) picture.animate().scaleX(size).scaleY(size).setDuration(160)
    else { picture.scaleX = size; picture.scaleY = size }
}
