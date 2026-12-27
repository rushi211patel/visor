package app.visor

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable

/** The sign of a skip with the seconds that it goes in its ring. Ten has a sign of its own, [R.drawable.ic_replay] and [R.drawable.ic_ahead]. */
fun skipSign(context: Context, seconds: Int, isAhead: Boolean): Drawable =
    if (seconds == 10) context.getDrawable(if (isAhead) R.drawable.ic_ahead else R.drawable.ic_replay)!! else SkipSign(context, seconds, isAhead)

private class SkipSign(context: Context, private val seconds: Int, isAhead: Boolean) : Drawable() {
    private val ring = context.getDrawable(if (isAhead) R.drawable.ic_skip_ahead else R.drawable.ic_skip_back)!!.mutate()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = context.resources.getFont(R.font.urbanist_extrabold)
    }

    override fun draw(canvas: Canvas) {
        ring.bounds = bounds
        ring.draw(canvas)
        // The ring's middle sits a little below the middle of the sign, as the arrow takes the top.
        paint.textSize = bounds.height() * 0.3f
        canvas.drawText("$seconds", bounds.exactCenterX(), bounds.top + bounds.height() * 0.65f, paint)
    }

    override fun setTintList(tint: ColorStateList?) {
        ring.setTintList(tint)
        paint.color = tint?.getColorForState(state, tint.defaultColor) ?: Color.WHITE
        invalidateSelf()
    }

    override fun getIntrinsicWidth() = ring.intrinsicWidth
    override fun getIntrinsicHeight() = ring.intrinsicHeight
    override fun setAlpha(alpha: Int) { ring.alpha = alpha; paint.alpha = alpha }
    override fun setColorFilter(filter: ColorFilter?) { ring.colorFilter = filter; paint.colorFilter = filter }
    @Deprecated("Still asked for by older parts of Android") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
