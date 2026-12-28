package app.visor

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * Another theme builds the screens anew, and Android takes the old windows away before the new ones are drawn: the screen
 * would go black for a moment. So a picture of the page as it was is first put in front, on a see-through screen of its own,
 * which the change leaves alone. It fades once the new page is drawn under it.
 */
object Cover {
    var picture: Bitmap? = null
        private set
    /** How far the page was scrolled. */
    var scrolled = 0
        private set
    /** Whether the old page was light, for the signs of the bars at the top and bottom. */
    var wasLight = false
        private set
    val isOn get() = picture != null

    private val main = Handler(Looper.getMainLooper())
    // Let go of as soon as it leaves, see [gone].
    @SuppressLint("StaticFieldLeak")
    private var screen: CoverActivity? = null
    private var waiting: (() -> Unit)? = null
    private val late = Runnable { covered() }
    private val tooLong = Runnable { lift(wasLight) }

    /** Puts [shot] in front of [over], and calls [then] once it is on the screen. */
    fun show(over: Activity, shot: Bitmap, scrolledTo: Int, then: () -> Unit) {
        picture = shot
        scrolled = scrolledTo
        wasLight = over.resources.getBoolean(R.bool.is_light)
        waiting = then
        over.startActivity(Intent(over, CoverActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
        // Whatever goes wrong, the change still happens, and the picture does not stay.
        main.postDelayed(late, 500)
        main.postDelayed(tooLong, 2000)
    }

    fun shown(on: CoverActivity) { screen = on }

    /** Gone by another way, such as the back gesture: it is not held on to. */
    fun gone(on: CoverActivity) { if (screen === on) screen = null }

    /** The picture is on the screen, so what is under it may change. */
    fun covered() {
        main.removeCallbacks(late)
        val next = waiting
        waiting = null
        next?.invoke()
    }

    /** Fades the picture away. [isLight] is how the page under it looks. */
    fun lift(isLight: Boolean) {
        covered()
        main.removeCallbacks(tooLong)
        picture = null
        screen?.lift(isLight)
        screen = null
    }
}

/** The see-through screen that [Cover] puts its picture on. */
class CoverActivity : Activity() {
    private lateinit var image: ImageView

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val shot = Cover.picture ?: return finish()
        // The picture is of the whole screen, so it starts at the very top, also beside the camera.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        image = ImageView(this).apply {
            setImageBitmap(shot)
            scaleType = ImageView.ScaleType.MATRIX
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        setContentView(image)
        signs(Cover.wasLight)
        Cover.shown(this)
        image.viewTreeObserver.registerFrameCommitCallback { image.post { Cover.covered() } }
    }

    override fun onDestroy() {
        super.onDestroy()
        Cover.gone(this)
    }

    private fun signs(isLight: Boolean) = WindowInsetsControllerCompat(window, image).run {
        isAppearanceLightStatusBars = isLight
        isAppearanceLightNavigationBars = isLight
    }

    fun lift(isLight: Boolean) {
        // The signs of the bars change halfway, when what is behind them has: earlier or later they cannot be read.
        image.postDelayed({ signs(isLight) }, 100)
        // With animations switched off in Android, this takes no time.
        image.animate().alpha(0f).setDuration(200).withEndAction {
            finish()
            @Suppress("DEPRECATION") overridePendingTransition(0, 0)
        }
    }
}
