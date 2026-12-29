package app.visor

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import androidx.core.net.toUri
import androidx.media3.effect.Presentation
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.inspector.frame.FrameExtractor
import com.google.common.util.concurrent.FutureCallback
import com.google.common.util.concurrent.Futures

/**
 * Tells the videos of one page apart with a small picture of each: the website's own, where no other video has the same one,
 * and otherwise a frame of the video. Frames are made one at a time, only while the list is open, asked for the way the page
 * did, and kept in memory only, so nothing of a private tab is left behind.
 */
class Stills(private val context: Context, private val videos: List<Video>, private val arrived: () -> Unit) {
    private val waiting = ArrayDeque<Video>()
    /** Asked for once while this list is open, whether it gave a picture or not. */
    private val asked = mutableSetOf<String>()
    private var reader: FrameExtractor? = null
    private var isClosed = false
    private val main = Handler(Looper.getMainLooper())
    private val giveUp = Runnable { done(null) }
    private var current = ""
    /** Frames that are asked for and not here yet. */
    private val coming = mutableSetOf<String>()

    /** Whether a picture of [video] is on its way, so that room can be kept for it. */
    fun isComing(video: Video) = video.url in coming || Posters.isComing(video)

    /** The picture of [video] if there is one already. Otherwise it is on its way, or there is none to be had. */
    fun of(video: Video): Bitmap? {
        // One picture that several videos share tells none of them apart.
        val isOwn = video.poster.isNotEmpty() && videos.count { it.poster == video.poster } == 1
        if (isOwn) {
            Posters.of(video, arrived)?.let { return it }
            if (Posters.isComing(video)) return null
        }
        kept.get(video.url)?.let { return it }
        if (!isClosed && canRead(video) && asked.size < MOST && asked.add(video.url)) {
            waiting += video
            coming += video.url
            // Not while the list is being put together.
            main.post(::next)
        }
        return null
    }

    private fun canRead(video: Video) = video.kind in listOf("file", "hls", "dash") && !video.live && !video.isProtected && !video.isAudio &&
        // The website of the video is not the phone's own network.
        video.url.startsWith("http") && !Address.isAtHome(video.url) &&
        // A frame of a stream can take a large piece of it, too much to spend unasked on mobile data.
        (video.kind == "file" || !Downloads.isOnData)

    private fun next() {
        if (isClosed || reader != null) return
        val video = waiting.removeFirstOrNull() ?: return
        current = video.url
        val extractor = runCatching {
            FrameExtractor.Builder(context, Downloads.mediaItem(video)).setMediaSourceFactory(mediaSources(context, Network.source(video.copy(asked = ""))))
                // The nearest whole picture is close enough, and needs the least of the film.
                .setSeekParameters(SeekParameters.CLOSEST_SYNC)
                .setEffects(listOf(Presentation.createForHeight(HEIGHT))).build()
        }.getOrNull() ?: return done(null)
        reader = extractor
        main.postDelayed(giveUp, LONGEST)
        // Past a black beginning, and not far enough to give much away.
        val at = if (video.duration > 0) (video.duration / 5).coerceAtMost(10_000) else 1_000
        Futures.addCallback(extractor.getFrame(at), object : FutureCallback<FrameExtractor.Frame> {
            override fun onSuccess(frame: FrameExtractor.Frame) { if (reader === extractor) done(frame.bitmap) }
            // The row keeps its sign.
            override fun onFailure(error: Throwable) { if (reader === extractor) done(null) }
        }, context.mainExecutor)
    }

    private fun done(picture: Bitmap?) {
        main.removeCallbacks(giveUp)
        reader?.close()
        reader = null
        if (isClosed) return
        coming -= current
        if (picture != null) kept.put(current, picture)
        // Also without a picture, so that the room kept for one is given up.
        arrived()
        next()
    }

    fun close() {
        isClosed = true
        waiting.clear()
        main.removeCallbacks(giveUp)
        reader?.close()
        reader = null
    }

    companion object {
        private const val HEIGHT = 180
        /** More rows than these are rarely looked at, and each picture costs a little data. */
        private const val MOST = 8
        private const val LONGEST = 15_000L
        private val kept = LruCache<String, Bitmap>(24)

        /** Words in an address that say how a file was made, not what it shows. */
        private val plain = setOf("video", "videos", "movie", "film", "clip", "media", "file", "mp4", "webm", "large", "medium", "small", "tiny", "hd", "sd", "low", "high",
            "preview", "index", "master", "playlist", "manifest", "source", "download", "default", "output", "chunklist", "vod", "prog", "stream", "main", "final")

        /**
         * What the file in [address] is called, where that is in real words, such as "Woman holding a sign". Empty for
         * numbers and codes. Only letters are kept, so a website cannot put anything else on the screen with it.
         */
        fun nameFromLink(address: String): String {
            val file = runCatching { address.toUri().lastPathSegment }.getOrNull().orEmpty().substringBeforeLast('.')
            val words = file.split('-', '_', '+', '.', ' ').filter { word ->
                word.length in 1..20 && word.all { it.isLetter() || Character.getType(it) == Character.NON_SPACING_MARK.toInt() || Character.getType(it) == Character.COMBINING_SPACING_MARK.toInt() } &&
                    // "Holding" and "USA" are words, "xKqzP" is a code.
                    (word.drop(1).none(Char::isUpperCase) || word.length <= 4 && word.none(Char::isLowerCase)) &&
                    word.lowercase() !in plain
            }
            // One word alone says too little, and is as often a code made of letters.
            if (words.count { it.length > 2 } < 2) return ""
            return words.joinToString(" ").take(60).replaceFirstChar(Char::uppercase)
        }
    }
}
