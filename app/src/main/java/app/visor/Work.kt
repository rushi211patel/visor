package app.visor

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Handler
import android.os.IBinder
import android.os.Looper

/**
 * What Visor does beside the screen: copies to the phone, and files that websites hand over. It goes on when the screen is left,
 * with a notification that says how far it is and can cancel it. All of it is read and changed on the screen's thread.
 */
object Work {
    class Task(val key: String, val title: String, /** A copy of a saved video, not a website's file. */ val isCopy: Boolean, val isPrivate: Boolean) {
        /** -1 while nobody knows how large it is. */
        var percent = -1
        var bytes = 0L
        /** Also read by the thread that does the work. */
        @Volatile var isCancelled = false
        /** Stops what waits and does not look at [isCancelled] by itself. */
        var stop: () -> Unit = {}
    }

    private val tasks = LinkedHashMap<String, Task>()
    val running: List<Task> get() = tasks.values.toList()
    fun of(key: String): Task? = tasks[key]

    /** Told when something starts, moves on or ends. */
    val listeners = mutableSetOf<() -> Unit>()

    /** Null where the same thing is being done already. */
    fun begin(key: String, title: String, isCopy: Boolean, isPrivate: Boolean): Task? {
        if (key in tasks) return null
        val task = Task(key, title, isCopy, isPrivate)
        tasks[key] = task
        // Where Android does not let it start, the work goes on all the same, for as long as Visor is kept open.
        runCatching { App.context.startForegroundService(Intent(App.context, WorkService::class.java)) }
        changed()
        return task
    }

    fun moved(task: Task, percent: Int, bytes: Long = task.bytes) {
        if (task.percent == percent && task.bytes == bytes) return
        task.percent = percent
        task.bytes = bytes
        changed()
    }

    fun end(task: Task) {
        if (tasks.remove(task.key) != null) changed()
    }

    fun cancel(key: String) {
        val task = tasks[key] ?: return
        task.isCancelled = true
        task.stop()
        changed()
    }

    private fun changed() = listeners.toList().forEach { it() }
}

/** Keeps Visor awake while [Work] has something to do. */
class WorkService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private val tick = object : Runnable {
        override fun run() {
            if (Work.running.isEmpty()) return end()
            notifications.notify(ID, progress())
            main.postDelayed(this, 1000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.takeIf { it.action == CANCEL }?.getStringExtra(KEY)?.let(Work::cancel)
        // Also after a Cancel, as Android asks for this after every start.
        runCatching { startForeground(ID, progress(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) }
        main.removeCallbacks(tick)
        main.post(tick)
        return START_NOT_STICKY
    }

    private fun progress(): Notification {
        notifications.createNotificationChannel(NotificationChannel(DOWNLOAD_CHANNEL, getString(R.string.saving), NotificationManager.IMPORTANCE_LOW))
        val task = Work.running.firstOrNull()
        val others = Work.running.size - 1
        val builder = Notification.Builder(this, DOWNLOAD_CHANNEL).setSmallIcon(R.drawable.notification).setOngoing(true).setOnlyAlertOnce(true).setContentIntent(Downloads.openList())
            .setContentTitle(if (task == null) getString(R.string.saving) else if (task.isCopy) "Copying to your phone" else "Downloading a file")
            // Notifications can be read by whoever holds the phone.
            .setContentText(task?.let { listOfNotNull(if (!it.isPrivate) it.title else if (it.isCopy) "Private video" else "Private file", "and $others more".takeIf { others > 0 }).joinToString(" ") })
        if (task != null) {
            builder.setProgress(100, maxOf(task.percent, 0), task.percent < 0)
            val cancel = PendingIntent.getService(this, 0, Intent(this, WorkService::class.java).setAction(CANCEL).putExtra(KEY, task.key), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            builder.addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_close), "Cancel", cancel).build())
        }
        return builder.build()
    }

    private fun end() {
        main.removeCallbacks(tick)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Android limits how long an app may work in the background. What runs goes on while Visor stays open. */
    override fun onTimeout(startId: Int, fgsType: Int) = end()

    override fun onDestroy() { main.removeCallbacks(tick); super.onDestroy() }

    private companion object {
        const val ID = 3
        const val CANCEL = "app.visor.CANCEL_WORK"
        const val KEY = "task"
    }
}
