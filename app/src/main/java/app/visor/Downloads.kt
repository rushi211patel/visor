package app.visor

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.dash.manifest.DashManifest
import androidx.media3.exoplayer.hls.HlsManifest
import androidx.media3.exoplayer.offline.DefaultDownloadIndex
import androidx.media3.exoplayer.offline.DefaultDownloaderFactory
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadHelper
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadProgress
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.offline.Downloader
import androidx.media3.exoplayer.offline.WritableDownloadIndex
import androidx.media3.exoplayer.scheduler.Requirements
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

const val DOWNLOAD_CHANNEL = "downloads"
const val PAUSED_BY_USER = 1
/** The phone is almost full. */
const val NO_SPACE = 2
/** Waits for Wi-Fi, so that it does not use mobile data. */
const val NO_WIFI = 3
const val SAVING_LATER = "It starts by itself on Wi-Fi."
const val SAVING = "Saving now"
/** The answers after which there is something to see in the list of saved videos. */
val IN_LIST = listOf(SAVING, SAVING_LATER, "This video is already saved.", "This video is being saved already.")
/** How many times a download that got no answer is tried again by itself. */
private const val RETRIES = 3
/** How many connections one download uses. More of them gain little, and some websites refuse them. */
const val CONNECTIONS = 6
private const val SAVES_AT_ONCE = 3
private const val PAUSE_ALL = "app.visor.PAUSE_ALL"
/** Opens the app at the saved videos. */
const val SHOW_SAVED = "app.visor.SAVED"

/** Never less than this stays free on the phone. */
private const val SPACE_KEPT = 200_000_000L
private const val CHECK_EVERY = 8_000_000L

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
            fun inParts(item: MediaItem, measure: () -> Long) = PartsDownloader(item, source, Network.source(video, isSaving = true), threads, measure).apply { onStartedAgain = { startedAgain += request.id } }
            val sound = video.sound
            WithRoom(if (video.kind != "file") DefaultDownloaderFactory(source, threads).createDownloader(request) else {
                val picture = inParts(request.toMediaItem()) { Network.sizeInParts(video) }
                if (sound == null) picture else {
                    val item = MediaItem.Builder().setUri(sound.url).setCustomCacheKey(soundKey(request.customCacheKey ?: request.uri.toString())).build()
                    BothDownloader(picture, inParts(item) { Network.sizeInParts(video.copy(url = sound.url, asked = "")) }, sound.size)
                }
            })
        }.apply {
            maxParallelDownloads = SAVES_AT_ONCE
            requirements = Requirements(Requirements.NETWORK)
            minRetryCount = 5
            addListener(object : DownloadManager.Listener {
                override fun onDownloadChanged(manager: DownloadManager, download: Download, finalException: Exception?) {
                    if (download.state == Download.STATE_FAILED) Memory.setTrouble(download.request.id, troubleOf(finalException))
                    if (download.state == Download.STATE_COMPLETED) { forgetSecrets(download); Pictures.noteShape(download); Moving.start(download) }
                    announce(download)
                    planResume(manager)
                }
                override fun onDownloadRemoved(manager: DownloadManager, download: Download) { afterRemoval.remove(download.request.id)?.invoke(); planResume(manager) }
            })
        }
    }

    private fun planResume(manager: DownloadManager) = ResumeService.plan(context, ResumeService.isNeeded(manager.currentDownloads), manager.requirements)

    /** What a video that waits is waiting for. */
    fun waitingFor(): String = manager.notMetRequirements.let {
        if (it and Requirements.NETWORK != 0) "Waiting for the internet" else "Waiting for its turn"
    }

    /** From the notification. Each can go on again from its card. */
    fun pauseAll() = manager.currentDownloads.filter { it.stopReason == Download.STOP_REASON_NONE && it.state != Download.STATE_REMOVING }.forEach { manager.setStopReason(it.request.id, PAUSED_BY_USER) }

    /** Downloads that had to begin again, because the website changed the file. Said on their card while they run. */
    val startedAgain: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** What to do once a download and its parts are gone. */
    private val afterRemoval = HashMap<String, () -> Unit>()

    /** Stops all saving a while before the phone is full, so that everything else on it still works. What is saved so far stays. */
    private class WithRoom(private val saver: Downloader) : Downloader by saver {
        override fun download(listener: Downloader.ProgressListener?) {
            var next = 0L
            saver.download { length, bytes, percent ->
                listener?.onProgress(length, bytes, percent)
                if (bytes >= next) {
                    next = bytes + CHECK_EVERY
                    if (freeSpace < SPACE_KEPT) context.mainExecutor.execute(::stopForSpace)
                }
            }
        }
    }

    /** Only what is running or waiting. What the user paused stays paused, also after there is room again. */
    private fun stopForSpace() = manager.currentDownloads.filter { it.stopReason == Download.STOP_REASON_NONE && it.state != Download.STATE_REMOVING }
        .forEach { manager.setStopReason(it.request.id, NO_SPACE) }

    /** Why a download failed, as far as that changes what the user can do about it. */
    enum class Trouble { NONE, LINK, SPACE, CONNECTION, OTHER }

    fun troubleOf(problem: Throwable?): Trouble {
        val causes = generateSequence(problem) { it.cause }.take(20).toList()
        val status = causes.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode
        return when {
            status in listOf(401, 403, 404, 410) -> Trouble.LINK
            causes.any { it.message.orEmpty().contains("ENOSPC") || it.message.orEmpty().contains("No space left") } || freeSpace < SPACE_KEPT / 2 -> Trouble.SPACE
            status != null || causes.any { it is HttpDataSource.HttpDataSourceException } -> Trouble.CONNECTION
            else -> Trouble.OTHER
        }
    }

    /** How long an unfinished download keeps the sign-in that it needs to go on. */
    private const val SIGN_IN_KEPT = 7 * 24 * 60 * 60 * 1000L

    /** One that has not moved for a week gives it up. Saving it from its page again signs it in anew. */
    fun expireSignIns(now: Long = System.currentTimeMillis()) = all().filter {
        (it.state == Download.STATE_FAILED || it.state == Download.STATE_STOPPED) && now - it.updateTimeMs > SIGN_IN_KEPT && Video.from(it.request.data).sessions.isNotEmpty()
    }.forEach { rewrite(it, Video.from(it.request.data).copy(sessions = emptyMap())) }

    /** A saved video plays without the website, so nothing of its sign-in stays on the phone. */
    private fun forgetSecrets(download: Download) = rewrite(download, Video.from(download.request.data).withoutSecrets())

    /** Writes what is remembered about a download that is not running, and leaves the rest as it is. */
    private fun rewrite(download: Download, video: Video) = runCatching {
        val clean = with(download.request, video)
        val progress = DownloadProgress().apply { bytesDownloaded = download.bytesDownloaded; percentDownloaded = download.percentDownloaded }
        (manager.downloadIndex as WritableDownloadIndex).putDownload(Download(clean, download.state, download.startTimeMs, download.updateTimeMs, download.contentLength, download.stopReason, download.failureReason, progress))
    }

    /** [request] with [video] as what is remembered of it. */
    private fun with(request: DownloadRequest, video: Video) = DownloadRequest.Builder(request.id, request.uri).setMimeType(request.mimeType)
        .setStreamKeys(request.streamKeys).setKeySetId(request.keySetId).setCustomCacheKey(request.customCacheKey).setData(video.toBytes()).build()

    /** How much of one file is saved, from its start. Null where nothing is, or where a piece in the middle is missing. */
    fun savedLength(key: String) = cache.getCachedLength(key, 0, Long.MAX_VALUE).takeIf { it > 0 && it == cache.getCachedBytes(key, 0, Long.MAX_VALUE) }

    /** Reads saved parts from the phone and only missing parts from the website. */
    fun source(video: Video, isSaving: Boolean = false): CacheDataSource.Factory =
        CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(Network.source(video, isSaving)).apply {
            // The pieces of a stream are kept by their address, so those of a download apart get a name of their own.
            if (video.apart && video.kind != "file") setCacheKeyFactory { it.key ?: "apart ${it.uri}" }
        }

    fun all(): List<Download> = mutableListOf<Download>().let { read(it); asNow(it) }

    /** Like [all], but null where not all of it could be read. For what deletes or leaves out by this list. */
    fun whole(): List<Download>? = mutableListOf<Download>().let { if (read(it)) asNow(it) else null }

    private fun read(list: MutableList<Download>) = runCatching { manager.downloadIndex.getDownloads().use { while (it.moveToNext()) list += it.download } }.isSuccess

    private fun asNow(list: List<Download>): List<Download> {
        // The list on disk lags behind, so progress comes from the running downloads.
        val running = manager.currentDownloads.associateBy { it.request.id }
        return list.map { running[it.request.id] ?: it }.filter { it.state != Download.STATE_REMOVING }.sortedByDescending { it.startTimeMs }
    }

    /** The name of a download says nothing about where it is from. */
    private fun nameFor(url: String) = MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).take(16).joinToString("") { "%02x".format(it) }

    /**
     * A download of the same video. Its link may be another one by now, but the page, the name of the file and the size to the last byte are the same.
     * That is still a guess, so what is already saved is compared with what the website hands over before it goes on.
     */
    fun known(video: Video, among: List<Download> = all()): Download? {
        return among.firstOrNull { it.request.uri == Uri.parse(video.url) } ?: among.firstOrNull {
            it.state != Download.STATE_COMPLETED && video.kind == "file" && video.size > 0 &&
                Video.from(it.request.data).run { kind == "file" && size == video.size && fileName == video.fileName && page.isNotEmpty() && page == video.page }
        }
    }

    /** The name for a new download of [video]. */
    private fun newName(video: Video) = nameFor(video.url)

    /** The name under which [add] saves this video, so that its progress can be followed. */
    fun idOf(from: Video, height: Int): String = from.inQuality(height).let { known(it)?.request?.id ?: newName(it) }

    /** The download of that name as it stands: the running one where there is one, else the one on the list. */
    fun of(id: String): Download? = manager.currentDownloads.firstOrNull { it.request.id == id } ?: runCatching { manager.downloadIndex.getDownload(id) }.getOrNull()

    /** Why saving [video] once more would bring nothing, where [old] is what is held of it. Null where it would bring something. */
    private fun heldAlready(video: Video, old: Download?, height: Int): String? = when (old?.state) {
        // A stream can still get a better picture than the one that is saved.
        Download.STATE_COMPLETED -> "This video is already saved.".takeIf { video.kind == "file" || Video.from(old.request.data).height.let { had -> had > 0 && had >= (video.heights.firstOrNull { height <= 0 || it <= height } ?: 0) } }
        Download.STATE_DOWNLOADING, Download.STATE_QUEUED -> "This video is being saved already."
        else -> null
    }

    /** Whether the file on the phone is as good as what would be saved. */
    private fun isOnPhone(video: Video, height: Int): Boolean {
        val there = Moving.savedAs(newName(video)) ?: return false
        return video.kind == "file" || there.height > 0 && there.height >= (video.heights.firstOrNull { height <= 0 || it <= height } ?: 0)
    }

    /** Whether [add] would bring nothing new, so that there is no mobile data to ask about. */
    fun isHeld(from: Video, height: Int): Boolean = from.inQuality(height).let { video -> known(video).let { old -> heldAlready(video, old, from.usual(height)) != null || old == null && isOnPhone(video, from.usual(height)) } }

    /** Starts a download with a picture of at most [height], where [ORIGINAL] is the best there is. No [languages] means all of them. [done] receives a sentence for the user. */
    fun add(from: Video, quality: Int = Memory.downloadHeight, languages: Set<String> = emptySet(), waitsForWifi: Boolean = false, done: (String) -> Unit) {
        val height = from.usual(quality)
        // What a private tab saves is a download like any other.
        val video = from.inQuality(height).copy(isPrivate = false)
        val saving = if (waitsForWifi) SAVING_LATER else SAVING
        if (video.isProtected) return done("This video is protected, so it plays only on its own page.")
        if (video.live) return done("This is a live stream. It can be saved once it has ended.")
        val old = known(video)
        heldAlready(video, old, height)?.let { return done(it) }
        if (old == null && isOnPhone(video, height)) return done("This video is already saved.")
        // A better one than what is on the phone is a new download.
        if (old == null) Memory.setSavedAs(newName(video), null)
        // What an earlier version began apart stays where its pieces are.
        val apart = video.kind != "file" && old?.let { Video.from(it.request.data).apart } == true
        val kept = video.copy(apart = apart)
        val size = video.sizeIn(height) - (old?.bytesDownloaded ?: 0)
        if (size > 0 && !fits(size)) return done("There is not enough free space for ${readableSize(size)}.")
        // Subtitles that the website has apart are fetched first, so that they are on the phone with their video.
        // Not while it waits for Wi-Fi: they are fetched when it goes on.
        if (!waitsForWifi && video.subtitles.any { !it.url.startsWith("file:") }) {
            val id = old?.request?.id ?: newName(video)
            thread {
                val words = SubtitleFiles.keep(video, id)
                context.mainExecutor.execute { add(video.copy(subtitles = words), height, languages, waitsForWifi, done) }
            }
            return
        }
        if (video.kind == "file") {
            // A fresh link goes on with what the old one began.
            val name = old?.request?.id ?: newName(video)
            val key = if (old == null) name else old.request.customCacheKey ?: old.request.uri.toString()
            start(DownloadRequest.Builder(name, Uri.parse(video.url)).setMimeType(video.type.takeIf(MimeTypes::isVideo)).setCustomCacheKey(key).setData(kept.toBytes()).build(), waitsForWifi)
            return done(saving)
        }
        val choice = DownloadHelper.DEFAULT_TRACK_SELECTOR_PARAMETERS.buildUpon().setQuality(height)
            .setPreferredAudioLanguages(*video.languages.filter { languageName(it) in languages }.toTypedArray()).build()
        val helper = DownloadHelper.Factory().setDataSourceFactory(Network.source(video)).setRenderersFactory(renderers(context))
            .setTrackSelectionParameters(choice).create(mediaItem(video))
        helper.prepare(object : DownloadHelper.Callback {
            override fun onPrepared(helper: DownloadHelper, tracksInfoAvailable: Boolean) {
                val message = runCatching { choose(helper, kept, choice, languages, tracksInfoAvailable, old?.request?.id ?: newName(kept), saving, waitsForWifi) }.getOrDefault("This video could not be saved.")
                helper.release()
                done(message)
            }

            override fun onPrepareError(helper: DownloadHelper, error: IOException) {
                helper.release()
                done("The website did not hand over this video. Play it on the page once, then try again.")
            }
        })
    }

    private fun choose(helper: DownloadHelper, video: Video, choice: TrackSelectionParameters, wanted: Set<String>, hasTracks: Boolean, name: String, saving: String, waitsForWifi: Boolean): String {
        var height = 0
        val manifest = helper.manifest
        if (manifest is HlsManifest && !manifest.mediaPlaylist.hasEndTag || manifest is DashManifest && manifest.dynamic) return "This is a live stream. It can be saved once it has ended."
        if (hasTracks) {
            val formats = (0 until helper.periodCount).flatMap { helper.getTracks(it).groups }.flatMap { group -> List(group.length) { group.type to group.getTrackFormat(it) } }
            if (formats.any { it.second.drmInitData != null }) return "This video is protected, so it plays only on its own page."
            fun languages(type: Int) = formats.filter { it.first == type }.mapNotNull { it.second.language }.distinct()
            for (period in 0 until helper.periodCount) helper.replaceTrackSelections(period, choice)
            height = (0 until helper.periodCount).flatMap { period -> (0 until helper.getMappedTrackInfo(period).rendererCount).flatMap { helper.getTrackSelections(period, it) } }.maxOfOrNull { it.selectedFormat.height } ?: 0
            languages(C.TRACK_TYPE_AUDIO).let { all -> all.filter { languageName(it) in wanted }.ifEmpty { all } }.let { if (it.size > 1) helper.addAudioLanguagesToSelection(*it.toTypedArray()) }
            languages(C.TRACK_TYPE_TEXT).let { if (it.isNotEmpty()) helper.addTextLanguagesToSelection(false, *it.toTypedArray()) }
        }
        val spoken = video.languages.filter { languageName(it) in wanted }.ifEmpty { video.languages }
        start(helper.getDownloadRequest(name, video.copy(languages = spoken, height = maxOf(height, 0)).toBytes()), waitsForWifi)
        return saving
    }

    fun mediaItem(video: Video): MediaItem = MediaItem.Builder().setUri(video.url).setMimeType(when (video.kind) {
        "hls" -> MimeTypes.APPLICATION_M3U8
        "dash" -> MimeTypes.APPLICATION_MPD
        // A file of the phone that describes a stream has no name that would say so.
        else -> video.type.takeIf { it == MimeTypes.APPLICATION_M3U8 || it == MimeTypes.APPLICATION_MPD }
    }).build().withSound(video)

    fun start(request: DownloadRequest, waitsForWifi: Boolean = false) {
        // Saving on mobile data, or choosing "now", is a yes to it for this video.
        Memory.setMayUseData(request.id, !waitsForWifi && isOnData)
        // Asked for now: once the video is saved, the address of its picture is forgotten.
        // One that waits for Wi-Fi takes only a picture that is here already.
        Video.from(request.data).let { if (!waitsForWifi || Posters.isHere(it)) Pictures.keepPoster(request.id, it) }
        DownloadService.sendAddDownload(context, DownloadsService::class.java, request, if (waitsForWifi) NO_WIFI else Download.STOP_REASON_NONE, false)
    }

    fun pause(id: String) = stop(id, PAUSED_BY_USER)

    /** The user's own "go on", which is a yes to mobile data where the phone is on it. */
    fun resume(id: String) {
        if (isOnData) Memory.setMayUseData(id, true)
        goOn(id)
    }

    /** Those whose subtitles are on the way. */
    private val fetching = HashSet<String>()

    /** Lets a download go on. What was left out while it waited, so as not to use mobile data, is fetched first. */
    private fun goOn(id: String) {
        val waiting = of(id)?.takeIf { it.state == Download.STATE_STOPPED } ?: return stop(id, Download.STOP_REASON_NONE)
        val video = Video.from(waiting.request.data)
        Pictures.keepPoster(id, video)
        if (video.subtitles.all { it.url.startsWith("file:") }) return stop(id, Download.STOP_REASON_NONE)
        if (!fetching.add(id)) return
        thread {
            val words = SubtitleFiles.keep(video, id)
            context.mainExecutor.execute {
                fetching -= id
                // Paused or deleted meanwhile, or back on mobile data: it stays as it is.
                val now = of(id)?.takeIf { it.state == Download.STATE_STOPPED && it.stopReason == waiting.stopReason } ?: return@execute
                if (waiting.stopReason == NO_WIFI && Memory.asksOnData && isOnData && !Memory.mayUseData(id)) return@execute
                val request = with(now.request, Video.from(now.request.data).copy(subtitles = words))
                runCatching { DownloadService.sendAddDownload(context, DownloadsService::class.java, request, Download.STOP_REASON_NONE, false) }
            }
        }
    }

    private fun stop(id: String, reason: Int) = DownloadService.sendSetStopReason(context, DownloadsService::class.java, id, reason, false)

    /** Mobile data, or a Wi-Fi that counts what is used, such as another phone's hotspot. */
    val isOnData get() = context.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered

    /**
     * What waits for Wi-Fi goes on once there is one. What was saving over it waits again when the phone moves to mobile data,
     * unless the user said yes to that.
     */
    fun followNetwork(onData: Boolean = isOnData) {
        val list = all()
        if (!onData || !Memory.asksOnData) list.filter { it.state == Download.STATE_STOPPED && it.stopReason == NO_WIFI }.forEach { runCatching { goOn(it.request.id) } }
        else list.filter { it.state in listOf(Download.STATE_DOWNLOADING, Download.STATE_QUEUED, Download.STATE_RESTARTING) && !Memory.mayUseData(it.request.id) }
            .forEach { runCatching { stop(it.request.id, NO_WIFI) } }
        Unfinished.follow(onData)
    }

    /** The next lower quality that the website offers for a download that did not work out, or 0. */
    fun lowerThan(video: Video): Int = video.offered.firstOrNull { it < (video.height.takeIf { height -> height > 0 } ?: video.offered.first()) } ?: 0

    /** Begins again in a lower quality, only ever because the user asked for it. The parts of the first try go first, so that none are mixed. */
    fun saveLower(download: Download, done: (String) -> Unit) {
        val video = Video.from(download.request.data)
        val height = lowerThan(video)
        afterRemoval[download.request.id] = { add(video.copy(height = 0), height, video.languages.map(::languageName).toSet(), done = done) }
        // The same video keeps the same name, so its subtitles are the next one's too.
        remove(download.request.id, keepsSubtitles = true)
    }

    fun remove(id: String, keepsSubtitles: Boolean = false) {
        if (!keepsSubtitles) SubtitleFiles.of(id).deleteRecursively()
        DownloadService.sendRemoveDownload(context, DownloadsService::class.java, id, false)
        Pictures.forget(id)
        Memory.setLength(id, 0)
        Memory.setPosition(id, 0)
        Memory.forgetFilm(id)
        Memory.setTrouble(id, Trouble.NONE)
        Memory.setUnmoved(id, null)
        startedAgain -= id
        Memory.setCopy(id, null)
        Memory.setName(id, null)
        Memory.setMarks(id, emptyList())
        if (!keepsSubtitles) Library.forget(id)
    }

    /** What is saved, under the name that the user gave it, if any. */
    fun video(request: DownloadRequest): Video = Video.from(request.data).let { video -> Memory.name(request.id)?.let { video.copy(title = it) } ?: video }

    fun find(id: String): Download? = all().firstOrNull { it.request.id == id && it.state == Download.STATE_COMPLETED }

    val freeSpace get() = StatFs(context.filesDir.path).availableBytes
    val hasRoom get() = freeSpace > SPACE_KEPT * 3 / 2
    /** Whether [bytes] more leave enough free for everything else on the phone. */
    fun fits(bytes: Long) = bytes <= freeSpace - SPACE_KEPT

    /** How often each was tried again by itself, so that a website that keeps refusing is left in peace. */
    private val retries = HashMap<String, Int>()
    private var isWatching = false

    /** Looks out for the internet coming back, for as long as Oriel is open. */
    private fun watchConnection() {
        if (isWatching) return
        context.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            private var hasInternet = false
            private var onData: Boolean? = null
            override fun onCapabilitiesChanged(network: android.net.Network, capabilities: NetworkCapabilities) {
                // Said many times over while nothing changes, so only the step from without to with counts.
                val before = hasInternet
                hasInternet = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                if (hasInternet && !before) { retryAfterConnection(); Unfinished.follow(!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) }
                val isCounted = !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                if (isCounted != onData) { onData = isCounted; followNetwork(isCounted); if (!isCounted) retryAfterConnection() }
            }
            override fun onLost(network: android.net.Network) { hasInternet = false }
        }, Handler(Looper.getMainLooper()))
        isWatching = true
    }

    /** What stopped only because nothing answered goes on by itself, from where it was. */
    fun retryAfterConnection() = all().filter { it.state == Download.STATE_FAILED && Memory.trouble(it.request.id) == Trouble.CONNECTION }.forEach {
        val waits = Memory.asksOnData && isOnData && !Memory.mayUseData(it.request.id)
        // Android refuses this to an app that is not on the screen. Then it happens when Oriel is opened again.
        if (retries.merge(it.request.id, 1, Int::plus)!! <= RETRIES) runCatching { start(it.request, waits) }
    }

    /** Picks up downloads that were interrupted when the phone closed the app, or because it was full. */
    fun continueUnfinished() = runCatching {
        DownloadService.start(context, DownloadsService::class.java)
        watchConnection()
        val saved = all().filter { it.state == Download.STATE_COMPLETED }
        whole()?.let { list -> SubtitleFiles.clearUnused(list.map { it.request.id }) }
        Recording.recover()
        Unfinished.sweep()
        // Android may have closed Oriel between finishing a download and forgetting its sign-in.
        val leftOver = saved.filter { Video.from(it.request.data).run { this != withoutSecrets() } }
        // Both write to the list of downloads, which is never done while the screen waits.
        thread { expireSignIns(); leftOver.forEach(::forgetSecrets) }
        if (hasRoom) all().filter { it.state == Download.STATE_STOPPED && it.stopReason == NO_SPACE }.forEach { goOn(it.request.id) }
        followNetwork()
        // Also what was saved by an earlier version of Oriel.
        Moving.all(all())
    }

    fun openList(): PendingIntent = PendingIntent.getActivity(context, 0, Intent(SHOW_SAVED).forBrowser(context), PendingIntent.FLAG_IMMUTABLE)

    private fun announce(download: Download) {
        // Notifications can be read by whoever holds the phone. What was found in private keeps its name out of them.
        val title = video(download.request).title
        val helper = DownloadNotificationHelper(context, DOWNLOAD_CHANNEL)
        // One that is finished is said to be so by [Moving], once it is on the phone.
        if (download.state != Download.STATE_FAILED) return
        val notification = helper.buildDownloadFailedNotification(context, R.drawable.notification, openList(), title)
        context.getSystemService(NotificationManager::class.java).notify(download.request.id.hashCode(), notification)
    }
}

class DownloadsService : DownloadService(1, DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL, DOWNLOAD_CHANNEL, R.string.saving, 0) {
    private val notifications by lazy { DownloadNotificationHelper(this, DOWNLOAD_CHANNEL) }

    override fun getDownloadManager() = Downloads.manager.apply { resumeDownloads() }
    override fun getScheduler() = null
    override fun getForegroundNotification(downloads: MutableList<Download>, notMetRequirements: Int): Notification {
        val name = downloads.singleOrNull { it.state == Download.STATE_DOWNLOADING }?.let { Downloads.video(it.request).title }
        val notification = notifications.buildProgressNotification(this, R.drawable.notification, Downloads.openList(), name, downloads, notMetRequirements)
        if (downloads.none { it.state == Download.STATE_DOWNLOADING }) return notification
        val pause = PendingIntent.getService(this, 0, Intent(this, DownloadsService::class.java).setAction(PAUSE_ALL), PendingIntent.FLAG_IMMUTABLE)
        // Set, never added: the helper builds on the same notification every time, and added buttons would pile up.
        notification.actions = arrayOf(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_pause), if (downloads.size > 1) "Pause all" else "Pause", pause).build())
        return notification
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Media3 knows nothing of this one, and only keeps the service as it is.
        if (intent?.action == PAUSE_ALL) Downloads.pauseAll()
        return super.onStartCommand(intent, flags, startId)
    }

    /** Android limits how long an app may work in the background. The rest continues when Oriel is opened again. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        Downloads.manager.pauseDownloads()
        stopSelf()
    }
}

/** How fast something is saved. It looks at the last half minute, so a short stop or a fast start does not spoil the guess. */
class Pace {
    private val steps = ArrayDeque<Triple<Long, Long, Float>>()

    fun add(time: Long, bytes: Long, percent: Float) {
        // After a pause or a new start, what was before says nothing any more.
        // The first bytes after a new try count what was saved before, all at once, which says nothing about the speed either.
        if (steps.isNotEmpty() && (time - steps.last().first > 5000 || bytes < steps.last().second || steps.last().second == 0L && bytes > 0)) steps.clear()
        steps += Triple(time, bytes, percent)
        while (time - steps.first().first > 30_000) steps.removeFirst()
    }

    /** "3.4 MB/s, about 4 min left". Null while there is too little to go by. */
    fun describe(): String? {
        val (time, bytes, percent) = steps.lastOrNull() ?: return null
        // The speed is about now, the time that is left about longer.
        val recent = steps.first { time - it.first <= 8000 }
        if (time - recent.first < 2500) return null
        val speed = (bytes - recent.second) * 1000 / (time - recent.first)
        if (speed <= 0) return "waiting for the website"
        val (since, _, from) = steps.first()
        val left = if (time - since < 6000 || percent - from < 0.3f) null else "about ${readableTime(((100 - percent) * (time - since) / (percent - from)).toLong().coerceAtLeast(1000))} left"
        return listOfNotNull(readableSpeed(speed), left).joinToString(", ")
    }
}

fun readableSpeed(bytes: Long) = if (bytes >= 1_000_000) String.format(java.util.Locale.US, "%.1f\u00a0MB/\u2060s", bytes / 1e6) else "${(bytes / 1000).coerceAtLeast(1)}\u00a0KB/\u2060s"
