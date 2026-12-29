package app.visor

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.media3.common.util.Util
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * The one recording of a live stream that can run at a time. It goes on in the background, and what it recorded goes into the
 * phone's Movies folder, where every player finds it.
 */
object Recording {
    class Now(val video: Video, val since: Long) {
        @Volatile var seconds = 0L
        @Volatile var isStopped = false
    }

    private val main = Handler(Looper.getMainLooper())
    @Volatile var now: Now? = null
        private set
    /** Told on the main thread when a recording begins, moves on or ends. */
    var onChange: () -> Unit = {}
    /** A sentence for whoever looks at Oriel when a recording ends. */
    var onDone: (String) -> Unit = {}

    private val folder get() = File(App.context.filesDir, "recordings")

    fun isRecording(video: Video) = now?.video?.let { it.url == video.url || it.page.isNotEmpty() && it.page == video.page } == true

    /** Begins recording [video]. Returns why not, or null once it has begun. */
    fun start(context: Context, video: Video): String? {
        refusal(video)?.let { return it }
        now = Now(video, System.currentTimeMillis())
        runCatching { context.startForegroundService(Intent(context, RecordingService::class.java)) }.onFailure {
            now = null
            return "Recording could not start. Try again with Oriel on the screen."
        }
        onChange()
        return null
    }

    /** Why [video] cannot be recorded, or null. */
    fun refusal(video: Video): String? = when {
        video.isProtected -> "This video is protected, so it plays only on its own page."
        // It goes to the gallery, where others can see it. A private tab leaves nothing there.
        video.isPrivate -> "Recordings go to your gallery, so recording is off in private tabs."
        video.kind != "hls" -> "Oriel cannot record this kind of live stream yet."
        now != null -> "One recording runs already. Stop it first."
        !Downloads.hasRoom -> "The phone is almost full."
        else -> null
    }

    fun stop() { now?.isStopped = true; onChange() }

    /** Records [recording] to its end, on the thread that calls it, and returns what to say about it. */
    internal fun run(recording: Now): String {
        val folder = File(folder, recording.since.toString()).apply { mkdirs() }
        File(folder, "name.txt").writeText(recording.video.title)
        val (_, end) = LiveRecorder(recording.video, folder, Memory.downloadHeight, { recording.isStopped }, { Downloads.hasRoom }, { seconds ->
            recording.seconds = seconds
            main.post(onChange)
        }).record()
        val saved = keep(folder)
        return when {
            end == LiveRecorder.End.PROTECTED && saved == 0 -> "This stream is protected, so it cannot be recorded."
            saved == 0 -> "Nothing could be recorded from this stream."
            end == LiveRecorder.End.FULL -> "The phone is almost full. The recording so far is in your Movies folder."
            end == LiveRecorder.End.STALLED || end == LiveRecorder.End.FAILED -> "The stream stopped answering. The recording so far is in your Movies folder."
            else -> "The recording is in your Movies folder."
        }
    }

    /** Recordings that were cut off when Android closed Oriel. What they hold is saved now. */
    fun recover() {
        if (now != null) return
        val left = folder.listFiles().orEmpty().filter { it.isDirectory }
        if (left.isNotEmpty()) thread { left.forEach { if (now?.since.toString() != it.name) keep(it) } }
    }

    /** Puts what lies in [folder] into the gallery, one file for each stretch, and removes the folder. Returns how many files it made. */
    internal fun keep(folder: File): Int {
        val title = runCatching { File(folder, "name.txt").readText() }.getOrDefault("").ifEmpty { "Recording" }
        val parts = LiveRecorder.partsIn(folder)
        var saved = 0
        var isAllSaved = true
        parts.forEachIndexed { index, part ->
            val name = "$title (recorded)" + if (parts.size > 1) " ${index + 1}" else ""
            val joined = File(folder, "joined${index + 1}.mp4")
            // One MP4 that every player takes. Where that cannot be made, the files are kept as they came.
            val files = if (join(App.context, Uri.fromFile(part.picture), part.sound?.let(Uri::fromFile), joined)) listOf(joined) else listOfNotNull(part.picture, part.sound)
            files.forEach { file ->
                val done = CountDownLatch(1)
                var isSaved = false
                val type = when (file.extension) { "mp4" -> "video/mp4"; "aac" -> "audio/aac"; else -> "video/mp2t" }
                Export.keepFile(file, Export.fileName(name, file.extension), type, { place ->
                    isSaved = true
                    val size = file.length()
                    val saved = Export.nameAt(place, Export.fileName(name, file.extension))
                    main.post { Memory.keepFiles(listOf(Memory.Kept(saved, place.toString(), size, System.currentTimeMillis())) + Memory.files) }
                }) { done.countDown() }
                done.await(1, TimeUnit.HOURS)
                if (isSaved) saved++ else isAllSaved = false
            }
            joined.delete()
        }
        // Without room in the gallery it stays, and is saved at a later start.
        if (isAllSaved) folder.deleteRecursively()
        return saved
    }

    internal fun finish(message: String) = main.post {
        now = null
        onChange()
        onDone(message)
    }
}

/** Keeps Oriel awake while it records, with the time and a way to stop among the notifications. */
class RecordingService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var isRunning = false
    private val tick = object : Runnable {
        override fun run() {
            val now = Recording.now ?: return
            notifications.notify(ID, progress(now))
            main.postDelayed(this, 1000)
        }
    }
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) { Recording.stop(); if (!isRunning) stopSelf(); return START_NOT_STICKY }
        val recording = Recording.now ?: run { stopSelf(); return START_NOT_STICKY }
        if (isRunning) return START_NOT_STICKY
        isRunning = true
        notifications.createNotificationChannel(NotificationChannel(DOWNLOAD_CHANNEL, getString(R.string.saving), NotificationManager.IMPORTANCE_LOW))
        startForeground(ID, progress(recording), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        tick.run()
        thread {
            val message = runCatching { Recording.run(recording) }.getOrDefault("The recording could not be saved.")
            main.post {
                main.removeCallbacks(tick)
                stopForeground(STOP_FOREGROUND_REMOVE)
                notifications.notify(DONE, Notification.Builder(this, DOWNLOAD_CHANNEL).setSmallIcon(R.drawable.notification).setContentTitle(message)
                    .setStyle(Notification.BigTextStyle().bigText(message)).setContentIntent(Downloads.openList()).setAutoCancel(true).build())
                Recording.finish(message)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun progress(now: Recording.Now): Notification {
        val stop = PendingIntent.getService(this, 0, Intent(this, RecordingService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        val words = if (now.isStopped) "Saving the recording…" else "Recording · ${Util.getStringForTime(StringBuilder(), java.util.Formatter(), now.seconds * 1000)}"
        return Notification.Builder(this, DOWNLOAD_CHANNEL).setSmallIcon(R.drawable.notification).setContentTitle(words).setContentText(now.video.title)
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(Downloads.openList())
            .apply { if (!now.isStopped) addAction(Notification.Action.Builder(null, getString(R.string.stop), stop).build()) }.build()
    }

    /** Android lets an app work only so long in the background. What was recorded until then is saved. */
    override fun onTimeout(startId: Int, fgsType: Int) = Recording.stop()

    private companion object {
        const val STOP = "app.visor.STOP_RECORDING"
        const val ID = 7
        const val DONE = 8
    }
}
