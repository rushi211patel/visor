package app.visor

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.ImageView
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.Player
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import app.visor.databinding.ListeningBinding

/** What the screen of the player knows about a video. It goes to the bar and back, so that nothing is set twice. */
class Carried(
    val position: Long, val isPlaying: Boolean, val speed: Float, val quality: Int, val repeating: Repeat, val order: PlayOrder,
    /** When the sleep timer stops it, on the clock of [SystemClock.elapsedRealtime]. 0 is never. */
    val stopAt: Long, val stopsAtEnd: Boolean, val isStartedOver: Boolean,
)

/**
 * A video that is only heard, after its screen was left. It has a player of its own, without a picture,
 * so that nothing of that screen is held in memory.
 */
object Listening {
    private class Going(val item: PlayerActivity.Item, val player: ExoPlayer, var carried: Carried) {
        var session: MediaSession? = null
        var screenOff: BroadcastReceiver? = null
        var hasFailed = false
        var ticks = 0
    }

    private var going: Going? = null
    private val main = Handler(Looper.getMainLooper())

    /** The screen that shows the bar, while it is in view. */
    var watcher: (() -> Unit)? = null

    val item get() = going?.item
    val isPlaying get() = going?.player?.run { playWhenReady && playbackState != Player.STATE_ENDED } == true

    fun start(item: PlayerActivity.Item, carried: Carried) {
        keep()
        // Let go of only once the new one has its place among the notifications, so that Android sees no moment with nothing to play.
        val old = going
        val context = App.context
        val player = ExoPlayer.Builder(context, renderers(context))
            .setMediaSourceFactory(SoundSources(mediaSources(context, playingSource(context, item), item.download)))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true).setSeekBackIncrementMs(Memory.skipSeconds * 1000L).setSeekForwardIncrementMs(Memory.skipSeconds * 1000L)
            .setWakeMode(if (item.download != null || item.video.isOnPhone) C.WAKE_MODE_LOCAL else C.WAKE_MODE_NETWORK).build()
        // Nobody sees a picture here, so none is fetched or decoded.
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setPreferredAudioLanguages(*preferredLanguages(item))
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
        player.setPlaybackSpeed(carried.speed)
        val isAlone = item.list.size < 2
        player.repeatMode = if ((carried.repeating == Repeat.ONE || carried.repeating == Repeat.ALL && isAlone) && !carried.stopsAtEnd) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        val now = Going(item, player, carried)
        going = now
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (going !== now) return
                if (isPlaying) { now.hasFailed = false; if (item.download != null || item.video.isOnPhone) Memory.markSeen(item.key) } else keep()
                tell()
            }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = tell()
            // Also a sound without a language of its own is the one that was chosen for this video.
            override fun onTracksChanged(tracks: Tracks) {
                val offered = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO && it.isSupported }
                val group = (if (item.isRemembered) Memory.choices(item.place).audio?.let { offered.find(it) } else null) ?: return
                if (!group.isSelected) player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, 0)).build()
            }
            // Not from within the player's own call, which may be releasing it.
            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) main.post { if (going === now) finished() } else tell() }
            override fun onPlayerError(error: PlaybackException) { now.hasFailed = true; tell() }
        })
        player.setMediaItem(mediaItemOf(context, item, carried.quality), if (item.video.live) C.TIME_UNSET else carried.position)
        player.prepare()
        player.playWhenReady = carried.isPlaying
        now.session = runCatching { PlaybackService.open(context, player) }.getOrNull()
        if (!Memory.playsScreenOff) now.screenOff = object : BroadcastReceiver() { override fun onReceive(context: Context, intent: Intent) { player.pause() } }.also {
            ContextCompat.registerReceiver(context, it, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        old?.let(::release)
        main.removeCallbacks(tick)
        main.postDelayed(tick, 1000)
        tell()
    }

    private fun release(one: Going) {
        one.screenOff?.let(App.context::unregisterReceiver)
        one.session?.let(PlaybackService::close)
        one.player.release()
    }

    private val tick = object : Runnable {
        override fun run() {
            val now = going ?: return
            val kept = now.carried
            if (kept.stopAt > 0 && SystemClock.elapsedRealtime() >= kept.stopAt) {
                now.carried = Carried(kept.position, false, kept.speed, kept.quality, kept.repeating, kept.order, 0, false, kept.isStartedOver)
                now.player.pause()
            }
            if (++now.ticks % 15 == 0) {
                // A saved video that was deleted meanwhile is not played from what is left of it.
                if (now.item.download != null && Downloads.of(now.item.download.id) == null) return stop(keepsPlace = false)
                if (now.player.isPlaying) keep()
            }
            if (now.player.isPlaying) tell()
            main.postDelayed(this, 1000)
        }
    }

    fun toggle() {
        val player = going?.player ?: return
        if (player.playerError != null) player.prepare()
        Util.handlePlayPauseButtonAction(player)
    }

    fun stop(keepsPlace: Boolean = true) {
        val now = going ?: return
        if (keepsPlace) keep()
        going = null
        main.removeCallbacks(tick)
        release(now)
        tell()
    }

    /** The screen of the player opens with [item]. One thing is heard at a time, and the same video goes on where the bar has it. */
    fun handBack(item: PlayerActivity.Item) {
        val now = going ?: return
        if (now.item.key == item.key && !item.startsOver) {
            val kept = now.carried
            item.carried = Carried(now.player.currentPosition, now.player.playWhenReady, kept.speed, kept.quality, kept.repeating, kept.order, kept.stopAt, kept.stopsAtEnd, kept.isStartedOver)
        }
        stop()
    }

    fun gone(keys: Set<String>) { if (going?.item?.key in keys) stop(keepsPlace = false) }

    fun open(activity: Activity) { going?.let { PlayerActivity.open(activity, it.item) } }

    private fun keep() {
        val now = going ?: return
        if (!now.hasFailed) keepPlace(now.item, now.player.currentPosition, now.player.duration, now.carried.isStartedOver)
    }

    private fun tell() { watcher?.invoke() }

    /** As on the screen of the player: the next part of a series follows, and so does the next of a mixed or repeated list. */
    private fun finished() {
        val now = going ?: return
        keep()
        val kept = now.carried
        val item = now.item
        fun name(of: PlayerActivity.Item) = of.file ?: of.video.title
        val isRun = kept.order.isShuffled || kept.repeating == Repeat.ALL
        val part = if (isRun) null else PhoneVideos.nextPart(item, item.list.filterNot { it.isShut }, ::name)
        val next = (part ?: kept.order.beside(item, 1, kept.repeating == Repeat.ALL).takeIf { isRun })?.takeUnless { it.isPrivate || kept.stopsAtEnd }
            // What has ended has no place to go back to.
            ?: return stop(keepsPlace = false)
        start(next, Carried(Memory.position(next.place), true, kept.speed, next.video.usual(next.wish.height ?: ORIGINAL), kept.repeating, kept.order, kept.stopAt, false, false))
    }

    /** The bar: what is heard, how long it still runs, and pause and close. */
    fun show(bar: ListeningBinding) {
        val now = going ?: return
        val player = now.player
        val item = now.item
        bar.listeningTitle.text = item.video.title
        val length = player.duration
        val left = if (item.video.live || length == C.TIME_UNSET) null else Util.getStringForTime(StringBuilder(), java.util.Formatter(), (length - player.currentPosition).coerceAtLeast(0)).removePrefix("0")
        bar.listeningState.text = when {
            now.hasFailed -> "It stopped. Tap to see why."
            else -> (if (isPlaying) "Listening" else "Paused") + if (item.video.live) " · Live" else if (left != null) " · $left left" else ""
        }
        bar.listeningPlay.setImageResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
        bar.listeningPlay.contentDescription = bar.root.context.getString(if (isPlaying) R.string.pause else R.string.play)
        bar.listeningProgress.progress = if (left == null || length <= 0) 0 else (player.currentPosition * bar.listeningProgress.max / length).toInt()
        bar.listeningProgress.visibility = if (left == null) android.view.View.GONE else android.view.View.VISIBLE
        // Android 11 and older do not take this from the layout.
        bar.listeningPicture.clipToOutline = true
        val picture = Pictures.of(item.key)
        // The sign that stands in for a picture is drawn white, and would be lost on a light bar.
        bar.listeningPicture.imageTintList = if (picture == null) android.content.res.ColorStateList.valueOf(bar.root.context.getColor(R.color.soft)) else null
        bar.listeningPicture.scaleType = if (picture == null) ImageView.ScaleType.CENTER else ImageView.ScaleType.CENTER_CROP
        if (picture == null) bar.listeningPicture.setImageResource(if (item.video.isAudio) R.drawable.ic_audio else R.drawable.ic_film) else bar.listeningPicture.setImageBitmap(picture)
    }
}
