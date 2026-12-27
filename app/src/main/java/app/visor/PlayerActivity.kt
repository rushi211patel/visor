package app.visor

import android.graphics.Color
import android.text.Spanned
import android.text.SpannableString
import android.view.Gravity
import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityOptions
import android.content.Context
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.res.ColorStateList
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
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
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
import android.widget.LinearLayout
import android.widget.Space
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
import androidx.core.view.isInvisible
import androidx.core.view.children
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.text.Cue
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
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.PlayerMessage
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import app.visor.databinding.PinBinding
import app.visor.databinding.PinChoiceBinding
import app.visor.databinding.PlayerBinding
import app.visor.databinding.SubtitleSizeBinding
import java.util.Formatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Upright, the film is on top and its controls are below it. Sideways, the film fills the screen. One player runs on while the two layouts change places. */
class PlayerActivity : ComponentActivity() {
    class Item(var video: Video, val download: DownloadRequest?, val wish: Wish = Wish(), /** From a private tab. Nothing about it is kept, except the place in one that was saved. */ val isPrivate: Boolean = video.isPrivate) {
        /** The list that this one was opened from, with itself in it. */
        var list: List<Item> = emptyList()
        /** Opened to go on where it was, whatever is chosen for other videos. */
        var continues = false
        /** Opened to be watched from the beginning, although it was stopped partway. */
        var startsOver = false
        /** Taken over from a website's player, at this moment of the film. Used once. */
        var startsAt = 0L
        /** For a video of this phone's list: the name of its file, and the folder that it lies in. */
        var file: String? = null
        var folder: String? = null
        /** Known before it plays to stand upright, as the phone's own list of videos says. */
        var isTall = false
        /** A video that another app opened is private, but where it was stopped and what was chosen for it are kept, under this name. */
        var remembersAs: String? = null
        /** Whether anything about it may be kept: nothing about one from a private tab that was not saved. */
        val isRemembered get() = !isPrivate || download != null || remembersAs != null
        /** Comes back from the bar, to go on as it was heard there. Taken once. */
        var carried: Carried? = null
        /** A saved private video while the lock is closed. It is neither shown nor offered until the owner of the phone has been seen. */
        val isShut get() = isPrivate && download != null && PrivateLock.isLocked
        /** The next one along the list towards [step], passing over what is locked. */
        fun beside(step: Int): Item? {
            var at = list.indexOf(this)
            if (at < 0) return null
            do at += step while (list.getOrNull(at)?.isShut == true)
            return list.getOrNull(at)
        }
        /** Positions are kept per page, because the address of a video often changes with every visit. */
        val key get() = download?.id ?: video.page.ifEmpty { video.url }
        /** Where the place in the video is kept. Two videos of one page each keep their own. */
        val place get() = remembersAs ?: if (download != null || video.isOnPhone || video.page.isEmpty()) key else "$key ${videoMark(video.url)}".trimEnd()
    }

    companion object {
        /** The video for the player, and then the one that is on it, so that a screen built anew goes on with it. Gone when the player closes. */
        private var next: Item? = null
        /** The film on the start screen, until the app closes. */
        var last: Item? = null
        /** What counts as having begun to watch. */
        const val STEP = 10_000L
        /** How many buttons stand side by side where they are chosen. */
        private const val PIN_COLUMNS = 4
        /** How many buttons of the user's own stand at the bottom at most. */
        private const val MOST_PINS = 3
        /** How long the controls stay over a playing film, unless the phone asks for longer. */
        private const val CONTROLS_STAY = 3500
        /** A screen that is narrower than this, in dp, has its buttons on two lines. */
        private const val NARROW = 720
        /** The sleep timer's choice that is not a number of minutes. */
        private const val AT_END = -1
        private const val SAVED_VIDEO = "video"

        /** A video of this phone was renamed meanwhile. The list that is still in memory goes by the new name. */
        fun renamed(key: String, title: String) {
            val kept = last ?: return
            (kept.list + kept).filter { it.key == key }.forEach { it.video = it.video.copy(title = title); it.file = title }
        }

        /** Videos of this phone were moved to the bin meanwhile. That list must not play them again. */
        fun gone(keys: Set<String>) {
            Listening.gone(keys)
            val kept = last ?: return
            if (kept.key in keys) { last = null; return }
            val left = kept.list.filter { it.key !in keys }
            left.forEach { it.list = left }
        }

        /** What was opened from a private tab is not kept, not even in memory. */
        private fun keep(item: Item) { last = item.takeUnless { it.isPrivate } }

        /** Handed over in memory. An address in an intent would end up in the phone's own records. */
        fun open(activity: Activity, item: Item, /** A file that another app lets Oriel read. The player needs that promise too. */ promised: Uri? = null,
            /** The picture that was tapped. The player grows out of it, as Android does it, and not at all where animations are off. */ from: View? = null) {
            next = item
            keep(item)
            val grow = from?.takeIf { it.isAttachedToWindow && it.width > 0 }?.let { ActivityOptions.makeScaleUpAnimation(it, 0, 0, it.width, it.height).toBundle() }
            activity.startActivity(Intent(activity, PlayerActivity::class.java).apply { if (promised != null) setData(promised).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }, grow)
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
    private var backHandler: androidx.activity.OnBackPressedCallback? = null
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
        item = next ?: restored(state) ?: return finish()
        Listening.handBack(item)
        hidePrivate()
        expectShape()
        window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        lay()
        // White, as everything over a film.
        window.showKeyboardFocus(Color.WHITE)
        start()
        backHandler = onBackPressedDispatcher.addCallback(this) { goBack() }
        updateBack()
    }

    /** Android may close Oriel in the background to make room. What played is handed back then, and goes on where it was. */
    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        // Nothing of a private video is handed to the phone to hold.
        if (!::player.isInitialized || item.isPrivate) return
        out.putByteArray(SAVED_VIDEO, item.video.toBytes())
        out.putString("download", item.download?.id)
        out.putString("file", item.file)
        out.putString("folder", item.folder)
    }

    private fun restored(state: Bundle?): Item? {
        val video = state?.getByteArray(SAVED_VIDEO)?.let { runCatching { Video.from(it) }.getOrNull() } ?: return null
        val download = state.getString("download")?.let { runCatching { Downloads.manager.downloadIndex.getDownload(it) }.getOrNull()?.request ?: return null }
        return Item(video, download).apply {
            continues = true
            file = state.getString("file")
            folder = state.getString("folder")
        }.also { next = it; keep(it) }
    }

    /** The list of open apps shows a picture of each. A private film stays out of it. */
    private fun hidePrivate() = keepOutOfRecents(item.isPrivate)

    // Held sideways or upright

    private var space = Insets.NONE
    private var wasSideways = false
    private val isSideways get() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    private val isLargeScreen get() = resources.configuration.smallestScreenWidthDp >= 600

    /** One layout for every way of holding the phone, always dark, as the video is what is looked at. */
    private fun lay() {
        val shape = Configuration(resources.configuration).apply { uiMode = uiMode and Configuration.UI_MODE_NIGHT_MASK.inv() or Configuration.UI_MODE_NIGHT_YES }
        view = PlayerBinding.inflate(LayoutInflater.from(ContextThemeWrapper(createConfigurationContext(shape), R.style.Theme_Visor)))
        setContentView(view.root)
        ViewCompat.setOnApplyWindowInsetsListener(view.root) { _, insets ->
            val edges = WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            // The bars are hidden. Sideways it keeps clear only of what is there, such as the camera. Upright, also of where the bars come back.
            space = if (isSideways) insets.getInsets(edges) else insets.getInsetsIgnoringVisibility(edges)
            view.inside.setPadding(space.left, space.top, space.right, space.bottom)
            arrange()
            insets
        }
        WindowInsetsControllerCompat(window, view.root).run {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        wasSideways = isSideways
        connectButtons()
        addPins()
        arrange()
        connectGestures()
        // Also when a button is added or taken off, or the screen changes its width.
        listOf(view.buttons, view.centre, view.right).forEach { part -> part.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> view.buttons.post(::fitRight) } }
        // Subtitles keep clear of the bar, also once the video's shape, the phone's edges or the zoom move one of them.
        listOfNotNull(view.video.subtitleView, view.video.subtitleView?.parent as? View, view.filmBar).forEach { it.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> view.liftSubtitles() } }
        // Also after a turn or in a split screen, where the screen has another size.
        view.touch.addOnLayoutChangeListener { it, _, _, _, _, _, _, _, _ -> it.post(::applyZoom) }
    }

    /** The video that the screen was turned for, so that it happens once, and what the user turns it to stays. */
    private var turnedFor: Item? = null

    /**
     * Turns the screen as the video is opened, so that it does not start one way and change once the film has loaded.
     * Most videos are wide. One that is known to stand upright opens so, and what turns out otherwise is put right
     * by [turnToVideo].
     */
    private fun expectShape() {
        if (item.video.isAudio || isLargeScreen) return
        turn(if (standsUpright()) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE)
    }

    private fun standsUpright(): Boolean {
        // What was seen of the film itself counts before anything that is only said about it.
        if (item.isTall || Memory.knowsShape(item.place)) return item.isTall || Memory.isTall(item.place)
        if (item.video.isTall) return true
        // Some websites start no player before "Play". A picture that is clearly tall then says it. A square one may be of a wide film.
        return item.download == null && !item.video.isOnPhone && Posters.of(item.video)?.let { it.height > it.width * 1.2f } == true
    }

    /** A wide video opens sideways and a tall one upright. It is about this screen alone, not about the phone's own setting. */
    private fun turnToVideo() {
        val size = player.videoSize
        if (turnedFor === item || size.width <= 0 || size.height <= 0 || isLocked || isLargeScreen || isInPictureInPictureMode) return
        turnedFor = item
        val way = wayFor(size.width * size.pixelWidthHeightRatio, size.height.toFloat())
        // Remembered for the next time. Nothing is kept about a private video.
        if (!item.isPrivate) Memory.setTall(item.place, way == ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
        turn(way)
    }

    private fun fillIn() {
        view.title.text = breakable(item.video.title)
        view.title.maxLines = 1
        // Around a film it is black, so that its picture is seen as it is. Sound has no picture, so it lies in a soft light.
        view.glow.isVisible = item.video.isAudio
        view.download.isVisible = canSave
        showSaving()
        showRepeat()
        showCaptionStyle()
        showPart()
        showNeighbours()
        showWaiting()
        showPlaying()
        showChoices()
        showProblem()
        turnToVideo()
        showControls(true)
        showOffer()
        tick.run()
        if (secondsToNext >= 0) countDown.run()
    }

    private var order = PlayOrder()
    private val isList get() = order.of(item).count { !it.isShut } > 1
    private fun beside(step: Int) = order.beside(item, step, repeating == Repeat.ALL)

    private fun showNeighbours() {
        view.previous.isVisible = isList
        view.next.isVisible = isList
        mark(view.previous, beside(-1))
        mark(view.next, beside(1))
        view.coming.isVisible = isList
        showPins()
    }

    /** At the end of the list, its button stays in place but does nothing. */
    private fun mark(button: View, item: Item?) { button.isEnabled = item != null; button.alpha = if (item != null) 1f else 0.35f }

    /** Where the video is from and how sharp it is. */
    private fun aboutVideo(): String {
        val video = item.video
        val place = when {
            video.isOnPhone -> listOfNotNull(item.folder?.ifEmpty { null }, "On this phone").joinToString(" · ")
            item.download != null -> "Saved"
            else -> Uri.parse(video.page).host?.removePrefix("www.")
        }
        // The same number as "Quality" names.
        val lines = player.videoFormat?.height?.takeIf { it > 0 }?.let { "${sharpness(it)}p" }
        return listOfNotNull(place, lines).joinToString(" · ")
    }

    /** [height] as the number to call it by. A video of this phone is named by its shorter side, as in the list, also when it stands upright. */
    private fun sharpness(height: Int): Int {
        val size = player.videoSize
        val shorter = minOf(size.width, size.height).takeIf { it > 0 } ?: return height
        // A film that is a file is named the same way. Its other qualities keep their own numbers.
        return if (item.video.isOnPhone || item.video.kind == "file" && height == size.height) shorter else height
    }

    override fun onConfigurationChanged(config: Configuration) {
        super.onConfigurationChanged(config)
        if (!::view.isInitialized) return
        if (wasSideways != isSideways) {
            wasSideways = isSideways
            // A panel of the old shape would not fit the new one, and a picture that filled a wide screen would be cut to a strip.
            panel?.close()
            if (!isSideways) zoom = Zoom.FIT else keptZoom()?.let { zoom = it }
            ViewCompat.requestApplyInsets(view.root)
        }
        arrange()
        if (::player.isInitialized) { applyZoom(); showChoices(); showRepeat() }
    }

    /** "Back" leaves the player, and Android does that itself, so that it shows where it leads while the finger is still moving. */
    private fun updateBack() { backHandler?.isEnabled = !isHeld && isLocked }

    private fun goBack() {
        if (isLocked && !isHeld) showControls(true) else finish()
    }

    /** Turns the screen now. Once the phone itself is held that way, it follows the user's hand again. */
    private fun turn(way: Int) {
        requestedOrientation = way
        if (Settings.System.getInt(contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1) hand.enable()
    }

    /** Held the other way, until the phone itself is held so. */
    private fun rotate() {
        // The user's own choice. A film that is still loading does not turn it back.
        turnedFor = item
        turn(if (isSideways) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE)
    }

    private var wayBeforeLock = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

    /** A locked screen does not turn either, or it would turn away from its own unlock button. */
    private fun lock(on: Boolean) {
        isLocked = on
        updateBack()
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

    // What was chosen for this video before, so that it is not chosen again

    private val choices get() = if (item.isRemembered) Memory.choices(item.place) else Choices()

    private fun note(change: Choices.() -> Choices) { if (item.isRemembered) Memory.setChoices(item.place, choices.change()) }

    /** A way of filling a wide screen is not one for an upright phone, so it comes back only sideways. */
    private fun keptZoom() = Zoom.entries.firstOrNull { it.name == choices.zoom }?.takeIf { isSideways }

    /** The user's own subtitle file comes along again, unless it is gone from the phone by now. */
    private fun bringSubtitleFile() {
        val own = choices
        if (subtitles != null || own.file.isEmpty()) return
        val uri = Uri.parse(own.file)
        if (runCatching { contentResolver.openInputStream(uri)!!.close() }.isSuccess) subtitles = uri to own.fileType
    }

    // Playing

    private fun start() {
        val download = item.download
        val source = playingSource(this, item)
        val carried = item.carried.also { item.carried = null }
        carried?.let {
            chosenSpeed = it.speed
            repeating = it.repeating
            order = it.order
            stopAt = it.stopAt
            isTimerAtEnd = it.stopsAtEnd
        }
        val own = choices
        // Another video that is carried on from the bar keeps the speed that it had there.
        if (carried == null) own.speed?.let { chosenSpeed = it }
        keptZoom()?.let { zoom = it }
        timing.subtitlesMs = own.subtitlesMs
        bringSubtitleFile()
        val side = item.video.subtitles
        val sources = SoundSources(mediaSources(this, { SubtitleSource(source.createDataSource(), ContentDataSource(this), { subtitles?.first }) { side } }, download))
        isCaptionSet = false
        isSoundSet = false
        player = ExoPlayer.Builder(this, renderers(this, timing)).setMediaSourceFactory(sources)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            // A long buffer carries the original quality over weak moments. The last seconds stay too, so going back is instant.
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMsForStreaming(60_000, 120_000, DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_MS, DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS).setBackBuffer(15_000, true).build())
            .setHandleAudioBecomingNoisy(true).setSeekBackIncrementMs(Memory.skipSeconds * 1000L).setSeekForwardIncrementMs(Memory.skipSeconds * 1000L)
            // Awake while it plays, also with the screen off.
            .setWakeMode(if (item.download != null || item.video.isOnPhone) C.WAKE_MODE_LOCAL else C.WAKE_MODE_NETWORK).build()
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setPreferredAudioLanguages(*preferredLanguages(item)).build()
        player.setPlaybackSpeed(chosenSpeed)
        applyRepeat()
        player.volume = if (isMuted) 0f else 1f
        quality = (item.wish.height ?: ORIGINAL).let { if (item.download == null) item.video.usual(it) else it }
        if (carried != null) quality = carried.quality
        stops = 0
        applyQuality()
        isPreparing = false
        follow(if (canSave) Downloads.idOf(item.video, item.wish.heightForSaving) else null)
        var decodedInSoftware = false
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onVideoDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) { decodedInSoftware = decoderName.startsWith("ffmpeg") }
        })
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                showWaiting()
                countStop(state)
                // The length is known by now, and with it what can be jumped to.
                showPins()
                if (state == Player.STATE_ENDED) { remember(); showControls(true); offerNext(); keepLastPicture() }
                else { lastPicture = null; view.video.holdPicture(null) }
                showPlaying()
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                view.root.keepScreenOn = isPlaying; showPlaying(); if (isPlaying) hideSoon() else keepControls()
                // Played once, a video is no longer marked as new. Only saved ones and the phone's own are ever marked.
                if (isPlaying && (item.download != null || item.video.isOnPhone)) Memory.markSeen(item.key)
                // Paused from the lock screen: the place is kept now, as nobody may come back to this screen.
                if (!isPlaying && !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) remember()
            }
            override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) { if (reason == Player.DISCONTINUITY_REASON_SEEK) { isWaitExpected = true; applyRepeat(); if (player.playbackState != Player.STATE_ENDED) stayHere() } }
            override fun onTracksChanged(tracks: Tracks) {
                chooseUsualCaptions()
                chooseKeptSound()
                showChoices()
                val sound = groups(C.TRACK_TYPE_AUDIO)
                if (sound.isNotEmpty() && sound.none { it.isSupported }) hint("This phone cannot play the sound of this video", 6000)
            }
            override fun onVideoSizeChanged(size: VideoSize) {
                showChoices(); turnToVideo(); applyZoom(); readySmallWindow()
                if (decodedInSoftware && isTooLargeForSoftware(size.width, size.height)) hint("Too large for this phone's video chip. It will stutter and warm the phone.", 6000)
            }
            override fun onAudioSessionIdChanged(audioSessionId: Int) { applySound() }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = showPlaying()
            override fun onPlayerError(error: PlaybackException) = explain(error)
        })
        view.video.player = player
        applySound()
        session = runCatching { PlaybackService.open(this, player) }.getOrNull()
        // Kept by the page alone, as it was before: it goes to the first video of the page that is opened.
        // A private tab moves nothing, so that no name of its video is written down.
        if (!item.isPrivate && item.place != item.key && Memory.position(item.place) == 0L) Memory.position(item.key).takeIf { it > 0 }?.let {
            Memory.setPosition(item.place, it)
            Memory.setPosition(item.key, 0)
        }
        val kept = Memory.position(item.place).takeIf { it > 0 && !item.video.live }
        // What was heard in the bar goes on from there, with nothing to ask.
        val taken = item.startsAt.takeIf { it > 0 }
        item.startsAt = 0
        val stopped = kept.takeIf { !item.startsOver && carried == null && taken == null }
        item.startsOver = false
        val way = if (item.continues) Memory.Start.RESUME else Memory.start
        item.continues = false
        val from = stopped.takeIf { way != Memory.Start.BEGINNING }
        // Also after "Start over", a quick look does not lose the place that was kept.
        isStartedOver = carried?.isStartedOver ?: (kept != null && from == null && taken == null)
        main.removeCallbacks(withdrawOffer)
        withdrawOffer.run()
        player.setMediaItem(mediaItem(), carried?.position?.takeIf { !item.video.live } ?: taken ?: from ?: C.TIME_UNSET)
        player.prepare()
        val isAsking = stopped != null && way == Memory.Start.ASK
        if (!isAsking) player.playWhenReady = carried?.isPlaying != false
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
        // A part that is repeating needs no button over the film until the controls are asked for.
        val isQuiet = partEnd != null && !view.controls.isVisible
        view.restart.isVisible = now != null && !isInPictureInPictureMode && !isLocked && !isQuiet
        if (now == null) return
        view.restart.text = now.first
        view.restart.setCompoundDrawablesRelativeWithIntrinsicBounds(now.second, 0, 0, 0)
        view.restart.setOnClickListener { main.removeCallbacks(withdrawOffer); withdrawOffer.run(); now.third() }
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
        val sheet = Sheet(this, "Start where you left off?", item.video.title, isDark = true).also { asking = it }
        sheet.isPrivate = item.isPrivate
        // Closing the question without an answer goes on where the video was.
        sheet.onClose {
            // A private question closes by itself when Oriel is left. Nothing starts to play behind the user's back.
            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) || item !== asked) return@onClose
            showBars(false)
            player.play()
        }
        sheet.show(listOf(
            Row("Resume at ${clock(stopped)}", icon = R.drawable.ic_play, onClick = { sheet.close() }),
            Row("Start from the beginning", icon = R.drawable.ic_reload, onClick = { isStartedOver = true; player.seekTo(0); sheet.close() }),
        ))
    }

    private fun mediaItem(): MediaItem {
        val media = mediaItemOf(this, item, quality)
        val added = subtitles?.let { MediaItem.SubtitleConfiguration.Builder(it.first).setMimeType(it.second).setLabel(getString(R.string.subtitle_file)).setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build() }
        val all = item.video.subtitles.map { it.toMedia() } + listOfNotNull(added)
        return if (all.isEmpty()) media else media.buildUpon().setSubtitleConfigurations(all).build()
    }

    /** Set once for each video, so that the user's own choice afterwards stays. */
    private var isCaptionSet = false

    /** The subtitles that were on last time come on again, in their language where the video has it. */
    private fun chooseUsualCaptions() {
        val wanted = Memory.captionLanguage
        val offered = groups(C.TRACK_TYPE_TEXT).filter { it.isSupported }
        if (isCaptionSet || offered.isEmpty()) return
        isCaptionSet = true
        // What was chosen for this very video counts first.
        val own = choices
        if (own.isCaptionOff) return hideCaptions()
        own.captions?.let { offered.find(it) }?.let { return showCaptions(it) }
        // After "Off", a video does not bring its own on. Ones that only translate a few foreign words stay.
        if (wanted == null && Memory.isCaptionOff && subtitles == null && offered.none { it.isSelected && it.getTrackFormat(0).selectionFlags and C.SELECTION_FLAG_FORCED != 0 }) return hideCaptions()
        if (wanted == null || offered.any { it.isSelected } || subtitles != null) return
        val pick = offered.firstOrNull { wanted.isNotEmpty() && it.getTrackFormat(0).language?.let(::languageName) == languageName(wanted) } ?: offered.first().takeIf { wanted.isEmpty() } ?: return
        showCaptions(pick)
    }

    private fun hideCaptions() {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
    }

    /** Set once for each video, like the subtitles. */
    private var isSoundSet = false

    private fun chooseKeptSound() {
        val offered = groups(C.TRACK_TYPE_AUDIO).filter { it.isSupported }
        if (isSoundSet || offered.isEmpty()) return
        isSoundSet = true
        val group = choices.audio?.let { offered.find(it) } ?: return
        if (!group.isSelected) useSound(group)
    }

    private fun showCaptions(group: Tracks.Group) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, 0)).build()
    }

    /** A still that was taken while watching joins the lock screen. Only the details change, so the video plays on. */
    private fun showCover() {
        if (isDestroyed) return
        val now = player.currentMediaItem ?: return
        if (now.mediaMetadata.artworkData != null) return
        val still = cover(item) ?: return
        val about = now.mediaMetadata.buildUpon().setArtworkData(still, MediaMetadata.PICTURE_TYPE_FRONT_COVER).build()
        player.replaceMediaItem(player.currentMediaItemIndex, now.buildUpon().setMediaMetadata(about).build())
    }

    /** Leaves this video for another one. The speed and the sleep timer stay. */
    private fun change(to: Item) {
        stayHere()
        // The countdown to the next part runs on while Oriel is away, and the lock may have closed meanwhile.
        if (to.isShut) return
        remember()
        view.root.removeCallbacks(tick)
        // A question about the video that is being left.
        asking?.close()
        closeSession()
        closeFrames()
        endPart()
        effects.release()
        player.release()
        // Another file of subtitles has another lag. The lag of the sound is mostly the headphones', and stays.
        timing.subtitlesMs = 0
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

    private fun saveWords(): String {
        val now = saveNow()
        val state = if (isPreparing) null else now?.state
        val known = now?.knownPercent()
        val percent = known ?: 0
        return when (state) {
            Download.STATE_DOWNLOADING, Download.STATE_RESTARTING -> if (known == null) getString(R.string.save_running_unknown, readableSize(now?.bytesDownloaded ?: 0)) else getString(R.string.save_running, percent)
            Download.STATE_QUEUED -> getString(R.string.save_waiting)
            Download.STATE_STOPPED -> if (now?.stopReason == NO_WIFI) getString(R.string.save_for_wifi) else if (known == null) getString(R.string.save_continue) else getString(R.string.save_paused, percent)
            Download.STATE_FAILED -> getString(R.string.save_again)
            Download.STATE_COMPLETED -> getString(R.string.save_done)
            else -> getString(if (isPreparing) R.string.save_preparing else R.string.save_offline)
        }
    }

    /** The Save button tells how far saving is, so that nobody has to go and look. */
    private fun showSaving() {
        if (!canSave) return
        val now = saveNow()
        val state = if (isPreparing) null else now?.state
        val percent = now?.knownPercent() ?: 0
        val words = saveWords()
        showSaveState(view.download, null, R.color.accent, state, isPreparing, percent, words, words)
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
            view.upNextClose.isVisible = true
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
        // A mixed or repeated list is meant to be played through, so it goes on by itself.
        val isRun = order.isShuffled || repeating == Repeat.ALL
        val part = if (isRun) null else PhoneVideos.nextPart(item, item.list.filterNot { it.isShut }, ::name)
        // Never an earlier part of the same series.
        val next = part ?: beside(1)?.takeUnless { !isRun && PhoneVideos.isSeries(name(item), name(it)) } ?: return
        upcoming = next
        if ((isRun || part != null) && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            // Longer for whoever has asked Android for more time to act.
            secondsToNext = getSystemService(AccessibilityManager::class.java).getRecommendedTimeoutMillis(5000, AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_CONTROLS) / 1000
            return countDown.run()
        }
        view.upNext.text = getString(R.string.next_is, next.video.title)
        view.upNext.isVisible = true
    }

    private fun stayHere() {
        secondsToNext = -1
        view.root.removeCallbacks(countDown)
        view.upNext.isVisible = false
        view.upNextClose.isVisible = false
    }

    // Playing it again and again

    /** Stays on for the next video too, like the speed. */
    private var repeating = Repeat.OFF

    /** "At the end of this video" of the sleep timer comes first, or a repeated video would never end. */
    private fun applyRepeat() {
        val isThis = repeating == Repeat.ONE || repeating == Repeat.ALL && !isList
        player.repeatMode = if (isThis && !isTimerAtEnd) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    }

    /** A sign of its own on a disc, only while something repeats and no button of the user's own says so. */
    private fun showRepeat() {
        val button = view.repeat
        button.isVisible = !item.video.live && (repeating != Repeat.OFF || partStart != null) && !isInFooter(Memory.Pin.REPEAT)
        button.isActivated = repeating != Repeat.OFF || partStart != null
        button.setCompoundDrawablesRelativeWithIntrinsicBounds(0, if (repeating == Repeat.ONE) R.drawable.ic_repeat_one else R.drawable.ic_repeat, 0, 0)
        ViewCompat.setStateDescription(button, repeatName())
        showPins()
    }

    private fun repeatName() = if (partStart != null) "A part" else when (repeating) { Repeat.OFF -> "Off"; Repeat.ONE -> "This video"; Repeat.ALL -> "The list" }

    private fun setRepeat(way: Repeat) {
        repeating = way
        applyRepeat()
        showRepeat()
        showNeighbours()
        hint(when (repeating) { Repeat.OFF -> "Repeat is off"; Repeat.ONE -> "Repeating this video"; Repeat.ALL -> "Repeating the list" })
        hideSoon()
    }

    private fun chooseRepeat() = choose("Repeat") { close ->
        fun row(title: String, way: Repeat) = Row(title, isChosen = repeating == way && partStart == null, onClick = { close(); endPart(); setRepeat(way) })
        listOfNotNull(row("Off", Repeat.OFF), row("This video", Repeat.ONE), row("The whole list", Repeat.ALL).takeIf { isList },
            if (!isSeekable) null else Row("Only a part", "Starts here. You choose where it ends.", isChosen = partStart != null, onClick = { close(); startPart() }))
    }

    // A part that plays again and again

    private var partStart: Long? = null
    private var partEnd: Long? = null
    private var loop: PlayerMessage? = null

    private fun startPart() {
        endPart()
        partStart = player.currentPosition
        showPart()
        hint("Tap below where it ends", 4000)
    }

    /** The button over the film that ends the part, or stops repeating it. It stays until it is used. */
    private fun showPart() {
        val start = partStart ?: return
        val end = partEnd
        main.removeCallbacks(withdrawOffer)
        offer = if (end == null) Triple("End the part here", R.drawable.ic_part, ::closePart)
            else Triple("Stop repeating ${clock(start)} – ${clock(end)}", R.drawable.ic_close, ::endPart)
        showOffer()
        showRepeat()
    }

    private fun closePart() {
        val start = partStart ?: return
        val length = player.duration.takeIf { it != C.TIME_UNSET } ?: return
        // Just before the very end, or the video would be over before it came back.
        val end = minOf(player.currentPosition, length - 250)
        if (end < start + 1000) { showPart(); return hint("The end has to come after the start", 3000) }
        partEnd = end
        loop = player.createMessage { _, _ -> player.seekTo(start) }.setLooper(mainLooper).setPosition(end).setDeleteAfterDelivery(false).send()
        player.seekTo(start)
        showPart()
    }

    private fun endPart() {
        loop?.cancel()
        loop = null
        if (partStart == null) return
        partStart = null
        partEnd = null
        withdrawOffer.run()
        showRepeat()
    }

    // More: what comes next, and places in this video

    /** A private video leaves no places behind, unless it was saved. */
    private val keepsMarks get() = !(item.isPrivate && item.download == null)
    private val chapters get() = item.video.chapters.ifEmpty { chaptersOf(player.currentTracks) }
    /** A video with a length, which has places to go to. */
    private val isSeekable get() = !player.isCurrentMediaItemLive && player.duration > 0

    /** What is not used all the time, as a grid with everything in view at once, under a line about the video. */
    private fun showMore() {
        val sheet = playerSheet(getString(R.string.more), aboutVideo())
        sheet.setWord("Edit buttons") { sheet.close(); choosePins() }
        sheet.addAbove(moreGrid(sheet)).show(emptyList())
    }

    /** Signs with their names below, side by side, so that many choices need little room. */
    private fun choiceGrid(sheet: Sheet, pins: List<Memory.Pin>, connect: (PinChoiceBinding, Memory.Pin) -> Unit): View {
        val grid = LinearLayout(sheet.context).apply {
            orientation = LinearLayout.VERTICAL
            val edge = (8 * resources.displayMetrics.density).toInt()
            setPadding(edge, 0, edge, 0)
        }
        // Larger letters on a small phone get wider columns, not thinner letters.
        val columns = if (resources.configuration.isNarrow) PIN_COLUMNS - 1 else PIN_COLUMNS
        pins.chunked(columns).forEach { some ->
            val line = LinearLayout(sheet.context).apply { isBaselineAligned = false }.also(grid::addView)
            some.forEach { connect(PinChoiceBinding.inflate(sheet.inflater, line, true), it) }
            // The last line keeps the same columns as the others.
            repeat(columns - some.size) { line.addView(Space(sheet.context), LinearLayout.LayoutParams(0, 0, 1f)) }
        }
        return grid
    }

    /** Everything else that can be done with this video. A switch stays in view after a tap, anything else takes the panel's place. */
    private fun moreGrid(sheet: Sheet) = choiceGrid(sheet, Memory.Pin.entries.filter(::isOffered)) { choice, pin ->
        val button = choice.root
        choice.tick.isVisible = false
        val isSwitch = pin == Memory.Pin.SHUFFLE || pin == Memory.Pin.MUTE
        fun mark() {
            val value = when (pin) {
                Memory.Pin.FILL -> zoom.title
                Memory.Pin.SPEED -> speedName(chosenSpeed)
                Memory.Pin.QUALITY -> qualityLabel()
                Memory.Pin.TIMER -> timerName()
                Memory.Pin.REPEAT -> repeatName()
                else -> null
            }
            val isOn = isChanged(pin)
            val name = if (pin == Memory.Pin.BOOKMARKS && chapters.isNotEmpty()) "Chapters" else pin.short
            val words = wordsFor(pin)
            choice.icon.setImageResource(iconFor(pin))
            choice.icon.isVisible = words == null
            choice.value.text = words
            choice.value.isVisible = words != null
            choice.name.text = if (value == null) name else nameAndValue(sheet.context, name, value)
            choice.tile.isActivated = isOn
            button.contentDescription = if (value == null) pin.title else "${pin.title}: $value"
            ViewCompat.setStateDescription(button, if (isSwitch) (if (isOn) "On" else "Off") else null)
        }
        mark()
        choice.name.squeezeToFit()
        button.setOnClickListener {
            tick(button)
            if (isSwitch) { use(pin); mark() } else { sheet.close(); if (pin == Memory.Pin.FILL) chooseZoom() else use(pin) }
        }
    }

    /** Whether something was changed from the usual, which a disc behind its sign says. The zoom says it by its own shape. */
    private fun isChanged(pin: Memory.Pin) = when (pin) {
        Memory.Pin.SPEED -> chosenSpeed != 1f
        Memory.Pin.QUALITY -> quality != ORIGINAL
        Memory.Pin.TIMER -> isTimerAtEnd || stopAt > 0
        Memory.Pin.REPEAT -> repeating != Repeat.OFF || partStart != null
        Memory.Pin.SHUFFLE -> order.isShuffled
        Memory.Pin.MUTE -> isMuted
        else -> false
    }

    /** What stands in place of the sign, or null while the sign stands. */
    private fun wordsFor(pin: Memory.Pin) = when (pin) {
        Memory.Pin.FILL -> zoom.word
        Memory.Pin.SPEED -> speedName(chosenSpeed).takeIf { chosenSpeed != 1f }
        Memory.Pin.QUALITY -> qualityLabel().takeIf { quality != ORIGINAL }
        Memory.Pin.TIMER -> timerShort().takeIf { isChanged(pin) }
        else -> null
    }

    private fun iconFor(pin: Memory.Pin) = when {
        pin == Memory.Pin.FILL -> zoom.icon
        pin == Memory.Pin.REPEAT && repeating == Repeat.ONE -> R.drawable.ic_repeat_one
        else -> pin.icon
    }

    private var isMuted = false

    private fun mute(on: Boolean) {
        isMuted = on
        player.volume = if (on) 0f else 1f
        showPins()
    }

    /** A place typed as a time, for a long video in which the bar is too coarse. */
    private fun showJump() {
        if (!isSeekable) return
        val length = player.duration
        val sheet = playerSheet("Jump to time", "This video is ${clock(length)} long")
        sheet.add(jumpPanel(sheet.inflater, length) { to ->
            if (to >= length) return@jumpPanel sheet.setNote("This video is only ${clock(length)} long")
            sheet.close()
            stayHere()
            player.seekTo(to)
        })
        sheet.show(emptyList())
    }

    /** The frame that is on the screen, in the video's own size, into the gallery. */
    private fun saveFrame() {
        val size = player.videoSize
        val failed = { hint("This picture cannot be saved", 3000) }
        val isPrivate = item.isPrivate
        // The gallery is seen by other apps, so a private video does not give its name to the file.
        val name = if (isPrivate) "Picture ${System.currentTimeMillis()}" else "${item.video.title} ${clock(player.currentPosition).replace(':', '.')}"
        fun keep(picture: Bitmap) = Pictures.keepInGallery(picture, name) { isSaved -> if (!isDestroyed) { if (isSaved) hint("Saved to your gallery", 2500) else failed() } }
        // Some videos have pixels that are not square.
        copyFrame((size.width * size.pixelWidthHeightRatio).roundToInt(), size.height, failed) { picture ->
            if (!isPrivate) keep(picture) else askToKeep { keep(picture) }
        }
    }

    /** The picture is already taken, so it is the frame that was tapped for however long the answer takes. */
    private fun askToKeep(keep: () -> Unit) {
        choose("Save this picture?", "It goes to your gallery, where other apps can see it.") { close ->
            listOf(Row("Save to gallery", "The video's name is left out", R.drawable.ic_camera, onClick = { close(); keep() }))
        }
    }

    private fun showPlaces() {
        val parts = chapters
        val sheet = playerSheet(if (parts.isEmpty()) "Bookmarks" else "Chapters and bookmarks")
        fun go(to: Long) { sheet.close(); stayHere(); player.seekTo(to) }
        fun fill() {
            val rows = mutableListOf<Row>()
            if (keepsMarks) {
                rows += Row("Add a bookmark", "At ${clock(player.currentPosition)}", R.drawable.ic_add, onClick = {
                    val now = player.currentPosition
                    // One for each moment, however often the button is tapped.
                    if (Memory.marks(item.place).none { abs(it - now) < 2000 }) Memory.setMarks(item.place, Memory.marks(item.place) + now)
                    fill()
                })
                Memory.marks(item.place).forEach { at ->
                    rows += Row(clock(at), icon = R.drawable.ic_bookmark_on, action = R.drawable.ic_delete, actionLabel = "Remove the bookmark at ${clock(at)}",
                        onAction = { Memory.setMarks(item.place, Memory.marks(item.place) - at); fill() }, onClick = { go(at) })
                }
            }
            if (parts.isNotEmpty()) rows += Row("Chapters", kind = Row.Kind.HEADING)
            val now = parts.indexOfLast { it.at <= player.currentPosition + 500 }
            parts.forEachIndexed { index, chapter -> rows += Row(chapter.title.ifEmpty { "Chapter ${index + 1}" }, clock(chapter.at), isChosen = index == now, onClick = { go(chapter.at) }) }
            sheet.show(rows)
        }
        fill()
    }

    private fun showQueue() {
        if (!isList) return
        val list = order.of(item).filterNot { it.isShut }
        choose("Up next", if (order.isShuffled) "Shuffled" else "") { close ->
            list.map { one -> Row(one.video.title, if (one === item) "Playing now" else "", isChosen = one === item, onClick = { close(); if (one !== item) change(one) }) }
        }.apply { isPrivate = list.any { it.isPrivate } }.reveal(list.indexOf(item))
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

    /** As it fits in a disc: minutes left, or that it stops at the end. */
    private fun timerShort() = if (isTimerAtEnd) "End" else "${(stopAt - SystemClock.elapsedRealtime() + 59_999) / 60_000}m"

    private fun timerName() = when { isTimerAtEnd -> "At the end"; stopAt > 0 -> "${(stopAt - SystemClock.elapsedRealtime() + 59_999) / 60_000} min"; else -> "Off" }

    private fun chooseTimer() {
        val running = if (stopAt > 0) "Stops in ${timerName()}. " else ""
        val sheet = playerSheet("Sleep timer", running + "Pauses the video, and Oriel remembers where you were.")
        val lines = LinearLayout(sheet.context).apply {
            orientation = LinearLayout.VERTICAL
            val edge = (12 * resources.displayMetrics.density).toInt()
            setPadding(edge, 0, edge, 0)
        }
        // Minutes, or one of the two that are not.
        val chosen = if (isTimerAtEnd) AT_END else if (stopAt == 0L) 0 else null
        listOf(listOf(0, 15, 30), listOf(45, 60, AT_END)).forEach { some ->
            val line = LinearLayout(sheet.context).apply { isBaselineAligned = false }.also(lines::addView)
            showChoiceLine<Int?>(line, some, chosen, { if (it == 0) "Off" else if (it == AT_END) "End of video" else "$it min" }) { minutes ->
                sheet.close()
                isTimerAtEnd = minutes == AT_END
                stopAt = if (minutes != null && minutes > 0) SystemClock.elapsedRealtime() + minutes * 60_000L else 0
                applyRepeat()
                showChoices()
            }
        }
        sheet.addAbove(lines).show(emptyList())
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

    /** Most waits end at once, and a sign that only flashes looks like a stop. */
    private val sayWaiting = Runnable { view.waiting.isVisible = player.playbackState == Player.STATE_BUFFERING && problem == null }

    private fun showWaiting() {
        view.root.removeCallbacks(sayWaiting)
        if (player.playbackState == Player.STATE_BUFFERING && problem == null) view.root.postDelayed(sayWaiting, 400)
        else view.waiting.isVisible = false
    }

    /**
     * A jump made by hand, [far] long, may land on a whole picture a little to either side, which shows at once also in 4K.
     * Resuming, starting over, bookmarks and marked places stay exact.
     */
    private fun nearby(far: Long, seek: () -> Unit) {
        val loose = seekLeeway(far) * 1000
        player.setSeekParameters(SeekParameters(loose, loose))
        seek()
        player.setSeekParameters(SeekParameters.EXACT)
    }

    private fun goNear(to: Long) = nearby(abs(to - player.currentPosition)) { player.seekTo(to) }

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
        // A protected film plays on its own page. From the start screen or a list, "Go back" alone would not lead there.
        val page = item.video.page.takeIf { !now.canRetry && !item.isPrivate && it.startsWith("http") }
        view.problemRetry.isVisible = now.canRetry || page != null
        view.problemRetry.setText(if (page != null) R.string.open_page else R.string.retry)
        view.problemRetry.setOnClickListener {
            if (page != null) { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(page)).forBrowser(this)); finish() }
            else { problem = null; showProblem(); player.prepare(); player.play() }
        }
        view.problemLower.isVisible = now.lower > 0
        view.problemLower.text = getString(R.string.play_lower, now.lower)
        view.problemLower.setOnClickListener { pickQuality(now.lower) }
        view.waiting.isVisible = false
    }

    private fun remember() {
        if (!::player.isInitialized || problem != null) return
        keepPlace(item, player.currentPosition, player.duration, isStartedOver)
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
        copyFrame(width, maxOf(1, width * surface.height / surface.width), {}, then)
    }

    /** The video's frame, drawn at [width] by [height]. */
    private fun copyFrame(width: Int, height: Int, failed: () -> Unit, then: (Bitmap) -> Unit) {
        val surface = view.video.videoSurfaceView as? SurfaceView
        if (surface == null || width <= 0 || height <= 0 || !surface.holder.surface.isValid) return failed()
        runCatching {
            val picture = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            PixelCopy.request(surface, picture, { result -> if (result == PixelCopy.SUCCESS) then(picture) else failed() }, main)
        }.onFailure { failed() }
    }

    override fun onStart() {
        super.onStart()
        if (!::player.isInitialized) return
        hearOnly(false)
        levels.restore()?.let(::tellSound)
        guard()
    }

    // The private lock

    /** A saved private video, and the lock closed while Oriel was away: nothing of it shows until its owner is back. */
    private var isHeld = false
    private var isPlayOwed = false

    private fun hold(on: Boolean) {
        isHeld = on
        view.root.isInvisible = on
        updateBack()
    }

    /** Back on the screen. What the lock covers is asked for again, and the list passes over the rest. */
    private fun guard() {
        if (upcoming?.isShut == true) stayHere()
        showNeighbours()
        // In the small window it was never gone from the screen. Its owner is asked when it is made large again.
        hold(item.isShut && !isInPictureInPictureMode)
        if (!isHeld) return
        if (player.playWhenReady) { isPlayOwed = true; player.pause() }
        PrivateLock.unlock(this, refused = ::finish) {
            if (isDestroyed) return@unlock
            hold(false)
            showNeighbours()
            if (session == null) session = runCatching { PlaybackService.open(this, player) }.getOrNull()
            if (isPlayOwed) { isPlayOwed = false; player.play() }
        }
    }

    override fun onPause() {
        super.onPause()
        if (!::player.isInitialized) return
        levels.keep()
        // The screen behind is drawn again before this one stops, and shows the place.
        remember()
        // Music that is left while it plays goes on in the bar, as in any app for music.
        if (isFinishing && item.video.isAudio && player.playWhenReady && canListen) listen()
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
        // Covered already now, so that it is not seen for a moment on the way back.
        if (item.isShut && !isInPictureInPictureMode) hold(true)
        if (!playsOn) {
            // Paused and locked, the controls among the notifications would still play its sound.
            if (item.isShut) closeSession()
            return player.pause()
        }
        // Only the sound is needed now. A picture that nobody sees would empty the battery, and on the internet use data.
        hearOnly(true)
    }

    /** With the screen off a video goes on as sound, and sound goes on anyway, until it is left with "back" or paused. */
    private val playsOn get() = Memory.playsScreenOff && !isFinishing && (item.video.isAudio || !getSystemService(PowerManager::class.java).isInteractive)

    /** Whether the sound can go on without this screen. Nothing of a private video does, and a file that another app lent is only Oriel's while this screen is. */
    private val canListen get() = !item.isPrivate && intent?.data == null && problem == null

    /** Hands the video to the bar. The screen is closed by whoever asks, or is closing already. */
    private fun listen() {
        if (Listening.item === item) return
        val isPlaying = player.playWhenReady && player.playbackState != Player.STATE_ENDED
        val at = player.currentPosition
        player.pause()
        remember()
        Listening.start(item, Carried(at, isPlaying, chosenSpeed, quality, repeating, order, stopAt, isTimerAtEnd, isStartedOver))
        // The bar's controls have taken over from this screen's.
        closeSession()
    }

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
        effects.release()
        player.release()
        // Unless another video has been handed over meanwhile.
        if (isFinishing && next === item) next = null
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        val to = next ?: return finish()
        Listening.handBack(to)
        change(to)
    }

    override fun onPictureInPictureModeChanged(isSmall: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isSmall, newConfig)
        if (!::player.isInitialized) return
        // Leaving the small window while the screen is not visible means it was closed.
        if (!isSmall && lifecycle.currentState == Lifecycle.State.CREATED) return finish()
        applyZoom()
        showControls(!isSmall)
        if (!isSmall) guard()
    }

    // Controls

    private fun connectButtons() = view.run {
        back.setOnClickListener { goBack() }
        // A long name is cut off after one line. A tap on it shows all of it.
        title.setOnClickListener { playerSheet("Title", item.video.title).show(emptyList()) }
        play.setOnClickListener { togglePlay() }
        video.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> if (::player.isInitialized) readySmallWindow() }
        val seconds = Memory.skipSeconds
        replay.setImageDrawable(skipSign(replay.context, seconds, false))
        ahead.setImageDrawable(skipSign(ahead.context, seconds, true))
        replay.contentDescription = "Back $seconds seconds"
        ahead.contentDescription = "Forward $seconds seconds"
        replay.setOnClickListener { tick(replay); nearby(seconds * 1000L) { player.seekBack() }; hideSoon() }
        ahead.setOnClickListener { tick(ahead); nearby(seconds * 1000L) { player.seekForward() }; hideSoon() }
        previous.setOnClickListener { beside(-1)?.let(::change) }
        this.next.setOnClickListener { beside(1)?.let(::change) }
        more.setOnClickListener { showMore() }
        upNext.setOnClickListener { upcoming?.let(::change) }
        upNextClose.setOnClickListener { stayHere(); showControls(true) }
        timer.setOnClickListener { chooseTimer() }
        duration.setOnClickListener { Memory.showsTimeLeft = !Memory.showsTimeLeft; showEnd(player.currentPosition); hideSoon() }
        rotate.isVisible = !isLargeScreen
        rotate.setOnClickListener { rotate() }
        coming.setOnClickListener { showQueue() }
        // It stands for the choice that was made, and a tap opens the choices.
        repeat.setOnClickListener { chooseRepeat() }
        lock.setOnClickListener { it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK); lock(true); showControls(false); hint("Locked") }
        unlock.setOnClickListener { it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK); lock(false); showControls(true) }
        download.setOnClickListener { tapSave() }
        audio.setOnClickListener { chooseAudio() }
        captions.setOnClickListener { chooseCaptions() }
        speed.setOnClickListener { chooseSpeed() }
        problemBack.setOnClickListener { finish() }
        time.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(bar: SeekBar) { isScrubbing = true; keepControls(); holdBar(true) }
            override fun onProgressChanged(bar: SeekBar, position: Int, isByUser: Boolean) {
                if (!isByUser) return
                view.position.text = clock(position.toLong())
                showEnd(position.toLong())
                if (isScrubbing) preview(position.toLong())
                // The keyboard and a screen reader move the bar without touching it.
                if (!isScrubbing) { player.seekTo(position.toLong()); hideSoon() }
            }
            override fun onStopTrackingTouch(bar: SeekBar) { isScrubbing = false; holdBar(false); endPreview(); goNear(bar.progress.toLong()); hideSoon() }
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
                if (isLocked) return
                if (spread > 1.15f && zoom != Zoom.FILL) setZoom(Zoom.FILL) else if (spread < 0.87f && zoom != Zoom.FIT) setZoom(Zoom.FIT)
            }
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean { spread = 1f; return true }
            override fun onScale(detector: ScaleGestureDetector): Boolean { spread *= detector.scaleFactor; return true }
        // A pinch takes two fingers. Android would also take a double tap and drag with one.
        }).apply { isQuickScaleEnabled = false }
        var isPinch = false
        var isFast = false
        /** The touch was a slide or a pinch already, so it is not also a swipe. */
        var isUsed = false
        /** -1 for the left third of the film, 1 for the right one, 0 between them. */
        fun side(x: Float) = if (x < view.touch.width / 3f) -1 else if (x > view.touch.width * 2 / 3f) 1 else 0
        val gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(event: MotionEvent) = true
            override fun onSingleTapConfirmed(event: MotionEvent): Boolean {
                // Taps that went on after a skip have been counted already.
                if (!isSkipping()) tapScreen()
                return true
            }

            /** A third tap on the same side, right after a double tap, goes one step further. */
            override fun onSingleTapUp(event: MotionEvent): Boolean {
                if (!isSkipping() || side(event.x) != skipSide || isLocked) return false
                skip(skipSide)
                return true
            }

            override fun onDoubleTap(event: MotionEvent): Boolean {
                val side = side(event.x)
                when {
                    isLocked -> tapScreen()
                    side != 0 && Memory.has(Memory.Gesture.SKIP) -> skip(side)
                    else -> togglePlay()
                }
                return true
            }

            override fun onFling(first: MotionEvent?, last: MotionEvent, x: Float, y: Float): Boolean = first != null && !isUsed && swipe(first, last)

            override fun onLongPress(event: MotionEvent) {
                if (!player.isPlaying || isLocked || !Memory.has(Memory.Gesture.HOLD)) return
                view.touch.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                isFast = true
                player.setPlaybackSpeed(2f)
                hint("2× while you hold")
            }

            override fun onScroll(first: MotionEvent?, event: MotionEvent, x: Float, y: Float): Boolean {
                if (first == null || isLocked || event.pointerCount > 1) return false
                val edge = 28 * resources.displayMetrics.density
                if (target >= 0 || !isAdjusting && Memory.has(Memory.Gesture.SLIDE) && abs(event.x - first.x) > abs(event.y - first.y) * 2 && first.x > edge && first.x < view.touch.width - edge) {
                    if (player.duration == C.TIME_UNSET || player.isCurrentMediaItemLive) return false
                    // From one side to the other is a minute and a half, which finds a scene again without precise fingers.
                    val by = ((event.x - first.x) / view.touch.width * 90_000).toLong()
                    target = (player.currentPosition + by).coerceIn(0, player.duration)
                    hint((if (by < 0) "−" else "+") + clock(abs(by)) + "  ·  " + clock(target))
                    preview(target)
                    return true
                }
                if (!Memory.has(Memory.Gesture.LEVELS)) return false
                // The middle is for swiping up and down.
                if (!isAdjusting && Memory.has(Memory.Gesture.SWIPE) && side(first.x) == 0) return false
                // The edges belong to the phone's own gestures.
                val margin = view.touch.height / 10f
                if (first.y < margin || first.y > view.touch.height - margin) return false
                if (!isAdjusting) {
                    if (abs(event.y - first.y) < abs(event.x - first.x) * 2) return false
                    isAdjusting = true
                    levels.begin(isLeft = first.x < view.touch.width / 2)
                }
                val said = levels.move((first.y - event.y) / view.touch.height)
                showLevel(said, first.x < view.touch.width / 2)
                return true
            }
        })
        view.touch.setOnTouchListener { touched, event ->
            pinch.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { isUsed = false; isPinch = false }
                // A second finger makes it a pinch and nothing else. What the first one had begun is taken back.
                MotionEvent.ACTION_POINTER_DOWN -> if (!isPinch) {
                    isPinch = true
                    isUsed = true
                    if (isAdjusting) { levels.undo(); isAdjusting = false; view.level.root.isVisible = false }
                    if (target >= 0) { target = -1; endPreview(); hideHint.run() }
                    if (isFast) { isFast = false; player.setPlaybackSpeed(chosenSpeed); hideHint.run() }
                    MotionEvent.obtain(event).let { it.action = MotionEvent.ACTION_CANCEL; gestures.onTouchEvent(it); it.recycle() }
                }
                MotionEvent.ACTION_UP -> if (isAdjusting || target >= 0) isUsed = true
            }
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                if (isAdjusting) levels.keep()
                isAdjusting = false
                if (target >= 0) endPreview()
                if (target >= 0 && event.actionMasked == MotionEvent.ACTION_UP) goNear(target)
                target = -1
                if (isFast) { isFast = false; player.setPlaybackSpeed(chosenSpeed); hideHint.run() }
            }
            // Until every finger is up, so that the one that stays does not start to slide.
            if (!isPinch) gestures.onTouchEvent(event)
            if (event.actionMasked == MotionEvent.ACTION_UP) touched.isPressed = false
            true
        }
        // A screen reader sends a plain click instead of a touch.
        view.touch.setOnClickListener { tapScreen() }
    }

    private val hideLevel = Runnable { view.level.root.isVisible = false }

    /** A bar on the side of the finger. */
    private fun showLevel(words: String, isLeft: Boolean) {
        val shown = view.level
        // Whoever turns the sound up wants to hear it.
        if (!isLeft && isMuted) mute(false)
        view.root.removeCallbacks(hideLevel)
        view.hint.isVisible = false
        val percent = (levels.level * 100).toInt()
        shown.root.updateLayoutParams<FrameLayout.LayoutParams> { gravity = Gravity.CENTER_VERTICAL or if (isLeft) Gravity.LEFT else Gravity.RIGHT }
        shown.levelValue.text = "$percent%"
        shown.levelBar.progress = percent
        shown.levelSign.setImageResource(if (isLeft) R.drawable.ic_brightness else R.drawable.ic_sound)
        shown.root.contentDescription = words
        shown.root.isVisible = true
        view.root.postDelayed(hideLevel, 900)
    }

    // Skips that add up

    private var skipSide = 0
    private var skipped = 0
    private var skippedAt = 0L
    private fun isSkipping() = skipSide != 0 && SystemClock.uptimeMillis() - skippedAt < 800

    private fun skip(side: Int) {
        val step = Memory.skipSeconds
        skipped = if (side == skipSide && isSkipping()) skipped + step else step
        skipSide = side
        skippedAt = SystemClock.uptimeMillis()
        nearby(step * 1000L) { if (side < 0) player.seekBack() else player.seekForward() }
        tick(view.touch)
        showSkipped(side)
    }

    /** Said on the side that was tapped, where the eyes already are. */
    private fun showSkipped(side: Int) {
        val words = "${if (side < 0) "Back" else "Forward"} $skipped seconds"
        val shown = view.skipped
        // On the picture only, so that the black around it stays black.
        val area = skipArea(view.touch.width, view.touch.height, pictureArea(), side > 0, (96 * resources.displayMetrics.density).toInt())
        shown.updateLayoutParams<FrameLayout.LayoutParams> {
            width = area.width()
            height = area.height()
            gravity = Gravity.TOP or Gravity.LEFT
            leftMargin = area.left
            topMargin = area.top
        }
        shown.contentDescription = words
        val jumped = "${if (side < 0) "−" else "+"}$skipped"
        // The number is what is wanted at a glance. The unit stands small below it.
        val said = SpannableString("$jumped\nseconds").apply { setSpan(RelativeSizeSpan(1.83f), 0, jumped.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
        shown.show(side > 0, said)
    }

    /** Where the picture is on the screen, however it is zoomed. The whole screen where there is none to be seen. */
    private fun pictureArea(): Rect {
        val whole = Rect(0, 0, view.touch.width, view.touch.height)
        val surface = view.video.videoSurfaceView ?: return whole
        val picture = Rect()
        val screen = Rect()
        if (!surface.getGlobalVisibleRect(picture) || !view.touch.getGlobalVisibleRect(screen)) return whole
        picture.offset(-screen.left, -screen.top)
        return picture.takeIf { it.intersect(whole) } ?: whole
    }

    private fun tick(of: View) { of.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }

    /** Up in the middle for what is next, down for less of the video: its small window. */
    private fun swipe(first: MotionEvent, last: MotionEvent): Boolean {
        if (isLocked || !Memory.has(Memory.Gesture.SWIPE)) return false
        val x = last.x - first.x
        val y = last.y - first.y
        if (abs(y) < 60 * resources.displayMetrics.density || abs(y) < abs(x) * 2) return false
        // The sides change brightness and volume, and the top and bottom edges belong to the phone.
        val margin = view.touch.height / 10f
        if (first.x < view.touch.width / 3f || first.x > view.touch.width * 2 / 3f || first.y < margin || first.y > view.touch.height - margin) return false
        if (y < 0) showQueue() else shrink()
        return true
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
        val chapter = chapters.lastOrNull { it.at <= position }?.title.orEmpty()
        view.preview.previewTime.text = if (chapter.isEmpty()) clock(position) else "${clock(position)} · $chapter"
        if (view.preview.root.isVisible) view.placePreview(position.toFloat() / player.duration)
        pictures.want(position)
    }

    private fun openFrames(): Frames {
        val download = item.download
        // What was saved is read from the phone only.
        val sources = if (download == null) DefaultMediaSourceFactory(this) else mediaSources(this, Downloads.source(item.video).setUpstreamDataSourceFactory(null), download)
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
        view.unlock.isVisible = show && isLocked
        view.liftSubtitles()
        showOffer()
        showSoundOffer()
        view.touch.contentDescription = if (view.controls.isVisible) "Hide controls" else getString(R.string.show_controls)
        showBars(false)
        if (show) { showTime(); hideSoon() }
    }

    private fun keepControls() { view.root.removeCallbacks(hideControls) }

    private fun hideSoon() {
        keepControls()
        val access = getSystemService(AccessibilityManager::class.java)
        // The phone's "Time to take action" says how long this person needs.
        val wait = access.getRecommendedTimeoutMillis(CONTROLS_STAY, AccessibilityManager.FLAG_CONTENT_CONTROLS)
        if (player.isPlaying && !isScrubbing && !access.isTouchExplorationEnabled) view.root.postDelayed(hideControls, wait.toLong())
    }

    /** The bar is thin, and grows under the finger that holds it. */
    private fun holdBar(isHeld: Boolean) {
        view.time.maxHeight = ((if (isHeld) 8 else 4) * resources.displayMetrics.density).toInt()
        view.time.thumb = getDrawable(if (isHeld) R.drawable.knob_held else R.drawable.knob_film)
    }

    private fun showTime() {
        if (!view.controls.isVisible) return
        val length = player.duration.takeIf { it != C.TIME_UNSET } ?: 0
        val isLive = player.isCurrentMediaItemLive
        view.time.max = length.toInt()
        view.time.secondaryProgress = player.bufferedPosition.toInt()
        view.time.keyProgressIncrement = STEP.toInt()
        (view.time as? MarkedSeekBar)?.mark(chapters.map { it.at }, if (keepsMarks) Memory.marks(item.place) else emptyList())
        if (isScrubbing) return
        showEnd(player.currentPosition)
        view.time.progress = player.currentPosition.toInt()
        view.position.text = clock(player.currentPosition)
        view.time.contentDescription = "${view.position.text}, " + if (isLive) "live" else if (length > 0) "of ${clock(length)}" else "length not known"
    }

    /** At the end of the bar: how long the video is, or how much is left from [at]. A tap changes between them. */
    private fun showEnd(at: Long) {
        val length = player.duration.takeIf { it != C.TIME_UNSET } ?: 0
        val isLive = player.isCurrentMediaItemLive
        val isLeft = Memory.showsTimeLeft
        val words = if (isLive) "Live" else if (length <= 0) "" else if (isLeft) "-" + clock((length - at).coerceAtLeast(0)) else clock(length)
        view.duration.text = words
        view.duration.isClickable = !isLive && length > 0
        view.duration.contentDescription = if (!view.duration.isClickable) words
            else if (isLeft) "${words.drop(1)} left. Tap to show the whole length" else "$words in all. Tap to show the time left"
    }

    private val clockText = StringBuilder()
    private val clockFormat = Formatter(clockText, Locale.getDefault())
    private fun clock(time: Long) = Util.getStringForTime(clockText, clockFormat, time).removePrefix("0")

    private fun hint(text: String, time: Long = 2000) {
        // Both belong to the same place.
        forgetSound()
        view.root.removeCallbacks(hideHint)
        view.hint.text = text
        view.hint.isVisible = true
        view.root.postDelayed(hideHint, getSystemService(AccessibilityManager::class.java).getRecommendedTimeoutMillis(time.toInt(), AccessibilityManager.FLAG_CONTENT_TEXT).toLong())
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
        // Also with one language there is something to choose: how it sounds, and when.
        val heard = audio.firstOrNull { it.isSelected }?.let { trackName(it, "Original") } ?: "Original"
        label(view.audio, "Audio", heard, audio.isNotEmpty())
        val written = captions.firstOrNull { it.isSelected }?.let { trackName(it, "On") }
        label(view.captions, "Subtitles", written ?: "Off", !item.video.live)
        // The badge is solid while subtitles are on, and hollow while they are off.
        view.captions.setImageResource(if (written != null) R.drawable.ic_captions_on else R.drawable.ic_captions)
        changed(view.speed, "Speed", speedName(chosenSpeed), speedName(chosenSpeed), chosenSpeed != 1f && !isInFooter(Memory.Pin.SPEED))
        showTimer()
    }

    private fun label(button: View, name: String, value: String, isShown: Boolean) {
        button.isVisible = isShown
        button.contentDescription = "$name: $value"
    }

    /** What was changed from the usual, said in a disc by the bottom edge until it is back to the usual. */
    private fun changed(button: TextView, name: String, value: String, words: String, isShown: Boolean) {
        button.isVisible = isShown
        button.isActivated = true
        button.contentDescription = "$name: $value"
        button.text = words
    }

    private fun showTimer() {
        val isRunning = isTimerAtEnd || stopAt > 0
        changed(view.timer, "Sleep timer", timerName(), if (isRunning) timerShort() else "", isRunning && !isInFooter(Memory.Pin.TIMER))
        showPins()
    }

    // The buttons that the user put on the film

    private var pins = emptyMap<Memory.Pin, TextView>()

    /** Made once for a layout and only changed afterwards, so that a screen reader stays on the one it used. */
    private fun addPins() {
        val into = view.pins
        // More may have been chosen when more fitted. The first of them stay.
        Memory.Pin.entries.filter(Memory::has).drop(MOST_PINS).forEach { Memory.set(it, false) }
        pins = Memory.Pin.entries.associateWith { pin ->
            PinBinding.inflate(LayoutInflater.from(into.context), into, true).root.apply {
                contentDescription = pin.title
                tooltipText = pin.title
                setOnClickListener { use(pin) }
            }
        }
    }

    private fun isOffered(pin: Memory.Pin) = when (pin) {
        Memory.Pin.FILL -> !item.video.isAudio
        Memory.Pin.PIP, Memory.Pin.SPEED, Memory.Pin.TIMER, Memory.Pin.MUTE -> true
        Memory.Pin.QUALITY -> heights().size > 1
        Memory.Pin.REPEAT -> !item.video.live
        Memory.Pin.JUMP -> isSeekable
        Memory.Pin.BOOKMARKS -> isSeekable && (keepsMarks || chapters.isNotEmpty())
        Memory.Pin.PICTURE -> player.videoSize.width > 0
        Memory.Pin.SHUFFLE -> isList
        Memory.Pin.LISTEN -> canListen
    }

    private fun use(pin: Memory.Pin) {
        hideSoon()
        when (pin) {
            Memory.Pin.FILL -> nextZoom()
            Memory.Pin.PIP -> shrink()
            Memory.Pin.SPEED -> chooseSpeed()
            Memory.Pin.QUALITY -> chooseQuality()
            Memory.Pin.REPEAT -> chooseRepeat()
            Memory.Pin.TIMER -> chooseTimer()
            Memory.Pin.BOOKMARKS -> showPlaces()
            Memory.Pin.JUMP -> showJump()
            Memory.Pin.PICTURE -> saveFrame()
            Memory.Pin.SHUFFLE -> { turnShuffle(); hint(if (order.isShuffled) "Shuffle on" else "Shuffle off") }
            Memory.Pin.MUTE -> { mute(!isMuted); hint(if (isMuted) "Sound off" else "Sound on") }
            // Asked for by name, it plays on also when it was paused.
            Memory.Pin.LISTEN -> { player.play(); listen(); finish() }
        }
    }

    private fun turnShuffle() {
        if (order.isShuffled) order.straight() else order.shuffle(item)
        showNeighbours()
    }

    /** One line of buttons where the screen is wide, and two where it is held upright, with the name on a line of its own. */
    private fun arrange() {
        // Room for the line that stands above another.
        val extra = if (isStacked) 48 else 0
        val isNarrow = resources.configuration.screenWidthDp < NARROW
        fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
        view.buttons.updateLayoutParams { height = dp((if (isNarrow) 112 else 56) + extra) }
        // Playing is on top where there are two lines, and level with the rest where there is one.
        view.centre.updateLayoutParams<FrameLayout.LayoutParams> { gravity = (if (isNarrow) Gravity.TOP else Gravity.BOTTOM) or Gravity.CENTER_HORIZONTAL }
        view.shadeBottom.updateLayoutParams { height = dp((if (isNarrow) 232 else 176) + extra) }
        view.shadeTop.updateLayoutParams { height = dp(if (isNarrow) 128 else 96) }
        val home = if (isNarrow) view.head else view.topRow
        if (view.title.parent !== home) {
            (view.title.parent as ViewGroup).removeView(view.title)
            if (isNarrow) view.head.addView(view.title, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
            else view.topRow.addView(view.title, 1, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        view.title.setPadding(dp(if (isNarrow) 8 else 0), 0, dp(if (isNarrow) 8 else 0), 0)
        view.titleRoom.isVisible = isNarrow
        // What is offered for a moment stands above the footer, and what is said at the top stands below the name.
        // They lie beside what keeps clear of the phone's edges, so they keep clear of them by themselves.
        listOf(view.restart, view.upNextRow).forEach { it.updateLayoutParams<ViewGroup.MarginLayoutParams> { bottomMargin = space.bottom + dp((if (isNarrow) 168 else 112) + extra) } }
        view.restart.updateLayoutParams<ViewGroup.MarginLayoutParams> { marginStart = space.left + dp(24) }
        view.upNextRow.updateLayoutParams<ViewGroup.MarginLayoutParams> { marginEnd = space.right + dp(24) }
        listOf(view.hint, view.sound).forEach { it.updateLayoutParams<ViewGroup.MarginLayoutParams> { topMargin = space.top + dp(if (isNarrow) 104 else 66) } }
    }

    private var isStacked = false

    /** What was changed stands beside the user's buttons, and above them where the screen has no room for both. */
    private fun fitRight() {
        val inner = view.buttons.width - view.buttons.paddingLeft - view.buttons.paddingRight
        if (inner <= 0) return
        val density = resources.displayMetrics.density
        val one = (48 * density).toInt()
        val count = view.changed.children.count { it.isVisible } + view.pins.children.count { it.isVisible }
        // Held upright, the lock and turning take their side. Sideways, playing takes the middle.
        val isNarrow = resources.configuration.screenWidthDp < NARROW
        val room = if (isNarrow) inner - 2 * one else (inner - view.centre.width) / 2
        val stacks = count * one > room
        if (stacks == isStacked) return
        isStacked = stacks
        view.right.orientation = if (stacks) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        view.right.gravity = Gravity.END or Gravity.CENTER_VERTICAL
        arrange()
    }

    /** Whether this button is on the film now: chosen, and offered for this video. */
    private fun isInFooter(pin: Memory.Pin) = pin in pins.keys.filter { Memory.has(it) && isOffered(it) }.take(MOST_PINS)

    /** A sign alone says what a button is for. What was changed from the usual stands on a disc, in words where words say more. */
    private fun showPins() {
        if (pins.isEmpty() || !::player.isInitialized) return
        var room = MOST_PINS
        val density = resources.displayMetrics.density
        pins.forEach { (pin, button) ->
            val isShown = room > 0 && Memory.has(pin) && isOffered(pin)
            button.isVisible = isShown
            if (!isShown) return@forEach
            room--
            val words = wordsFor(pin)
            val isOn = isChanged(pin)
            button.text = words.orEmpty()
            button.isActivated = isOn
            // A sign stands in the middle of its button, and words do by themselves.
            button.gravity = if (words == null) Gravity.CENTER_HORIZONTAL else Gravity.CENTER
            button.setPadding(0, if (words == null) (12 * density).toInt() else 0, 0, 0)
            button.setCompoundDrawablesRelativeWithIntrinsicBounds(0, if (words == null) iconFor(pin) else 0, 0, 0)
            val said = when (pin) {
                Memory.Pin.FILL -> zoom.title
                Memory.Pin.SPEED -> speedName(chosenSpeed).takeIf { isOn }
                Memory.Pin.QUALITY -> qualityLabel().takeIf { isOn }
                Memory.Pin.TIMER -> timerName().takeIf { isOn }
                Memory.Pin.REPEAT -> repeatName().takeIf { isOn }
                Memory.Pin.SHUFFLE, Memory.Pin.MUTE -> if (isOn) "On" else "Off"
                else -> null
            }
            ViewCompat.setStateDescription(button, said)
        }
    }

    /** Which buttons stand on the film. All of them are in view at once, and each change shows at once, beside the panel. */
    private fun choosePins() {
        val sheet = playerSheet("Your buttons")
        fun note() = sheet.setNote("${chosenPins()} of $MOST_PINS on")
        note()
        sheet.addAbove(choiceGrid(sheet, Memory.Pin.entries) { choice, pin -> addChoice(choice, pin, ::note) { sheet.setNote("$MOST_PINS fit at the bottom. Take one off first.") } }).show(emptyList())
    }

    private fun chosenPins() = Memory.Pin.entries.count(Memory::has)

    private fun addChoice(choice: PinChoiceBinding, pin: Memory.Pin, changed: () -> Unit, full: () -> Unit) {
        val button = choice.root
        choice.icon.setImageResource(pin.icon)
        choice.name.text = pin.short
        choice.name.squeezeToFit()
        button.contentDescription = pin.title
        fun mark() {
            val isOn = Memory.has(pin)
            choice.tile.isActivated = isOn
            choice.tick.isVisible = isOn
            ViewCompat.setStateDescription(button, if (isOn) "On" else "Off")
        }
        mark()
        button.setOnClickListener {
            tick(button)
            if (!Memory.has(pin) && chosenPins() >= MOST_PINS) return@setOnClickListener full()
            Memory.set(pin, !Memory.has(pin))
            mark()
            changed()
            showRepeat()
            showChoices()
        }
    }

    /** The list or panel that is open over the player. */
    private var panel: Sheet? = null

    /** Keeps the controls and the full screen steady while it is open. In full screen it is dark, and sideways it stands beside the film. */
    private fun playerSheet(title: String, note: String = ""): Sheet {
        keepControls()
        val sheet = Sheet(this, title, note, isDark = true, isSide = isSideways)
        sheet.isPrivate = item.isPrivate
        panel = sheet
        // Where one panel leads to the next, the controls stay as they are.
        return sheet.onClose { if (panel?.isOpen != true) { showBars(false); hideSoon() } }
    }

    private fun choose(title: String, note: String = "", above: ((LayoutInflater) -> View?)? = null, rows: (close: () -> Unit) -> List<Row>): Sheet {
        val sheet = playerSheet(title, note)
        // It scrolls with the rows, as both together can be taller than a small screen.
        above?.invoke(sheet.inflater)?.let(sheet::addAbove)
        return sheet.show(rows(sheet::close))
    }

    private fun chooseAudio() = choose("Audio") { close ->
        groups(C.TRACK_TYPE_AUDIO).mapIndexed { index, group ->
            val name = trackName(group, "Track ${index + 1}")
            val channels = when (group.getTrackFormat(0).channelCount) { 6 -> "5.1 surround"; 8 -> "7.1 surround"; else -> "" }
            if (!group.isSupported) Row(name, "This phone cannot play this track")
            else Row(name, channels, isChosen = group.isSelected, onClick = { close(); pickAudio(group) })
        } + listOf(
            Row("How it sounds", kind = Row.Kind.HEADING),
            Row("Sound", Memory.soundStyle.title, R.drawable.ic_sound, onClick = { close(); chooseSoundStyle() }),
            Row("Sound timing", if (timing.soundMs == 0L) "In step with the picture" else delayName(timing.soundMs), R.drawable.ic_clock, onClick = {
                close()
                showDelay("Sound timing", "Move it later if you hear words before the lips move.", timing.soundMs, 5_000) { timing.soundMs = it }
            }),
        )
    }

    private val timing = Timing()
    private val effects = SoundEffects()

    private fun applySound() = effects.use(player.audioSessionId, Memory.soundStyle)

    private fun chooseSoundStyle() = choose("Sound", "Changes what you hear, not the video's file.") { close ->
        SoundStyle.entries.map { style ->
            Row(style.title, style.detail, isChosen = style == Memory.soundStyle, onClick = {
                close()
                Memory.soundStyle = style
                if (!applySound()) hint("This phone cannot change the sound that way", 3000)
            })
        }
    }

    private fun showDelay(title: String, note: String, now: Long, most: Long, apply: (Long) -> Unit) {
        val sheet = playerSheet(title, note)
        sheet.add(delayPanel(this, now, most, sheet.inflater) {
            apply(it)
            // Drawn anew from here, also the words that were past already. A seek to the very same place would do nothing.
            player.seekTo(maxOf(0, player.currentPosition - 50))
        })
        sheet.show(emptyList())
    }

    private fun pickAudio(group: Tracks.Group) {
        group.getTrackFormat(0).language?.let { Memory.audioLanguage = it }
        note { copy(audio = groups(C.TRACK_TYPE_AUDIO).filter { it.isSupported }.pickOf(group)) }
        useSound(group)
    }

    private fun useSound(group: Tracks.Group) {
        val language = group.getTrackFormat(0).language
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setPreferredAudioLanguage(language)
            // Only "Auto" may change to a lighter version of the same sound.
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, if (quality == AUTO) (0 until group.length).toList() else listOf(best(group)))).build()
    }

    private fun showCaptionStyle() = styleCaptions(view.video.subtitleView)

    /** [usual] is the size for "Normal" as a part of the view's height, where the view is not the video. */
    private fun styleCaptions(shown: SubtitleView?, usual: Float? = null) {
        if (shown == null) return
        val look = Memory.captionLook
        // "Usual" is what the phone's own caption settings say, and keeps the colours that a subtitle file brings.
        shown.setApplyEmbeddedStyles(look == Memory.CaptionLook.PHONE)
        if (look == Memory.CaptionLook.PHONE) shown.setUserDefaultStyle() else shown.setStyle(captionStyle(look))
        val size = Memory.captionSize
        val scale = size.scale * (getSystemService(CaptioningManager::class.java)?.fontScale ?: 1f)
        // "Normal" is what the phone's own caption settings say, and keeps the sizes that a subtitle file brings.
        shown.setApplyEmbeddedFontSizes(size == Memory.CaptionSize.NORMAL)
        if (usual != null) shown.setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, usual * 400 * scale)
        // The words have a little less than the whole picture to stand in, and are not to be smaller for it.
        else shown.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * scale / CAPTION_AREA)
    }

    /** How large the words are and how they look, with a line that shows it. */
    private fun chooseCaptionStyle() {
        val sheet = playerSheet("Subtitle style")
        val sizes = SubtitleSizeBinding.inflate(sheet.inflater)
        fun sample() = showSample(sizes.sample)
        showChoiceLine(sizes.sizes, Memory.CaptionSize.entries, Memory.captionSize, { it.title }) { Memory.captionSize = it; showCaptionStyle(); sample() }
        val lines = listOf(sizes.looks, sizes.moreLooks)
        // Two lines of choices that act as one, so only one of the four is marked.
        fun mark() = lines.forEachIndexed { line, choices ->
            for (at in 0 until choices.childCount) choices.getChildAt(at).run { isActivated = Memory.CaptionLook.entries[line * 2 + at] == Memory.captionLook; isSelected = isActivated }
        }
        Memory.CaptionLook.entries.chunked(2).zip(lines).forEach { (looks, line) ->
            showChoiceLine(line, looks, Memory.captionLook, { it.title }) { Memory.captionLook = it; showCaptionStyle(); sample(); mark() }
        }
        mark()
        sample()
        sheet.addAbove(sizes.root).show(emptyList())
    }

    /** The same styling as over the video, on a line that is there also while nobody speaks. */
    private fun showSample(sample: SubtitleView) {
        styleCaptions(sample, 16f / 400)
        sample.setCues(listOf(Cue.Builder().setText("Subtitles look like this").build()))
    }

    private fun chooseCaptions() = choose("Subtitles") { close ->
        val list = groups(C.TRACK_TYPE_TEXT)
        val style = Row("Style", "${Memory.captionSize.title} · ${Memory.captionLook.title}", R.drawable.ic_text, onClick = { close(); chooseCaptionStyle() })
        val words = if (timing.subtitlesMs == 0L) "In step with the speech" else delayName(timing.subtitlesMs)
        val time = Row("Timing", words, R.drawable.ic_clock, onClick = {
            close()
            showDelay("Subtitle timing", "Move them later if the words come too soon.", timing.subtitlesMs, 60_000) { timing.subtitlesMs = it; note { copy(subtitlesMs = it) } }
        })
        // What is chosen again and again stands first: Off and the languages. What is set once, or mends something, comes after.
        listOf(Row("Off", isChosen = list.none { it.isSelected }, onClick = {
            close()
            Memory.captionLanguage = null
            Memory.isCaptionOff = true
            note { copy(isCaptionOff = true, captions = null) }
            hideCaptions()
        })) + list.mapIndexed { index, group ->
            Row(trackName(group, "Subtitles ${index + 1}"), isChosen = group.isSelected, onClick = {
                close()
                Memory.captionLanguage = group.getTrackFormat(0).language.orEmpty()
                Memory.isCaptionOff = false
                note { copy(isCaptionOff = false, captions = list.pickOf(group)) }
                showCaptions(group)
            })
        } + listOfNotNull(style.takeIf { list.isNotEmpty() }, time.takeIf { list.any { it.isSelected } }, Row(getString(R.string.open_subtitles), "SRT, VTT, ASS or TTML", R.drawable.ic_folder, onClick = { close(); player.pause(); runCatching { subtitlePicker.launch(arrayOf("*/*")) }.onFailure { hint("This phone has no app to pick a file with", 3000) } }))
    }

    /** A subtitle file from the phone, and its type. It is read only while this video plays. */
    private var subtitles: Pair<Uri, String>? = null

    private fun addSubtitles(uri: Uri) {
        if (!::player.isInitialized) return
        val name = runCatching { contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull() ?: uri.lastPathSegment.orEmpty()
        val type = subtitleType(name) ?: return hint("This is not a subtitle file that Oriel knows", 3000)
        subtitles = uri to type
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).build()
        // Without this, the file could not be read again after the phone was restarted.
        if (item.isRemembered) runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        note { copy(file = uri.toString(), fileType = type, isCaptionOff = false, captions = TrackPick("", getString(R.string.subtitle_file), 0)) }
        val position = player.currentPosition
        isWaitExpected = true
        player.setMediaItem(mediaItem(), position)
        player.prepare()
        player.play()
        isCaptionSet = false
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
        if (isOtherFile) { player.setMediaItem(mediaItem(), player.currentPosition); isCaptionSet = false; isSoundSet = false }
        if (isOtherFile || problem != null) { problem = null; showProblem(); player.prepare(); player.play() }
        showChoices()
    }

    private fun qualityLabel(): String {
        val height = if (quality > 0) quality else heights().firstOrNull() ?: player.videoSize.height
        return if (quality == AUTO) "Auto" else if (height > 0) "${sharpness(height)}p" else "Original"
    }

    private fun chooseQuality() {
        // Where the largest is more than the phone plays, every quality is named by its height, and none is "Original".
        val most = if (item.download == null) item.video.most else 0
        val about = if (most > 0) "Above ${most}p is too large for this phone." else "Original always keeps the full quality."
        choose("Quality", about + if (item.video.kind == "file") "" else " Auto adjusts the quality to your connection.") { close ->
        val heights = heights()
        fun row(height: Int, detail: String = "") = Row(Options.qualityName(height), detail, isChosen = height == quality, onClick = { close(); pickQuality(height) })
        val auto = if (item.video.kind == "file") emptyList() else listOf(row(AUTO, if (quality == AUTO && player.videoSize.height > 0) "Now ${player.videoSize.height}p" else ""))
        (if (most > 0) heights.map { row(it) } else listOf(row(ORIGINAL, "${sharpness(heights.first())}p")) + heights.drop(1).map { row(it) }) + auto
        }
    }


    private fun chooseSpeed() {
        val sheet = playerSheet(getString(R.string.speed))
        sheet.add(speedPanel(this, chosenSpeed, { chosenSpeed = it; player.setPlaybackSpeed(it); note { copy(speed = it) }; showChoices() }, sheet::close, sheet.inflater))
        sheet.show(emptyList())
    }

    /** How the picture lies on a screen of another shape. Its sign, or its words where a shape would not tell. */
    private enum class Zoom(val title: String, val detail: String, val icon: Int, val word: String? = null) {
        FIT("Best fit", "The whole picture", R.drawable.ic_fit),
        FILL("Fill screen", "No black bars. The edges are cut", R.drawable.ic_fill),
        STRETCH("Stretch", "No black bars. Shapes change", R.drawable.ic_stretch),
        WIDE("16:9", "For a wide film that looks squeezed", R.drawable.ic_fit, "16:9"),
        STANDARD("4:3", "For an old film that looks pulled wide", R.drawable.ic_fit, "4:3"),
        ORIGINAL("Original size", "Sharpest for a small video", R.drawable.ic_fit, "1:1"),
    }

    private var zoom = Zoom.FIT

    private fun setZoom(to: Zoom) {
        zoom = to
        note { copy(zoom = to.name) }
        applyZoom()
        hint(to.title)
        showChoices()
        hideSoon()
    }

    /** The button on the film goes round the three that are used most. All of them are under the three dots. */
    private fun nextZoom() = setZoom(when (zoom) { Zoom.FIT -> Zoom.FILL; Zoom.FILL -> Zoom.STRETCH; else -> Zoom.FIT })

    /** The video's own size, when the screen has room for all of it. */
    private fun ownSize(area: View): Pair<Int, Int>? {
        val size = player.videoSize
        val width = (size.width * size.pixelWidthHeightRatio).toInt()
        return if (width in 1..area.width && size.height in 1..area.height) width to size.height else null
    }

    private fun chooseZoom() = choose("Zoom") { close ->
        // A video as large as the screen has no other original size to show.
        Zoom.entries.filter { it != Zoom.ORIGINAL || ownSize(view.video.parent as View) != null || zoom == it }
            .map { Row(it.title, it.detail, isChosen = it == zoom, onClick = { close(); setZoom(it) }) }
    }

    private fun applyZoom() {
        if (!::player.isInitialized) return
        val video = view.video
        val area = video.parent as View
        // The small window always shows all of it.
        val shown = if (!isInPictureInPictureMode) zoom else Zoom.FIT
        var size: Pair<Int, Int>? = null
        if (area.width > 0 && area.height > 0) {
            fun shaped(ratio: Float) = if (area.width > area.height * ratio) (area.height * ratio).toInt() to area.height else area.width to (area.width / ratio).toInt()
            size = when (shown) { Zoom.WIDE -> shaped(16f / 9); Zoom.STANDARD -> shaped(4f / 3); Zoom.ORIGINAL -> ownSize(area); else -> null }
        }
        video.resizeMode = when {
            shown == Zoom.FILL -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            shown == Zoom.STRETCH || size != null -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
        val width = size?.first ?: ViewGroup.LayoutParams.MATCH_PARENT
        val height = size?.second ?: ViewGroup.LayoutParams.MATCH_PARENT
        val now = video.layoutParams as? FrameLayout.LayoutParams ?: return
        if (now.width != width || now.height != height) video.layoutParams = FrameLayout.LayoutParams(width, height, Gravity.CENTER)
    }
}

/** A wide video is watched with the phone on its side, a tall or square one upright. */
fun wayFor(width: Float, height: Float) = if (width > height) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT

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

/** Keeps where [item] is, for the next time and for the start screen. [length] is [C.TIME_UNSET] while nobody knows it. */
fun keepPlace(item: PlayerActivity.Item, position: Long, length: Long, isStartedOver: Boolean) {
    if (item.video.live || !item.isRemembered) return
    if (length == C.TIME_UNSET) return
    if (isStartedOver && position <= 30_000) return
    // One that another app opened cannot be opened again from here, so it is on no list.
    if (item.remembersAs != null) return Memory.setPosition(item.place, placeToKeep(position, length, false))
    val isDone = position >= length * 95 / 100
    if (isDone) Memory.setDone(item.key, true)
    val isListed = position >= PlayerActivity.STEP && !item.video.isAudio && (item.download != null || item.video.isOnPhone || item.video.page.isNotEmpty())
    Memory.setPosition(item.place, placeToKeep(position, length, isListed))
    if (item.download != null) Memory.setLength(item.key, length)
    // A private one stays off the start screen.
    if (isDone || item.isPrivate) return Memory.forgetFilm(item.key)
    if (!isListed) return
    Memory.watched(Memory.Film(item.video.title, item.key, item.download != null, position, length)).forEach { if (!it.isSaved) Pictures.forget(it.key) }
}

/** Where the bytes of [item] come from: the phone, what was saved, or the internet. */
fun playingSource(context: Context, item: PlayerActivity.Item): DataSource.Factory {
    if (item.video.isOnPhone) return DefaultDataSource.Factory(context)
    val download = item.download ?: return Network.playing(item.video)
    return Downloads.source(item.video).apply {
        // A video that is saved whole never goes to the internet for a missing piece.
        if (Downloads.of(download.id)?.state == Download.STATE_COMPLETED) setUpstreamDataSourceFactory(null)
    }
}

/** The video as the player is handed it, with the name and the still for the lock screen. What was found in private keeps both to itself. */
fun mediaItemOf(context: Context, item: PlayerActivity.Item, quality: Int): MediaItem {
    val name = MediaMetadata.Builder().setTitle(item.video.publicTitle?.takeIf { !item.isPrivate } ?: context.getString(R.string.private_video))
        .apply { cover(item)?.let { setArtworkData(it, MediaMetadata.PICTURE_TYPE_FRONT_COVER) } }.build()
    val saved = item.download?.let { it.toMediaItem().withSound(item.video, it.customCacheKey ?: it.uri.toString()) }
    return (saved ?: Downloads.mediaItem(item.video.inQuality(quality))).buildUpon().setMediaMetadata(name).build()
}

/** The still shown behind the controls outside the app. Never of a video found in private. */
private fun cover(item: PlayerActivity.Item): ByteArray? = if (item.isPrivate) null else Pictures.bytes(item.key)

/** The languages of the sound, in the order that they are wished for. */
fun preferredLanguages(item: PlayerActivity.Item): Array<String> {
    val wished = item.video.languages.filter { languageName(it) in item.wish.languages }
    val own = if (item.isRemembered) Memory.choices(item.place).audio?.language.orEmpty() else ""
    if (own.isNotEmpty()) return arrayOf(own)
    val usual = Memory.audioLanguage
    return if (wished.isEmpty() || usual != null && languageName(usual) in item.wish.languages) listOfNotNull(usual).toTypedArray() else wished.toTypedArray()
}

/** A name of a file, with places to break a line after its dots and underscores, so that no scrap of it is left on a line of its own. */
/** How far from the asked place a jump of [far] milliseconds may land. Always less than the jump, so it never goes the wrong way. */
fun seekLeeway(far: Long) = minOf(3_000L, far * 3 / 10)

/** Without the video chip, a phone keeps up to about 1440p. Beyond that it drops pictures and heats up. */
fun isTooLargeForSoftware(width: Int, height: Int) = width.toLong() * height > 2560L * 1440

fun breakable(name: String) = name.replace(Regex("""([_.])(?=[\p{L}\p{N}])"""), "$1\u200B")

/** "English" with a small "Language" above it. */
fun nameAndValue(context: Context, name: String, value: String): CharSequence = buildSpannedString {
    inSpans(ForegroundColorSpan(context.getColor(R.color.soft)), RelativeSizeSpan(0.92f)) { append(name) }
    append("\n").append(value)
}

/** The looks of subtitles beside the phone's own. */
private fun captionStyle(look: Memory.CaptionLook): CaptionStyleCompat {
    val black = 0xFF000000.toInt()
    val words = if (look == Memory.CaptionLook.YELLOW) 0xFFFFE14D.toInt() else 0xFFFFFFFF.toInt()
    val behind = if (look == Memory.CaptionLook.WHITE) 0xD9000000.toInt() else 0
    return CaptionStyleCompat(words, behind, 0, if (look == Memory.CaptionLook.WHITE) CaptionStyleCompat.EDGE_TYPE_NONE else CaptionStyleCompat.EDGE_TYPE_OUTLINE, black, null)
}

/** Where a skipping tap answers: the side of the [picture] that was tapped, never smaller than [least] so the number fits. */
internal fun skipArea(screenWidth: Int, screenHeight: Int, picture: Rect, isAhead: Boolean, least: Int): Rect {
    val wide = maxOf(picture.width() * 2 / 5, least).coerceAtMost(screenWidth)
    val high = maxOf(picture.height(), least).coerceAtMost(screenHeight)
    val left = (if (isAhead) picture.right - wide else picture.left).coerceIn(0, screenWidth - wide)
    val top = (picture.centerY() - high / 2).coerceIn(0, screenHeight - high)
    return Rect(left, top, left + wide, top + high)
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

/** How much of the height of what is seen of a film its subtitles may use: all but a margin above and below. */
private const val CAPTION_AREA = 1 - 2 * SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION

/**
 * The seek bar and buttons of full screen lie over the film. While they are shown, subtitles stand above them, so that both can be read.
 * Without them, subtitles still stay on the screen when the film is larger than it.
 */
internal fun PlayerBinding.liftSubtitles() {
    val shown = video.subtitleView ?: return
    val bar = filmBar
    if (shown.height == 0) return
    val screen = root as ViewGroup
    // Zoomed to fill, the picture is larger than the screen. Words laid out over all of it would be cut off, so they get
    // only the part that is seen, less a margin above and below. Many captions ask for the very last line, which would
    // otherwise stand flush against the edge of the screen.
    val picture = shown.parent as View
    val width = minOf(picture.width, video.width)
    val height = (minOf(picture.height, video.height) * CAPTION_AREA).toInt()
    // The margin is around the whole of it, so words that ask for no place need no second one.
    shown.setBottomPaddingFraction(0f)
    val now = shown.layoutParams as FrameLayout.LayoutParams
    if (width > 0 && height > 0 && (now.width != width || now.height != height))
        shown.post { shown.layoutParams = FrameLayout.LayoutParams(width, height, Gravity.CENTER) }
    // Where they are laid out, however far they are lifted at the moment.
    fun top(of: View) = Rect().also { screen.offsetDescendantRectToMyCoords(of, it) }.top
    val margin = SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION
    val lowestLine = (top(shown) + shown.height).toFloat()
    val floor = if (controls.isVisible) top(bar).toFloat() else screen.height * (1 - margin)
    val lift = minOf(0f, floor - lowestLine)
    if (shown.translationY != lift) shown.animate().translationY(lift).setDuration(150)
}
