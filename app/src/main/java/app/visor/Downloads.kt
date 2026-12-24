package app.visor

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.StatFs
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.dash.manifest.DashManifest
import androidx.media3.exoplayer.hls.HlsManifest
import androidx.media3.exoplayer.offline.DefaultDownloadIndex
import androidx.media3.exoplayer.offline.DefaultDownloaderFactory
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadHelper
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import java.io.File
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

const val DOWNLOAD_CHANNEL = "downloads"
const val PAUSED_BY_USER = 1
const val SAVING = "Saving now"
/** How many connections one download uses. More of them gain little, and some websites refuse them. */
const val CONNECTIONS = 6
/** Opens the app at the saved videos. */
const val SHOW_SAVED = "app.visor.SAVED"

/** Saves videos inside the app with every audio language. A download continues where it stopped. */
object Downloads {
    private val context get() = App.context
    private val folder by lazy { File(context.getExternalFilesDir(null) ?: context.filesDir, "videos") }
    private val database by lazy { StandaloneDatabaseProvider(context) }
    private val cache by lazy { SimpleCache(folder, NoOpCacheEvictor(), database) }

    val manager: DownloadManager by lazy {
        DownloadManager(context, DefaultDownloadIndex(database)) { request ->
            val video = Video.from(request.data)
            val source = source(video, isSaving = true)
            // Each download has its own threads, so a large one never holds up a small one. They end when it does.
            val threads = ThreadPoolExecutor(CONNECTIONS, CONNECTIONS, 5, TimeUnit.SECONDS, LinkedBlockingQueue()).apply { allowCoreThreadTimeOut(true) }
            if (video.kind == "file") PartsDownloader(request.toMediaItem(), source, threads) { Network.sizeInParts(video) }
            else DefaultDownloaderFactory(source, threads).createDownloader(request)
        }.apply {
            maxParallelDownloads = 3
            minRetryCount = 5
            addListener(object : DownloadManager.Listener {
                override fun onDownloadChanged(manager: DownloadManager, download: Download, finalException: Exception?) = announce(download)
            })
        }
    }

    /** Reads saved parts from the phone and only missing parts from the website. */
    fun source(video: Video, isSaving: Boolean = false): CacheDataSource.Factory =
        CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(Network.source(video, isSaving))

    fun all(): List<Download> {
        val list = mutableListOf<Download>()
        runCatching { manager.downloadIndex.getDownloads().use { while (it.moveToNext()) list += it.download } }
        // The list on disk lags behind, so progress comes from the running downloads.
        val running = manager.currentDownloads.associateBy { it.request.id }
        return list.map { running[it.request.id] ?: it }.filter { it.state != Download.STATE_REMOVING }.sortedByDescending { it.startTimeMs }
    }

    /** Starts a download with a picture of at most [height], where [ORIGINAL] is the best there is. No [languages] means all of them. [done] receives a sentence for the user. */
    fun add(video: Video, height: Int = Memory.downloadHeight, languages: Set<String> = emptySet(), done: (String) -> Unit) {
        if (video.isProtected) return done("This video is protected, so it plays only on its own page.")
        if (video.live) return done("This is a live stream. It can be saved once it has ended.")
        if (video.size > 0 && video.size > freeSpace - 200_000_000) return done("There is not enough free space for ${readableSize(video.size)}.")
        if (video.kind == "file") {
            start(DownloadRequest.Builder(video.url, Uri.parse(video.url)).setMimeType(video.type.takeIf(MimeTypes::isVideo)).setData(video.toBytes()).build())
            return done(SAVING)
        }
        val choice = DownloadHelper.DEFAULT_TRACK_SELECTOR_PARAMETERS.buildUpon().setQuality(height)
            .setPreferredAudioLanguages(*video.languages.filter { languageName(it) in languages }.toTypedArray()).build()
        val helper = DownloadHelper.Factory().setDataSourceFactory(Network.source(video)).setRenderersFactory(DefaultRenderersFactory(context))
            .setTrackSelectionParameters(choice).create(mediaItem(video))
        helper.prepare(object : DownloadHelper.Callback {
            override fun onPrepared(helper: DownloadHelper, tracksInfoAvailable: Boolean) {
                val message = runCatching { choose(helper, video, choice, languages, tracksInfoAvailable) }.getOrDefault("This video could not be saved.")
                helper.release()
                done(message)
            }

            override fun onPrepareError(helper: DownloadHelper, error: IOException) {
                helper.release()
                done("The website did not hand over this video. Play it on the page once, then try again.")
            }
        })
    }

    private fun choose(helper: DownloadHelper, video: Video, choice: TrackSelectionParameters, wanted: Set<String>, hasTracks: Boolean): String {
        val manifest = helper.manifest
        if (manifest is HlsManifest && !manifest.mediaPlaylist.hasEndTag || manifest is DashManifest && manifest.dynamic) return "This is a live stream. It can be saved once it has ended."
        if (hasTracks) {
            val formats = (0 until helper.periodCount).flatMap { helper.getTracks(it).groups }.flatMap { group -> List(group.length) { group.type to group.getTrackFormat(it) } }
            if (formats.any { it.second.drmInitData != null }) return "This video is protected, so it plays only on its own page."
            fun languages(type: Int) = formats.filter { it.first == type }.mapNotNull { it.second.language }.distinct()
            for (period in 0 until helper.periodCount) helper.replaceTrackSelections(period, choice)
            languages(C.TRACK_TYPE_AUDIO).let { all -> all.filter { languageName(it) in wanted }.ifEmpty { all } }.let { if (it.size > 1) helper.addAudioLanguagesToSelection(*it.toTypedArray()) }
            languages(C.TRACK_TYPE_TEXT).let { if (it.isNotEmpty()) helper.addTextLanguagesToSelection(false, *it.toTypedArray()) }
        }
        val kept = video.languages.filter { languageName(it) in wanted }.ifEmpty { video.languages }
        start(helper.getDownloadRequest(video.url, video.copy(languages = kept).toBytes()))
        return SAVING
    }

    fun mediaItem(video: Video): MediaItem = MediaItem.Builder().setUri(video.url).setMimeType(when (video.kind) {
        "hls" -> MimeTypes.APPLICATION_M3U8
        "dash" -> MimeTypes.APPLICATION_MPD
        else -> null
    }).build()

    fun start(request: DownloadRequest) = DownloadService.sendAddDownload(context, DownloadsService::class.java, request, false)
    fun pause(id: String) = DownloadService.sendSetStopReason(context, DownloadsService::class.java, id, PAUSED_BY_USER, false)
    fun resume(id: String) = DownloadService.sendSetStopReason(context, DownloadsService::class.java, id, Download.STOP_REASON_NONE, false)
    fun remove(id: String) {
        DownloadService.sendRemoveDownload(context, DownloadsService::class.java, id, false)
        Pictures.forget(id)
        Memory.setLength(id, 0)
        Memory.setPosition(id, 0)
        if (Memory.last?.key == id) Memory.last = null
    }

    fun find(id: String): Download? = all().firstOrNull { it.request.id == id && it.state == Download.STATE_COMPLETED }

    val freeSpace get() = StatFs(context.filesDir.path).availableBytes

    /** Picks up downloads that were interrupted when the phone closed the app. */
    fun continueUnfinished() = runCatching { DownloadService.start(context, DownloadsService::class.java) }

    fun openList(): PendingIntent = PendingIntent.getActivity(context, 0, Intent(context, BrowserActivity::class.java).setAction(SHOW_SAVED), PendingIntent.FLAG_IMMUTABLE)

    private fun announce(download: Download) {
        val title = Video.from(download.request.data).title
        val helper = DownloadNotificationHelper(context, DOWNLOAD_CHANNEL)
        val notification = when (download.state) {
            Download.STATE_COMPLETED -> helper.buildDownloadCompletedNotification(context, R.drawable.notification, openList(), title)
            Download.STATE_FAILED -> helper.buildDownloadFailedNotification(context, R.drawable.notification, openList(), title)
            else -> return
        }
        context.getSystemService(NotificationManager::class.java).notify(download.request.id.hashCode(), notification)
    }
}

class DownloadsService : DownloadService(1, DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL, DOWNLOAD_CHANNEL, R.string.saving, 0) {
    private val notifications by lazy { DownloadNotificationHelper(this, DOWNLOAD_CHANNEL) }

    override fun getDownloadManager() = Downloads.manager.apply { resumeDownloads() }
    override fun getScheduler() = null
    override fun getForegroundNotification(downloads: MutableList<Download>, notMetRequirements: Int): Notification {
        val name = downloads.singleOrNull { it.state == Download.STATE_DOWNLOADING }?.let { Video.from(it.request.data).title }
        return notifications.buildProgressNotification(this, R.drawable.notification, Downloads.openList(), name, downloads, notMetRequirements)
    }

    /** Android limits how long an app may work in the background. The rest continues when Visor is opened again. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        Downloads.manager.pauseDownloads()
        stopSelf()
    }
}
