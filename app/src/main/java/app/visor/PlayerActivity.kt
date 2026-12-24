package app.visor

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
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
import android.view.SurfaceView
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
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
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.Util
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.visor.databinding.PlayerBinding
import app.visor.databinding.SegmentBinding
import java.util.Formatter
import java.util.Locale
import kotlin.math.abs

/** Upright, the film is on top and its controls are below it. Sideways, the film fills the screen. One player runs on while the two layouts change places. */
class PlayerActivity : ComponentActivity() {
    class Item(val video: Video, val download: DownloadRequest?, val wish: Wish = Wish(), /** From a private tab, so nothing about it is kept. */ val isPrivate: Boolean = false) {
        /** Positions are kept per page, because the address of a video often changes with every visit. */
        val key get() = download?.id ?: video.page.ifEmpty { video.url }
    }

    companion object {
        private var next: Item? = null
        /** The film on the start screen, until the app closes. */
        var last: Item? = null
        private const val STEP = 10_000L

        /** Handed over in memory. An address in an intent would end up in the phone's own records. */
        fun open(from: Activity, item: Item) {
            next = item
            last = item
            from.startActivity(Intent(from, PlayerActivity::class.java))
        }
    }

    private lateinit var view: PlayerBinding
    private lateinit var player: ExoPlayer
    private lateinit var item: Item
    private val sound by lazy { getSystemService(AudioManager::class.java) }
    private val hideControls = Runnable { showControls(false) }
    private val hideHint = Runnable { view.hint.isVisible = false }
    private val tick = object : Runnable {
        override fun run() { showTime(); takeEarlyPicture(); view.root.postDelayed(this, 500) }
    }
    private var isScrubbing = false
    private var isLocked = false
    private var problem: Triple<String, String, Boolean>? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        item = next ?: return finish()
        window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        lay()
        start()
        onBackPressedDispatcher.addCallback(this) { goBack() }
    }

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
        old?.root?.run { removeCallbacks(tick); removeCallbacks(hideControls); removeCallbacks(hideHint) }
        view = PlayerBinding.inflate(LayoutInflater.from(ContextThemeWrapper(createConfigurationContext(shape), R.style.Theme_Visor)))
        setContentView(view.root)
        ViewCompat.setOnApplyWindowInsetsListener(view.root) { _, insets ->
            space = insets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.inside?.setPadding(space.left, space.top, space.right, space.bottom)
            view.column?.updatePadding(left = space.left, right = space.right, bottom = space.bottom)
            sizeStage()
            insets
        }
        WindowInsetsControllerCompat(window, view.root).run {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = !isFull && resources.getBoolean(R.bool.is_light)
        }
        connectButtons()
        connectGestures()
        if (!::player.isInitialized) return
        PlayerView.switchTargetView(player, old?.video, view.video)
        old?.let { view.video.resizeMode = if (isFull) it.video.resizeMode else AspectRatioFrameLayout.RESIZE_MODE_FIT }
        view.root.keepScreenOn = player.isPlaying
        fillIn()
    }

    private fun fillIn() {
        view.title.text = item.video.title
        view.download.isVisible = item.download == null && !item.video.live
        showWaiting()
        showPlaying()
        showChoices()
        showProblem()
        showControls(true)
        tick.run()
    }

    /** The film gets its own shape, but never so tall that the controls below it have no room. */
    private fun sizeStage() {
        val stage = view.stage ?: return
        val screen = resources.displayMetrics
        val size = if (::player.isInitialized) player.videoSize else VideoSize.UNKNOWN
        val ratio = if (size.width > 0 && size.height > 0) size.width * size.pixelWidthHeightRatio / size.height else 16 / 9f
        val height = (screen.widthPixels / ratio).coerceIn(screen.widthPixels * 0.45f, maxOf(screen.heightPixels * 0.42f, screen.widthPixels * 0.5f)).toInt()
        stage.updatePadding(top = space.top)
        stage.updateLayoutParams { this.height = height + space.top }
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
        val sources = DefaultMediaSourceFactory(this).setDataSourceFactory(if (item.download != null) Downloads.source(item.video) else Network.source(item.video))
        player = ExoPlayer.Builder(this, DefaultRenderersFactory(this).setEnableDecoderFallback(true)).setMediaSourceFactory(sources)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            // A long buffer carries the original quality over weak moments. The last seconds stay too, so going back is instant.
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMsForStreaming(60_000, 120_000, DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_MS, DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS).setBackBuffer(15_000, true).build())
            .setHandleAudioBecomingNoisy(true).setSeekBackIncrementMs(STEP).setSeekForwardIncrementMs(STEP).build()
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setPreferredAudioLanguages(*preferredLanguages()).build()
        quality = item.wish.height ?: ORIGINAL
        stops = 0
        applyQuality()
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                showWaiting()
                countStop(state)
                if (state == Player.STATE_ENDED) { remember(); showControls(true) }
                showPlaying()
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) { view.root.keepScreenOn = isPlaying; showPlaying(); if (isPlaying) hideSoon() else keepControls() }
            override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) { if (reason == Player.DISCONTINUITY_REASON_SEEK) isWaitExpected = true }
            override fun onTracksChanged(tracks: Tracks) = showChoices()
            override fun onVideoSizeChanged(size: VideoSize) { sizeStage(); showChoices() }
            override fun onPlayerError(error: PlaybackException) = explain(error)
        })
        view.video.player = player
        val media = item.download?.toMediaItem() ?: Downloads.mediaItem(item.video)
        player.setMediaItem(media, Memory.position(item.key).takeIf { it > 0 && !item.video.live } ?: C.TIME_UNSET)
        player.prepare()
        player.play()
        fillIn()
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
        if (++stops == 2) hint("Your connection is slow for this quality. Auto, under Quality, plays without stops.", 6000)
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
            error.errorCode in 6000..6999 -> "This video is protected" to "It plays only on its own page, where the service can check your access."
            status == 403 || status == 401 || status == 410 -> "The website refused this video" to "Its link may have expired. Go back, play the video on the page for a moment, then try again."
            status == 404 -> "This video is no longer there" to "Go back and reload the page to get a fresh link."
            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED || error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "The connection was lost" to "Check your internet, then try again. The video continues where it stopped."
            error.errorCode in 4000..4999 -> "This phone cannot play this format" to "Another quality or the player on the page may still work."
            else -> "This video did not start" to "Try again, or play it on the page."
        }
        remember()
        problem = Triple(title, detail, error.errorCode !in 6000..6999)
        // The next try from the start screen gets a fresh link from the page.
        if (item.download == null) last = null
        showProblem()
    }

    private fun showProblem() {
        view.problem.isVisible = problem != null
        val (title, detail, canRetry) = problem ?: return
        view.problemTitle.text = title
        view.problemDetail.text = detail
        view.problemRetry.isVisible = canRetry
        view.waiting.isVisible = false
    }

    private fun remember() {
        if (!::player.isInitialized || item.isPrivate || item.video.live || problem != null) return
        val length = player.duration
        val position = player.currentPosition
        if (length == C.TIME_UNSET) return
        val isDone = position >= length * 95 / 100
        Memory.setPosition(item.key, if (position > 30_000 && !isDone) position else 0)
        if (item.download != null) Memory.setLength(item.key, length)
        val old = Memory.last
        if (isDone) { if (old?.key == item.key) Memory.last = null; return }
        if (position < STEP || item.video.isAudio || item.download == null && item.video.page.isEmpty()) return
        if (old != null && !old.isSaved && old.key != item.key) Pictures.forget(old.key)
        Memory.last = Memory.Film(item.video.title, item.key, item.download != null, position, length)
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
        val surface = view.video.videoSurfaceView as? SurfaceView ?: return
        if (surface.width == 0 || surface.height == 0 || player.videoSize.width == 0 || !surface.holder.surface.isValid) return
        val width = minOf(720, surface.width)
        val picture = Bitmap.createBitmap(width, maxOf(1, width * surface.height / surface.width), Bitmap.Config.ARGB_8888)
        val key = item.key
        runCatching { PixelCopy.request(surface, picture, { result -> if (result == PixelCopy.SUCCESS) Pictures.keep(key, picture) }, Handler(mainLooper)) }
    }

    override fun onPause() {
        super.onPause()
        if (::player.isInitialized && problem == null && player.currentPosition > STEP) takePicture()
    }

    override fun onStop() {
        super.onStop()
        if (!::player.isInitialized) return
        remember()
        player.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!::player.isInitialized) return
        view.root.removeCallbacks(tick)
        hand.disable()
        player.release()
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        remember()
        view.root.removeCallbacks(tick)
        player.release()
        item = next ?: return finish()
        problem = null
        hasEarlyPicture = false
        start()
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
        back.setOnClickListener { goBack() }
        play.setOnClickListener { togglePlay() }
        replay.setOnClickListener { player.seekBack(); hideSoon() }
        ahead.setOnClickListener { player.seekForward(); hideSoon() }
        pip.setOnClickListener { shrink() }
        full?.setOnClickListener { enterFull() }
        lock?.setOnClickListener { lock(true); showControls(false); hint("Locked") }
        unlock?.setOnClickListener { lock(false); showControls(true) }
        fit?.setOnClickListener { switchFit() }
        download.setOnClickListener { askForNotifications(); hint("Getting ready to save"); Downloads.add(item.video, item.wish.heightForSaving, item.wish.languages) { if (!isDestroyed) hint(it) } }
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
                // The keyboard and a screen reader move the bar without touching it.
                if (!isScrubbing) { player.seekTo(position.toLong()); hideSoon() }
            }
            override fun onStopTrackingTouch(bar: SeekBar) { isScrubbing = false; player.seekTo(bar.progress.toLong()); hideSoon() }
        })
    }

    private fun connectGestures() {
        var scrollStart = 0f
        var isAdjusting = false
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
                // In the small picture of the upright layout, these slides would mostly happen by accident.
                if (!isFull || isLocked) return false
                // The edges belong to the phone's own gestures.
                val margin = view.touch.height / 10f
                if (first == null || first.y < margin || first.y > view.touch.height - margin) return false
                if (!isAdjusting) {
                    if (abs(event.y - first.y) < abs(event.x - first.x) * 2) return false
                    isAdjusting = true
                    scrollStart = if (first.x < view.touch.width / 2) brightness() else sound.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / sound.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                }
                val level = (scrollStart + (first.y - event.y) / (view.touch.height * 0.7f)).coerceIn(0f, 1f)
                if (first.x < view.touch.width / 2) {
                    window.attributes = window.attributes.apply { screenBrightness = level.coerceAtLeast(0.01f) }
                    hint("Brightness ${(level * 100).toInt()}%")
                } else {
                    sound.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(level * sound.getStreamMaxVolume(AudioManager.STREAM_MUSIC)), 0)
                    hint("Volume ${(level * 100).toInt()}%")
                }
                return true
            }
        })
        view.touch.setOnTouchListener { touched, event ->
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                isAdjusting = false
                if (isFast) { isFast = false; player.setPlaybackSpeed(chosenSpeed); hideHint.run() }
            }
            gestures.onTouchEvent(event)
            if (event.actionMasked == MotionEvent.ACTION_UP) touched.isPressed = false
            true
        }
        // A screen reader sends a plain click instead of a touch.
        view.touch.setOnClickListener { tapScreen() }
    }

    private fun tapScreen() = if (isLocked) showControls(true) else showControls(!view.controls.isVisible)

    private fun brightness(): Float = window.attributes.screenBrightness.takeIf { it >= 0 }
        ?: runCatching { android.provider.Settings.System.getInt(contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS) / 255f }.getOrDefault(0.5f)

    private fun togglePlay() {
        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
        if (player.playWhenReady && player.playbackState != Player.STATE_ENDED) player.pause() else player.play()
    }

    private fun showPlaying() {
        val isPlaying = player.playWhenReady && player.playbackState != Player.STATE_ENDED
        view.play.setImageResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
        view.play.contentDescription = getString(if (isPlaying) R.string.pause else R.string.play)
    }

    private fun showControls(visible: Boolean) {
        val show = visible && !isInPictureInPictureMode
        view.controls.isVisible = show && !isLocked
        view.unlock?.isVisible = show && isLocked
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
    private fun clock(time: Long) = Util.getStringForTime(clockText, clockFormat, time)

    private fun hint(text: String, time: Long = 1200) {
        view.root.removeCallbacks(hideHint)
        view.hint.text = text
        view.hint.isVisible = true
        view.root.postDelayed(hideHint, time)
    }

    private fun shrink() {
        val size = player.videoSize
        val ratio = if (size.width > 0 && size.height > 0) Rational(size.width, size.height) else Rational(16, 9)
        // Android refuses shapes that are very wide or very tall.
        val safe = if (ratio.toFloat() > 2.39f) Rational(239, 100) else if (ratio.toFloat() < 0.42f) Rational(42, 100) else ratio
        runCatching { enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(safe).build()) }.onFailure { hint("Small windows are turned off on this phone") }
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
        label(view.captions, "Subtitles", captions.firstOrNull { it.isSelected }?.let { trackName(it, "On") } ?: if (captions.isEmpty()) "None" else if (isFull) "Subtitles" else "Off", captions.isNotEmpty())
        label(view.quality, "Quality", qualityLabel(), heights().size > 1)
        label(view.speed, "Speed", speedName(chosenSpeed), true)
        view.fit?.contentDescription = if (view.video.resizeMode == AspectRatioFrameLayout.RESIZE_MODE_ZOOM) "Show the whole picture" else "Fill the screen"
    }

    /** Upright, every choice keeps its place and is dimmed when there is only one. Over the film, it leaves. */
    private fun label(button: TextView, name: String, value: String, isChoice: Boolean, isShown: Boolean = true) {
        button.isVisible = isShown && (isChoice || !isFull)
        button.isEnabled = isChoice
        button.alpha = if (isChoice) 1f else 0.6f
        button.contentDescription = "$name: $value"
        button.text = if (isFull) value else buildSpannedString {
            inSpans(RelativeSizeSpan(0.8f), ForegroundColorSpan(button.context.getColor(R.color.soft))) { append(name) }
            append("\n").append(value)
        }
    }

    /** Keeps the controls and the full screen steady while a list is open. */
    private fun choose(title: String, note: String = "", rows: (close: () -> Unit) -> List<Row>) {
        keepControls()
        val sheet = Sheet(this, title, note)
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

    private fun chooseCaptions() = choose("Subtitles") { close ->
        val list = groups(C.TRACK_TYPE_TEXT)
        listOf(Row("Off", isChosen = list.none { it.isSelected }, onClick = {
            close()
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
        })) + list.mapIndexed { index, group ->
            Row(trackName(group, "Subtitles ${index + 1}"), isChosen = group.isSelected, onClick = {
                close()
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, 0)).build()
            })
        }
    }

    private fun best(group: Tracks.Group) = (0 until group.length).maxBy { index -> (if (group.isTrackSupported(index)) 1L shl 40 else 0) + group.getTrackFormat(index).bitrate }

    /** [ORIGINAL], [AUTO] or a height in lines. */
    private var quality = ORIGINAL

    /** The qualities this phone can play. */
    private fun heights() = groups(C.TRACK_TYPE_VIDEO).flatMap { group -> (0 until group.length).filter { group.isTrackSupported(it) }.map { group.getTrackFormat(it).height } }.filter { it > 0 }.distinct().sortedDescending()

    private fun applyQuality() {
        isWaitExpected = true
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setQuality(quality).build()
    }

    private fun qualityLabel(): String {
        val height = if (quality > 0) quality else heights().firstOrNull() ?: player.videoSize.height
        return if (quality == AUTO) "Auto" else if (height > 0) "${height}p" else "Original"
    }

    private fun chooseQuality() = choose("Quality", "Original always keeps the full quality. Auto lowers it when your connection is slow.") { close ->
        val heights = heights()
        fun row(height: Int, detail: String = "") = Row(Options.qualityName(height), detail, isChosen = height == quality, onClick = { close(); quality = height; applyQuality(); showChoices() })
        listOf(row(ORIGINAL, "${heights.first()}p")) + heights.drop(1).map { row(it) } + row(AUTO, if (quality == AUTO && player.videoSize.height > 0) "Now ${player.videoSize.height}p" else "")
    }

    private fun speedName(speed: Float) = if (speed == 1f) "Normal" else "${speed.toString().removeSuffix(".0")}×"

    private fun chooseSpeed() = choose("Speed") { close ->
        listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f).map { speed ->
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
