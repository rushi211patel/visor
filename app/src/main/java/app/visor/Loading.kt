package app.visor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View

/** Waiting for the film: a white ring, and only for a wait that is long enough to be noticed, so that a quick skip stays clean. */
class Loading @JvmOverloads constructor(context: Context, attributes: AttributeSet? = null) : View(context, attributes) {
    private val ring = Ring(context.getColor(R.color.white), 3f * resources.displayMetrics.density, 0).also { it.callback = this }
    private val backing = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.scrim_strong) }
    private var since = 0L

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) since = SystemClock.uptimeMillis()
    }

    override fun verifyDrawable(who: Drawable) = who === ring || super.verifyDrawable(who)

    override fun onDraw(canvas: Canvas) {
        val wait = since + PATIENCE - SystemClock.uptimeMillis()
        if (wait > 0) return postInvalidateDelayed(wait)
        // A dark disc under the ring, which a white picture would otherwise swallow.
        canvas.drawCircle(width / 2f, height / 2f, width / 2f, backing)
        val room = (6 * resources.displayMetrics.density).toInt()
        ring.setBounds(room, room, width - room, height - room)
        ring.draw(canvas)
    }

    private companion object { const val PATIENCE = 500L }
}
