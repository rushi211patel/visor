package app.visor

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.view.isVisible
import app.visor.databinding.ChoiceBinding
import app.visor.databinding.PageControlsBinding
import app.visor.databinding.SpeedBinding
import org.json.JSONObject
import org.mozilla.geckoview.WebExtension
import kotlin.math.abs
import kotlin.math.roundToInt

val SPEEDS = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f)
fun speedName(speed: Float) = if (speed == 1f) "Normal" else "${speed.toString().removeSuffix(".0")}×"

/** [steps] of a twentieth away from [speed], between the slowest and the fastest of [SPEEDS]. Counted in hundredths, so that no step comes out as 1.0999999. */
fun stepSpeed(speed: Float, steps: Int): Float = ((speed * 100).roundToInt() + steps * 5).coerceIn((SPEEDS.first() * 100).roundToInt(), (SPEEDS.last() * 100).roundToInt()) / 100f

/**
 * The choices of speed for a sheet: a fine step to either side of the one in use, and below it the usual ones.
 * A step keeps the sheet open, so that the right speed can be found by ear. A usual one is picked and closes it.
 */
fun speedPanel(activity: Activity, speed: Float, apply: (Float) -> Unit, close: () -> Unit, inflater: LayoutInflater = activity.layoutInflater): View {
    val view = SpeedBinding.inflate(inflater)
    var now = speed
    val buttons = mutableListOf<Pair<Float, TextView>>()
    fun show() {
        view.value.text = if (now == 1f) "1×" else speedName(now)
        view.value.contentDescription = activity.getString(R.string.speed_is, speedName(now))
        view.slower.isEnabled = now > SPEEDS.first()
        view.faster.isEnabled = now < SPEEDS.last()
        listOf(view.slower, view.faster).forEach { it.alpha = if (it.isEnabled) 1f else 0.35f }
        buttons.forEach { (value, button) -> button.isActivated = value == now; button.isSelected = value == now }
    }
    fun pick(next: Float) { now = next; apply(next); show() }
    view.slower.setOnClickListener { pick(stepSpeed(now, -1)) }
    view.faster.setOnClickListener { pick(stepSpeed(now, 1)) }
    SPEEDS.chunked(SPEEDS.size / 2).zip(listOf(view.slow, view.fast)).forEach { (speeds, line) ->
        speeds.forEach { value ->
            val button = ChoiceBinding.inflate(inflater, line, true).root
            button.squeezeToFit()
            button.text = if (value == 1f) "1×" else speedName(value)
            button.contentDescription = speedName(value)
            button.setOnClickListener { pick(value); close() }
            buttons += value to button
        }
    }
    show()
    return view.root
}

/** Where the sound goes to the ears, and not into the room. */
private val HEADPHONES = setOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_USB_HEADSET,
    AudioDeviceInfo.TYPE_HEARING_AID, AudioDeviceInfo.TYPE_BLE_HEADSET)

/** How long something that can be tapped stays over a film. Longer for whoever needs it, as set in Android's accessibility settings. */
fun Context.offerTime(): Long = getSystemService(AccessibilityManager::class.java).getRecommendedTimeoutMillis(8000, AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_CONTROLS).toLong()

/** A slide up or down on a film: brightness on its left half and volume on its right. The same in Oriel's own player and over the video of a page. */
class Levels(private val activity: ComponentActivity) {
    private val sound = activity.getSystemService(AudioManager::class.java)
    private var isBrightness = false
    private var start = 0f
    /** The screen's own setting before the slide, for a slide that turns out to be the first of two fingers. */
    private var brightnessBefore = -1f
    /** What the slide has come to, from 0 to 1. */
    var level = 0f; private set
    /** The volume as it was before the user touched it, and where it came out then. */
    private var volumeBefore = -1f
    private var wasOnHeadphones = false

    /** What to say about the sound of a film that begins. With [use], the phone was left silent, and stays so unless that is called. */
    class Sound(val words: String, val use: (() -> Unit)? = null)

    val isSilent get() = volume() == 0f

    fun begin(isLeft: Boolean) {
        isBrightness = isLeft
        start = if (isLeft) brightness() else volume()
        level = start
        brightnessBefore = activity.window.attributes.screenBrightness
        if (!isLeft) { volumeBefore = start; wasOnHeadphones = isOnHeadphones() }
    }

    /** [part] is how much of the screen's height the finger has moved up. Returns what to tell about it. */
    fun move(part: Float): String {
        level = (start + part / 0.7f).coerceIn(0f, 1f)
        if (isBrightness) setBrightness(level) else setVolume(level)
        return "${if (isBrightness) "Brightness" else "Volume"} ${(level * 100).toInt()}%"
    }

    /** Puts back what [move] changed, when the touch was not meant for it after all. */
    fun undo() {
        if (isBrightness) activity.window.attributes = activity.window.attributes.apply { screenBrightness = brightnessBefore } else setVolume(start)
    }

    /**
     * Sets brightness and volume as they were left over the last video. Returns what to say when the volume changed, or null.
     * A phone that was turned down to nothing stays silent, so that no film is ever loud where quiet was wanted.
     */
    fun restore(): Sound? {
        wasOnHeadphones = isOnHeadphones()
        var said: Sound? = null
        if (Memory.keepsLevels) {
            Memory.brightness.takeIf { it >= 0 }?.let(::setBrightness)
            Memory.volume(wasOnHeadphones).takeIf { it > 0 }?.let { wanted ->
                val before = volume()
                if (before == 0f) {
                    said = Sound(activity.getString(R.string.sound_on_at, Math.round(wanted * 100))) {
                        // Not once headphones came or went, which would put the speaker's level into the ears.
                        if (isSilent && isOnHeadphones() == wasOnHeadphones) { setVolume(wanted); volumeBefore = volume() }
                    }
                } else {
                    setVolume(wanted)
                    if (volume() != before) said = Sound("Volume ${Math.round(volume() * 100)}%, as you left it")
                }
            }
        }
        volumeBefore = volume()
        return said
    }

    /** Keeps what was set here. A volume that nobody touched is no wish, so it is left to the phone. */
    fun keep() {
        if (!Memory.keepsLevels) return
        activity.window.attributes.screenBrightness.takeIf { it >= 0 }?.let { Memory.brightness = it }
        val now = volume()
        // Not after headphones came or went, which changes the volume by itself. Silence is for the moment only.
        if (volumeBefore < 0 || now == volumeBefore || now == 0f || isOnHeadphones() != wasOnHeadphones) return
        Memory.setVolume(wasOnHeadphones, now)
        volumeBefore = now
    }

    private fun setBrightness(level: Float) { activity.window.attributes = activity.window.attributes.apply { screenBrightness = level.coerceAtLeast(0.01f) } }

    private fun volume() = sound.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / sound.getStreamMaxVolume(AudioManager.STREAM_MUSIC)

    // Android refuses this while Do Not Disturb forbids it.
    private fun setVolume(level: Float) { runCatching { sound.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(level * sound.getStreamMaxVolume(AudioManager.STREAM_MUSIC)), 0) } }

    private fun isOnHeadphones() = sound.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in HEADPHONES }

    /** From here on, the phone decides about the brightness again. */
    fun leave() { activity.window.attributes = activity.window.attributes.apply { screenBrightness = -1f } }

    private fun brightness(): Float = activity.window.attributes.screenBrightness.takeIf { it >= 0 }
        ?: runCatching { android.provider.Settings.System.getInt(activity.contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS) / 255f }.getOrDefault(0.5f)
}

/** Holds the page. While a video of the page fills the screen, [controls] see every touch first and take what is meant for them. */
class PageFrame @JvmOverloads constructor(context: Context, attributes: AttributeSet? = null) : FrameLayout(context, attributes) {
    var controls: PageControls? = null
    override fun onInterceptTouchEvent(event: MotionEvent) = controls?.takes(event) == true
    // Only touches that were taken arrive here. A screen reader uses the buttons instead.
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent) = controls?.touch(event) ?: super.onTouchEvent(event)
}

/**
 * Oriel's controls over a video that a page shows in full screen: brightness, volume, a picture without bars, speed and a lock.
 * The page keeps its own player with its own controls, and gets every touch that is not a slide up or down or made with two fingers.
 */
class PageControls(private val activity: ComponentActivity, private val frame: PageFrame, private val view: PageControlsBinding) {
    private companion object { const val SHOWN = 3500L }

    private val levels = Levels(activity)
    /** The way to the page's video, while it fills the screen. */
    private var page: WebExtension.Port? = null
    private var isFilled = false
    private var canFill = false
    private var speed = 1f
    var isLocked = false; private set

    private val hideButtons = Runnable { show(false) }
    private val hideHint = Runnable { view.hint.isVisible = false }
    private val withdrawSound = Runnable { view.sound.isVisible = false }

    init {
        view.lock.setOnClickListener { lock(true) }
        view.unlock.setOnClickListener { lock(false) }
        view.fit.setOnClickListener { fill(!isFilled) }
        view.speed.setOnClickListener { chooseSpeed() }
    }

    /** [next] leads to the video that fills the screen now, or is null without one. */
    fun follow(next: WebExtension.Port?) {
        if (next === page) return
        val restored = if (page == null) levels.restore() else null
        if (next == null) levels.keep()
        page = next
        frame.controls = if (next != null) this else null
        view.root.isVisible = next != null
        view.root.removeCallbacks(hideButtons)
        hideHint.run()
        forgetSound()
        if (isLocked) { isLocked = false; activity.requestedOrientation = wayBeforeLock }
        isFilled = false
        canFill = false
        isAsked = false
        speed = 1f
        if (next == null) return levels.leave()
        // Whatever the page said before this moment may be lost, so it is asked once more.
        next.postMessage(JSONObject())
        show(true)
        restored?.let(::tell)
    }

    private fun tell(sound: Levels.Sound) {
        val use = sound.use ?: return hint(sound.words)
        view.sound.text = sound.words
        view.sound.setOnClickListener { use(); forgetSound() }
        view.sound.isVisible = true
        view.root.postDelayed(withdrawSound, activity.offerTime())
    }

    private fun forgetSound() {
        view.root.removeCallbacks(withdrawSound)
        withdrawSound.run()
    }

    /** For when Oriel leaves the screen while the video still fills it. */
    fun keep() { if (page != null) levels.keep() }

    /** What the page says about its video. */
    fun receive(message: JSONObject) {
        // The finger is on a menu of the page, and scrolls that.
        if (message.optBoolean("isInList")) { isInList = true; return }
        val wasFilled = isFilled
        speed = message.optDouble("speed", 1.0).toFloat()
        isFilled = message.optBoolean("isFilled")
        canFill = message.optBoolean("canFill")
        if (isAsked) { isAsked = false; hint(if (isFilled) "Fills the screen" else if (wasFilled) "Whole picture" else "No bars to fill") }
        if (message.optBoolean("isWide")) turnSideways()
        label()
    }

    /**
     * A wide picture is small on an upright phone, so the screen turns for it, as in Oriel's own player.
     * Not where the page decided the way itself, not on a locked screen, and not on a large screen, which is wide enough as it is.
     */
    private fun turnSideways() {
        if (isLocked || activity.requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED || activity.resources.configuration.smallestScreenWidthDp >= 600) return
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    private fun label() {
        view.fit.isVisible = canFill
        view.fit.isActivated = isFilled
        view.fit.setImageResource(if (isFilled) R.drawable.ic_fill else R.drawable.ic_fit)
        view.fit.contentDescription = activity.getString(if (isFilled) R.string.whole_picture else R.string.fill_screen)
        view.speed.isActivated = speed != 1f
        view.speed.contentDescription = activity.getString(R.string.speed_is, speedName(speed))
    }

    // Buttons

    /** Shows the buttons for a moment. With a screen reader they stay, because it cannot bring them back with a tap on the page. */
    private fun show(on: Boolean) {
        val stays = activity.getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled
        view.buttons.isVisible = (on || stays) && !isLocked
        view.unlock.isVisible = (on || stays) && isLocked
        view.root.removeCallbacks(hideButtons)
        if (on) view.root.postDelayed(hideButtons, activity.getSystemService(AccessibilityManager::class.java).getRecommendedTimeoutMillis(SHOWN.toInt(), AccessibilityManager.FLAG_CONTENT_CONTROLS).toLong())
        // The volume was turned up meanwhile, with the phone's own buttons.
        if (view.sound.isVisible && !levels.isSilent) forgetSound()
        label()
    }

    private fun hint(text: String) {
        // Both belong to the same place.
        forgetSound()
        view.root.removeCallbacks(hideHint)
        view.hint.text = text
        view.hint.isVisible = true
        view.root.postDelayed(hideHint, 1200)
    }

    private var wayBeforeLock = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

    private fun lock(on: Boolean) {
        isLocked = on
        if (on) { wayBeforeLock = activity.requestedOrientation; activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED } else activity.requestedOrientation = wayBeforeLock
        if (on) hint("Locked")
        show(!on)
    }

    /** For the back gesture, which must not leave a locked video by accident. */
    fun showUnlock() = show(true)

    /** The page has not answered yet. Its answer says what came of it. */
    private var isAsked = false

    private fun fill(on: Boolean) {
        isAsked = true
        page?.postMessage(JSONObject().put("isFilled", on))
        show(true)
    }

    private fun chooseSpeed() {
        view.root.removeCallbacks(hideButtons)
        val sheet = Sheet(activity, activity.getString(R.string.speed))
        sheet.add(speedPanel(activity, speed, { item -> page?.postMessage(JSONObject().put("speed", item.toDouble())); hint("Speed ${speedName(item).lowercase()}") }, sheet::close))
        sheet.onClose { activity.showBars(page == null); show(true) }.show(emptyList())
    }

    // Touches

    private var startX = 0f
    private var startY = 0f
    private var isAdjusting = false
    private var isInList = false
    /** More than a tap: a slide, or two fingers. */
    private var isMoving = false
    private val slop = ViewConfiguration.get(activity).scaledTouchSlop

    /** How far two fingers moved apart since they touched the film. */
    private var spread = 1f
    private val pinch = ScaleGestureDetector(activity, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean { spread = 1f; return true }
        override fun onScale(detector: ScaleGestureDetector): Boolean { spread *= detector.scaleFactor; return true }
        override fun onScaleEnd(detector: ScaleGestureDetector) {
            if (!isLocked && (spread > 1.15f && !isFilled || spread < 0.87f && isFilled)) fill(!isFilled)
        }
    // A pinch takes two fingers. Android would also take a double tap and drag with one.
    }).apply { isQuickScaleEnabled = false }

    /** Sees each touch on its way to the page. Once this returns true, the page learns that the touch is over, and the rest arrives at [touch]. */
    fun takes(event: MotionEvent): Boolean {
        pinch.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { startX = event.x; startY = event.y; isAdjusting = false; isInList = false; isMoving = false }
            MotionEvent.ACTION_POINTER_DOWN -> { isMoving = true; return true }
            MotionEvent.ACTION_MOVE -> {
                val across = abs(event.x - startX)
                val down = abs(event.y - startY)
                if (maxOf(across, down) > slop) isMoving = true
                // The edges belong to the phone's own gestures.
                val margin = frame.height / 10f
                if (!isLocked && !isInList && down > slop * 2 && down > across * 2 && startY > margin && startY < frame.height - margin) {
                    isAdjusting = true
                    levels.begin(isLeft = startX < frame.width / 2)
                    startY = event.y
                    return true
                }
            }
            // The page's own controls come and go with a tap as well.
            MotionEvent.ACTION_UP -> if (!isMoving && !isLocked) show(!view.buttons.isVisible)
        }
        return isLocked
    }

    /** The rest of a touch that was taken. */
    fun touch(event: MotionEvent): Boolean {
        // The first event of a taken touch has been there already.
        if (event.actionMasked != MotionEvent.ACTION_DOWN) pinch.onTouchEvent(event)
        when (event.actionMasked) {
            // The first of two fingers may have moved the brightness or volume already. A pinch changes neither.
            MotionEvent.ACTION_POINTER_DOWN -> if (isAdjusting) { isAdjusting = false; levels.undo(); hideHint.run() }
            MotionEvent.ACTION_MOVE -> {
                if (abs(event.x - startX) > slop || abs(event.y - startY) > slop) isMoving = true
                if (isInList) isAdjusting = false
                if (isAdjusting) hint(levels.move((startY - event.y) / frame.height))
            }
            MotionEvent.ACTION_UP -> { if (isAdjusting) levels.keep(); if (isLocked && !isMoving) show(true) }
        }
        return true
    }
}
