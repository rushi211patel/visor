package app.visor

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent

/** Whether there is anything to list, and so whether the menu offers it. */
fun hasFiles(isPrivate: Boolean = false) = Memory.files.isNotEmpty() || coming(isPrivate).isNotEmpty() || Unfinished.waiting(isPrivate).isNotEmpty()

/** The files on their way. One from a private tab is listed only in a private tab. */
internal fun coming(isPrivate: Boolean) = Work.running.filter { !it.isCopy && (isPrivate || !it.isPrivate) }

/** Posted when a download that took a while ends, for whoever has gone on to something else. */
fun announceFile(name: String, said: String, isPrivate: Boolean) {
    val notifications = App.context.getSystemService(NotificationManager::class.java)
    notifications.createNotificationChannel(NotificationChannel(DOWNLOAD_CHANNEL, App.context.getString(R.string.saving), NotificationManager.IMPORTANCE_LOW))
    // Notifications can be read by whoever holds the phone.
    notifications.notify(name, FILE_NOTICE, Notification.Builder(App.context, DOWNLOAD_CHANNEL).setSmallIcon(R.drawable.notification)
        .setContentTitle(if (isPrivate) "Private file" else name).setContentText(said).setContentIntent(openFiles()).setAutoCancel(true).build())
}

fun openFiles(): PendingIntent = PendingIntent.getActivity(App.context, 0, Intent(SHOW_FILES).forBrowser(App.context), PendingIntent.FLAG_IMMUTABLE)

const val SHOW_FILES = "app.visor.FILES"
private const val FILE_NOTICE = 4
