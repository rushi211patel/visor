package app.visor

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.TextView
import kotlin.math.PI
import kotlin.math.sin

/**
 * What a double tap answers with, on the side that was tapped: a curved shade that rises out of the edge, three small
 * arrows that light up one after another the way the film goes, and how far it has jumped as its text. A further tap
 * runs the arrows anew and lifts the number a little, while the shade stays still.
 * With animations turned off on the phone, the shade, the arrows and the words simply stand.
 */
class SkipFeedback @JvmOverloads constructor(context: Context, attributes: AttributeSet? = null) : TextView(context, attributes) {
    private val dp = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shape = Path()
    private var isAhead = true
    private val arrow = Path()
    /** How far the run of the latest tap has gone, from 0 to 1. */
    private var run = 1f
    private val runs = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 520
        interpolator = LinearInterpolator()
        addUpdateListener { run = it.animatedValue as Float; invalidate() }
    }
    private val leave = Runnable {
        animate().alpha(0f).setDuration(240).withEndAction { visibility = GONE }
    }

    init {
        // The room above the words is the arrows'.
        setPadding(0, (ARROWS_ROOM * dp).toInt(), 0, 0)
        // Softened corners.
        paint.strokeJoin = Paint.Join.ROUND
        paint.strokeWidth = 2.5f * dp
    }

    fun show(ahead: Boolean, words: CharSequence) {
        removeCallbacks(leave)
        animate().cancel()
        isAhead = ahead
        text = words
        if (visibility != VISIBLE) { alpha = 0f; visibility = VISIBLE }
        animate().alpha(1f).setDuration(120).setInterpolator(DecelerateInterpolator()).withEndAction(null)
        runs.cancel()
        run = 1f
        if (ValueAnimator.areAnimatorsEnabled()) { run = 0f; runs.start() }
        postDelayed(leave, 750)
        invalidate()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(leave)
        runs.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        // A large circle whose edge is all that shows: flat enough to feel calm, curved enough to point inwards.
        shape.rewind()
        shape.addOval(if (isAhead) RectF(0f, -h * 0.25f, w * 2.6f, h * 1.25f) else RectF(-w * 1.6f, -h * 0.25f, w, h * 1.25f), Path.Direction.CW)
        val outer = if (isAhead) w else 0f
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(outer, 0f, w - outer, 0f, context.getColor(R.color.scrim), 0x99101013.toInt(), Shader.TileMode.CLAMP)
        canvas.drawPath(shape, paint)
        paint.shader = null

        // Out and back at the start of the run.
        val bounce = 1f + 0.08f * sin(PI.toFloat() * (run / 0.4f).coerceAtMost(1f))
        canvas.save()
        canvas.scale(bounce, bounce, w / 2, h / 2)
        super.onDraw(canvas)
        canvas.restore()
        drawArrows(canvas, w / 2, (h + paddingTop - (layout?.height ?: 0)) / 2f - 13 * dp)
    }

    /** Three in a row, each at its brightest a moment after the one behind it. */
    private fun drawArrows(canvas: Canvas, centre: Float, middle: Float) {
        val way = if (isAhead) 1f else -1f
        val half = 6 * dp
        val length = 9 * dp
        paint.style = Paint.Style.FILL_AND_STROKE
        for (place in 0..2) {
            val lit = if (run < 1f) sin(PI.toFloat() * ((run - place * 0.18f) / 0.64f).coerceIn(0f, 1f)) else 0.6f
            paint.color = 0xFFFFFF or ((90 + 165 * lit).toInt() shl 24)
            val back = centre + way * ((place - 1) * 15 * dp - length / 2)
            arrow.rewind()
            arrow.moveTo(back, middle - half)
            arrow.lineTo(back + way * length, middle)
            arrow.lineTo(back, middle + half)
            arrow.close()
            canvas.drawPath(arrow, paint)
        }
    }

    private companion object { const val ARROWS_ROOM = 26 }
}
