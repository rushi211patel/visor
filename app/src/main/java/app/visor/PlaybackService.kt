package app.visor

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.media3.common.Player
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.collect.ImmutableList

/**
 * Keeps a video playing with the screen off, and puts its controls on the lock screen, among the notifications and on headphone buttons.
 * The player stays with the player's screen. This only tells Android about it.
 */
class PlaybackService : MediaSessionService() {
    override fun onCreate() {
        super.onCreate()
        setMediaNotificationProvider(DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.notification) })
        service = this
        current?.let(::addSession)
    }

    override fun onDestroy() {
        service = null
        super.onDestroy()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = current

    /** Visor was swiped away. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        current?.player?.pause()
        Listening.stop()
        stopSelf()
    }

    companion object {
        private var service: PlaybackService? = null
        private var current: MediaSession? = null

        /** The signs on the lock screen say how far a skip goes, as the player's own do. */
        private val skipSigns get() = when (Memory.skipSeconds) {
            5 -> CommandButton.ICON_SKIP_BACK_5 to CommandButton.ICON_SKIP_FORWARD_5
            15 -> CommandButton.ICON_SKIP_BACK_15 to CommandButton.ICON_SKIP_FORWARD_15
            30 -> CommandButton.ICON_SKIP_BACK_30 to CommandButton.ICON_SKIP_FORWARD_30
            else -> CommandButton.ICON_SKIP_BACK_10 to CommandButton.ICON_SKIP_FORWARD_10
        }

        fun open(context: Context, player: Player): MediaSession {
            // A tap on the controls brings Visor back as it was left.
            val back = context.packageManager.getLaunchIntentForPackage(context.packageName)
            val session = MediaSession.Builder(context, player).setId("visor ${System.nanoTime()}")
                .setMediaButtonPreferences(ImmutableList.of(
                    CommandButton.Builder(skipSigns.first).setDisplayName("Back ${Memory.skipSeconds} seconds").setPlayerCommand(Player.COMMAND_SEEK_BACK).build(),
                    CommandButton.Builder(skipSigns.second).setDisplayName("Ahead ${Memory.skipSeconds} seconds").setPlayerCommand(Player.COMMAND_SEEK_FORWARD).build(),
                ))
                .apply { if (back != null) setSessionActivity(PendingIntent.getActivity(context, 0, back, PendingIntent.FLAG_IMMUTABLE)) }
                .build()
            current = session
            // Android allows this while the player is on the screen, which it is when a video is opened.
            service?.addSession(session) ?: runCatching { context.startService(Intent(context, PlaybackService::class.java)) }
            return session
        }

        fun close(session: MediaSession) {
            service?.run { if (isSessionAdded(session)) removeSession(session) }
            session.release()
            if (current !== session) return
            current = null
            service?.stopSelf()
            // It is on its way out. A player that opens now starts a new one, and does not join this one.
            service = null
        }
    }
}
