package app.visor

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import kotlin.math.abs

/** Back where it belongs, after it was pushed aside. */
fun View.settle() {
    animate().cancel()
    translationX = 0f
    translationY = 0f
    alpha = 1f
}

/**
 * Lets a message be pushed away, sideways or down. [held] while a finger is on it, so that it does not leave from under it;
 * [left] when it was let go and stays; [gone] when it was pushed away. A screen reader offers the same as "dismiss".
 */
// The listener only follows the finger. There is nothing to click.
@SuppressLint("ClickableViewAccessibility")
fun View.swipeAway(held: () -> Unit, left: () -> Unit, gone: () -> Unit) {
    ViewCompat.replaceAccessibilityAction(this, AccessibilityActionCompat.ACTION_DISMISS, null) { _, _ -> gone(); true }
    var fromX = 0f
    var fromY = 0f
    var speeds: VelocityTracker? = null
    setOnTouchListener { view, event ->
        // Measured on the screen, as the message moves under the finger.
        val moved = MotionEvent.obtain(event).apply { setLocation(event.rawX, event.rawY) }
        val x = event.rawX - fromX
        val down = (event.rawY - fromY).coerceAtLeast(0f)
        val isSideways = abs(x) >= down
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                fromX = event.rawX
                fromY = event.rawY
                speeds = VelocityTracker.obtain().apply { addMovement(moved) }
                view.animate().cancel()
                held()
            }
            MotionEvent.ACTION_MOVE -> {
                speeds?.addMovement(moved)
                view.translationX = if (isSideways) x else 0f
                view.translationY = if (isSideways) 0f else down
                view.alpha = 1f - ((if (isSideways) abs(x) / view.width else down / view.height).coerceIn(0f, 1f) * 0.7f)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                speeds?.addMovement(moved)
                speeds?.computeCurrentVelocity(1000)
                val flick = ViewConfiguration.get(context).scaledMinimumFlingVelocity * 6
                val speed = if (isSideways) speeds?.xVelocity?.times(if (x < 0) -1 else 1) else speeds?.yVelocity
                val far = if (isSideways) abs(x) > view.width / 3 else down > view.height / 2
                speeds?.recycle()
                speeds = null
                if (event.actionMasked == MotionEvent.ACTION_UP && (far || (speed ?: 0f) > flick && (abs(x) > 0 || down > 0))) gone()
                else {
                    view.animate().translationX(0f).translationY(0f).alpha(1f).setDuration(150)
                    left()
                }
            }
        }
        moved.recycle()
        true
    }
}
