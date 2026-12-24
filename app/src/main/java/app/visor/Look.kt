package app.visor

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.text.style.TypefaceSpan
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.withStyledAttributes
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.scale
import androidx.core.text.buildSpannedString
import androidx.core.text.inSpans

/** A small phone, or large text: there is room for less on one line. */
val Configuration.isNarrow get() = screenWidthDp / fontScale < 330

/** A short phone, or large text: there is room for less from top to bottom. */
val Configuration.isShort get() = screenHeightDp / fontScale < 720

/** A headline with its important words heavy: "What shall we" light, "watch today?" heavy. */
fun Context.headline(light: String, heavy: String, between: String = " "): CharSequence = buildSpannedString {
    if (light.isNotEmpty()) append(light).append(between)
    inSpans(TypefaceSpan(resources.getFont(R.font.urbanist_extrabold))) { append(heavy) }
}

/** The colour that stands for a website, in its round tile and on a card without a picture. */
object SiteColour {
    private val known = mapOf("mxplayer.in" to 0xFF1668F5, "youtube.com" to 0xFFD91F26, "archive.org" to 0xFF565D75, "nasa.gov" to 0xFF0B3D91)
    /** White words can be read on each of them. */
    private val others = longArrayOf(0xFF7A3FD1, 0xFF0F7B5F, 0xFFB4451B, 0xFF9B1B6B, 0xFF006A8E, 0xFF1668F5, 0xFF565D75, 0xFF0B3D91)

    /** The same website always gets the same one. */
    fun of(url: String): Int {
        val site = Network.site(Uri.parse(url).host.orEmpty())
        return (known[site] ?: others[(site.hashCode() and Int.MAX_VALUE) % others.size]).toInt()
    }

    fun circle(context: Context, colour: Int) = RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(colour) }, null)

    /** A card in the colour of the website, a little darker towards the lower edge, where the name stands. */
    fun card(context: Context, colour: Int) = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(colour, ColorUtils.blendARGB(colour, 0xFF000000.toInt(), 0.55f))).apply {
        cornerRadius = context.resources.getDimension(R.dimen.radius_xl)
    }
}

/** A word below an icon, with a circle behind the icon: the places in the bar at the bottom, and the tiles of a menu. */
class DotLabel @JvmOverloads constructor(context: Context, attributes: AttributeSet? = null) : TextView(context, attributes) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var colours = ColorStateList.valueOf(0)
    private var radius = 0f
    private var isHeavy = false

    init {
        context.withStyledAttributes(attributes, R.styleable.DotLabel) {
            getColorStateList(R.styleable.DotLabel_dotColor)?.let { colours = it }
            radius = getDimension(R.styleable.DotLabel_dotSize, 0f) / 2
            isHeavy = getBoolean(R.styleable.DotLabel_heavyWhenActivated, false)
        }
    }

    override fun setActivated(activated: Boolean) {
        super.setActivated(activated)
        if (isHeavy) typeface = resources.getFont(if (activated) R.font.urbanist_extrabold else R.font.urbanist_semibold)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        compoundDrawables[1]?.let { icon ->
            paint.color = colours.getColorForState(drawableState, colours.defaultColor)
            if (paint.color != 0) canvas.drawCircle(scrollX + width / 2f, scrollY + paddingTop + icon.bounds.height() / 2f, radius, paint)
        }
        super.onDraw(canvas)
    }
}

/** Rounds the corners of the film below it by painting them in the colour around. A video cannot be cut to shape itself. */
class Corners @JvmOverloads constructor(context: Context, attributes: AttributeSet? = null) : View(context, attributes) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.background) }
    private val path = Path()

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        val radius = resources.getDimension(R.dimen.radius_l)
        // A rounded hole in a rectangle: what stays are the four corners.
        path.rewind()
        path.fillType = Path.FillType.EVEN_ODD
        path.addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
        path.addRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, Path.Direction.CW)
    }

    override fun onDraw(canvas: Canvas) = canvas.drawPath(path, paint)
}

/**
 * The room around a film, in the colours of its picture, dimmed so that the film stands out from it.
 * Without a picture, a soft light in Visor's own colour.
 */
fun ImageView.showAmbient(picture: Bitmap?) {
    // So small that, stretched over the room, nothing but the colours is left of it, each on its own side.
    setImageBitmap(picture?.scale(4, 4))
    setBackgroundResource(if (picture == null) R.drawable.header_glow else 0)
    alpha = if (picture == null) 1f else 0.55f
}

/** Where not all of it fits, what was at the bottom stays in view: the rows nearest to the thumb. */
fun ScrollView.stayAtEnd() = addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> scrollTo(0, getChildAt(0).height) }

/**
 * The upright player. Everything below the film keeps its height and its place, and the film takes the room that is left,
 * whatever shape it has. Where that would leave the film too little, such as a small phone with large text, all of it scrolls.
 */
class PlayerColumn(context: Context, attributes: AttributeSet?) : ScrollView(context, attributes) {
    private val column get() = getChildAt(0) as ViewGroup
    private val film get() = column.getChildAt(0)

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val width = MeasureSpec.getSize(widthSpec) - paddingLeft - paddingRight
        var below = 0
        for (index in 1 until column.childCount) {
            val part = column.getChildAt(index)
            if (part.visibility == GONE) continue
            measureChildWithMargins(part, widthSpec, 0, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), 0)
            below += part.measuredHeight + (part.layoutParams as ViewGroup.MarginLayoutParams).run { topMargin + bottomMargin }
        }
        val edges = film.layoutParams as ViewGroup.MarginLayoutParams
        val room = MeasureSpec.getSize(heightSpec) - paddingTop - paddingBottom - below - edges.topMargin - edges.bottomMargin
        edges.height = maxOf((width * 0.45f).toInt(), room)
        super.onMeasure(widthSpec, heightSpec)
    }

    /** A slide on the film sets brightness, volume or the place in it, so it never scrolls the screen. */
    override fun onInterceptTouchEvent(event: MotionEvent) = event.y > film.bottom - scrollY && super.onInterceptTouchEvent(event)
}
