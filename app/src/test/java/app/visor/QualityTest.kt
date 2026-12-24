package app.visor

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Timeline
import androidx.media3.common.TrackGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Which of a website's versions the player takes, on a phone with a 1080p screen. */
@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h914dp-420dpi")
class QualityTest {
    private fun video(width: Int, height: Int, rate: Int) = Format.Builder().setId("$height at $rate").setSampleMimeType(MimeTypes.VIDEO_H264).setWidth(width).setHeight(height).setAverageBitrate(rate).build()
    private fun sound(rate: Int) = Format.Builder().setId("sound $rate").setSampleMimeType(MimeTypes.AUDIO_AAC).setChannelCount(2).setSampleRate(48_000).setAverageBitrate(rate).build()

    private val videos = TrackGroup("v", video(854, 480, 1_000_000), video(1920, 1080, 4_000_000), video(1920, 1080, 8_000_000), video(3840, 2160, 20_000_000), video(1280, 720, 2_500_000))
    private val sounds = TrackGroup("a", sound(64_000), sound(256_000), sound(128_000))

    private class Decoder(private val type: Int) : RendererCapabilities {
        override fun getName() = "decoder"
        override fun getTrackType() = type
        override fun supportsMixedMimeTypeAdaptation() = RendererCapabilities.ADAPTIVE_SEAMLESS
        override fun supportsFormat(format: Format) = RendererCapabilities.create(if (MimeTypes.getTrackType(format.sampleMimeType) == type) C.FORMAT_HANDLED else C.FORMAT_UNSUPPORTED_TYPE, RendererCapabilities.ADAPTIVE_SEAMLESS, RendererCapabilities.TUNNELING_NOT_SUPPORTED)
    }

    /** The names of all versions the player may use with this quality. */
    private fun taken(quality: Int): List<List<String?>> {
        val selector = DefaultTrackSelector(RuntimeEnvironment.getApplication())
        selector.init({}, androidx.media3.exoplayer.upstream.DefaultBandwidthMeter.Builder(RuntimeEnvironment.getApplication()).build())
        // The player does this when it starts.
        selector.onParametersActivated(selector.buildUponParameters().setQuality(quality).build())
        val result = selector.selectTracks(arrayOf(Decoder(C.TRACK_TYPE_VIDEO), Decoder(C.TRACK_TYPE_AUDIO)), TrackGroupArray(videos, sounds), MediaSource.MediaPeriodId(Any()), Timeline.EMPTY)
        return result.selections.map { chosen -> List(chosen!!.length()) { chosen.getFormat(it).id } }
    }

    @Test fun `the original is always the best version and never changes`() = assertEquals(listOf(listOf("2160 at 20000000"), listOf("sound 256000")), taken(ORIGINAL))

    @Test fun `a chosen height is the best version of that height`() {
        assertEquals("1080 at 8000000", taken(1080)[0].single())
        assertEquals("720 at 2500000", taken(720)[0].single())
    }

    @Test fun `only auto may change while playing`() = assertEquals(true, taken(AUTO)[0].size > 1)
}
