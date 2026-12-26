package app.visor

import androidx.core.graphics.ColorUtils
import android.content.res.ColorStateList
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.os.SystemClock
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.ImageButton
import android.widget.TextView
import androidx.media3.common.util.Util
import java.util.Formatter
import androidx.core.graphics.withTranslation
import androidx.media3.exoplayer.offline.Download
import kotlin.math.PI
import kotlin.math.sin

/**
 * One look for how far saving is, on the card's Save button and on the player's: an arrow that keeps falling into its tray,
 * water that rises through the button, and a tick that draws itself when the video is there.
 *
 * [label] is the button's words with their sign, or null where [button] is a sign alone. While it saves, only the number
 * is written: the movement says the rest. A screen reader hears [spoken].
 */
/** On the card of a live stream: "Record", and while it records, the way to stop with the time so far. */
fun showRecording(button: View, label: TextView, video: Video) {
    val now = Recording.now.takeIf { Recording.isRecording(video) }
    val time = now?.let { Util.getStringForTime(StringBuilder(), Formatter(), it.seconds * 1000) }
    val words = when { now == null -> button.context.getString(R.string.record); now.isStopped -> button.context.getString(R.string.save_starting); else -> button.context.getString(R.string.stop_at, time) }
    button.water(R.color.white_fill)?.isMoving = false
    button.background.level = 0
    val spoken = if (now == null) button.context.getString(R.string.record_live) else if (now.isStopped) words else button.context.getString(R.string.stop_recording, time)
    if (button.contentDescription != spoken) button.contentDescription = spoken
    if (label.text.toString() != words) label.text = words
    label.compoundDrawablePadding = (8 * label.resources.displayMetrics.density).toInt()
    val sign = if (now == null) R.drawable.ic_record else R.drawable.ic_stop
    if (button.getTag(R.id.water) != sign) {
        button.setTag(R.id.water, sign)
        label.setCompoundDrawablesRelativeWithIntrinsicBounds(sign, 0, 0, 0)
    }
}

fun showSaveState(button: View, label: TextView?, fill: Int, state: Int?, isStarting: Boolean, percent: Int, words: String, spoken: String) {
    val isRunning = !isStarting && (state == Download.STATE_DOWNLOADING || state == Download.STATE_RESTARTING)
    val isBusy = isStarting || isRunning
    button.water(fill)?.isMoving = isRunning
    button.background.level = if (!isStarting && (isRunning || state == Download.STATE_QUEUED || state == Download.STATE_STOPPED)) percent * 100 else 0

    val written = when { isStarting -> ""; isRunning -> button.context.getString(R.string.save_part, percent); else -> words }
    // Words and sign only when they change, which also leaves a screen reader in peace.
    if (button.contentDescription != spoken) button.contentDescription = spoken
    if (label != null && label.text.toString() != written) {
        label.text = written
        // A sign without words stands in the middle.
        label.compoundDrawablePadding = if (written.isEmpty()) 0 else (8 * label.resources.displayMetrics.density).toInt()
    }

    val wasBusy = button.getTag(R.id.water) == R.drawable.ic_saving
    val sign = when {
        isBusy -> R.drawable.ic_saving
        state == Download.STATE_COMPLETED -> if (wasBusy || button.getTag(R.id.water) == R.drawable.ic_saved) R.drawable.ic_saved else R.drawable.ic_check
        state == Download.STATE_FAILED -> R.drawable.ic_reload
        else -> R.drawable.ic_download
    }
    val isNew = button.getTag(R.id.water) != sign
    if (isNew) {
        button.setTag(R.id.water, sign)
        if (label != null) {
            label.setCompoundDrawablesRelativeWithIntrinsicBounds(sign, 0, 0, 0)
            // A video that is all here gets a green sign, deep or pale by what the button is made of.
            val done = sign == R.drawable.ic_check || sign == R.drawable.ic_saved
            val ink = if (!done) label.currentTextColor else label.context.getColor(if (ColorUtils.calculateLuminance(label.currentTextColor) < 0.4) R.color.good_deep else R.color.good_pale)
            label.compoundDrawableTintList = ColorStateList.valueOf(ink)
        } else (button as ImageButton).setImageResource(sign)
    }
    // Where the user has turned animations off, the signs stand still.
    if (!ValueAnimator.areAnimatorsEnabled()) return
    val drawn = (if (label != null) label.compoundDrawablesRelative[0] else (button as ImageButton).drawable) as? Animatable ?: return
    if (isBusy && !drawn.isRunning) drawn.start()
    // Just done, in front of the user's eyes.
    if (isNew && sign == R.drawable.ic_saved) {
        drawn.start()
        val popped = label ?: button
        popped.scaleX = 0.85f
        popped.scaleY = 0.85f
        popped.animate().scaleX(1f).scaleY(1f).setDuration(450).setInterpolator(OvershootInterpolator(3f))
    }
}

/** The part of a button's background that fills, made into water the first time it is asked for. Not every button has one. */
internal fun View.water(fill: Int, /** How round the corners are, or null for a pill. */ corner: Float? = null, swell: Float = 3f): Water? {
    val layers = background as? LayerDrawable ?: return null
    val now = layers.findDrawableByLayerId(R.id.water) ?: return null
    if (now is Water) return now
    return Water(context.getColor(fill), swell * resources.displayMetrics.density, corner).also {
        layers.mutate()
        layers.setDrawableByLayerId(R.id.water, it)
        it.level = layers.level
    }
}

/**
 * The done part of a Save button, or of the card of what is being saved. Its level is that part, up to 10000. It glides from one number to the next,
 * and while saving goes on its edge rolls like water. It only draws again while something moves and it is on the screen.
 */
class Water(color: Int, private val swell: Float, private val corner: Float?) : Drawable() {
    var color = color
        set(value) { if (field != value) { field = value; invalidateSelf() } }
    /** A child of what this fills, which draws the same water over itself, see [Through]. */
    var over: View? = null
    /** What is paused or waiting lies still. */
    var isMoving = false
        set(value) { if (field != value) { field = value; invalidateSelf() } }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pill = Path()
    private val wave = Path()
    private var from = 0f
    private var to = 0f
    private var since = 0L
    private val next = Runnable { invalidateSelf() }

    private fun shown(now: Long) = from + (to - from) * ((now - since) / GLIDE).coerceIn(0f, 1f)

    /** Where it is heading is where it is: for what has only now come onto the screen. */
    fun jump() { from = to; invalidateSelf() }

    override fun onLevelChange(level: Int): Boolean {
        val now = SystemClock.uptimeMillis()
        // Going back is another download, or none, so nothing glides.
        from = if (level < to || !ValueAnimator.areAnimatorsEnabled()) level.toFloat() else shown(now)
        to = level.toFloat()
        since = now
        invalidateSelf()
        return true
    }

    override fun onBoundsChange(bounds: Rect) {
        pill.rewind()
        val round = corner ?: (bounds.height() / 2f)
        pill.addRoundRect(RectF(bounds), round, round, Path.Direction.CW)
    }

    override fun draw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        val edge = bounds.left + bounds.width() * shown(now) / 10_000f
        val lives = ValueAnimator.areAnimatorsEnabled()
        if (edge > bounds.left) {
            val roll = (now % ROLL) / ROLL.toFloat() * 2 * PI.toFloat()
            val sway = if (isMoving && lives) swell else 0f
            // A fainter wave a little ahead of the other gives the water its depth.
            if (sway > 0) wave(canvas, edge + sway, sway, 2 - roll, Color.alpha(color) / 2)
            wave(canvas, edge, sway, roll, Color.alpha(color))
        }
        unscheduleSelf(next)
        if (lives && (isMoving && edge > bounds.left || now - since < GLIDE)) scheduleSelf(next, now + 16)
    }

    private fun wave(canvas: Canvas, edge: Float, sway: Float, start: Float, strength: Int) {
        wave.rewind()
        wave.moveTo(bounds.left.toFloat(), bounds.top.toFloat())
        for (step in 0..STEPS) {
            val down = step / STEPS.toFloat()
            wave.lineTo(edge + sway * sin(down * 2.5f * PI.toFloat() + start), bounds.top + down * bounds.height())
        }
        wave.lineTo(bounds.left.toFloat(), bounds.bottom.toFloat())
        wave.close()
        // Cut to the pill's shape as a path, which keeps its round edge smooth.
        wave.op(pill, Path.Op.INTERSECT)
        paint.color = color
        paint.alpha = strength
        canvas.drawPath(wave, paint)
    }

    override fun invalidateSelf() {
        super.invalidateSelf()
        over?.invalidate()
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(filter: ColorFilter?) {}
    @Deprecated("Android asks for it") override fun getOpacity() = PixelFormat.TRANSLUCENT

    private companion object {
        /** A little less than the second between two numbers. */
        const val GLIDE = 900f
        const val ROLL = 1600L
        const val STEPS = 24
    }
}

/** The same water where it passes [over], a child of what it fills, such as a picture, so that nothing hides how far it got. */
class Through(private val water: Water, private val over: View) : Drawable() {
    override fun draw(canvas: Canvas) {
        canvas.withTranslation(-over.left.toFloat(), -over.top.toFloat()) { water.draw(this) }
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(filter: ColorFilter?) {}
    @Deprecated("Android asks for it") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
