package app.visor

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Downloader
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource

// Some websites hand over a film's picture and its sound as two files. Visor plays and saves both as one video.

/** The sound that goes with a picture without one: where it is, and the name it is saved under. */
class SoundTrack(val url: String, val key: String?)

/** The name under which the sound of a download is saved, beside the picture's name [picture]. */
fun soundKey(picture: String) = "$picture+sound"

/** The item with the sound of [video] beside it, where it has one of its own. [picture] is the name the picture is saved under, or null where nothing is saved. */
fun MediaItem.withSound(video: Video, picture: String? = null): MediaItem =
    video.sound?.let { buildUpon().setTag(SoundTrack(it.url, picture?.let(::soundKey))).build() } ?: this

/** Plays an item that carries a [SoundTrack] as picture and sound together. Every other item goes to [sources] as it is. */
@UnstableApi
class SoundSources(private val sources: MediaSource.Factory) : MediaSource.Factory by sources {
    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        val picture = sources.createMediaSource(mediaItem)
        val sound = mediaItem.localConfiguration?.tag as? SoundTrack ?: return picture
        return MergingMediaSource(true, picture, sources.createMediaSource(MediaItem.Builder().setUri(sound.url).setCustomCacheKey(sound.key).build()))
    }
}

/** Saves a picture and then its sound as one download. [soundSize] is what is expected of the sound, or 0. */
@UnstableApi
class BothDownloader(private val picture: Downloader, private val sound: Downloader, private val soundSize: Long) : Downloader {
    @Volatile private var isCanceled = false

    override fun download(listener: Downloader.ProgressListener?) {
        var saved = 0L
        picture.download { length, bytes, percent ->
            saved = bytes
            val all = if (length > 0) length + soundSize else C.LENGTH_UNSET.toLong()
            listener?.onProgress(all, bytes, if (length > 0) bytes * 100f / all else percent)
        }
        if (isCanceled) return
        sound.download { length, bytes, percent ->
            val all = if (length > 0) saved + length else C.LENGTH_UNSET.toLong()
            listener?.onProgress(all, saved + bytes, if (length > 0) (saved + bytes) * 100f / all else percent)
        }
    }

    override fun cancel() {
        isCanceled = true
        picture.cancel()
        sound.cancel()
    }

    override fun remove() {
        picture.remove()
        sound.remove()
    }
}
