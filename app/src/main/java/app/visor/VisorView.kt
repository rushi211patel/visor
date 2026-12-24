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
        const val HEIGHT = 404f
        const val LEFT = 8f
        const val TOP = 6f
        const val LENS_WIDTH = 374f
        const val LENS_HEIGHT = 350f
        const val LENS = "M0 84C0 36 22 18 62 13C140 2 234 2 312 13C352 18 374 36 374 84C374 190 352 298 318 328C300 345 274 350 256 350C246 350 239.5 345 238 336A52 52 0 0 0 136 336C134.5 345 128 350 118 350C100 350 74 345 56 328C22 298 0 190 0 84Z"
        const val SHINE = "M318 0H352L250 350H216ZM364 0H374V26L280 350H262Z"
        const val BUTTON_X = 195f
        const val BUTTON_Y = 352f
    }

    private val lens = PathParser.createPathFromPathData(LENS)!!
    private val shine = PathParser.createPathFromPathData(SHINE)!!
    private val picturePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val shinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x26FFFFFF }
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.ink); style = Paint.Style.STROKE; strokeWidth = 9f }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4f; strokeCap = Paint.Cap.ROUND }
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
        val width = minOf(MeasureSpec.getSize(widthSpec), (460 * resources.displayMetrics.density).toInt())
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
        drawCircle(0f, 0f, 44f, ring)
        ring.color = context.getColor(R.color.strong)
        if (watched > 0) drawArc(-44f, -44f, 44f, 44f, -90f, 360 * watched, false, ring)
        drawCircle(0f, 0f, 38f, button)
        sign.setBounds(-19, -19, 19, 19)
        sign.draw(this)
    }

    override fun setPressed(pressed: Boolean) {
        if (pressed != isPressed) ValueAnimator.ofFloat(size, if (pressed) 0.92f else 1f).apply { duration = 120; addUpdateListener { size = it.animatedValue as Float; invalidate() } }.start()
        super.setPressed(pressed)
    }
}
