package app.visor

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.PathParser
import androidx.core.graphics.drawable.toBitmap
import androidx.core.graphics.withSave

/** The start screen's picture, seen through a helmet's visor, with the play button set into its lower edge. All of it is one large button. */
class VisorView @JvmOverloads constructor(context: Context, attributes: AttributeSet? = null) : View(context, attributes) {
    private companion object {
        // Drawn on a grid of this size and scaled to the phone.
        const val WIDTH = 390f
        const val HEIGHT = 250f
        const val LEFT = 8f
        const val TOP = 4f
        const val LENS_WIDTH = 374f
        const val LENS_HEIGHT = 212f
        const val LENS = "M0 62C0 30 18 15 54 11C140 1 234 1 320 11C356 15 374 30 374 62C374 126 354 176 322 194C304 206 276 212 246 212C235 212 227.6 208 226.2 200A40 40 0 0 0 147.8 200C146.4 208 139 212 128 212C98 212 70 206 52 194C20 176 0 126 0 62Z"
        const val SHINE = "M300 0H330L268 212H238ZM341 0H354L292 212H279Z"
        const val BUTTON_X = 195f
        const val BUTTON_Y = 212f
    }

    private val lens = PathParser.createPathFromPathData(LENS)!!
    private val shine = PathParser.createPathFromPathData(SHINE)!!
    private val picturePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val shinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x26FFFFFF }
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.ink); style = Paint.Style.STROKE; strokeWidth = 5f }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f; strokeCap = Paint.Cap.ROUND }
    private val button = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.action) }
    private val isLight = resources.getBoolean(R.bool.is_light)
    private var picture: Bitmap? = null
    private var sign = context.getDrawable(R.drawable.ic_play)!!.mutate()
    private var watched = 0f
    /** 1 at rest, a little less under the finger. */
    private var size = 1f

    init { isClickable = true; isFocusable = true }

    /** Without a [film] picture it shows a quiet scene. [watched] runs from 0 to 1. */
    fun show(film: Bitmap?, watched: Float, icon: Int) {
        this.watched = watched
        sign = context.getDrawable(icon)!!.mutate().apply { setTint(context.getColor(R.color.ink)) }
        val next = film ?: scene
        if (next !== picture) {
            picture = next
            val scale = maxOf(LENS_WIDTH / next.width, LENS_HEIGHT / next.height)
            picturePaint.shader = BitmapShader(next, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(Matrix().apply { setScale(scale, scale); postTranslate((LENS_WIDTH - next.width * scale) / 2, (LENS_HEIGHT - next.height * scale) / 2) })
            }
        }
        invalidate()
    }

    private val scene by lazy { context.getDrawable(R.drawable.scene)!!.toBitmap(748, 700) }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val width = minOf(MeasureSpec.getSize(widthSpec), (440 * resources.displayMetrics.density).toInt())
        setMeasuredDimension(width, (width * HEIGHT / WIDTH).toInt())
    }

    override fun onDraw(canvas: Canvas) = canvas.withSave {
        scale(width / WIDTH, width / WIDTH)
        withSave {
            translate(LEFT, TOP)
            if (isLight) drawPath(lens, rim)
            drawPath(lens, picturePaint)
            clipPath(lens)
            drawPath(shine, shinePaint)
        }
        translate(BUTTON_X, BUTTON_Y)
        scale(size, size)
        ring.color = context.getColor(R.color.line)
        drawCircle(0f, 0f, 33.5f, ring)
        ring.color = context.getColor(R.color.strong)
        if (watched > 0) drawArc(-33.5f, -33.5f, 33.5f, 33.5f, -90f, 360 * watched, false, ring)
        drawCircle(0f, 0f, 28.5f, button)
        sign.setBounds(-14, -14, 14, 14)
        sign.draw(this)
    }

    override fun setPressed(pressed: Boolean) {
        if (pressed != isPressed) ValueAnimator.ofFloat(size, if (pressed) 0.92f else 1f).apply { duration = 120; addUpdateListener { size = it.animatedValue as Float; invalidate() } }.start()
        super.setPressed(pressed)
    }
}
