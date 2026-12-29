package app.visor

import android.app.ActivityManager
import android.app.NotificationManager
import android.content.ContentUris
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Finished downloads go on to the phone's own folder, one at a time, and what Oriel knew about each goes with it. The working copy
 * leaves only once the file is there. Until then it plays as before, and the list of downloads says why it waits.
 */
object Moving {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    /** Tests of the downloading alone switch this off. */
    var isOn = true

    /** Where a saved video is on the phone now, with its height. Or null. */
    class There(val place: Uri, val height: Int)

    fun savedAs(id: String): There? = Memory.savedAs(id)?.let { line ->
        val place = Uri.parse(line.substringAfter('\t'))
        // Deleted in another app meanwhile, it may be saved once more.
        val isThere = runCatching { App.context.contentResolver.query(place, arrayOf(MediaStore.MediaColumns._ID), null, null, null)?.use { it.moveToFirst() } == true }.getOrDefault(false) && !Export.isBinned(place)
        There(place, line.substringBefore('\t').toIntOrNull() ?: 0).takeIf { isThere }
    }

    fun all(downloads: List<Download>) = downloads.filter { it.state == Download.STATE_COMPLETED }.sortedBy { it.startTimeMs }.forEach(::start)

    fun start(download: Download) {
        if (!isOn) return
        val id = download.request.id
        // It is on the phone already, and only the working copy was still in use.
        if (savedAs(id) != null) return letGo(id)
        val video = Downloads.video(download.request)
        val task = Work.begin(id, video.title, isCopy = true) ?: return
        Memory.setUnmoved(id, null)
        worker.execute {
            var said: String? = null
            val made = try {
                // One that was copied to the phone before, with nothing left out, is not written once more.
                // No number for this last step: the download has just reached 100%, and a second count would start again at 0.
                copied(download, video) ?: Finish.write(download, { if (task.isCancelled) throw IOException() }) {}
            } catch (problem: Exception) {
                said = (problem as? Finish.Failed)?.message
                if (said == null && !task.isCancelled) android.util.Log.w("Oriel", "Not saved to the phone", problem)
                null
            }
            main.post {
                Work.end(task)
                if (made == null) Memory.setUnmoved(id, said ?: if (task.isCancelled) "Not saved to your phone yet." else "It could not be saved to your phone. It still plays in Oriel.")
                else placed(download, video, made)
            }
        }
    }

    /** For tests: waits until what was begun has been written. */
    fun await() { worker.submit {}.get(1, TimeUnit.MINUTES) }

    private fun copied(download: Download, video: Video): Finish.Made? {
        val id = download.request.id
        val place = Memory.copy(id)?.let(Uri::parse)?.takeIf { Export.hasCopy(id) && Export.lacking(download, video).isEmpty() } ?: return null
        val name = Export.nameAt(place, Export.fileName(video.title, video.extension()))
        // The subtitle files that lie beside it are Oriel's own, so Android shows them to it.
        val words = if (!Memory.hasWords(id)) emptyList() else runCatching {
            val base = name.substringBeforeLast('.')
            val files = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            App.context.contentResolver.query(files, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME), "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?", arrayOf("${Environment.DIRECTORY_MOVIES}/Oriel/", "$base.%"), null)?.use { row ->
                buildList {
                    while (row.moveToNext()) {
                        val file = row.getString(1)
                        val kind = subtitleType(file) ?: continue
                        add(Subtitle(ContentUris.withAppendedId(files, row.getLong(0)).toString(), file.removePrefix("$base.").substringBeforeLast('.'), kind = kind))
                    }
                }
            }
        }.getOrNull().orEmpty()
        return Finish.Made(place, name, words, false)
    }

    private fun placed(download: Download, video: Video, made: Finish.Made) {
        val id = download.request.id
        // The list of the phone's videos calls it by another address than the one it was made with.
        val place = Folder.media(made.place)
        Memory.setSavedAs(id, "${video.height}\t$place")
        Memory.setBeside(place.toString(), made.words)
        val size = runCatching { App.context.contentResolver.openFileDescriptor(place, "r")!!.use { it.statSize } }.getOrNull()?.takeIf { it > 0 } ?: download.bytesDownloaded
        Memory.keepFiles(listOf(Memory.Kept(made.name, place.toString(), size, download.startTimeMs)) + Memory.files.filter { it.uri != place.toString() })
        letGo(id)
        val note = DownloadNotificationHelper(App.context, DOWNLOAD_CHANNEL).buildDownloadCompletedNotification(App.context, R.drawable.notification, Downloads.openList(),
            if (made.areWordsLeftOut) "${video.title}: its subtitles could not be saved" else video.title)
        App.context.getSystemService(NotificationManager::class.java).notify(id.hashCode(), note)
    }

    /** A service that works in the background ranks above what is merely visible, so the two are named and not compared. */
    internal fun isOnScreen(importance: Int) = importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND || importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE

    /** Removes the working copies that could not be removed while Oriel was not on the screen. */
    fun tidy(downloads: List<Download>) = downloads.filter { it.state == Download.STATE_COMPLETED }.forEach { letGo(it.request.id) }

    /** Takes what belongs to the video over to the file, and removes the working copy. A player that has it open keeps it until it is closed. */
    fun letGo(id: String) {
        val there = savedAs(id) ?: return
        if (PlayerActivity.holds(id) || Listening.item?.key == id) return
        // Removing the copy starts the downloads service, which Android refuses to an app that is not on the screen: Oriel would
        // crash. The copy then stays until Oriel is in front again.
        if (!isOnScreen(ActivityManager.RunningAppProcessInfo().also(ActivityManager::getMyMemoryState).importance)) return
        carry(id, there.place.toString())
        Downloads.remove(id)
    }

    /** Where it was stopped, favourites, playlists and the rest go by the file's address from now on. */
    private fun carry(from: String, to: String) {
        Memory.position(from).takeIf { it > 0 }?.let { Memory.setPosition(to, it) }
        Memory.length(from).takeIf { it > 0 }?.let { Memory.setLength(to, it) }
        if (Memory.isFavourite(from)) Memory.setFavourite(to, true)
        if (Memory.isDone(from)) Memory.setDone(to, true)
        // One that was played is not new again as a file.
        Memory.markSeen(to)
        Memory.marks(from).takeIf { it.isNotEmpty() }?.let { Memory.setMarks(to, it) }
        Memory.setChoices(to, Memory.choices(from))
        if (Memory.knowsShape(from)) Memory.setTall(to, Memory.isTall(from))
        if (Memory.playlists.any { from in it.keys }) Memory.playlists = Memory.playlists.map { list -> list.copy(keys = list.keys.map { if (it == from) to else it }) }
        Memory.moveFilm(from, to)
        PlayerActivity.moved(from)
    }
}
