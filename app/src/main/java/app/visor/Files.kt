package app.visor

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent

/** Whether there is anything to list, and so whether the menu offers it. */
fun hasFiles() = Memory.files.isNotEmpty() || ListSaving.run != null || coming().isNotEmpty() || Unfinished.waiting().isNotEmpty()

/** The files on their way. One from a private tab is listed only in a private tab. */
internal fun coming() = Work.running.filter { !it.isCopy }

/** Posted when a download that took a while ends, for whoever has gone on to something else. */
fun announceFile(name: String, said: String) {
    val notifications = App.context.getSystemService(NotificationManager::class.java)
    notifications.createNotificationChannel(NotificationChannel(DOWNLOAD_CHANNEL, App.context.getString(R.string.saving), NotificationManager.IMPORTANCE_LOW))
    // Notifications can be read by whoever holds the phone.
    notifications.notify(name, FILE_NOTICE, Notification.Builder(App.context, DOWNLOAD_CHANNEL).setSmallIcon(R.drawable.notification)
        .setContentTitle(name).setContentText(said).setContentIntent(openFiles()).setAutoCancel(true).build())
}

fun openFiles(): PendingIntent = PendingIntent.getActivity(App.context, 0, Intent(SHOW_FILES).forBrowser(App.context), PendingIntent.FLAG_IMMUTABLE)

const val SHOW_FILES = "app.visor.FILES"
private const val FILE_NOTICE = 4
