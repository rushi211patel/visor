package app.visor

import android.annotation.SuppressLint
import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.PanZoomController

/**
 * The page, with "pull down to load it again". It listens only where the page itself says that a pull would lead nowhere: at its
 * top, with nothing on the page that scrolls or takes the finger. So a map, a list in the page or a page with its own pull keeps it.
 */
class PageView @JvmOverloads constructor(context: Context, attributes: AttributeSet? = null) : GeckoView(context, attributes) {
    /** How far the finger has pulled, where 1 is far enough. 0 when the pull is over. */
    var onPull: (Float) -> Unit = {}
    var onReload: () -> Unit = {}
    private var mayPull = false
    private var startX = 0f
    private var startY = 0f
    private var pulled = 0f
    private var touch = 0

    // A screen reader reloads with the button in the menu.
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val far = 110 * resources.displayMetrics.density
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.x
                startY = event.y
                pulled = 0f
                mayPull = false
                val mine = ++touch
                requestFocus()
                // What the page does with this finger is known a moment later.
                onTouchEventForDetailResult(event).accept { detail ->
                    if (mine == touch && detail != null) mayPull = detail.handledResult() != PanZoomController.INPUT_RESULT_HANDLED_CONTENT &&
                        detail.scrollableDirections() and PanZoomController.SCROLLABLE_FLAG_TOP == 0 &&
                        detail.overscrollDirections() and PanZoomController.OVERSCROLL_FLAG_VERTICAL != 0
                }
                return true
            }
            // Two fingers make the page larger or smaller.
            MotionEvent.ACTION_POINTER_DOWN -> end()
            MotionEvent.ACTION_MOVE -> if (mayPull) {
                val down = event.y - startY
                if (down > 0 && down > 2 * kotlin.math.abs(event.x - startX) || pulled > 0) {
                    pulled = (down / far).coerceIn(0f, 1.3f)
                    onPull(pulled)
                }
            }
            MotionEvent.ACTION_UP -> {
                if (pulled >= 1f) onReload()
                end()
            }
            MotionEvent.ACTION_CANCEL -> end()
        }
        return super.onTouchEvent(event)
    }

    private fun end() {
        touch++
        mayPull = false
        if (pulled > 0) onPull(0f)
        pulled = 0f
    }
}
