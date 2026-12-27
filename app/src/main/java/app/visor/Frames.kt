package app.visor

import android.content.Context
import android.graphics.Bitmap
import androidx.media3.common.MediaItem
import androidx.media3.effect.Presentation
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.inspector.frame.FrameExtractor
import com.google.common.util.concurrent.FutureCallback
import com.google.common.util.concurrent.Futures

/** Small pictures of a film that is on the phone, for finding a place while sliding. One is made at a time, always of the latest place. */
class Frames(private val context: Context, film: MediaItem, sources: MediaSource.Factory, private val found: (Bitmap) -> Unit) {
    private val extractor = FrameExtractor.Builder(context, film).setMediaSourceFactory(sources)
        // The nearest whole picture is close enough, and comes much sooner.
        .setSeekParameters(SeekParameters.CLOSEST_SYNC)
        .setEffects(listOf(Presentation.createForHeight(180))).build()
    private var wanted = 0L
    private var isBusy = false
    private var isClosed = false

    fun want(position: Long) {
        wanted = position
        if (!isBusy) next()
    }

    private fun next() {
        val asked = wanted
        isBusy = true
        Futures.addCallback(extractor.getFrame(asked), object : FutureCallback<FrameExtractor.Frame> {
            override fun onSuccess(frame: FrameExtractor.Frame) = done(frame.bitmap)
            // A film that gives no picture here still slides as before.
            override fun onFailure(error: Throwable) = done(null)
            private fun done(picture: Bitmap?) {
                isBusy = false
                if (isClosed) return
                picture?.let(found)
                if (wanted != asked) next()
            }
        }, context.mainExecutor)
    }

    fun close() {
        isClosed = true
        extractor.close()
    }
}
