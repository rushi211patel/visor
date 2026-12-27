package app.visor

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.TextView
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.sin

/**
 * What a double tap answers with, on the side that was tapped: a curved shade that rises out of the edge, a wave
 * that spreads from the finger, and how far it has jumped as its text, which gives a small bounce with each tap.
 * With animations turned off on the phone, the shade and the words simply stand.
 */
class SkipFeedback @JvmOverloads constructor(context: Context, attributes: AttributeSet? = null) : TextView(context, attributes) {
    private val dp = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shape = Path()
    private var isAhead = true
    private val touched = PointF()
    /** How far the wave of the latest tap has gone, from 0 to 1. */
    private var wave = 1f
    private val waves = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 600
        interpolator = LinearInterpolator()
        addUpdateListener { wave = it.animatedValue as Float; invalidate() }
    }
    private val leave = Runnable {
        animate().alpha(0f).setDuration(240).withEndAction { visibility = GONE }
    }

    /** [x] and [y] are where the finger was, within this view. Each further tap starts the wave anew. */
    fun show(ahead: Boolean, words: CharSequence, x: Float, y: Float) {
        removeCallbacks(leave)
        animate().cancel()
        isAhead = ahead
        touched.set(x, y)
        text = words
        if (visibility != VISIBLE) { alpha = 0f; visibility = VISIBLE }
        animate().alpha(1f).setDuration(120).setInterpolator(DecelerateInterpolator()).withEndAction(null)
        waves.cancel()
        wave = 1f
        if (ValueAnimator.areAnimatorsEnabled()) { wave = 0f; waves.start() }
        postDelayed(leave, 750)
        invalidate()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(leave)
        waves.cancel()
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
        paint.shader = LinearGradient(outer, 0f, w - outer, 0f, context.getColor(R.color.scrim), 0x4D101013, Shader.TileMode.CLAMP)
        canvas.drawPath(shape, paint)
        paint.shader = null

        if (wave < 1f) {
            canvas.save()
            canvas.clipPath(shape)
            val eased = 1f - (1f - wave) * (1f - wave)
            paint.color = 0xFFFFFF or ((56 * (1f - wave)).toInt() shl 24)
            canvas.drawCircle(touched.x, touched.y, 24 * dp + eased * hypot(w, h) * 0.6f, paint)
            canvas.restore()
        }

        // Out and back at the start of the wave.
        val bounce = 1f + 0.08f * sin(PI.toFloat() * (wave / 0.35f).coerceAtMost(1f))
        canvas.save()
        canvas.scale(bounce, bounce, w / 2, h / 2)
        super.onDraw(canvas)
        canvas.restore()
    }
}
