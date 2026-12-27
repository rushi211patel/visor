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
import android.os.Build
import android.os.SystemClock
import android.view.HapticFeedbackConstants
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
 * One look for how far saving is: the card's Save button fills from the start, a ring closes round the player's, and a
 * tick draws itself when the video is there.
 *
 * [label] is the button's words with their sign, or null where [button] is a sign alone. While it saves, only the number
 * is written: the fill says the rest. A screen reader hears [spoken].
 */
/** On the card of a live stream: "Record", and while it records, the way to stop with the time so far. */
fun showRecording(button: View, label: TextView, video: Video) {
    val now = Recording.now.takeIf { Recording.isRecording(video) }
    val time = now?.let { Util.getStringForTime(StringBuilder(), Formatter(), it.seconds * 1000) }
    val words = when { now == null -> button.context.getString(R.string.record); now.isStopped -> button.context.getString(R.string.save_starting); else -> button.context.getString(R.string.stop_at, time) }
    button.background.level = 0
    val spoken = if (now == null) button.context.getString(R.string.record_live) else if (now.isStopped) words else button.context.getString(R.string.stop_recording, time)
    if (button.contentDescription != spoken) button.contentDescription = spoken
    if (label.text.toString() != words) label.text = words
    label.compoundDrawablePadding = (8 * label.resources.displayMetrics.density).toInt()
    val sign = if (now == null) R.drawable.ic_record else R.drawable.ic_stop
    if (button.getTag(R.id.filled) != sign) {
        button.setTag(R.id.filled, sign)
        label.setCompoundDrawablesRelativeWithIntrinsicBounds(sign, 0, 0, 0)
    }
}

/** How far a download is, or null while its size is not known: then what has arrived is told, never "0%". */
fun Download.knownPercent(): Int? = percentDownloaded.takeIf { it >= 0 }?.toInt()?.coerceAtMost(100)

/** [part] is what the button says while it saves. */
fun showSaveState(button: View, label: TextView?, fill: Int, state: Int?, isStarting: Boolean, percent: Int, words: String, spoken: String, part: String = button.context.getString(R.string.save_part, percent)) {
    val isRunning = !isStarting && (state == Download.STATE_DOWNLOADING || state == Download.STATE_RESTARTING)
    val isBusy = isStarting || isRunning
    // The player's button is a sign alone, and what is done closes round it. All there, the ring is whole and green.
    val isHoop = label == null
    val isWhole = isHoop && !isStarting && state == Download.STATE_COMPLETED
    button.filling(fill, isHoop = isHoop)?.color = button.context.getColor(if (isWhole) R.color.good_pale else fill)
    button.background.level = if (isWhole) 10_000 else if (!isStarting && (isRunning || state == Download.STATE_QUEUED || state == Download.STATE_STOPPED)) percent * 100 else 0

    val written = when { isStarting -> ""; isRunning -> part; else -> words }
    // Words and sign only when they change, which also leaves a screen reader in peace.
    if (button.contentDescription != spoken) button.contentDescription = spoken
    if (label != null && label.text.toString() != written) {
        label.text = written
        // A sign without words stands in the middle.
        label.compoundDrawablePadding = if (written.isEmpty()) 0 else (8 * label.resources.displayMetrics.density).toInt()
    }

    // While it saves, the arrow stands still: the fill is what moves. Its tag is the sign's number the other way round.
    val wasBusy = button.getTag(R.id.filled) == -R.drawable.ic_download
    val sign = when {
        isBusy -> R.drawable.ic_download
        state == Download.STATE_COMPLETED -> if (wasBusy || button.getTag(R.id.filled) == R.drawable.ic_saved) R.drawable.ic_saved else R.drawable.ic_check
        state == Download.STATE_FAILED -> R.drawable.ic_reload
        else -> R.drawable.ic_download
    }
    val key = if (isBusy) -sign else sign
    val isNew = button.getTag(R.id.filled) != key
    if (isNew) {
        button.setTag(R.id.filled, key)
        if (label != null) {
            label.setCompoundDrawablesRelativeWithIntrinsicBounds(sign, 0, 0, 0)
            // A video that is all here gets a green sign, deep or pale by what the button is made of.
            val done = sign == R.drawable.ic_check || sign == R.drawable.ic_saved
            val ink = if (!done) label.currentTextColor else label.context.getColor(if (ColorUtils.calculateLuminance(label.currentTextColor) < 0.4) R.color.good_deep else R.color.good_pale)
            label.compoundDrawableTintList = ColorStateList.valueOf(ink)
        } else (button as ImageButton).setImageResource(sign)
    }
    // Just done, in front of the user's eyes: one short tap of confirmation, also where nothing moves.
    if (isNew && sign == R.drawable.ic_saved && Build.VERSION.SDK_INT >= 30) button.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
    // Where the user has turned animations off, the signs stand still.
    if (!ValueAnimator.areAnimatorsEnabled()) return
    val drawn = (if (label != null) label.compoundDrawablesRelative[0] else (button as ImageButton).drawable) as? Animatable ?: return
    // Just done, in front of the user's eyes.
    if (isNew && sign == R.drawable.ic_saved) {
        drawn.start()
        val popped = label ?: button
        popped.scaleX = 0.85f
        popped.scaleY = 0.85f
        popped.animate().scaleX(1f).scaleY(1f).setDuration(450).setInterpolator(OvershootInterpolator(3f))
    }
}

/** The part of a view's background that fills, made ready the first time it is asked for. Not every view has one. */
internal fun View.filling(color: Int, /** How round the corners are, or null for a pill. */ corner: Float? = null, isHoop: Boolean = false): Fill? {
    val layers = background as? LayerDrawable ?: return null
    val now = layers.findDrawableByLayerId(R.id.filled) ?: return null
    if (now is Fill) return now
    return Fill(context.getColor(color), corner, isHoop, 3f * resources.displayMetrics.density).also {
        layers.mutate()
        layers.setDrawableByLayerId(R.id.filled, it)
        it.level = layers.level
    }
}

/**
 * The done part of something that is being got: a Save button, the line on the card of a video, the address of a page that
 * comes in, or, with [isHoop], a ring round a button over a film. Its level is that part, up to 10000, and it glides from
 * one number to the next. The edge is straight. It only draws again while it glides.
 */
class Fill(color: Int, private val corner: Float?, private val isHoop: Boolean = false, private val stroke: Float = 0f) : Drawable() {
    var color = color
        set(value) { if (field != value) { field = value; invalidateSelf() } }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        if (isHoop) { style = Paint.Style.STROKE; strokeWidth = stroke; strokeCap = Paint.Cap.ROUND }
    }
    private val pill = Path()
    private val part = Path()
    private val circle = RectF()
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
        circle.set(bounds)
        circle.inset(stroke / 2, stroke / 2)
        pill.rewind()
        val round = corner ?: (bounds.height() / 2f)
        pill.addRoundRect(RectF(bounds), round, round, Path.Direction.CW)
    }

    override fun draw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        val done = shown(now) / 10_000f
        paint.color = color
        if (done > 0 && isHoop) {
            val strength = paint.alpha
            paint.alpha = strength / 4
            canvas.drawOval(circle, paint)
            paint.alpha = strength
            canvas.drawArc(circle, -90f, 360 * done, false, paint)
        } else if (done > 0) {
            part.rewind()
            part.addRect(bounds.left.toFloat(), bounds.top.toFloat(), bounds.left + bounds.width() * done, bounds.bottom.toFloat(), Path.Direction.CW)
            // Cut to the pill's shape as a path, which keeps its round edge smooth.
            part.op(pill, Path.Op.INTERSECT)
            canvas.drawPath(part, paint)
        }
        unscheduleSelf(next)
        if (ValueAnimator.areAnimatorsEnabled() && now - since < GLIDE) scheduleSelf(next, now + 16)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(filter: ColorFilter?) {}
    @Deprecated("Android asks for it") override fun getOpacity() = PixelFormat.TRANSLUCENT

    private companion object {
        /** A little less than the second between two numbers. */
        const val GLIDE = 900f
    }
}
