package app.visor

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable

/** The sign of a skip is how far it goes, "−10" or "+10", the same words that a double tap answers with. */
fun skipSign(context: Context, seconds: Int, isAhead: Boolean): Drawable = SkipSign(context, "${if (isAhead) "+" else "−"}$seconds")

private class SkipSign(private val context: Context, private val words: String) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = context.resources.getFont(R.font.urbanist_extrabold)
        fontFeatureSettings = "tnum"
    }

    override fun draw(canvas: Canvas) {
        paint.textSize = bounds.height() * 0.62f
        canvas.drawText(words, bounds.exactCenterX(), bounds.exactCenterY() - (paint.ascent() + paint.descent()) / 2, paint)
    }

    override fun setTintList(tint: ColorStateList?) {
        paint.color = tint?.getColorForState(state, tint.defaultColor) ?: Color.WHITE
        invalidateSelf()
    }

    private val size get() = (24 * context.resources.displayMetrics.density).toInt()
    override fun getIntrinsicWidth() = size
    override fun getIntrinsicHeight() = size
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter }
    @Deprecated("Still asked for by older parts of Android") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
