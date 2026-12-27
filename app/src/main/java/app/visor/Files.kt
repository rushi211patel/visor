package app.visor

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.text.format.DateFormat
import java.util.Date

/** Whether there is anything to list, and so whether the menu offers it. */
fun hasFiles() = Memory.files.isNotEmpty() || Work.running.any { !it.isCopy }

/** The files that websites handed over: what is on its way with how far it is, then what is there. */
fun showFiles(activity: Activity, tell: (String) -> Unit) {
    var watch: () -> Unit = {}
    val sheet = Sheet(activity, "Downloaded files", "In the Downloads folder of your phone.").onClose { Work.listeners -= watch }
    fun open(file: Memory.Kept) {
        val place = Uri.parse(file.uri)
        val type = runCatching { activity.contentResolver.getType(place) }.getOrNull()
        // An app's installer is left to the phone's own files, never one tap from a website.
        if (type == "application/vnd.android.package-archive") return tell("Open it from your phone's Files app.")
        sheet.close()
        runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(place, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }.onFailure { tell("No app on this phone can open it.") }
    }
    fun fill() {
        val coming = Work.running.filter { !it.isCopy }.map { task ->
            val how = if (task.percent >= 0) "${task.percent}%" else if (task.bytes > 0) "${readableSize(task.bytes)} so far" else "Starting"
            Row(task.title, "Downloading, $how", R.drawable.ic_download, action = R.drawable.ic_close, actionLabel = "Cancel ${task.title}", onAction = { Work.cancel(task.key) }, onClick = {})
        }
        val there = Memory.files.map { file ->
            Row(file.name, listOf(readableSize(file.size), DateFormat.getMediumDateFormat(activity).format(Date(file.time))).joinToString(" · "), R.drawable.ic_folder,
                action = R.drawable.ic_close, actionLabel = "Take ${file.name} off this list", onAction = { Memory.keepFiles(Memory.files - file); fill() }, onClick = { open(file) })
        }
        sheet.show(coming + there)
        if (coming.isEmpty() && there.isEmpty()) sheet.setNote("Nothing here.")
    }
    watch = ::fill
    Work.listeners += watch
    fill()
}
