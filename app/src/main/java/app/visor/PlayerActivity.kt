package app.visor

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.util.Rational
import android.view.ContextThemeWrapper
import android.view.GestureDetector
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.OrientationEventListener
import android.view.PixelCopy
import android.view.ScaleGestureDetector
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.CaptioningManager
import android.widget.ImageButton
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.graphics.Insets
import androidx.core.text.buildSpannedString
import androidx.core.text.inSpans
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.Util
import androidx.media3.datasource.ContentDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import app.visor.databinding.PlayerBinding
import app.visor.databinding.SegmentBinding
import app.visor.databinding.SubtitleSizeBinding
import java.util.Formatter
import java.util.Locale
import kotlin.math.abs

/** Upright, the film is on top and its controls are below it. Sideways, the film fills the screen. One player runs on while the two layouts change places. */
class PlayerActivity : ComponentActivity() {
    class Item(var video: Video, val download: DownloadRequest?, val wish: Wish = Wish(), /** From a private tab. Nothing about it is kept, except the place in one that was saved. */ val isPrivate: Boolean = video.isPrivate) {
        /** The list that this one was opened from, with itself in it. */
        var list: List<Item> = emptyList()
        /** Opened to go on where it was, whatever is chosen for other videos. */
        var continues = false
        /** For a video of this phone's list: the name of its file, and the folder that it lies in. */
        var file: String? = null
        var folder: String? = null
        fun beside(step: Int) = list.indexOf(this).let { if (it < 0) null else list.getOrNull(it + step) }
        /** Positions are kept per page, because the address of a video often changes with every visit. */
        val key get() = download?.id ?: video.page.ifEmpty { video.url }
    }

    companion object {
        /** The video for the player, and then the one that is on it, so that a screen built anew goes on with it. Gone when the player closes. */
        private var next: Item? = null
        /** The film on the start screen, until the app closes. */
        var last: Item? = null
        private const val STEP = 10_000L

        /** A video of this phone was renamed meanwhile. The list that is still in memory goes by the new name. */
        fun renamed(key: String, title: String) {
            val kept = last ?: return
            (kept.list + kept).filter { it.key == key }.forEach { it.video = it.video.copy(title = title); it.file = title }
        }

        /** Videos of this phone were moved to the bin meanwhile. That list must not play them again. */
        fun gone(keys: Set<String>) {
            val kept = last ?: return
            if (kept.key in keys) { last = null; return }
            val left = kept.list.filter { it.key !in keys }
            left.forEach { it.list = left }
        }

        /** What was opened from a private tab is not kept, not even in memory. */
        private fun keep(item: Item) { last = item.takeUnless { it.isPrivate } }

        /** Handed over in memory. An address in an intent would end up in the phone's own records. */
        fun open(from: Activity, item: Item, /** A file that another app lets Visor read. The player needs that promise too. */ promised: Uri? = null) {
            next = item
            keep(item)
            from.startActivity(Intent(from, PlayerActivity::class.java).apply { if (promised != null) setData(promised).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) })
        }
    }

    private lateinit var view: PlayerBinding
    private lateinit var player: ExoPlayer
    private lateinit var item: Item
    private val levels by lazy { Levels(this) }
    private val hideControls = Runnable { showControls(false) }
    private val hideHint = Runnable { view.hint.isVisible = false }
    private val tick = object : Runnable {
        override fun run() {
            showTime(); takeEarlyPicture(); checkTimer(); showSaving()
            // The volume may have been turned up with the phone's own buttons.
            if (soundOffer != null && !levels.isSilent) forgetSound()
            view.root.postDelayed(this, 500)
        }
    }
    private var isScrubbing = false
    private var isLocked = false
    /** With a [lower] quality to try, when that may help. It is never taken without asking. */
    private class Problem(val title: String, val detail: String, val canRetry: Boolean, val lower: Int)
    private var problem: Problem? = null
    private val subtitlePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(::addSubtitles) }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        wearTheme()
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        item = next ?: return finish()
        hidePrivate()
        window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        lay()
        start()
        onBackPressedDispatcher.addCallback(this) { goBack() }
    }

    /** The list of open apps shows a picture of each. A private film stays out of it. */
    private fun hidePrivate() = keepOutOfRecents(item.isPrivate)

    // Upright and full screen

    /** Full screen with the phone upright: for a tall video, and on screens that do not turn. */
    private var isForcedFull = false
    private var laidOut: Pair<Boolean, Int>? = null
    private var space = Insets.NONE
    private val isFull get() = isForcedFull || isInPictureInPictureMode || resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    private val isLargeScreen get() = resources.configuration.smallestScreenWidthDp >= 600
    private val isTall get() = player.videoSize.run { height > 0 && width * pixelWidthHeightRatio < height }

    private fun lay() {
        val isFull = isFull
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        if (laidOut == isFull to night) return
        laidOut = isFull to night
        if (!isFull) isLocked = false
        val old = if (::view.isInitialized) view else null
        // Full screen is always dark, whatever the phone's theme.
        val shape = Configuration(resources.configuration).apply {
            orientation = if (isFull) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
            if (isFull) uiMode = uiMode and Configuration.UI_MODE_NIGHT_MASK.inv() or Configuration.UI_MODE_NIGHT_YES
        }
        old?.root?.run { removeCallbacks(tick); removeCallbacks(hideControls); removeCallbacks(hideHint); removeCallbacks(countDown) }
        view = PlayerBinding.inflate(LayoutInflater.from(ContextThemeWrapper(createConfigurationContext(shape), R.style.Theme_Visor)))
        setContentView(view.root)
        ViewCompat.setOnApplyWindowInsetsListener(view.root) { _, insets ->
            space = insets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.inside?.setPadding(space.left, space.top, space.right, space.bottom)
            view.column?.updatePadding(left = space.left, right = space.right)
            view.fitUpright(space)
            insets
        }
        WindowInsetsControllerCompat(window, view.root).run {
            // Upright, the top of the screen is in the colours of the theme. Full screen is dark.
            isAppearanceLightStatusBars = !isFull && resources.getBoolean(R.bool.is_light)
            isAppearanceLightNavigationBars = !isFull && resources.getBoolean(R.bool.is_light)
        }
        connectButtons()
        connectGestures()
        // Subtitles keep clear of the bar, also once the video's shape, the phone's edges or "Fill the screen" move one of them.
        listOfNotNull(view.video.subtitleView, view.filmBar).forEach { it.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> view.liftSubtitles() } }
        if (!::player.isInitialized) return
        PlayerView.switchTargetView(player, old?.video, view.video)
        old?.let { view.video.resizeMode = if (isFull) it.video.resizeMode else AspectRatioFrameLayout.RESIZE_MODE_FIT }
        view.video.holdPicture(lastPicture)
        view.root.keepScreenOn = player.isPlaying
        fillIn()
    }

    private fun fillIn() {
        view.title.text = item.video.title
        view.title.maxLines = titleLines
        showFrom()
        // Around a film it is black, so that its picture is seen as it is. Sound has no picture, so it lies in a soft light.
        view.glow?.isVisible = item.video.isAudio
        view.download.isVisible = canSave
        showSaving()
        showRepeat()
        showCaptionSize()
        view.previous.isVisible = item.list.size > 1
        view.next.isVisible = item.list.size > 1
        mark(view.previous, item.beside(-1))
        mark(view.next, item.beside(1))
        showWaiting()
        showPlaying()
        showChoices()
        showProblem()
        showControls(true)
        showOffer()
        tick.run()
        if (secondsToNext >= 0) countDown.run()
    }

    /** At the end of the list, its button stays in place but does nothing. */
    private fun mark(button: View, item: Item?) { button.isEnabled = item != null; button.alpha = if (item != null) 1f else 0.35f }

    /** A long name is cut off after this. A tap on it shows the rest. */
    private val titleLines get() = if (resources.configuration.isShort) 1 else 2

    /** Where the film is from and how sharp it is, below its name. */
    private fun showFrom() {
        val from = view.from ?: return
        val video = item.video
        val place = when {
            video.isOnPhone -> listOfNotNull(item.folder?.ifEmpty { null }, "On this phone").joinToString(" · ")
            item.download != null -> "Saved"
            else -> Uri.parse(video.page).host?.removePrefix("www.")
        }
        // The same number as "Quality" names.
        val lines = if (::player.isInitialized) player.videoFormat?.height?.takeIf { it > 0 }?.let { "${sharpness(it)}p" } else null
        from.text = listOfNotNull(place, lines).joinToString(" · ")
        from.isVisible = from.text.isNotEmpty()
    }

    /** [height] as the number to call it by. A video of this phone is named by its shorter side, as in the list, also when it stands upright. */
    private fun sharpness(height: Int): Int {
        if (!item.video.isOnPhone || !::player.isInitialized) return height
        return player.videoSize.run { minOf(width, this.height) }.takeIf { it > 0 } ?: height
    }

    override fun onConfigurationChanged(config: Configuration) {
        super.onConfigurationChanged(config)
        if (::view.isInitialized) lay()
    }

    private fun enterFull() {
        if (isTall || isLargeScreen) { isForcedFull = true; lay() } else turn(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE)
    }

    private fun goBack() {
        when {
            isLocked -> showControls(true)
            isForcedFull -> { isForcedFull = false; lay() }
            isFull && !isLargeScreen -> turn(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
            else -> finish()
        }
    }

    /** Turns the screen now. Once the phone itself is held that way, it follows the user's hand again. */
    private fun turn(way: Int) {
        requestedOrientation = way
        if (Settings.System.getInt(contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1) hand.enable()
    }

    private var wayBeforeLock = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

    /** A locked screen does not turn either, or it would turn away from its own unlock button. */
    private fun lock(on: Boolean) {
        isLocked = on
        hand.disable()
        if (on) { wayBeforeLock = requestedOrientation; requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED }
        else if (wayBeforeLock == ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) requestedOrientation = wayBeforeLock
        else turn(wayBeforeLock)
    }

    private val hand by lazy {
        object : OrientationEventListener(this) {
            override fun onOrientationChanged(angle: Int) {
                if (angle == ORIENTATION_UNKNOWN) return
                val isSideways = angle in 65..115 || angle in 245..295
                val isUpright = angle <= 25 || angle >= 335
                if (if (requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_PORTRAIT) isUpright else isSideways) { requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED; disable() }
            }
        }
    }

    // Playing

    private fun start() {
        val source = if (item.video.isOnPhone) DefaultDataSource.Factory(this) else if (item.download != null) Downloads.source(item.video) else Network.playing(item.video)
        val sources = DefaultMediaSourceFactory(this).setDataSourceFactory { WithSubtitles(source.createDataSource(), ContentDataSource(this)) { subtitles } }
        player = ExoPlayer.Builder(this, DefaultRenderersFactory(this).setEnableDecoderFallback(true)).setMediaSourceFactory(sources)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            // A long buffer carries the original quality over weak moments. The last seconds stay too, so going back is instant.
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMsForStreaming(60_000, 120_000, DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_MS, DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS).setBackBuffer(15_000, true).build())
            .setHandleAudioBecomingNoisy(true).setSeekBackIncrementMs(STEP).setSeekForwardIncrementMs(STEP)
            // Awake while it plays, also with the screen off.
            .setWakeMode(if (item.download != null || item.video.isOnPhone) C.WAKE_MODE_LOCAL else C.WAKE_MODE_NETWORK).build()
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setPreferredAudioLanguages(*preferredLanguages()).build()
        player.setPlaybackSpeed(chosenSpeed)
        applyRepeat()
        quality = item.wish.height ?: ORIGINAL
        stops = 0
        applyQuality()
        isPreparing = false
        follow(if (canSave) Downloads.idOf(item.video, item.wish.heightForSaving) else null)
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                showWaiting()
                countStop(state)
                if (state == Player.STATE_ENDED) { remember(); showControls(true); offerNext(); keepLastPicture() }
                else { lastPicture = null; view.video.holdPicture(null) }
                showPlaying()
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                view.root.keepScreenOn = isPlaying; showPlaying(); if (isPlaying) hideSoon() else keepControls()
                // Paused from the lock screen: the place is kept now, as nobody may come back to this screen.
                if (!isPlaying && !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) remember()
            }
            override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) { if (reason == Player.DISCONTINUITY_REASON_SEEK) { isWaitExpected = true; applyRepeat(); if (player.playbackState != Player.STATE_ENDED) stayHere() } }
            override fun onTracksChanged(tracks: Tracks) {
                showChoices()
                val sound = groups(C.TRACK_TYPE_AUDIO)
                if (sound.isNotEmpty() && sound.none { it.isSupported }) hint("This phone cannot play the sound of this video", 6000)
            }
            override fun onVideoSizeChanged(size: VideoSize) { showChoices(); showFrom(); readySmallWindow() }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = showPlaying()
            override fun onPlayerError(error: PlaybackException) = explain(error)
        })
        view.video.player = player
        session = runCatching { PlaybackService.open(this, player) }.getOrNull()
        val stopped = Memory.position(item.key).takeIf { it > 0 && !item.video.live }
        val way = if (item.continues) Memory.Start.RESUME else Memory.start
        item.continues = false
        val from = stopped.takeIf { way != Memory.Start.BEGINNING }
        isStartedOver = stopped != null && from == null
        main.removeCallbacks(withdrawOffer)
        withdrawOffer.run()
        player.setMediaItem(mediaItem(), from ?: C.TIME_UNSET)
        player.prepare()
        val isAsking = stopped != null && way == Memory.Start.ASK
        if (!isAsking) player.play()
        fillIn()
        if (stopped == null) return
        if (isAsking) askWhereToStart(stopped) else offerOtherStart(stopped, hasResumed = from != null)
    }

    // Where a video that was stopped partway starts

    /** While this is so, a quick look does not lose the place where the video was. */
    private var isStartedOver = false
    /** The other way of starting, one tap away for a moment: its words, its sign and what it does. */
    private var offer: Triple<String, Int, () -> Unit>? = null
    private val main = Handler(Looper.getMainLooper())
    private val withdrawOffer = Runnable { offer = null; if (::view.isInitialized) view.restart.isVisible = false }

    private fun offerOtherStart(stopped: Long, hasResumed: Boolean) {
        offer = if (hasResumed) Triple(getString(R.string.start_over_from), R.drawable.ic_reload) { isStartedOver = true; player.seekTo(0) }
            else Triple(getString(R.string.resume_from, clock(stopped)), R.drawable.ic_play) { isStartedOver = false; player.seekTo(stopped) }
        main.postDelayed(withdrawOffer, offerTime())
        showOffer()
    }

    private fun showOffer() {
        val now = offer
        view.restart.isVisible = now != null && !isInPictureInPictureMode && !isLocked
        if (now == null) return
        view.restart.text = now.first
        view.restart.setCompoundDrawablesRelativeWithIntrinsicBounds(now.second, 0, 0, 0)
        view.restart.setOnClickListener { main.removeCallbacks(withdrawOffer); now.third(); withdrawOffer.run() }
    }

    // A phone that was left silent

    /** Offered for a moment, where the hint would be. */
    private var soundOffer: Levels.Sound? = null
    private val withdrawSound = Runnable { soundOffer = null; if (::view.isInitialized) view.sound.isVisible = false }

    private fun tellSound(sound: Levels.Sound) {
        if (sound.use == null) return hint(sound.words, 2000)
        forgetSound()
        soundOffer = sound
        main.postDelayed(withdrawSound, offerTime())
        showSoundOffer()
    }

    private fun forgetSound() {
        main.removeCallbacks(withdrawSound)
        withdrawSound.run()
    }

    private fun showSoundOffer() {
        val now = soundOffer
        view.sound.isVisible = now != null && !isInPictureInPictureMode && !isLocked
        if (now == null) return
        view.sound.text = now.words
        view.sound.setOnClickListener { now.use?.invoke(); forgetSound() }
    }

    /** The question of where to start, while it is open. */
    private var asking: Sheet? = null

    private fun askWhereToStart(stopped: Long) {
        keepControls()
        val asked = item
        val sheet = Sheet(this, "Start where you left off?", item.video.title).also { asking = it }
        // Closing the question without an answer goes on where the video was.
        sheet.onClose {
            if (lifecycle.currentState == Lifecycle.State.DESTROYED || item !== asked) return@onClose
            showBars(!isFull || view.controls.isVisible)
            player.play()
        }
        sheet.show(listOf(
            Row("Resume at ${clock(stopped)}", icon = R.drawable.ic_play, onClick = { sheet.close() }),
            Row("Start from the beginning", icon = R.drawable.ic_reload, onClick = { isStartedOver = true; player.seekTo(0); sheet.close() }),
        ))
    }

    private fun mediaItem(): MediaItem {
        // The name and the still for the lock screen. What was found in private keeps both to itself.
        val name = MediaMetadata.Builder().setTitle(item.video.publicTitle?.takeIf { !item.isPrivate } ?: getString(R.string.private_video))
            .apply { cover()?.let { setArtworkData(it, MediaMetadata.PICTURE_TYPE_FRONT_COVER) } }.build()
        val media = (item.download?.toMediaItem() ?: Downloads.mediaItem(item.video.inQuality(quality))).buildUpon().setMediaMetadata(name).build()
        val file = subtitles ?: return media
        val added = MediaItem.SubtitleConfiguration.Builder(file.first).setMimeType(file.second).setLabel(getString(R.string.subtitle_file)).setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build()
        return media.buildUpon().setSubtitleConfigurations(listOf(added)).build()
    }

    /** The still shown behind the controls outside the app. Never of a video found in private. */
    private fun cover(): ByteArray? = if (item.isPrivate) null else Pictures.bytes(item.key)

    /** A still that was taken while watching joins the lock screen. Only the details change, so the video plays on. */
    private fun showCover() {
        if (isDestroyed) return
        val now = player.currentMediaItem ?: return
        if (now.mediaMetadata.artworkData != null) return
        val still = cover() ?: return
        val about = now.mediaMetadata.buildUpon().setArtworkData(still, MediaMetadata.PICTURE_TYPE_FRONT_COVER).build()
        player.replaceMediaItem(player.currentMediaItemIndex, now.buildUpon().setMediaMetadata(about).build())
    }

    /** Leaves this video for another one. The speed and the sleep timer stay. */
    private fun change(to: Item) {
        stayHere()
        remember()
        view.root.removeCallbacks(tick)
        // A question about the video that is being left.
        asking?.close()
        closeSession()
        closeFrames()
        player.release()
        item = to
        next = to
        keep(to)
        hidePrivate()
        problem = null
        subtitles = null
        hasEarlyPicture = false
        start()
    }

    // Saving this video, as the button tells it

    private val canSave get() = item.download == null && !item.video.live && !item.video.isOnPhone
    /** The download that the button is about. */
    private var saveId: String? = null
    /** As the list of downloads last told it. While it runs, the running one says more. */
    private var saveState: Download? = null
    /** Tapped, and the download has not begun yet. */
    private var isPreparing = false
    private var isFollowing = false
    private val saving = object : DownloadManager.Listener {
        override fun onDownloadChanged(manager: DownloadManager, download: Download, finalException: Exception?) = changed(download.request.id, download)
        override fun onDownloadRemoved(manager: DownloadManager, download: Download) = changed(download.request.id, null)
        private fun changed(id: String, now: Download?) {
            if (id != saveId) return
            saveState = now
            isPreparing = false
            showSaving()
        }
    }

    private fun follow(id: String?) {
        saveId = id
        saveState = id?.let(Downloads::of)
        if (id == null || isFollowing) return
        isFollowing = true
        Downloads.manager.addListener(saving)
    }

    private fun saveNow() = saveId?.let { id -> Downloads.manager.currentDownloads.firstOrNull { it.request.id == id } } ?: saveState

    /** The Save button tells how far saving is, so that nobody has to go and look. */
    private fun showSaving() {
        if (!canSave) return
        val now = saveNow()
        val state = if (isPreparing) null else now?.state
        val percent = now?.percentDownloaded?.toInt()?.coerceIn(0, 100) ?: 0
        val words = when (state) {
            Download.STATE_DOWNLOADING, Download.STATE_RESTARTING -> getString(R.string.save_running, percent)
            Download.STATE_QUEUED -> getString(R.string.save_waiting)
            Download.STATE_STOPPED -> getString(if (now?.stopReason == NO_WIFI) R.string.save_for_wifi else R.string.save_paused, percent)
            Download.STATE_FAILED -> getString(R.string.save_again)
            Download.STATE_COMPLETED -> getString(R.string.save_done)
            else -> getString(if (isPreparing) R.string.save_preparing else R.string.save_offline)
        }
        // The round button of full screen lies on the film, the wide one below it is solid.
        showSaveState(view.download, view.downloadLabel, if (view.downloadLabel == null) R.color.film_water else R.color.solid_fill, state, isPreparing, percent, words, words)
    }

    private fun tapSave() {
        if (isPreparing) return
        val now = saveNow()
        when (now?.state) {
            Download.STATE_DOWNLOADING, Download.STATE_QUEUED, Download.STATE_RESTARTING -> hint(getString(R.string.save_in_videos), 3000)
            Download.STATE_STOPPED -> if (now.stopReason == NO_WIFI) save() else if (now.stopReason == NO_SPACE && !Downloads.hasRoom) hint("There is still too little free space.", 3000) else Downloads.resume(now.request.id)
            // Also when saved already: a better quality may be wanted by now.
            else -> save()
        }
    }

    private fun save() {
        askForNotifications()
        val asked = item
        // What is held already uses no data, so there is nothing to ask: saving only says so.
        if (Downloads.isHeld(asked.video, asked.wish.heightForSaving)) return save(false)
        askAboutData(this, asked.video.sizeIn(asked.wish.heightForSaving)) { waitsForWifi -> if (item === asked) save(waitsForWifi) }
    }

    private fun save(waitsForWifi: Boolean) {
        val asked = item
        // Followed before it starts, so that its first change is not missed.
        follow(Downloads.idOf(item.video, item.wish.heightForSaving))
        isPreparing = true
        hint("Getting ready to save")
        showSaving()
        Downloads.add(item.video, item.wish.heightForSaving, item.wish.languages, waitsForWifi) { message ->
            if (isDestroyed) return@add
            hint(message, 3500)
            if (item !== asked) return@add
            if (message != SAVING && message != SAVING_PRIVATE && message != SAVING_LATER) isPreparing = false
            showSaving()
        }
    }

    // The next video

    /** -1 while nothing is counted. */
    private var secondsToNext = -1
    /** What is offered now that this video is over. */
    private var upcoming: Item? = null
    private val countDown = object : Runnable {
        override fun run() {
            val next = upcoming ?: return stayHere()
            if (secondsToNext == 0) return change(next)
            view.upNext.text = getString(R.string.next_in, secondsToNext, next.video.title)
            view.upNext.isVisible = true
            secondsToNext--
            view.root.postDelayed(this, 1000)
        }
    }

    /**
     * The next episode starts by itself after a moment, found by its name, so that a list with the newest on top does not run a series backwards.
     * Otherwise what comes next in the list only waits for a tap.
     */
    private fun offerNext() {
        if (isTimerAtEnd) { isTimerAtEnd = false; showChoices(); return hint("Paused by the sleep timer", 4000) }
        fun name(of: Item) = of.file ?: of.video.title
        val part = PhoneVideos.nextPart(item, item.list, ::name)
        // Never an earlier part of the same series.
        val next = part ?: item.beside(1)?.takeUnless { PhoneVideos.isSeries(name(item), name(it)) } ?: return
        upcoming = next
        if (part != null && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) { secondsToNext = 5; return countDown.run() }
        view.upNext.text = getString(R.string.next_is, next.video.title)
        view.upNext.isVisible = true
    }

    private fun stayHere() {
        secondsToNext = -1
        view.root.removeCallbacks(countDown)
        view.upNext.isVisible = false
    }

    // Playing it again and again

    /** Stays on for the next video too, like the speed. */
    private var isRepeating = false

    /** "At the end of this video" of the sleep timer comes first, or a repeated video would never end. */
    private fun applyRepeat() { player.repeatMode = if (isRepeating && !isTimerAtEnd) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF }

    private fun showRepeat() {
        view.repeat.isVisible = !item.video.live
        view.repeat.isActivated = isRepeating
        ViewCompat.setStateDescription(view.repeat, if (isRepeating) "On" else "Off")
    }

    // The sleep timer

    /** When to stop, on the clock that also runs while the phone rests. 0 is never. */
    private var stopAt = 0L
    private var isTimerAtEnd = false

    private fun checkTimer() {
        if (stopAt == 0L) return
        if (SystemClock.elapsedRealtime() < stopAt) return showTimer()
        stopAt = 0
        player.pause()
        remember()
        showChoices()
        showControls(true)
        hint("Paused by the sleep timer", 4000)
    }

    private fun timerName() = when { isTimerAtEnd -> "At the end"; stopAt > 0 -> "${(stopAt - SystemClock.elapsedRealtime() + 59_999) / 60_000} min"; else -> "Off" }

    private fun chooseTimer() = choose("Sleep timer", "Pauses the video, and Visor remembers where you were.") { close ->
        fun row(title: String, isChosen: Boolean, minutes: Int, atEnd: Boolean = false) = Row(title, isChosen = isChosen, onClick = {
            close()
            isTimerAtEnd = atEnd
            stopAt = if (minutes > 0) SystemClock.elapsedRealtime() + minutes * 60_000L else 0
            applyRepeat()
            showChoices()
        })
        listOf(row("Off", !isTimerAtEnd && stopAt == 0L, 0), row("At the end of this video", isTimerAtEnd, 0, atEnd = true)) + listOf(15, 30, 45, 60).map { row("$it minutes", false, it) }
    }

    private fun preferredLanguages(): Array<String> {
        val wished = item.video.languages.filter { languageName(it) in item.wish.languages }
        val usual = Memory.audioLanguage
        return if (wished.isEmpty() || usual != null && languageName(usual) in item.wish.languages) listOfNotNull(usual).toTypedArray() else wished.toTypedArray()
    }

    private var stops = 0
    /** After a jump or a change of quality, a short wait is normal. */
    private var isWaitExpected = true

    /** The quality never drops by itself. Whoever has a slow connection learns once where to change that. */
    private fun countStop(state: Int) {
        if (state == Player.STATE_READY) isWaitExpected = false
        if (state != Player.STATE_BUFFERING || isWaitExpected || quality == AUTO || heights().size < 2) return
        if (++stops == 2) hint(if (item.video.kind == "file") "Your connection is slow for this quality. Choose a lower one under Quality." else "Your connection is slow for this quality. Auto, under Quality, plays without stops.", 6000)
    }

    private fun showWaiting() {
        val isWaiting = player.playbackState == Player.STATE_BUFFERING
        view.waiting.isVisible = isWaiting && problem == null
        // Over the film, the circle takes the place of the buttons. Below the film, they stay where they are.
        if (view.inside != null) view.centre.isVisible = !isWaiting
    }

    private fun explain(error: PlaybackException) {
        val status = generateSequence(error.cause) { it.cause }.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode
        val (title, detail) = when {
            item.video.isOnPhone -> "This video did not open" to "It may have been moved or deleted, or this phone cannot play its format."
            error.errorCode in 6000..6999 -> "This video is protected" to "It plays only on its own page, where the service can check your access."
            status == 403 || status == 401 || status == 410 -> "The website refused this video" to "Its link may have expired. Go back, play the video on the page for a moment, then try again."
            status == 404 -> "This video is no longer there" to "Go back and reload the page to get a fresh link."
            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED || error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "The connection was lost" to "Check your internet, then try again. The video continues where it stopped."
            error.errorCode in 4000..4999 -> "This phone cannot play this format" to "Another quality or the player on the page may still work."
            else -> "This video did not start" to "Try again, or play it on the page."
        }
        remember()
        val isLocked = error.errorCode in 6000..6999
        val isOffline = error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED || error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
        val offered = heights().ifEmpty { item.video.offered }
        val lower = if (isLocked || isOffline || item.download != null) 0 else offered.firstOrNull { it < if (quality > 0) quality else offered.first() } ?: 0
        problem = Problem(title, detail, !isLocked, lower)
        if (item.video.isOnPhone && error.errorCode == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND) Memory.forgetFilm(item.key)
        // The next try from the start screen gets a fresh link from the page.
        if (item.download == null) last = null
        showProblem()
    }

    private fun showProblem() {
        view.problem.isVisible = problem != null
        val now = problem ?: return
        view.problemTitle.text = now.title
        view.problemDetail.text = now.detail
        view.problemRetry.isVisible = now.canRetry
        view.problemLower.isVisible = now.lower > 0
        view.problemLower.text = getString(R.string.play_lower, now.lower)
        view.problemLower.setOnClickListener { pickQuality(now.lower) }
        view.waiting.isVisible = false
    }

    private fun remember() {
        if (!::player.isInitialized || item.video.live || problem != null) return
        if (item.isPrivate && item.download == null) return
        val length = player.duration
        val position = player.currentPosition
        if (length == C.TIME_UNSET) return
        if (isStartedOver && position <= 30_000) return
        val isDone = position >= length * 95 / 100
        val isListed = position >= STEP && !item.video.isAudio && (item.download != null || item.video.isOnPhone || item.video.page.isNotEmpty())
        Memory.setPosition(item.key, placeToKeep(position, length, isListed))
        if (item.download != null) Memory.setLength(item.key, length)
        // A private one stays off the start screen.
        if (isDone || item.isPrivate) return Memory.forgetFilm(item.key)
        if (!isListed) return
        Memory.watched(Memory.Film(item.video.title, item.key, item.download != null, position, length)).forEach { if (!it.isSaved) Pictures.forget(it.key) }
    }

    // The picture on the start screen

    private var hasEarlyPicture = false

    /** One picture after ten seconds, in case the last one cannot be taken. */
    private fun takeEarlyPicture() {
        if (hasEarlyPicture || !player.isPlaying || player.currentPosition < STEP) return
        hasEarlyPicture = true
        takePicture()
    }

    private fun takePicture() {
        if (item.isPrivate) return
        val key = item.key
        copyPicture(720) { picture -> Pictures.keepLater(key, picture) { if (key == item.key) showCover() } }
    }

    /** The last picture of a video that is over. A new surface, after turning the phone or coming back, would stay black. */
    private var lastPicture: Bitmap? = null

    /** Held in memory only, so also for a video found in private. */
    private fun keepLastPicture() = copyPicture(1920) { picture ->
        if (player.playbackState != Player.STATE_ENDED) return@copyPicture
        lastPicture = picture
        view.video.holdPicture(picture)
    }

    /** What the video shows now, at most [widest] pixels wide. Nothing happens if it shows nothing. */
    private fun copyPicture(widest: Int, then: (Bitmap) -> Unit) {
        val surface = view.video.videoSurfaceView as? SurfaceView ?: return
        if (surface.width == 0 || surface.height == 0 || player.videoSize.width == 0 || !surface.holder.surface.isValid) return
        val width = minOf(widest, surface.width)
        val picture = Bitmap.createBitmap(width, maxOf(1, width * surface.height / surface.width), Bitmap.Config.ARGB_8888)
        runCatching { PixelCopy.request(surface, picture, { result -> if (result == PixelCopy.SUCCESS) then(picture) }, main) }
    }

    override fun onStart() {
        super.onStart()
        if (!::player.isInitialized) return
        hearOnly(false)
        levels.restore()?.let(::tellSound)
    }

    override fun onPause() {
        super.onPause()
        if (!::player.isInitialized) return
        levels.keep()
        // The screen behind is drawn again before this one stops, and shows the place.
        remember()
        // With the screen going off, the lock screen wants a picture also of a video that has only just begun.
        if (problem == null && (player.currentPosition > STEP || playsOn && Pictures.of(item.key) == null)) takePicture()
    }

    override fun onStop() {
        super.onStop()
        if (!::player.isInitialized) return
        stayHere()
        remember()
        // A second decoder is not kept while nobody can slide.
        closeFrames()
        if (!playsOn) return player.pause()
        // Only the sound is needed now. A picture that nobody sees would empty the battery, and on the internet use data.
        hearOnly(true)
    }

    /** With the screen off a video goes on as sound, and sound goes on anyway, until it is left with "back" or paused. */
    private val playsOn get() = Memory.playsScreenOff && !isFinishing && (item.video.isAudio || !getSystemService(PowerManager::class.java).isInteractive)

    private fun hearOnly(on: Boolean) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, on).build()
    }

    private var session: MediaSession? = null
    private fun closeSession() { session?.let(PlaybackService::close); session = null }

    override fun onDestroy() {
        super.onDestroy()
        if (!::player.isInitialized) return
        view.root.removeCallbacks(tick)
        main.removeCallbacks(withdrawOffer)
        main.removeCallbacks(withdrawSound)
        if (isFollowing) Downloads.manager.removeListener(saving)
        hand.disable()
        closeSession()
        closeFrames()
        player.release()
        // Unless another video has been handed over meanwhile.
        if (isFinishing && next === item) next = null
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        change(next ?: return finish())
    }

    override fun onPictureInPictureModeChanged(isSmall: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isSmall, newConfig)
        if (!::player.isInitialized) return
        // Leaving the small window while the screen is not visible means it was closed.
        if (!isSmall && lifecycle.currentState == Lifecycle.State.CREATED) return finish()
        lay()
        showControls(!isSmall)
    }

    // Controls

    private fun connectButtons() = view.run {
        if (!isFull) listOf(audio, captions, quality, speed, timer).forEach { it.squeezeToFit() }
        back.setOnClickListener { goBack() }
        if (!isFull) title.setOnClickListener { title.maxLines = if (title.maxLines == titleLines) 4 else titleLines }
        play.setOnClickListener { togglePlay() }
        video.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> if (::player.isInitialized) readySmallWindow() }
        replay.setOnClickListener { player.seekBack(); hideSoon() }
        ahead.setOnClickListener { player.seekForward(); hideSoon() }
        previous.setOnClickListener { item.beside(-1)?.let(::change) }
        this.next.setOnClickListener { item.beside(1)?.let(::change) }
        upNext.setOnClickListener { upcoming?.let(::change) }
        timer.setOnClickListener { chooseTimer() }
        pip.setOnClickListener { shrink() }
        full?.setOnClickListener { enterFull() }
        repeat.setOnClickListener { isRepeating = !isRepeating; applyRepeat(); showRepeat(); hint(if (isRepeating) "Repeat is on" else "Repeat is off"); hideSoon() }
        lock?.setOnClickListener { lock(true); showControls(false); hint("Locked") }
        unlock?.setOnClickListener { lock(false); showControls(true) }
        fit?.setOnClickListener { switchFit() }
        download.setOnClickListener { tapSave() }
        audio.setOnClickListener { chooseAudio() }
        captions.setOnClickListener { chooseCaptions() }
        quality.setOnClickListener { chooseQuality() }
        speed.setOnClickListener { chooseSpeed() }
        problemRetry.setOnClickListener { this@PlayerActivity.problem = null; showProblem(); player.prepare(); player.play() }
        problemBack.setOnClickListener { finish() }
        time.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(bar: SeekBar) { isScrubbing = true; keepControls() }
            override fun onProgressChanged(bar: SeekBar, position: Int, isByUser: Boolean) {
                if (!isByUser) return
                view.position.text = clock(position.toLong())
                if (isScrubbing) preview(position.toLong())
                // The keyboard and a screen reader move the bar without touching it.
                if (!isScrubbing) { player.seekTo(position.toLong()); hideSoon() }
            }
            override fun onStopTrackingTouch(bar: SeekBar) { isScrubbing = false; endPreview(); player.seekTo(bar.progress.toLong()); hideSoon() }
        })
    }

    // A screen reader sends a plain click, which has its own listener. A touch must not click a second time.
    @SuppressLint("ClickableViewAccessibility")
    private fun connectGestures() {
        var isAdjusting = false
        /** Where a slide sideways leads to, or -1. */
        var target = -1L
        val pinch = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleEnd(detector: ScaleGestureDetector) {
                if (!isFull || isLocked) return
                val isFilled = view.video.resizeMode == AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                if (spread > 1.15f && !isFilled || spread < 0.87f && isFilled) switchFit()
            }
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean { spread = 1f; return true }
            override fun onScale(detector: ScaleGestureDetector): Boolean { spread *= detector.scaleFactor; return true }
        })
        var isFast = false
        val gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(event: MotionEvent) = true
            override fun onSingleTapConfirmed(event: MotionEvent): Boolean { tapScreen(); return true }

            override fun onDoubleTap(event: MotionEvent): Boolean {
                when {
                    isLocked -> tapScreen()
                    event.x < view.touch.width / 3f -> { player.seekBack(); hint("Back 10 seconds") }
                    event.x > view.touch.width * 2 / 3f -> { player.seekForward(); hint("Forward 10 seconds") }
                    else -> togglePlay()
                }
                return true
            }

            override fun onLongPress(event: MotionEvent) {
                if (!player.isPlaying || isLocked) return
                isFast = true
                player.setPlaybackSpeed(2f)
                hint("2× while you hold")
            }

            override fun onScroll(first: MotionEvent?, event: MotionEvent, x: Float, y: Float): Boolean {
                if (first == null || isLocked || event.pointerCount > 1) return false
                val edge = 28 * resources.displayMetrics.density
                if (target >= 0 || !isAdjusting && abs(event.x - first.x) > abs(event.y - first.y) * 2 && first.x > edge && first.x < view.touch.width - edge) {
                    if (player.duration == C.TIME_UNSET || player.isCurrentMediaItemLive) return false
                    // From one side to the other is a minute and a half, which finds a scene again without precise fingers.
                    val by = ((event.x - first.x) / view.touch.width * 90_000).toLong()
                    target = (player.currentPosition + by).coerceIn(0, player.duration)
                    hint((if (by < 0) "−" else "+") + clock(abs(by)) + "  ·  " + clock(target))
                    preview(target)
                    return true
                }
                // In the small picture of the upright layout, slides up and down would mostly happen by accident.
                if (!isFull) return false
                // The edges belong to the phone's own gestures.
                val margin = view.touch.height / 10f
                if (first.y < margin || first.y > view.touch.height - margin) return false
                if (!isAdjusting) {
                    if (abs(event.y - first.y) < abs(event.x - first.x) * 2) return false
                    isAdjusting = true
                    levels.begin(isLeft = first.x < view.touch.width / 2)
                }
                hint(levels.move((first.y - event.y) / view.touch.height))
                return true
            }
        })
        view.touch.setOnTouchListener { touched, event ->
            pinch.onTouchEvent(event)
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                if (isAdjusting) levels.keep()
                isAdjusting = false
                if (target >= 0) endPreview()
                if (target >= 0 && event.actionMasked == MotionEvent.ACTION_UP) player.seekTo(target)
                target = -1
                if (isFast) { isFast = false; player.setPlaybackSpeed(chosenSpeed); hideHint.run() }
            }
            gestures.onTouchEvent(event)
            if (event.actionMasked == MotionEvent.ACTION_UP) touched.isPressed = false
            true
        }
        // A screen reader sends a plain click instead of a touch.
        view.touch.setOnClickListener { tapScreen() }
    }

    /** How far two fingers moved apart since they touched the film. */
    private var spread = 1f

    private fun tapScreen() = when {
        // Whoever touches the film while it counts down wants to stay.
        secondsToNext >= 0 -> { stayHere(); showControls(true) }
        isLocked -> showControls(true)
        else -> showControls(!view.controls.isVisible)
    }

    // A small picture of the place, while sliding

    private var frames: Frames? = null
    /** Where the slide is, or -1 while there is none. */
    private var previewAt = -1L
    /** Only of a film that is on the phone. A picture of one on the internet would use data. */
    private val canPreview get() = (item.download != null || item.video.isOnPhone) && !item.video.isAudio && !item.video.live

    private fun preview(position: Long) {
        if (!canPreview || isInPictureInPictureMode || player.duration <= 0) return
        val pictures = frames ?: runCatching { openFrames() }.getOrNull()?.also { frames = it } ?: return
        previewAt = position
        view.preview.previewTime.text = clock(position)
        if (view.preview.root.isVisible) view.placePreview(position.toFloat() / player.duration)
        pictures.want(position)
    }

    private fun openFrames(): Frames {
        val download = item.download
        val sources = DefaultMediaSourceFactory(this)
        // What was saved is read from the phone only.
        if (download != null) sources.setDataSourceFactory(Downloads.source(item.video).setUpstreamDataSourceFactory(null))
        return Frames(this, download?.toMediaItem() ?: MediaItem.fromUri(item.video.url), sources, ::showFrame)
    }

    private fun showFrame(picture: Bitmap) {
        if (previewAt < 0 || player.duration <= 0) return
        view.preview.previewPicture.setImageBitmap(picture)
        view.showPreview(previewAt.toFloat() / player.duration)
    }

    private fun endPreview() {
        previewAt = -1
        view.preview.root.isVisible = false
        view.preview.previewPicture.setImageDrawable(null)
    }

    private fun closeFrames() { frames?.close(); frames = null; if (::view.isInitialized) endPreview() }

    private fun togglePlay() {
        stayHere()
        // Said before going back to the start, after which the player no longer counts as ended.
        if (player.playbackState == Player.STATE_ENDED) { player.seekTo(0); player.play() }
        else if (player.playWhenReady) player.pause() else player.play()
    }

    private fun showPlaying() {
        val isOver = player.playbackState == Player.STATE_ENDED
        val isPlaying = player.playWhenReady && !isOver
        view.play.setImageResource(if (isOver) R.drawable.ic_reload else if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
        view.play.contentDescription = getString(if (isOver) R.string.play_again else if (isPlaying) R.string.pause else R.string.play)
        readySmallWindow()
    }

    private fun showControls(visible: Boolean) {
        val show = visible && !isInPictureInPictureMode
        view.controls.isVisible = show && !isLocked
        view.unlock?.isVisible = show && isLocked
        view.liftSubtitles()
        showOffer()
        showSoundOffer()
        view.touch.contentDescription = if (view.controls.isVisible) "Hide controls" else getString(R.string.show_controls)
        showBars(!isFull || view.controls.isVisible)
        if (show) { showTime(); hideSoon() }
    }

    private fun keepControls() { view.root.removeCallbacks(hideControls) }

    private fun hideSoon() {
        keepControls()
        val isExplored = getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled
        if (player.isPlaying && !isScrubbing && !isExplored) view.root.postDelayed(hideControls, 3500)
    }

    private fun showTime() {
        if (isFull && !view.controls.isVisible) return
        val length = player.duration.takeIf { it != C.TIME_UNSET } ?: 0
        val isLive = player.isCurrentMediaItemLive
        view.time.max = length.toInt()
        view.time.secondaryProgress = player.bufferedPosition.toInt()
        view.time.keyProgressIncrement = STEP.toInt()
        view.duration.text = if (isLive) "Live" else clock(length)
        if (isScrubbing) return
        view.time.progress = player.currentPosition.toInt()
        view.position.text = clock(player.currentPosition)
        view.time.contentDescription = "${view.position.text} of ${view.duration.text}"
    }

    private val clockText = StringBuilder()
    private val clockFormat = Formatter(clockText, Locale.getDefault())
    private fun clock(time: Long) = Util.getStringForTime(clockText, clockFormat, time).removePrefix("0")

    private fun hint(text: String, time: Long = 1200) {
        // Both belong to the same place.
        forgetSound()
        view.root.removeCallbacks(hideHint)
        view.hint.text = text
        view.hint.isVisible = true
        view.root.postDelayed(hideHint, time)
    }

    private fun shrink() {
        runCatching { enterPictureInPictureMode(smallWindow()) }.onFailure { hint("Small windows are turned off on this phone") }
    }

    /** Leaving a film that is playing keeps it in view. A private one stays out of sight, and mere sound needs no window. */
    private val followsOut get() = !item.isPrivate && !item.video.isAudio && problem == null && player.playWhenReady &&
        player.playbackState.let { it != Player.STATE_ENDED && it != Player.STATE_IDLE }

    private fun smallWindow(): PictureInPictureParams {
        val size = player.videoSize
        val ratio = if (size.width > 0 && size.height > 0) Rational(size.width, size.height) else Rational(16, 9)
        // Android refuses shapes that are very wide or very tall.
        val safe = if (ratio.toFloat() > 2.39f) Rational(239, 100) else if (ratio.toFloat() < 0.42f) Rational(42, 100) else ratio
        val params = PictureInPictureParams.Builder().setAspectRatio(safe)
        // Where the picture is now, so that it glides into its window from there.
        view.video.videoSurfaceView?.let { surface -> Rect().takeIf { surface.getGlobalVisibleRect(it) }?.let(params::setSourceRectHint) }
        if (Build.VERSION.SDK_INT >= 31) params.setAutoEnterEnabled(followsOut)
        return params.build()
    }

    /** From Android 12 on, the phone opens the window by itself, so it has to know beforehand. */
    private fun readySmallWindow() { runCatching { setPictureInPictureParams(smallWindow()) } }

    /** Before Android 12, the app opens it when the user leaves. */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < 31 && ::player.isInitialized && followsOut) shrink()
    }

    // Language, subtitles, quality and speed

    private var chosenSpeed = 1f

    private fun groups(type: Int) = player.currentTracks.groups.filter { it.type == type }

    private fun trackName(group: Tracks.Group, fallback: String): String {
        val format = group.getTrackFormat(0)
        val name = format.language?.let(::languageName) ?: format.label ?: fallback
        return if (format.label != null && format.language != null && !format.label.equals(name, true) && groups(group.type).count { it.getTrackFormat(0).language == format.language } > 1) "$name (${format.label})" else name
    }

    private fun showChoices() {
        val audio = groups(C.TRACK_TYPE_AUDIO)
        val captions = groups(C.TRACK_TYPE_TEXT)
        // Up to four languages are one tap away in full screen. More of them open as a list.
        val segments = audio.filter { it.isSupported }.takeIf { isFull && it.size in 2..4 }.orEmpty()
        view.languages?.let { row ->
            row.isVisible = segments.isNotEmpty()
            row.removeAllViews()
            segments.forEachIndexed { index, group ->
                val button = SegmentBinding.inflate(LayoutInflater.from(row.context), row, true).root
                button.text = trackName(group, "Track ${index + 1}")
                button.isActivated = group.isSelected
                button.contentDescription = "${button.text}" + if (group.isSelected) ", playing" else ""
                button.setOnClickListener { pickAudio(group); hideSoon() }
            }
        }
        label(view.audio, "Language", audio.firstOrNull { it.isSelected }?.let { trackName(it, "Original") } ?: "Original", audio.size > 1, isShown = segments.isEmpty())
        val written = captions.firstOrNull { it.isSelected }?.let { trackName(it, "On") }
        // Over the film there is only room for one word, so "off" is the name of the button there. A screen reader still hears "off".
        label(view.captions, "Subtitles", written ?: "Off", !item.video.live, short = written ?: "Subtitles")
        label(view.quality, "Quality", qualityLabel(), heights().size > 1)
        label(view.speed, "Speed", speedName(chosenSpeed), true)
        showTimer()
        view.fit?.contentDescription = if (view.video.resizeMode == AspectRatioFrameLayout.RESIZE_MODE_ZOOM) getString(R.string.whole_picture) else getString(R.string.fill_screen)
    }

    /** Upright, every choice keeps its place and is dimmed when there is only one. Over the film, it leaves. */
    private fun label(button: TextView, name: String, value: String, isChoice: Boolean, isShown: Boolean = true, /** What stands on the button over the film. */ short: String = value) {
        button.isVisible = isShown && (isChoice || !isFull)
        button.isEnabled = isChoice
        button.alpha = if (isChoice) 1f else 0.6f
        button.contentDescription = "$name: $value"
        button.text = if (isFull) short else nameAndValue(button.context, name, value)
    }

    private fun showTimer() = timerName().let { label(view.timer, "Timer", it, true, short = if (isTimerAtEnd || stopAt > 0) it else "Timer") }

    /** Keeps the controls and the full screen steady while a list is open. */
    private fun choose(title: String, note: String = "", above: View? = null, rows: (close: () -> Unit) -> List<Row>) {
        keepControls()
        val sheet = Sheet(this, title, note)
        above?.let(sheet::add)
        sheet.onClose { showBars(!isFull || view.controls.isVisible); hideSoon() }.show(rows(sheet::close))
    }

    private fun chooseAudio() = choose("Language") { close ->
        groups(C.TRACK_TYPE_AUDIO).mapIndexed { index, group ->
            val name = trackName(group, "Track ${index + 1}")
            val channels = when (group.getTrackFormat(0).channelCount) { 6 -> "5.1 surround"; 8 -> "7.1 surround"; else -> "" }
            if (!group.isSupported) Row(name, "This phone cannot play this track")
            else Row(name, channels, isChosen = group.isSelected, onClick = { close(); pickAudio(group) })
        }
    }

    private fun pickAudio(group: Tracks.Group) {
        val language = group.getTrackFormat(0).language
        if (language != null) Memory.audioLanguage = language
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setPreferredAudioLanguage(language)
            // Only "Auto" may change to a lighter version of the same sound.
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, if (quality == AUTO) (0 until group.length).toList() else listOf(best(group)))).build()
    }

    private fun showCaptionSize() {
        val shown = view.video.subtitleView ?: return
        val size = Memory.captionSize
        // "Normal" is what the phone's own caption settings say, and keeps the sizes that a subtitle file brings.
        shown.setApplyEmbeddedFontSizes(size == Memory.CaptionSize.NORMAL)
        if (size == Memory.CaptionSize.NORMAL) shown.setUserDefaultTextSize()
        else shown.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * size.scale * (getSystemService(CaptioningManager::class.java)?.fontScale ?: 1f))
    }

    /** The sizes, once there are subtitles to give a size to. */
    private fun captionSizes(): View? {
        if (groups(C.TRACK_TYPE_TEXT).isEmpty()) return null
        val sizes = SubtitleSizeBinding.inflate(layoutInflater)
        showChoiceLine(sizes.sizes, Memory.CaptionSize.entries, Memory.captionSize, { it.title }) { Memory.captionSize = it; showCaptionSize() }
        return sizes.root
    }

    private fun chooseCaptions() = choose("Subtitles", above = captionSizes()) { close ->
        val list = groups(C.TRACK_TYPE_TEXT)
        listOf(Row("Off", isChosen = list.none { it.isSelected }, onClick = {
            close()
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
        }), Row(getString(R.string.open_subtitles), "SRT, VTT, ASS or TTML", R.drawable.ic_folder, onClick = { close(); player.pause(); runCatching { subtitlePicker.launch(arrayOf("*/*")) }.onFailure { hint("This phone has no app to pick a file with", 3000) } })) + list.mapIndexed { index, group ->
            Row(trackName(group, "Subtitles ${index + 1}"), isChosen = group.isSelected, onClick = {
                close()
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, 0)).build()
            })
        }
    }

    /** A subtitle file from the phone, and its type. It is read only while this video plays. */
    private var subtitles: Pair<Uri, String>? = null

    private fun addSubtitles(uri: Uri) {
        if (!::player.isInitialized) return
        val name = runCatching { contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull().orEmpty()
        val type = subtitleType(name) ?: return hint("This is not a subtitle file that Visor knows", 3000)
        subtitles = uri to type
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).build()
        val position = player.currentPosition
        isWaitExpected = true
        player.setMediaItem(mediaItem(), position)
        player.prepare()
        player.play()
        hint("Subtitles added", 2000)
    }

    private fun best(group: Tracks.Group) = (0 until group.length).maxBy { index -> (if (group.isTrackSupported(index)) 1L shl 40 else 0) + group.getTrackFormat(index).bitrate }

    /** [ORIGINAL], [AUTO] or a height in lines. */
    private var quality = ORIGINAL

    /** The qualities this phone can play. */
    private fun heights() = if (item.download == null && item.video.versions.isNotEmpty()) item.video.offered else groups(C.TRACK_TYPE_VIDEO).flatMap { group -> (0 until group.length).filter { group.isTrackSupported(it) }.map { group.getTrackFormat(it).height } }.filter { it > 0 }.distinct().sortedDescending()

    private fun applyQuality() {
        isWaitExpected = true
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setQuality(quality).build()
    }

    /** The next quality goes on at the same moment. When every quality is a file of its own, the player opens the other file. */
    private fun pickQuality(height: Int) {
        val isOtherFile = item.download == null && item.video.inQuality(height).url != item.video.inQuality(quality).url
        quality = height
        applyQuality()
        if (isOtherFile) player.setMediaItem(mediaItem(), player.currentPosition)
        if (isOtherFile || problem != null) { problem = null; showProblem(); player.prepare(); player.play() }
        showChoices()
    }

    private fun qualityLabel(): String {
        val height = if (quality > 0) quality else heights().firstOrNull() ?: player.videoSize.height
        return if (quality == AUTO) "Auto" else if (height > 0) "${sharpness(height)}p" else "Original"
    }

    private fun chooseQuality() = choose("Quality", "Original always keeps the full quality." + if (item.video.kind == "file") "" else " Auto lowers it when your connection is slow.") { close ->
        val heights = heights()
        fun row(height: Int, detail: String = "") = Row(Options.qualityName(height), detail, isChosen = height == quality, onClick = { close(); pickQuality(height) })
        val auto = if (item.video.kind == "file") emptyList() else listOf(row(AUTO, if (quality == AUTO && player.videoSize.height > 0) "Now ${player.videoSize.height}p" else ""))
        listOf(row(ORIGINAL, "${sharpness(heights.first())}p")) + heights.drop(1).map { row(it) } + auto
    }


    private fun chooseSpeed() = choose("Speed") { close ->
        SPEEDS.map { speed ->
            Row(speedName(speed), isChosen = speed == chosenSpeed, onClick = { close(); chosenSpeed = speed; player.setPlaybackSpeed(speed); showChoices() })
        }
    }

    private fun switchFit() {
        val isFilled = view.video.resizeMode == AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        view.video.resizeMode = if (isFilled) AspectRatioFrameLayout.RESIZE_MODE_FIT else AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        hint(if (isFilled) "Whole picture" else "Fills the screen")
        showChoices()
        hideSoon()
    }
}

/**
 * The upright player, sized for this screen. Everything below the film keeps its place for every shape of video,
 * and [PlayerColumn] gives the film the room that is left. A short screen gets everything a little smaller, so that
 * the buttons stay in view. Full screen has nothing to size. [space] is what the phone itself takes at the edges.
 */
fun PlayerBinding.fitUpright(space: Insets) {
    val film = stage ?: return
    val context = root.context
    val isShort = context.resources.configuration.isShort
    fun dp(value: Int) = (value * context.resources.displayMetrics.density).toInt()

    // Clear of the camera and the clock.
    film.updateLayoutParams<ViewGroup.MarginLayoutParams> { topMargin = space.top + dp(if (isShort) 4 else 8) }
    title.textSize = if (isShort) 21f else 26f
    about?.updateLayoutParams<ViewGroup.MarginLayoutParams> { topMargin = dp(if (isShort) 8 else 16) }
    fun size(button: ImageButton, side: Int, inside: Int) {
        button.updateLayoutParams { width = dp(side); height = dp(side) }
        dp(inside).let { button.setPadding(it, it, it, it) }
    }
    size(play, if (isShort) 72 else 88, if (isShort) 20 else 25)
    listOfNotNull(replay, ahead).forEach { size(it, if (isShort) 52 else 60, if (isShort) 13 else 15) }
    centre?.run {
        updatePadding(top = dp(if (isShort) 6 else 12), bottom = dp(if (isShort) 6 else 12))
        updateLayoutParams<ViewGroup.MarginLayoutParams> { topMargin = dp(if (isShort) 2 else 8) }
    }
    download?.updateLayoutParams<ViewGroup.MarginLayoutParams> { height = dp(if (isShort) 50 else 58); topMargin = dp(if (isShort) 8 else 12) }
    // The panel reaches down to the edge of the screen, its content stays above the phone's own bar.
    panel?.updatePadding(top = dp(if (isShort) 6 else 8), bottom = space.bottom + dp(if (isShort) 8 else 14))
}

/**
 * Puts the small picture in its place and, when it was not there, lets it grow out of the bar. The place is set first and no
 * animation moves it afterwards: one that did would win against the place, and show it at the top of the screen.
 */
fun PlayerBinding.showPreview(part: Float) {
    val card = preview.root
    val isNew = !card.isVisible
    card.isVisible = true
    placePreview(part)
    if (!isNew) return
    card.animate().cancel()
    card.pivotX = card.measuredWidth / 2f
    card.pivotY = card.measuredHeight.toFloat()
    card.alpha = 0f
    card.scaleX = 0.9f
    card.scaleY = 0.9f
    card.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(140).setInterpolator(DecelerateInterpolator())
}

/** Above the bar, over the place that [part] of it stands for. Without the bar in view, in the lower middle of the film. */
fun PlayerBinding.placePreview(part: Float) {
    val card = preview.root
    if (card.width == 0) card.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
    val width = card.width.takeIf { it > 0 } ?: card.measuredWidth
    val height = card.height.takeIf { it > 0 } ?: card.measuredHeight
    val edge = 8 * root.resources.displayMetrics.density
    if (!time.isShown) {
        card.x = (root.width - width) / 2f
        card.y = root.height * 0.72f - height
        return
    }
    val bar = IntArray(2).also(time::getLocationInWindow)
    val all = IntArray(2).also(root::getLocationInWindow)
    val thumb = bar[0] - all[0] + time.paddingLeft + (time.width - time.paddingLeft - time.paddingRight) * part.coerceIn(0f, 1f)
    card.x = (thumb - width / 2f).coerceIn(edge, maxOf(edge, root.width - width - edge))
    card.y = maxOf(edge, bar[1] - all[1] - height - edge / 2)
}

/**
 * Where a video goes on the next time, or 0 for the beginning. A film that stands on the start screen ([isListed]) keeps its place from the
 * moment it gets there, or "Continue" would start it over. Anything else starts afresh after a quick look. So does one that was as good as finished.
 */
fun placeToKeep(position: Long, length: Long, isListed: Boolean): Long = if (position < length * 95 / 100 && (isListed || position > 30_000)) position else 0

/** "English" with a small "Language" above it. */
fun nameAndValue(context: Context, name: String, value: String): CharSequence = buildSpannedString {
    inSpans(ForegroundColorSpan(context.getColor(R.color.soft)), RelativeSizeSpan(0.92f)) { append(name) }
    append("\n").append(value)
}

/** What kind of subtitles a file has, by its name. */
fun subtitleType(name: String): String? = when (name.substringAfterLast('.').lowercase(Locale.ROOT)) {
    "srt" -> MimeTypes.APPLICATION_SUBRIP
    "vtt" -> MimeTypes.TEXT_VTT
    "ass", "ssa" -> MimeTypes.TEXT_SSA
    "ttml", "dfxp", "xml" -> MimeTypes.APPLICATION_TTML
    else -> null
}

/** Reads the one subtitle file that the user picked from the phone, and everything else from where the film is. So a website's playlist cannot point at files on the phone. */
private class WithSubtitles(private val film: DataSource, private val phone: DataSource, private val picked: () -> Pair<Uri, String>?) : DataSource {
    private var used = film
    override fun open(spec: DataSpec): Long { used = if (spec.uri == picked()?.first) phone else film; return used.open(spec) }
    override fun read(buffer: ByteArray, offset: Int, length: Int) = used.read(buffer, offset, length)
    override fun getUri() = used.uri
    override fun getResponseHeaders() = used.responseHeaders
    override fun close() = used.close()
    override fun addTransferListener(listener: TransferListener) { film.addTransferListener(listener); phone.addTransferListener(listener) }
}

/** Lays [picture] over the video, above the black that a new surface starts with. Null takes it away. */
internal fun PlayerView.holdPicture(picture: Bitmap?) {
    val frame = findViewById<ViewGroup>(androidx.media3.ui.R.id.exo_content_frame)
    val held = frame.findViewWithTag<ImageView>(HELD_PICTURE)
    if (picture == null) { held?.let(frame::removeView); return }
    val over = held ?: ImageView(context).also {
        it.tag = HELD_PICTURE
        it.scaleType = ImageView.ScaleType.FIT_XY
        it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        val black = frame.indexOfChild(findViewById(androidx.media3.ui.R.id.exo_shutter))
        frame.addView(it, black + 1, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }
    over.setImageBitmap(picture)
}

private const val HELD_PICTURE = "held picture"

/**
 * The seek bar and buttons of full screen lie over the film. While they are shown, subtitles stand above them, so that both can be read.
 * Without them, subtitles still stay on the screen when the film is larger than it.
 */
internal fun PlayerBinding.liftSubtitles() {
    val shown = video.subtitleView ?: return
    val bar = filmBar ?: return
    if (shown.height == 0) return
    val screen = root as ViewGroup
    // Where they are laid out, however far they are lifted at the moment.
    fun top(of: View) = Rect().also { screen.offsetDescendantRectToMyCoords(of, it) }.top
    val margin = SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION
    val lowestLine = top(shown) + shown.height * (1 - margin)
    val floor = if (controls.isVisible) top(bar).toFloat() else screen.height * (1 - margin)
    val lift = minOf(0f, floor - lowestLine)
    if (shown.translationY != lift) shown.animate().translationY(lift).setDuration(150)
}
