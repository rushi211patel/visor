package app.visor

import android.media.audiofx.AudioEffect
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer

/** What can be done to the sound of a video, for a small speaker, a quiet film or a late evening. */
enum class SoundStyle(val title: String, val detail: String) {
    NORMAL("Normal", "As the video has it"),
    VOICE("Clear voices", "Speech stands out from music and noise"),
    BASS("More bass", "Fuller low sounds, best with headphones"),
    LOUD("Louder", "For a video that is too quiet"),
    NIGHT("Night", "Loud moments softer, quiet ones louder"),
}

/** How much an equaliser band around [hz] is raised or lowered for [style], in hundredths of a decibel. */
fun bandGain(style: SoundStyle, hz: Int): Int = when (style) {
    SoundStyle.VOICE -> when { hz < 200 -> -600; hz < 500 -> -200; hz <= 5000 -> 500; else -> 0 }
    SoundStyle.BASS -> when { hz <= 150 -> 700; hz <= 400 -> 300; else -> 0 }
    else -> 0
}

/** The phone's own sound effects on one player. Nothing is changed in the file. */
class SoundEffects {
    private var active: AudioEffect? = null

    /** Puts [style] on the sound of [session]. False when this phone cannot do that. */
    fun use(session: Int, style: SoundStyle): Boolean {
        release()
        if (style == SoundStyle.NORMAL || session == 0) return true
        return runCatching {
            active = when (style) {
                SoundStyle.LOUD -> LoudnessEnhancer(session).apply { setTargetGain(900) }
                SoundStyle.NIGHT -> evenOut(session)
                else -> Equalizer(0, session).apply {
                    val (lowest, highest) = bandLevelRange.map { it.toInt() }
                    for (band in 0 until numberOfBands) setBandLevel(band.toShort(), bandGain(style, getCenterFreq(band.toShort()) / 1000).coerceIn(lowest, highest).toShort())
                }
            }.also { it.enabled = true }
        }.isSuccess
    }

    /** Presses the loud parts down and lifts everything, so that speech can be heard without the bangs waking the house. */
    private fun evenOut(session: Int): AudioEffect {
        val config = DynamicsProcessing.Config.Builder(DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2, false, 0, true, 1, false, 0, true).build()
        val band = DynamicsProcessing.MbcBand(true, 20_000f, 5f, 200f, 4f, -30f, 6f, -90f, 1f, 0f, 10f)
        config.setMbcBandAllChannelsTo(0, band)
        config.setLimiterAllChannelsTo(DynamicsProcessing.Limiter(true, true, 0, 1f, 60f, 10f, -2f, 0f))
        return DynamicsProcessing(0, session, config)
    }

    fun release() {
        active?.let { runCatching { it.release() } }
        active = null
    }
}
