package app.visor

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.view.LayoutInflater
import android.view.View
import androidx.core.view.isVisible
import androidx.media3.common.C
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.metadata.MetadataOutput
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.video.VideoRendererEventListener
import app.visor.databinding.ChoiceBinding
import app.visor.databinding.SpeedBinding
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.NextRenderersFactory
import java.util.Locale
import kotlin.math.abs

/** How far the sound and the subtitles are moved against the picture, in milliseconds. A positive number is later. */
class Timing {
    @Volatile var soundMs = 0L
    @Volatile var subtitlesMs = 0L

    /** The place that the picture is drawn for. It runs ahead of the sound, so that the sound comes later. */
    fun picture(positionUs: Long) = positionUs + soundMs * 1000
    /** The subtitles go with the picture, and then by their own amount. */
    fun words(positionUs: Long) = picture(positionUs) - subtitlesMs * 1000
}

/**
 * The phone's own decoders, and behind them FFmpeg for what the phone cannot play, such as the DTS or TrueHD sound of some films.
 * Behind them, so that whatever the phone can do, it does itself, which saves the battery.
 *
 * With [timing], the picture and the subtitles can be moved against the sound. The sound is the clock that the player goes by,
 * so it is the others that are told a different time.
 */
fun renderers(context: Context, timing: Timing? = null): DefaultRenderersFactory =
    (if (timing == null) NextRenderersFactory(context) else TimedRenderers(context, timing))
        .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON).setEnableDecoderFallback(true)

private class TimedRenderers(context: Context, private val timing: Timing) : NextRenderersFactory(context) {
    override fun createRenderers(eventHandler: Handler, videoRendererEventListener: VideoRendererEventListener, audioRendererEventListener: AudioRendererEventListener, textRendererOutput: TextOutput, metadataRendererOutput: MetadataOutput): Array<Renderer> =
        super.createRenderers(eventHandler, videoRendererEventListener, audioRendererEventListener, textRendererOutput, metadataRendererOutput).map {
            when (it.trackType) {
                C.TRACK_TYPE_VIDEO -> Shifted(it, timing::picture)
                C.TRACK_TYPE_TEXT -> Shifted(it, timing::words)
                else -> it
            }
        }.toTypedArray()
}

private class Shifted(renderer: Renderer, private val to: (Long) -> Long) : ForwardingRenderer(renderer) {
    override fun render(positionUs: Long, elapsedRealtimeUs: Long) = super.render(to(positionUs), elapsedRealtimeUs)
}

/** "0 s", "+0.3 s" or "−1.2 s". */
fun delayName(ms: Long): String = if (ms == 0L) "0 s" else (if (ms > 0) "+" else "−") + String.format(Locale.US, "%.1f s", abs(ms) / 1000.0)

/** The same, as a screen reader should say it. */
private fun delaySpoken(ms: Long) = if (ms == 0L) "In step" else String.format(Locale.US, "%.1f seconds ", abs(ms) / 1000.0) + if (ms > 0) "later" else "earlier"

/**
 * Moves something against the picture: a fine step to either side, whole seconds below, and a way back to none.
 * [apply] is told at every step, so that the right place can be found while the video plays.
 */
fun delayPanel(activity: Activity, start: Long, most: Long, inflater: LayoutInflater = activity.layoutInflater, apply: (Long) -> Unit): View {
    val view = SpeedBinding.inflate(inflater)
    var now = start
    val chips = mutableListOf<Pair<Long?, View>>()
    fun show() {
        view.value.text = delayName(now)
        view.value.contentDescription = delaySpoken(now)
        view.slower.isEnabled = now > -most
        view.faster.isEnabled = now < most
        listOf(view.slower, view.faster).forEach { it.alpha = if (it.isEnabled) 1f else 0.35f }
        chips.forEach { (value, chip) -> chip.isActivated = value == null && now == 0L }
    }
    fun move(to: Long) { now = to.coerceIn(-most, most); apply(now); show() }
    view.slower.contentDescription = activity.getString(R.string.earlier)
    view.faster.contentDescription = activity.getString(R.string.later)
    view.slower.setOnClickListener { move(now - 100) }
    view.faster.setOnClickListener { move(now + 100) }
    listOf(-1000L to "−1 s", null to "Reset", 1000L to "+1 s").forEach { (by, label) ->
        val chip = ChoiceBinding.inflate(inflater, view.slow, true).root
        chip.squeezeToFit()
        chip.text = label
        chip.contentDescription = when { by == null -> "Reset"; by < 0 -> "One second earlier"; else -> "One second later" }
        chip.setOnClickListener { move(if (by == null) 0 else now + by) }
        chips += by to chip
    }
    view.fast.isVisible = false
    show()
    return view.root
}
