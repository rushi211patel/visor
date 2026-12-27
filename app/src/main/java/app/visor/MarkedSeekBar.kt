package app.visor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.widget.SeekBar
import kotlin.math.abs

/** The bar of the video, upright and over the film, which also shows where its chapters begin and where the user put bookmarks. */
class MarkedSeekBar @JvmOverloads constructor(context: Context, attributes: AttributeSet? = null) : SeekBar(context, attributes) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    var chapters = emptyList<Long>()
        private set
    var bookmarks = emptyList<Long>()
        private set

    fun mark(chapters: List<Long>, bookmarks: List<Long>) {
        if (chapters == this.chapters && bookmarks == this.bookmarks) return
        this.chapters = chapters
        this.bookmarks = bookmarks
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (max <= 0) return
        val dp = resources.displayMetrics.density
        val width = (width - paddingLeft - paddingRight).toFloat()
        val middle = paddingTop + (height - paddingTop - paddingBottom) / 2f
        val knob = paddingLeft + width * progress / max
        val half = (maxHeight.coerceAtMost(height)) / 2f
        // A gap in the bar where the next chapter begins. Not across the knob.
        paint.color = context.getColor(R.color.background)
        chapters.filter { it in 1 until max }.forEach {
            val x = paddingLeft + width * it / max
            if (abs(x - knob) > 8 * dp) canvas.drawRect(x - dp, middle - half, x + dp, middle + half, paint)
        }
        // A dot above the bar for each bookmark.
        paint.color = context.getColor(R.color.text)
        bookmarks.filter { it in 0..max }.forEach { canvas.drawCircle(paddingLeft + width * it / max, middle - 11 * dp, 3 * dp, paint) }
    }
}
