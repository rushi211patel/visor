package app.visor

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.SystemClock

/**
 * The one sign for a wait whose length nobody knows: a fine arc that turns on a faint circle. With animations turned off
 * on the phone it stands still. It only draws again while it is on the screen. [size] and [stroke] are in pixels.
 */
class Ring(private val color: Int, private val stroke: Float, private val size: Int) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = stroke
        strokeCap = Paint.Cap.ROUND
        color = this@Ring.color
    }
    private val circle = RectF()
    private val next = Runnable { invalidateSelf() }

    override fun getIntrinsicWidth() = size
    override fun getIntrinsicHeight() = size

    override fun draw(canvas: Canvas) {
        circle.set(bounds)
        circle.inset(stroke / 2, stroke / 2)
        val moves = ValueAnimator.areAnimatorsEnabled()
        val strength = color ushr 24
        paint.alpha = strength / 5
        canvas.drawOval(circle, paint)
        paint.alpha = strength
        val turn = if (moves) (SystemClock.uptimeMillis() % TURN) * 360f / TURN else 0f
        canvas.drawArc(circle, turn - 90, ARC, false, paint)
        unscheduleSelf(next)
        if (moves) scheduleSelf(next, SystemClock.uptimeMillis() + 16)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(filter: ColorFilter?) {}
    @Deprecated("Android asks for it") override fun getOpacity() = PixelFormat.TRANSLUCENT

    private companion object {
        const val TURN = 900L
        const val ARC = 100f
    }
}
