package app.visor

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin

/** Waiting for the film: three orange drops that rise one after the other. They only draw while they are on the screen. */
class Loading @JvmOverloads constructor(context: Context, attributes: AttributeSet? = null) : View(context, attributes) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.accent) }

    override fun onDraw(canvas: Canvas) {
        val dot = width / 9f
        val moves = ValueAnimator.areAnimatorsEnabled()
        val turn = (SystemClock.uptimeMillis() % TURN) / TURN.toFloat()
        for (index in 0..2) {
            val rise = if (moves) max(0f, sin((turn - index * 0.16f) * 2 * PI.toFloat())) else 0f
            canvas.drawCircle(width / 2f + (index - 1) * dot * 3, height / 2f + dot * (0.8f - 1.8f * rise), dot, paint)
        }
        if (moves) postInvalidateOnAnimation()
    }

    private companion object { const val TURN = 1100L }
}
