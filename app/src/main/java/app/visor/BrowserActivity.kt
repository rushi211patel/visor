package app.visor

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.util.Base64
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.view.textclassifier.TextClassifier
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import app.visor.History.Companion.toRow
import app.visor.databinding.EditSiteBinding
import app.visor.databinding.AddSiteBinding
import app.visor.databinding.BrowserBinding
import org.json.JSONObject
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.GeckoWebExecutor
import org.mozilla.geckoview.MediaSession
import org.mozilla.geckoview.OrientationController
import org.mozilla.geckoview.StorageController
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebRequest
import org.mozilla.geckoview.WebRequestError
import org.mozilla.geckoview.WebResponse
import kotlin.math.abs

/** What brings the browser to the front from outside: everything above it, such as the player, closes. */
fun Intent.forBrowser(context: Context): Intent = setClass(context, BrowserActivity::class.java).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

/** A link or a shared text from another app. It goes on to the browser, of which there is only ever one. */
class LinkActivity : android.app.Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        // Only the link or the text goes on, nothing else that the other app sent along.
        val clean = if (intent.action == Intent.ACTION_SEND) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, intent.getStringExtra(Intent.EXTRA_TEXT)) else Intent(Intent.ACTION_VIEW, intent.data)
        startActivity(clean.forBrowser(this))
        finish()
    }
}

class BrowserActivity : ComponentActivity() {
    /** [WEB] is a page, or the start screen for a tab without one. */
    private enum class Screen { WEB, TABS, VIDEOS, PROTECTION }

    private var generation = 0
    /** Which of Oriel's own screens was in view last. */
    private var shownPlace: View? = null

    private companion object {
        var screen = Screen.WEB
        var screens = 0
        // From the menu that opens when Oriel's icon is held.
        const val NEW_TAB = "app.visor.NEW_TAB"
        const val PRIVATE_TAB = "app.visor.PRIVATE_TAB"
        const val IN_SETTINGS = "settings"
    }

    private lateinit var view: BrowserBinding
    private lateinit var home: Home
    private lateinit var saved: Saved
    private lateinit var videos: Videos
    private lateinit var openTabs: TabsScreen
    private lateinit var history: History
    private lateinit var protection: Protection
    private lateinit var suggestions: Rows
    private lateinit var prompts: Prompts
    private val pageLoading by lazy { PageLoading(view.loading) }
    private lateinit var controls: PageControls
    private val hideMessage: Runnable = Runnable { notices.expire() }
    /** What was announced and not taken back happens when its message goes. */
    private val notices: Notices by lazy { Notices(::showNotice) { view.root.removeCallbacks(hideMessage); view.message.isVisible = false } }
    private val counts by lazy { List(2) { TabCount(this) } }
    private var isFullScreen = false
    private var isKeyboardOpen = false
    private var backHandler: androidx.activity.OnBackPressedCallback? = null
    private var isFromIcon = false
    /** Websites whose new windows the user has allowed, until the app closes. */
    private val allowedWindows = mutableSetOf<String>()
    private val tab get() = Tabs.current
    private val isTyping get() = view.address.hasFocus()
    private val settings by lazy { Settings(this, { qualityName(Memory.downloadHeight) }, ::chooseQuality, ::chooseTextSize, ::chooseBackup, { if (view.home.root.isVisible) fillHome() }) }
    private val saveBackup = registerForActivityResult(ActivityResultContracts.CreateDocument(Backup.TYPE)) { it?.let(::writeBackup) }
    private val pickBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(::readBackup) }

    // Starting and closing

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        wearTheme()
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        // When a link started Oriel and the icon is tapped later, Android puts a second browser on top. The one below is the right one.
        val isIcon = intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_LAUNCHER)
        if (!isTaskRoot && isIcon) return finish()
        isFromIcon = isTaskRoot && isIcon
        generation = ++screens
        view = BrowserBinding.inflate(layoutInflater)
        window.showKeyboardFocus()
        setContentView(view.root)
        view.root.keepClearOfBars(view.over.root, { isFullScreen }) { isOpen -> isKeyboardOpen = isOpen; layBar() }
        controls = PageControls(this, view.pageFrame, view.over)
        prompts = Prompts(this)
        home = Home(view.home, homeActions)
        history = History(this, historyActions)
        saved = Saved(view.videos.saved, this, { tell(it) }, ::offerUndo)
        saved.copied = ::tellSaved
        saved.openPage = { url, isPrivate -> load(homeTab(isPrivate), url) }
        videos = Videos(view.videos, view.pickedRow, this, saved) { tell(it) }
        videos.onPicking = ::layBar
        videos.findVideo = { goHome() }
        SiteIcons.keepOnly(Memory.sites)
        SiteIcons.onChange = { if (!isDestroyed) refresh() }
        openTabs = TabsScreen(view.openTabs, view.tabsEmpty, tabActions)
        view.typingEmpty.copied.setOnClickListener { pasteLink() }
        view.typingEmpty.root.stayAtEnd()
        protection = Protection(view.protection, ::offerReload, ::allowAds, history::chooseClear, ::switchPrivate, ::showBlockerSettings, ::showAccess, ::switchLock)
        suggestions = view.suggestions.showRows(fromBottom = true, asCards = true)
        connectButtons()
        placeBar()
        view.page.coverUntilFirstPaint(getColor(R.color.background))
        view.page.onPull = ::showPull
        view.page.onReload = { if (screen == Screen.WEB && !tab.isHome && !isFullScreen) { tab.prepare(tab.url); tab.session.reload() } }

        Engine.start(this)
        Engine.onChange = { Tabs.all.forEach(::connectAddons); connectBlocker(); refresh() }
        Found.onChange = { number -> if (number == tab.number) { showFound(isMoving = true); takeIntoPlayer() }; if (screen == Screen.TABS) fillTabs() }
        Recording.onChange = { if (!isDestroyed) showFound() }
        Recording.onDone = { if (!isDestroyed && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) tell(it) }
        Engine.runtime.orientationController.setDelegate(object : OrientationController.OrientationDelegate {
            override fun onOrientationLock(orientation: Int): GeckoResult<AllowOrDeny> { requestedOrientation = orientation; return GeckoResult.allow() }
            override fun onOrientationUnlock() { requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
        })

        val isNew = Tabs.all.isEmpty()
        if (isNew) {
            Export.clearLeftovers()
            // Stills of films that were cleared, if Oriel was closed before Undo had gone.
            Downloads.whole()?.let { list -> Pictures.clearUnused(list.map { it.request.id }) }
            val pasts = Memory.tabStates
            Memory.openTabs.forEachIndexed { index, visit -> Tabs.all += Tab(visit.url, visit.title, false).apply { waiting = visit.url; this.state = Tabs.past(pasts.getOrNull(index), visit.url); isReturning = this.state != null } }
            Tabs.all += Tab()
        }
        (Tabs.all + Tabs.closed).forEach(::connect)
        connectBlocker()
        show(if (isNew) Tabs.all.last() else tab)
        openLink(intent)
        Downloads.continueUnfinished()
        Updates.onChange = { updateSheet?.refresh(); offerUpdate() }
        backHandler = onBackPressedDispatcher.addCallback(this) { goBack() }
        updateBack()
        // Another theme builds the screen anew. The settings, where it was chosen, stay open, under their old picture.
        if (state?.getBoolean(IN_SETTINGS) == true) view.root.post { settings.show(Cover.scrolled.takeIf { Cover.isOn }) }
    }

    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        state.putBoolean(IN_SETTINGS, settings.isOpen)
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); openLink(intent) }

    /** Links from other apps, and web addresses shared to Oriel. The notifications open the saved videos. */
    private fun openLink(intent: Intent) {
        val wish = intent.action
        if (wish == SHOW_FILES) {
            intent.action = Intent.ACTION_MAIN
            stopTyping()
            return openFiles()
        }
        if (wish == SHOW_SAVED || wish == NEW_TAB || wish == PRIVATE_TAB) {
            intent.action = Intent.ACTION_MAIN
            stopTyping()
            if (wish != SHOW_SAVED) return goHome(wish == PRIVATE_TAB || Memory.has(Memory.Rule.PRIVATE))
            Videos.isPhone = false
            return go(Screen.VIDEOS)
        }
        val text = if (intent.action == Intent.ACTION_SEND) intent.getStringExtra(Intent.EXTRA_TEXT) else intent.dataString
        val link = Regex("""https?://\S+""").find(text.orEmpty())?.value ?: return
        intent.action = Intent.ACTION_MAIN
        stopTyping()
        load(homeTab(Memory.has(Memory.Rule.PRIVATE)), link)
    }

    override fun onStart() { super.onStart(); if (!tab.isHome) tab.session.setActive(true); saveButton.start(); Listening.watcher = ::showListening; Pictures.onNew = ::showNewPicture; go(screen); drawnAt = Memory.placesKept }
    override fun onResume() {
        super.onResume()
        // Swiped back from the player, Android shows this screen while the finger still moves, before the player has kept the place. It is drawn once more then.
        if (drawnAt != Memory.placesKept) { drawnAt = Memory.placesKept; go(screen) }
        Updates.check(); offerUpdate()
    }
    /** [Memory.placesKept] as it was when the screen was last drawn. */
    private var drawnAt = 0
    /** The last picture of a video is written a moment after its player has closed. */
    private fun showNewPicture() { if (view.home.root.isVisible) fillHome() }
    override fun onStop() { super.onStop(); Listening.watcher = null; Pictures.onNew = null; notices.leave(); videos.stop(); saveButton.stop(); Tabs.all.filter { it.waiting == null && !it.isPrivate }.forEach { it.session.flushSessionState() }; Tabs.remember(); tab.session.setActive(false); controls.keep() }
    override fun onDestroy() {
        super.onDestroy()
        if (!::view.isInitialized) return
        asking?.job?.stop()
        listJob?.stop()
        view.page.releaseSession()
        // These outlive the screen, and would otherwise keep all of it in memory. A newer screen may be here already, and then they are its own.
        if (generation != screens) return
        Engine.onChange = {}
        Found.onChange = {}
        Recording.onChange = {}
        Recording.onDone = {}
        Updates.onChange = {}
        SiteIcons.onChange = {}
        Engine.runtime.orientationController.delegate = null
    }

    override fun onConfigurationChanged(config: Configuration) { super.onConfigurationChanged(config); placeBar(); refresh() }

    private fun go(next: Screen) {
        screen = next
        stopFinding()
        if (next == Screen.VIDEOS) videos.start() else videos.stop()
        refresh()
    }

    // Buttons

    private fun connectButtons() = view.run {
        host.squeezeToFit()
        address.setOnEditorActionListener { _, action, event ->
            if (action == EditorInfo.IME_ACTION_GO || event?.keyCode == android.view.KeyEvent.KEYCODE_ENTER) { go(address.text.toString()); true } else false
        }
        address.setOnFocusChangeListener { _, hasFocus ->
            address.setText(if (hasFocus && screen == Screen.WEB) tab.url else "")
            if (hasFocus) address.post { address.selectAll() }
            suggest(address.text.toString())
            refresh()
        }
        address.doAfterTextChanged { if (isTyping) { suggest(it.toString()); showFieldButton() } }
        paste.setOnClickListener { pasteLink() }
        clear.setOnClickListener { address.setText("") }
        place.setOnClickListener { startTyping() }
        back.setOnClickListener { goBack() }
        shield.setOnClickListener { go(Screen.PROTECTION) }
        foundPlay.setOnClickListener { videosHere().firstOrNull()?.let(::play) }
        foundSave.setOnClickListener { videosHere().firstOrNull()?.let { if (it.live) switchRecording(it) else saveButton.tap(it) } }
        foundOptions.setOnClickListener { showOptions() }
        foundLater.setOnClickListener { videosHere().firstOrNull()?.let(::switchLater) }
        foundSmall.setOnClickListener { if (listProgress != null) stopList() else if (videosHere().isEmpty()) { if (isAsking) stopAsking() else if (isOffered) askExtractor() else if (isSearchingHarder) lookHarder() else explainNote() } else if (isLow) showOptions() else { tab.isFoundSmall = false; tab.scrolled = -1; showFound(isMoving = true) } }
        navHome.setOnClickListener { goHome() }
        listOf(tabs, navTabs).forEach { button -> button.setOnClickListener { showTabs() }; button.setOnLongClickListener { showTabMenu(); true } }
        tabs.setImageDrawable(counts[0])
        navTabs.setCompoundDrawablesWithIntrinsicBounds(null, counts[1], null, null)
        newTab.setOnClickListener { goHome(Memory.has(Memory.Rule.PRIVATE)) }
        newPrivate.setOnClickListener { goHome(true) }
        navVideos.setOnClickListener { go(Screen.VIDEOS) }
        back.setOnLongClickListener { showWay(); true }
        connectPlace()
        findText.doAfterTextChanged { if (isFinding) findInPage(it.toString()) }
        findText.setOnEditorActionListener { _, _, _ -> findAgain(isBack = false); true }
        findUp.setOnClickListener { findAgain(isBack = true) }
        findDown.setOnClickListener { findAgain(isBack = false) }
        findClose.setOnClickListener { stopFinding(); refresh() }
        listOf(menu, navMore).forEach { it.setOnClickListener { showMenu() } }
        listening.root.setOnClickListener { Listening.open(this@BrowserActivity) }
        ViewCompat.replaceAccessibilityAction(listening.root, AccessibilityActionCompat.ACTION_CLICK, "Open the player", null)
        listening.listeningPlay.setOnClickListener { Listening.toggle() }
        listening.listeningClose.setOnClickListener { Listening.stop() }
        listOf(stack, bar, tabsRow, pickedRow.root).forEach { part -> part.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> padLists() } }
    }

    /** The lists end above what floats at the bottom, but pass behind it while they move. */
    private fun padLists() = view.run {
        val top = if (listening.root.isVisible) listening.root.top else if (tabsRow.isVisible) tabsRow.top else if (pickedRow.root.isVisible) pickedRow.root.top else bar.top
        val space = stack.height - top + (14 * resources.displayMetrics.density).toInt()
        listOf(home.root, openTabs, tabsEmpty.root, videos.saved, videos.savedEmpty.root, videos.phone, videos.ask, protection.root, suggestions, typingEmpty.root).forEach { list -> if (list.paddingBottom != space) list.post { list.updatePadding(bottom = space) } }
    }

    /** On a wide screen the bar stays as wide as two thumbs reach. */
    private fun placeBar() {
        view.stack.updateLayoutParams<FrameLayout.LayoutParams> {
            gravity = android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL
            width = if (resources.configuration.screenWidthDp > 576) (576 * resources.displayMetrics.density).toInt() else FrameLayout.LayoutParams.MATCH_PARENT
        }
    }

    /** The round sign that comes down with the finger. It turns as it goes, and fills with colour once letting go loads the page again. */
    private fun showPull(part: Float): Unit = view.pull.run {
        animate().cancel()
        if (part == 0f) { animate().alpha(0f).translationY(0f).setDuration(150).withEndAction { isVisible = false }; return@run }
        isVisible = true
        alpha = (part * 1.4f).coerceAtMost(1f)
        translationY = part.coerceAtMost(1.15f) * 72 * resources.displayMetrics.density
        rotation = part * 300
        if (part >= 1f && !isActivated) performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
        isActivated = part >= 1f
        setBackgroundResource(if (part >= 1f) R.drawable.round_accent else R.drawable.round_card)
        setColorFilter(context.getColor(if (part >= 1f) R.color.on_accent else R.color.text))
    }

    /** The address: a tap to type, a slide to the next tab, and a hold to copy it. */
    // The listener only watches for a slide. A tap goes on to the view, which clicks for itself and for a screen reader.
    @SuppressLint("ClickableViewAccessibility")
    private fun connectPlace() {
        val slides = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(first: MotionEvent?, last: MotionEvent, x: Float, y: Float): Boolean {
                val way = last.x - (first?.x ?: return false)
                if (abs(way) < 40 * resources.displayMetrics.density || abs(x) < abs(y)) return false
                return showBeside(if (way < 0) 1 else -1)
            }
        })
        view.place.setOnTouchListener { place, event ->
            // A slide that changed the tab is not a tap as well.
            slides.onTouchEvent(event).also { if (it) { place.isPressed = false; place.cancelLongPress() } }
        }
        view.place.setOnLongClickListener {
            val sheet = Sheet(this, tab.host, shortAddress(tab.url))
            sheet.show(listOf(
                Row("Copy the address", icon = R.drawable.ic_copy, onClick = { sheet.close(); copy(tab.url) }),
                Row("Paste and open", icon = R.drawable.ic_link, onClick = { sheet.close(); pasteLink() }),
                Row("Share", icon = R.drawable.ic_share, onClick = { sheet.close(); share(tab.url) }),
            ))
            true
        }
    }

    /** Shows the tab before or after this one. */
    private fun showBeside(step: Int): Boolean {
        val pages = Tabs.pages
        val next = pages.getOrNull(pages.indexOf(tab) + step) ?: return false
        takePicture { }
        show(next)
        view.host.translationX = step * view.place.width / 2f
        view.host.alpha = 0f
        view.host.animate().translationX(0f).alpha(1f).setDuration(180)
        return true
    }

    private fun startTyping() {
        view.field.isVisible = true
        view.address.requestFocus()
        view.address.post { getSystemService(InputMethodManager::class.java).showSoftInput(view.address, 0) }
    }

    /** The clipboard is read only on this tap. */
    private fun pasteLink() {
        val text = getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty().trim()
        if (text.isEmpty()) return tell("Copy a link first, then tap Paste.")
        linkIn(text)?.let { return go(it) }
        // Anything else may be private, such as a password. It is put in the field and sent nowhere until Go.
        val words = text.take(500)
        pasted = words.replace('\n', ' ').trim()
        startTyping()
        view.address.post { view.address.setText(words); view.address.setSelection(view.address.length()) }
        tell("That is not a link. Tap Go to search for it.")
    }

    /** What was pasted and not yet sent: no proposals are asked for it. */
    private var pasted = ""

    private fun goHome(isPrivate: Boolean = tab.isPrivate) { go(Screen.WEB); show(homeTab(isPrivate)); offerUpdate() }

    private fun goBack() {
        when {
            isTyping -> stopTyping()
            isFinding -> { stopFinding(); refresh() }
            controls.isLocked -> controls.showUnlock()
            isFullScreen -> tab.session.exitFullScreen()
            screen == Screen.VIDEOS && videos.goBack() -> Unit
            screen != Screen.WEB -> go(Screen.WEB)
            isOnBlockerSettings && !tab.canGoBack -> leaveBlockerSettings()
            tab.canGoBack -> tab.session.goBack()
            tab.isHome && (!tab.isPrivate || Memory.has(Memory.Rule.PRIVATE)) -> moveTaskToBack(true)
            // From a page to the one it was opened from, or to its start screen, and from the private start screen to the usual one.
            tab.isHome -> { val old = tab; show(homeTab(false)); close(old) }
            else -> { val old = tab; show(old.parent?.takeIf { it in Tabs.all } ?: homeTab(old.isPrivate)); closeForNow(listOf(old), old) }
        }
    }

    private fun stopTyping() {
        view.address.clearFocus()
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(view.root.windowToken, 0)
    }

    // Going to a page

    private fun go(text: String) {
        if (text.isBlank()) return
        stopTyping()
        val address = Address.read(text)
        tab.guessed = if (address.isGuess) address.url else null
        load(tab, address.url)
    }

    private fun load(tab: Tab, url: String) {
        // Android asks first, or the page would only wait until it gives up.
        if (isShutOut(url)) return askForNearby { open(tab, url) }
        open(tab, url)
    }

    private fun open(tab: Tab, url: String) {
        tab.url = url
        tab.title = ""
        tab.waiting = url
        tab.asked = url
        tab.isReturning = false
        tab.progress = 5
        go(Screen.WEB)
        show(tab)
    }

    // Devices at home

    private var afterNearby: (() -> Unit)? = null
    private val nearby = registerForActivityResult(ActivityResultContracts.RequestPermission()) { isAllowed ->
        val next = afterNearby
        afterNearby = null
        next?.invoke()
        if (!isAllowed) tell("Without \"Nearby devices\", Oriel cannot reach your router or home server.", "Settings") { showAppSettings() }
    }

    private fun isShutOut(url: String) = Build.VERSION.SDK_INT >= 37 && Address.isAtHome(url) && checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED

    private fun askForNearby(then: () -> Unit) {
        if (Build.VERSION.SDK_INT < 37) return then()
        afterNearby = then
        nearby.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
    }

    private fun showAppSettings() { runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) } }

    private fun openInNewTab(url: String) = load(homeTab(tab.isPrivate), url)

    /** A tab that was opened from a page stands next to it, after the others from there. */
    private fun newTab(isPrivate: Boolean, parent: Tab? = null) = Tab(isPrivate = isPrivate).also { new ->
        new.parent = parent
        parent?.let(new::follow)
        val place = Tabs.all.indexOfLast { parent != null && (it === parent || it.parent === parent) }
        Tabs.all.add(if (place < 0) Tabs.all.size else place + 1, new)
        connect(new)
    }

    private fun openBeside(url: String, isPrivate: Boolean = tab.isPrivate) = load(newTab(Tabs.isPrivate(isPrivate), tab.takeIf { !it.isHome }), url)

    /** The page on the screen stays, and the new one loads meanwhile. */
    private fun openBehind(url: String, title: String = "") {
        val new = newTab(Tabs.isPrivate(tab.isPrivate), tab.takeIf { !it.isHome })
        new.url = url
        new.title = title
        new.progress = 5
        new.session.open(Engine.runtime)
        // It loads, but plays nothing until it is on the screen.
        new.session.setActive(false)
        Engine.runtime.webExtensionController.setTabActive(new.session, false)
        new.waiting = url
        new.load()
        Tabs.remember()
        refresh()
        // The number of tabs moves, so it is clear where the page went.
        listOf(view.tabs, view.navTabs).forEach { it.animate().scaleX(1.25f).scaleY(1.25f).setDuration(110).withEndAction { it.animate().scaleX(1f).scaleY(1f).setDuration(160) } }
        tell("Opened in the background", "Show") { if (new in Tabs.all) { go(Screen.WEB); show(new) } }
    }

    private fun homeTab(isPrivate: Boolean) = Tabs.isPrivate(isPrivate).let { private -> Tabs.all.firstOrNull { it.isHome && it.isPrivate == private } ?: newTab(private) }

    private fun show(next: Tab) {
        if (Tabs.all.any { it === next } && view.page.session !== next.session) {
            view.page.releaseSession()?.let { it.setActive(false); Engine.runtime.webExtensionController.setTabActive(it, false) }
            Tabs.current = next
            if (!next.session.isOpen) next.session.open(Engine.runtime)
            view.page.setSession(next.session)
            next.session.setActive(true)
            Engine.runtime.webExtensionController.setTabActive(next.session, true)
            stopFinding()
        }
        if (!next.session.isOpen) next.session.open(Engine.runtime)
        next.load()
        refresh()
    }

    /** The engine opens a new window's tab itself, shortly after it has been told which tab to use. */
    private fun showWhenOpen(next: Tab, triesLeft: Int = 60) {
        if (next.session.isOpen) show(next)
        else if (triesLeft > 0) view.root.postDelayed({ showWhenOpen(next, triesLeft - 1) }, 30)
        else { Tabs.all.remove(next); refresh() }
    }

    private fun close(old: Tab) {
        val index = Tabs.all.indexOf(old)
        Tabs.all.remove(old)
        Found.forget(old.number)
        if (old === tab) show(old.parent?.takeIf { it in Tabs.all } ?: Tabs.all.getOrNull(index - 1) ?: Tabs.all.firstOrNull() ?: newTab(Memory.has(Memory.Rule.PRIVATE)))
        old.session.close()
        Tabs.remember()
        refresh()
    }

    /** Closes tabs with a way back: at once from the message, and later from the list of closed tabs. */
    private fun closeForNow(tabs: List<Tab>, wasShown: Tab? = tab) {
        val places = tabs.map { it to Tabs.all.indexOf(it) }.filter { it.second >= 0 }.sortedBy { it.second }
        val pages = places.map { it.first }.filter { !it.isHome }
        val shown = wasShown.takeIf { it in pages }
        // With another tab in front, closing many does not load each of the others for a moment.
        if (shown === tab) show(shown.parent?.takeIf { it in Tabs.all && it !in pages } ?: Tabs.all.take(Tabs.all.indexOf(shown)).lastOrNull { it !in pages && !it.isHome }
            ?: Tabs.all.firstOrNull { it !in pages && !it.isHome } ?: homeTab(shown.isPrivate && Tabs.all.any { it.isPrivate && it !in pages }))
        places.forEach { (old, _) -> close(old) }
        if (pages.isEmpty()) return
        Tabs.closed.addAll(0, pages.filter { !it.isPrivate })
        while (Tabs.closed.size > 20) Tabs.closed.removeAt(Tabs.closed.lastIndex)
        refresh()
        offerUndo(closedWords(pages.size, pages[0].name, pages[0].isPrivate), {
            places.forEach { (old, place) -> putBack(old, place) }
            if (shown != null) show(shown) else refresh()
        }) { pages.filter { it.isPrivate }.forEach { it.state = null } }
    }

    private fun putBack(old: Tab, place: Int = Tabs.all.size) {
        if (old in Tabs.all || old.isHome) return
        Tabs.closed.remove(old)
        old.number = -1
        old.media = null
        old.progress = 100
        old.waiting = old.url
        old.isReturning = true
        Tabs.all.add(place.coerceIn(0, Tabs.all.size), old)
        Tabs.remember()
    }

    /** A small picture of the page for the screen with all tabs. It has to be taken while the page can be seen. */
    private fun takePicture(done: () -> Unit) {
        val shown = tab
        if (shown.isHome || shown.isPrivate || screen != Screen.WEB || view.page.isInvisible || !shown.session.isOpen) return done()
        var isDone = false
        fun finish() { if (!isDone) { isDone = true; done() } }
        runCatching { view.page.capturePixels().accept({ page -> if (page != null && page.width > 0) { shown.picture = runCatching { TabsScreen.shrink(page) }.getOrNull(); if (screen == Screen.TABS) fillTabs() }; finish() }, { finish() }) }.onFailure { finish() }
        // Nobody waits for a picture.
        view.root.postDelayed({ finish() }, 200)
    }

    private val tabActions = object : TabsScreen.Actions {
        override fun open(tab: Tab) { go(Screen.WEB); show(tab) }
        override fun openSite(url: String) { go(Screen.WEB); load(homeTab(Memory.has(Memory.Rule.PRIVATE)), url) }
        override fun close(tabs: List<Tab>) = closeForNow(tabs)
        override fun move(tab: Tab, onto: Tab) {
            val to = Tabs.all.indexOf(onto)
            if (to < 0 || !Tabs.all.remove(tab)) return
            Tabs.all.add(to, tab)
            fillTabs()
        }
        override fun find() = findTab()
        override fun reopen(tab: Tab) { putBack(tab); go(Screen.WEB); show(tab) }
        override fun forgetClosed() { val gone = Tabs.closed.toList(); Tabs.closed.clear(); refresh(); offerUndo("Closed tabs forgotten", { Tabs.closed.addAll(gone); refresh() }) }
    }

    private val homeActions = object : Home.Actions {
        override fun open(url: String) = openInNewTab(url)
        override fun hold(title: String, url: String) = showPage(title, url)
        override fun addSite() = this@BrowserActivity.addSite()
        override fun arrange(sites: List<Memory.Visit>) = keepSites(sites)
        override fun play(film: Memory.Film?) = if (film == null) startTyping() else continueFilm(film)
        override fun paste() = pasteLink()
        override fun hold(film: Memory.Film) = showFilm(film)
        override fun forget(film: Memory.Film) = forgetFilms(listOf(film))
        override fun clearFilms() = forgetFilms(Memory.films)
        override fun showHistory() = history.show()
        override fun clearVisits() = history.clear { true }
        // The start screen shows one line for each website. All its pages go, or the next one would take the place of this one.
        override fun forget(visit: Memory.Visit) = Uri.parse(visit.url).host.let { site -> history.clear { Uri.parse(it.url).host == site } }
        override fun showProtection() = go(Screen.PROTECTION)
        override fun showLater() = this@BrowserActivity.showLater()
    }

    private val historyActions = object : History.Actions {
        override fun open(url: String) = if (tab.isHome) openInNewTab(url) else openBeside(url)
        override fun hold(title: String, url: String) = showPage(title, url)
        override fun offerUndo(text: String, undo: () -> Unit) = this@BrowserActivity.offerUndo(text, undo)
        override fun clearEverything() = this@BrowserActivity.clearEverything()
        override fun changed() = refresh()
        override fun cleared() {
            (Tabs.all + Tabs.closed).forEach { it.state = null; it.isReturning = false; if (it.waiting == null) it.session.purgeHistory() }
            Memory.tabStates = emptyList()
        }
    }

    // What the page reports

    private fun connect(tab: Tab) {
        tab.session.promptDelegate = prompts
        tab.session.permissionDelegate = prompts
        tab.session.mediaSessionDelegate = object : MediaSession.Delegate {
            override fun onActivated(session: GeckoSession, media: MediaSession) { tab.media = media }
            override fun onDeactivated(session: GeckoSession, media: MediaSession) { tab.media = null }
        }
        tab.session.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLocationChange(session: GeckoSession, url: String?, permissions: MutableList<GeckoSession.PermissionDelegate.ContentPermission>, hasUserGesture: Boolean) {
                if (url == null || !url.startsWith("http")) return
                // Some pages go to the next video without loading anew.
                if (url.substringBefore('?') != tab.url.substringBefore('?')) tab.startFresh()
                tab.url = url
                tab.tracking = permissions.firstOrNull { it.permission == GeckoSession.PermissionDelegate.PERMISSION_TRACKING }
                // Going back may lead to another website.
                tab.prepare(url)
                changed(tab)
            }

            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) { tab.canGoBack = canGoBack; updateBack() }
            override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) { tab.canGoForward = canGoForward }

            override fun onLoadRequest(session: GeckoSession, request: GeckoSession.NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny> = when (Uri.parse(request.uri).scheme) {
                "http", "https", "about", "data", "blob", "moz-extension", "javascript" -> {
                    val isNewWindow = request.target == GeckoSession.NavigationDelegate.TARGET_WINDOW_NEW
                    // Where the user's own tap leads is no longer where Oriel sent the tab.
                    if (request.hasUserGesture && !request.isDirectNavigation) tab.asked = null
                    // A tap on a link to a device at home, before Android was asked.
                    if (request.hasUserGesture && !request.isDirectNavigation && !isNewWindow && tab === this@BrowserActivity.tab && isShutOut(request.uri)) {
                        view.root.post { load(tab, request.uri) }
                        GeckoResult.deny()
                    } else {
                        if (!isNewWindow) tab.prepare(request.uri)
                        GeckoResult.allow()
                    }
                }
                "mailto", "tel" -> { offerToLeave(tab, Uri.parse(request.uri), request.hasUserGesture); GeckoResult.deny() }
                "visor" -> { answerErrorPage(tab, request.uri); GeckoResult.deny() }
                else -> { offerApp(tab, request.uri, request.hasUserGesture); GeckoResult.deny() }
            }

            override fun onNewSession(session: GeckoSession, url: String): GeckoResult<GeckoSession>? = openWindow(tab, url)
            override fun onLoadError(session: GeckoSession, url: String?, error: WebRequestError): GeckoResult<String>? = explain(tab, url.orEmpty(), error)
        }
        tab.session.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) { tab.progress = 5; tab.startFresh(); if (url.startsWith("http")) tab.failed = null; changed(tab) }
            override fun onProgressChange(session: GeckoSession, progress: Int) { tab.progress = progress; changed(tab) }
            override fun onPageStop(session: GeckoSession, success: Boolean) {
                tab.progress = 100
                // It opened, so a later failure must not lead to the page without encryption.
                if (success) tab.guessed = null
                if (success && !tab.isPrivate) Memory.visited(tab.url, tab.title)
                changed(tab)
                // For the screen with all tabs, once the page has drawn itself.
                if (tab === this@BrowserActivity.tab) view.root.postDelayed({ if (tab === this@BrowserActivity.tab && tab.progress == 100) takePicture { } }, 1200)
            }
            override fun onSessionStateChange(session: GeckoSession, state: GeckoSession.SessionState) {
                tab.state = state
                // Told after Oriel was left, so it is written down here, or the next start would not have it.
                if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) Tabs.remember()
            }
            override fun onSecurityChange(session: GeckoSession, info: GeckoSession.ProgressDelegate.SecurityInformation) { tab.isSecure = info.isSecure; changed(tab) }
        }
        tab.session.scrollDelegate = object : GeckoSession.ScrollDelegate {
            // Whoever reads on wants to see the page, so the panel folds away.
            override fun onScrollChanged(session: GeckoSession, x: Int, y: Int) {
                if (tab.scrolled < 0) tab.scrolled = y
                if (tab.isFoundSmall || y - tab.scrolled < 60 * resources.displayMetrics.density) return
                tab.isFoundSmall = true
                if (tab === this@BrowserActivity.tab) showFound(isMoving = true)
            }
        }
        tab.session.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) { tab.title = title.orEmpty(); changed(tab) }
            override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) = setFullScreen(fullScreen)
            override fun onCloseRequest(session: GeckoSession) = close(tab)
            override fun onExternalResponse(session: GeckoSession, response: WebResponse) = receiveFile(tab, response)
            override fun onContextMenu(session: GeckoSession, x: Int, y: Int, element: GeckoSession.ContentDelegate.ContextElement) = showLink(tab, element)
            override fun onCrash(session: GeckoSession) = revive(tab, "This page stopped working")
            override fun onKill(session: GeckoSession) = revive(tab, null)
        }
        connectAddons(tab)
    }

    private fun connectAddons(tab: Tab) {
        val addons = tab.session.webExtensionController
        Engine.finder?.let { finder ->
            addons.setMessageDelegate(finder, object : WebExtension.MessageDelegate {
                override fun onMessage(app: String, message: Any, sender: WebExtension.MessageSender): GeckoResult<Any>? {
                    if (!sender.isTopLevel || message !is JSONObject) return null
                    tab.number = message.optInt("id", -1)
                    message.optString("returned").ifEmpty { null }?.let { Found.returnTo(tab.number, it) }
                    // Nothing that is seen in a private tab is kept.
                    if (!tab.isPrivate) message.optString("icon").ifEmpty { null }?.let { SiteIcons.seen(message.optString("page"), it, tab.asked); tab.asked = null }
                    refresh()
                    return null
                }
            }, "tab")
            // Open for as long as a video of this page fills the screen.
            addons.setMessageDelegate(finder, object : WebExtension.MessageDelegate {
                override fun onConnect(port: WebExtension.Port) {
                    tab.film = port
                    port.setDelegate(object : WebExtension.PortDelegate {
                        override fun onPortMessage(message: Any, port: WebExtension.Port) { if (message is JSONObject && port === tab.film && tab === this@BrowserActivity.tab) controls.receive(message) }
                        override fun onDisconnect(port: WebExtension.Port) { if (port === tab.film) { tab.film = null; if (tab === this@BrowserActivity.tab) controls.follow(null) } }
                    })
                    if (isFullScreen && tab === this@BrowserActivity.tab) controls.follow(port)
                }
            }, "screen")
        }
        Engine.blocker?.let { blocker ->
            addons.setActionDelegate(blocker, object : WebExtension.ActionDelegate {
                override fun onBrowserAction(extension: WebExtension, session: GeckoSession?, action: WebExtension.Action) { tab.blocker = action; changed(tab); onBlockerSwitched() }
                override fun onTogglePopup(extension: WebExtension, action: WebExtension.Action) = blockerPanel()
                override fun onOpenPopup(extension: WebExtension, action: WebExtension.Action) = blockerPanel()
            })
        }
    }

    /** Memory ran out or the page failed. Its address is kept and opens again when the tab is shown. */
    private fun revive(old: Tab, reason: String?) {
        old.waiting = old.url.ifEmpty { null }
        old.isReturning = true
        old.progress = 100
        if (old !== tab) return
        if (reason == null) show(old) else tell(reason, "Reload") { show(old) }
    }

    /** New windows on the same website open as a tab. Windows to other websites are mostly advertising, so those ask first. */
    private fun openWindow(from: Tab, url: String): GeckoResult<GeckoSession>? {
        // Nobody taps in a page that is not on the screen.
        if (from !== tab || screen != Screen.WEB) return null
        val site = Network.site(from.host)
        val isAllowed = !Memory.has(Memory.Rule.POPUPS)
        val target = Uri.parse(url).host.orEmpty()
        val isSignIn = target in listOf("accounts.google.com", "appleid.apple.com", "www.facebook.com", "login.microsoftonline.com", "github.com")
        if (isAllowed || site in allowedWindows || isSignIn || target.isNotEmpty() && Network.site(target) == site) {
            val opened = newTab(from.isPrivate, from).apply { this.url = url.takeIf { it.startsWith("http") } ?: from.url; prepare(this.url) }
            showWhenOpen(opened)
            return GeckoResult.fromValue(opened.session)
        }
        if (target.isNotEmpty()) tell("Stopped a new window to ${target.removePrefix("www.")}", "Open") { openBeside(url) }
        else tell("Stopped a new window", "Allow here") { allowedWindows += site; tell("New windows are allowed on ${from.host}. Tap the link again.") }
        return null
    }

    /** Calls and emails open another app. Only a tap on the page can ask for them, and the user says yes. */
    private fun offerToLeave(from: Tab, address: Uri, isTapped: Boolean) {
        if (!isTapped || from !== tab || screen != Screen.WEB) return tell("This page tried to open another app. Oriel stayed here.")
        val isCall = address.scheme == "tel"
        val whom = address.schemeSpecificPart.orEmpty().substringBefore('?').take(60)
        tell(if (isCall) "Call $whom?" else if (whom.isEmpty()) "Write an email?" else "Write an email to $whom?", if (isCall) "Call" else "Write") {
            // The number is only put into the phone app. Calling stays one more tap, there.
            runCatching { startActivity(Intent(if (isCall) Intent.ACTION_DIAL else Intent.ACTION_SENDTO, address)) }.onFailure { tell("This phone has no app for that.") }
        }
    }

    /** A link for another app, such as a payment or a shop. Only a tap on the page can ask, and the user says yes. */
    private fun offerApp(from: Tab, address: String, isTapped: Boolean) {
        val outside = outsideLink(address, packageName)
        val intent = outside?.intent
        if (intent == null || !isTapped || from !== tab || screen != Screen.WEB) return tell("This page tried to open another app. Oriel stayed here.")
        // The name is known only for the apps that Android lets Oriel see, and only where one app is meant.
        val name = packageManager.resolveActivity(intent, 0)?.activityInfo?.takeIf { it.packageName != "android" && it.packageName != packageName }?.loadLabel(packageManager)
        tell(if (name != null) "Open in $name?" else "Open in another app?", "Open") {
            runCatching { startActivity(intent) }.onFailure { outside.fallback?.let { load(from, it) } ?: tell("This phone has no app for that.") }
        }
    }

    /** The buttons of the page for a failed load. From any other page they do nothing. */
    private fun answerErrorPage(of: Tab, address: String) {
        val failed = of.failed ?: return
        if (of !== tab) return
        view.root.post {
            if (address == "visor:back") goBack()
            else if (address == "visor:retry") {
                of.url = failed
                of.progress = 5
                of.session.load(GeckoSession.Loader().uri(failed).flags(GeckoSession.LOAD_FLAGS_REPLACE_HISTORY))
                refresh()
            }
        }
    }

    private fun explain(tab: Tab, url: String, error: WebRequestError): GeckoResult<String>? {
        tab.progress = 100
        Address.withoutEncryption(url, tab.guessed, error.category, error.code)?.let { plain ->
            tab.guessed = null
            view.root.post { load(tab, plain); tell("No secure connection here. Trying without encryption.") }
            return null
        }
        val host = Uri.parse(url).host.orEmpty().removePrefix("www.").replace(Regex("[^A-Za-z0-9.:-]"), "")
        val (title, detail) = when {
            error.code == WebRequestError.ERROR_OFFLINE -> "You are offline" to "Check your connection, then try again. Your saved videos still play."
            error.code == WebRequestError.ERROR_UNKNOWN_HOST -> "$host was not found" to "Check the address for a typing mistake. Your internet provider may also block this website."
            error.category == WebRequestError.ERROR_CATEGORY_SAFEBROWSING -> "$host is reported as dangerous" to "This website may try to steal passwords or install harmful software."
            error.code == WebRequestError.ERROR_SECURITY_SSL -> "No secure connection to $host" to "An encrypted connection could not be made, so nothing was sent. If you know that the website has none, type http:// in front of its address."
            error.category == WebRequestError.ERROR_CATEGORY_SECURITY -> "The connection to $host is not safe" to "Its security certificate is wrong or out of date, so someone could read what you send."
            else -> "$host did not answer" to "The website may be down or very busy. Wait a moment, then try again."
        }
        tab.failed = url
        fun hex(colour: Int) = "#%06x".format(getColor(colour) and 0xFFFFFF)
        val (ground, ink, soft) = Triple(hex(R.color.background), hex(R.color.text), hex(R.color.soft))
        // A dangerous website gets no second try from here.
        val retry = if (error.category == WebRequestError.ERROR_CATEGORY_SAFEBROWSING) "" else """<a href="visor:retry" style="background:${hex(R.color.accent)};color:${hex(R.color.on_accent)}">Try again</a>"""
        // A long name breaks where it has to, so it never leaves the screen.
        val page = """<!doctype html><html lang="en"><meta name="viewport" content="width=device-width"><title>$title</title>
            <style>$pageFonts body{margin:0;min-height:90vh;display:grid;grid-template-columns:minmax(0,36ch);place-content:center;padding:28px;background:$ground;color:$ink;font:500 17px/1.5 Urbanist,sans-serif;overflow-wrap:anywhere}
            h1{font-size:28px;font-weight:800;line-height:1.2;margin:0 0 10px}p{margin:0;color:$soft}nav{display:flex;flex-wrap:wrap;gap:12px;margin-top:28px}
            a{display:inline-flex;align-items:center;min-height:52px;padding:0 26px;border-radius:26px;background:${hex(R.color.card)};color:$ink;font-weight:700;text-decoration:none}</style>
            <body><h1>$title</h1><p>$detail</p><nav>$retry<a href="visor:back">Go back</a></nav>"""
        return GeckoResult.fromValue("data:text/html;charset=utf-8;base64," + Base64.encodeToString(page.toByteArray(), Base64.NO_WRAP))
    }

    /** Oriel's own letters for the pages it writes itself, which have no way to the app's files. */
    private val pageFonts by lazy {
        listOf(500 to R.font.urbanist_medium, 700 to R.font.urbanist_bold, 800 to R.font.urbanist_extrabold).joinToString("") { (weight, font) ->
            val data = resources.openRawResource(font).use { Base64.encodeToString(it.readBytes(), Base64.NO_WRAP) }
            "@font-face{font-family:Urbanist;font-weight:$weight;src:url(data:font/ttf;base64,$data)}"
        }
    }

    private fun setFullScreen(on: Boolean) {
        isFullScreen = on
        showBars(!on)
        controls.follow(if (on) tab.film else null)
        if (!on) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        // Beside the camera, black belongs to the film. Oriel's own colour would look like a strip on it.
        val behind = getColor(if (on) R.color.black else R.color.background)
        view.root.setBackgroundColor(behind)
        // While the phone turns, the page does not reach over the whole screen yet. The engine fills the rest.
        view.page.session?.compositorController?.clearColor = behind
        ViewCompat.requestApplyInsets(view.root)
        refresh()
    }

    // What the screen shows

    /** Something about [of] changed. Tabs in the background are seen only on the screen with all tabs. */
    private fun changed(of: Tab) { if (of === tab) refresh() else if (screen == Screen.TABS) fillTabs() }

    private var isInRecents = true

    private fun refresh() {
        if (view.page.session == null) return
        val isWeb = screen == Screen.WEB
        view.page.isInvisible = !isWeb || tab.isHome
        view.home.root.isVisible = isWeb && tab.isHome
        view.openTabs.isVisible = screen == Screen.TABS
        view.videos.root.isVisible = screen == Screen.VIDEOS
        view.protection.root.isVisible = screen == Screen.PROTECTION
        // Another place comes in softly. A website's page is left alone, as it draws itself.
        val place = listOf(view.home.root, view.openTabs, view.videos.root, view.protection.root).firstOrNull { it.isVisible }
        if (place !== shownPlace) { shownPlace = place; place?.appear() }
        view.suggestions.isVisible = isTyping
        val blocked = tab.blocker?.badgeText.orEmpty()
        val isAllowed = !tab.isHome && tab.isAdsAllowed
        // Tracking protection switched off for this website, by hand or by "Look harder".
        val isUnprotected = !tab.isHome && tab.isUnprotected && Memory.has(Memory.Rule.FOLLOWING)
        if (view.home.root.isVisible) fillHome()
        if (screen == Screen.TABS) fillTabs() else view.tabsEmpty.root.isVisible = false
        if (!isTyping) view.typingEmpty.root.isVisible = false
        // The list of open apps shows a picture of each. Private pages and their names stay out of it.
        val canBeSeen = !tab.isPrivate && (screen != Screen.TABS || Tabs.all.none { it.isPrivate }) && !(screen == Screen.VIDEOS && PrivateLock.isOn)
        if (canBeSeen != isInRecents) { isInRecents = canBeSeen; keepOutOfRecents(!canBeSeen) }
        if (screen == Screen.PROTECTION) protection.show(Engine.shield, tab.host, blocked, isAllowed, isUnprotected)

        val isLoading = tab.progress < 100 && !tab.isHome
        pageLoading.show(tab, tab.progress, isLoading && isWeb && !isFullScreen)
        view.host.text = tab.host
        // A private tab always shows its mask: in place of the lock, or behind the address where there is no lock to show.
        view.host.setCompoundDrawablesRelativeWithIntrinsicBounds(if (!tab.isSecure) R.drawable.ic_globe_small else if (tab.isPrivate) R.drawable.ic_private_small else R.drawable.ic_secure_small, 0,
            if (tab.isPrivate && !tab.isSecure) R.drawable.ic_private_small else 0, 0)
        view.place.contentDescription = "Address: ${tab.host}" + (if (tab.isSecure) ", secure" else "") + if (tab.isPrivate) ", private tab" else ""
        val isOn = Engine.shield == Engine.Shield.ON
        val isGuarded = isOn && !isAllowed
        view.shield.text = if (isGuarded) blocked else ""
        view.shield.setCompoundDrawablesRelativeWithIntrinsicBounds(if (isGuarded && !isUnprotected) R.drawable.ic_shield else R.drawable.ic_shield_off, 0, 0, 0)
        view.shield.contentDescription = if (!isOn) "Protection is off" else if (isAllowed) "Ads are allowed on this site" else
            (if (isUnprotected) "Tracking protection is off for this site" else "Protection") + if (blocked.isEmpty()) "" else ", $blocked blocked"
        val open = Tabs.pages.size
        counts.forEach { it.count = open }
        view.tabs.contentDescription = "Tabs, $open open"
        view.navTabs.contentDescription = view.tabs.contentDescription
        layBar()
    }

    /** The bar at the bottom changes with what is above it: search and places to go, or the address of a page and its video. */
    private fun layBar() {
        if (view.page.session == null) return
        val isPage = screen == Screen.WEB && !tab.isHome
        val hasBar = !isFullScreen && (isTyping || isFinding || !isKeyboardOpen)
        val isPicking = screen == Screen.VIDEOS && videos.isPicking
        view.bar.isVisible = hasBar && !isPicking
        val isRowNew = hasBar && isPicking && !view.pickedRow.root.isVisible
        view.pickedRow.root.isVisible = hasBar && isPicking
        if (isRowNew) view.pickedRow.root.appear(24f)
        view.pageRow.isVisible = isPage && !isTyping && !isFinding
        view.findRow.isVisible = isPage && !isTyping && isFinding
        view.tabsRow.isVisible = screen == Screen.TABS && !isTyping
        // The start screen has its own search line, which opens the field down here, above the keyboard.
        view.field.isVisible = isTyping
        view.nav.isVisible = !isPage && !isTyping
        if (isPage && !isTyping) view.stack.background = null else view.stack.setBackgroundResource(R.drawable.fade)
        view.navHome.mark(screen == Screen.WEB)
        view.navVideos.mark(screen == Screen.VIDEOS)
        view.navTabs.mark(screen == Screen.TABS)
        view.navMore.mark(false)
        val room = if (hasBar) resources.getDimensionPixelSize(R.dimen.page_bar) else 0
        if ((view.pageFrame.layoutParams as FrameLayout.LayoutParams).bottomMargin != room) view.pageFrame.updateLayoutParams<FrameLayout.LayoutParams> { bottomMargin = room }
        showListening()
        showFieldButton()
        showFound()
        updateBack()
    }

    /** With nothing in Oriel to go back to, Android's own "back" takes over, so it can show where it leads while the finger is still moving. */
    private fun updateBack() {
        val handler = backHandler ?: return
        val isAtStart = screen == Screen.WEB && tab.isHome && !tab.canGoBack && !isTyping && !isFinding && !isFullScreen && !isOnBlockerSettings &&
            (!tab.isPrivate || Memory.has(Memory.Rule.PRIVATE))
        // Android keeps an app that was opened from its icon when it is left this way. Opened in another way, or before Android 12, it would be closed.
        handler.isEnabled = !(isAtStart && isFromIcon && Build.VERSION.SDK_INT >= 31)
    }

    private fun View.mark(isHere: Boolean) { isActivated = isHere; isSelected = isHere }

    private fun showFieldButton() {
        val hasText = isTyping && view.address.text.isNotEmpty()
        view.paste.isVisible = !hasText
        view.clear.isVisible = hasText
    }

    private fun videosHere(): List<Video> {
        if (tab.isHome || Services.isProtected(tab.host)) return emptyList()
        return Found.of(tab.number).map { it.copy(title = Found.nameOpen(tab.number, it.url) ?: cleanTitle(tab.name, tab.url), page = tab.url, isPrivate = tab.isPrivate) }
    }

    /** Why there is no video to take from this page, when it does have one. */
    private fun noteHere() = if (tab.isHome || tab.host.endsWith("youtube.com") || tab.isNoteRead || tab.isFoundSmall) Found.Note.NONE else Found.note(tab.number)

    /** With the phone sideways there is no room for the whole panel. */
    private val isLow get() = resources.configuration.screenHeightDp < 480

    /** The orange card above the address: a video is ready, and one tap plays or saves it. */
    private fun showFound(isMoving: Boolean = false) = view.run {
        val isPage = screen == Screen.WEB && !isTyping && !isFinding && bar.isVisible
        val videos = if (isPage) videosHere() else emptyList()
        val note = if (isPage && videos.isEmpty()) noteHere() else Found.Note.NONE
        if (videos.isNotEmpty()) tab.harder = null
        // While yt-dlp is asked, it can be stopped. On YouTube, only asking it finds the video. While it is looked for harder, the next try stays one tap away.
        val isWaiting = isPage && (isAsking || listProgress != null)
        val isToGet = isPage && videos.isEmpty() && !isWaiting && isOffered
        val isSearching = isPage && videos.isEmpty() && !isWaiting && !isToGet && isSearchingHarder
        val isQuiet = !isToGet && (note != Found.Note.NONE || isSearching || isWaiting && videos.isEmpty())
        val isSmall = videos.isNotEmpty() && (tab.isFoundSmall || isLow) || isQuiet || isToGet
        val isLarge = videos.isNotEmpty() && !isSmall
        val title = if (videos.size > 1) "${videos.size} videos ready" else "Video ready"
        videos.firstOrNull()?.let { first ->
            if (foundTitle.text != title) foundTitle.text = title
            foundSmallText.text = title
            foundSmall.contentDescription = title
            val detail = if (!Found.isLooking(tab.number, first)) first.describe()
                else first.offered.firstOrNull()?.let { "${it}p so far · looking for better" } ?: "Looking for a better quality…"
            foundDetail.text = detail
            foundOptions.contentDescription = "Options, $detail"
            // A live stream is recorded in place of being saved.
            foundSave.isVisible = !first.live || first.kind == "hls"
            if (first.live) { saveButton.leave(); showRecording(foundSave, foundSaveText, first) } else saveButton.show(first)
            markLater(first)
            // On a narrow screen the words need the room of the drawing.
            foundSign.isVisible = !resources.configuration.isNarrow
            foundSign.showPoster(Posters.of(first) { if (!isDestroyed) refresh() })
        }
        if (isToGet) {
            foundSmallText.setText(if (Services.isYouTubeList(tab.url)) R.string.get_videos else R.string.get_video)
            foundSmall.contentDescription = "${foundSmallText.text}. Asks yt-dlp for this page"
        } else if (isQuiet && videos.isEmpty()) {
            foundSmallText.text = if (isWaiting) listProgress?.let { "$it · Stop" } ?: "Looking · Stop" else if (isSearching) getString(R.string.look_harder) else if (note == Found.Note.PROTECTED) "Protected video" else "Plays here only"
            foundSmall.contentDescription = if (isWaiting) "Looking for the video. Tap to stop" else if (isSearching) "${foundSmallText.text}. Tries once more to find the video" else "${foundSmallText.text}. Why it cannot be saved"
        }
        // Orange is for what can be done. A note stays as quiet as the bar below it.
        val ink = getColor(if (!isQuiet) R.color.on_accent else R.color.text)
        foundSmallText.setBackgroundResource(if (!isQuiet) R.drawable.pill_accent else R.drawable.pill_card)
        foundSmallText.setTextColor(ink)
        foundSmallText.compoundDrawableTintList = ColorStateList.valueOf(ink)
        // While it looks, a ring turns where the sign is, so that it never looks stuck.
        val density = resources.displayMetrics.density
        if (isWaiting && videos.isEmpty()) foundSmallText.setCompoundDrawablesRelativeWithIntrinsicBounds(Ring(ink, 2 * density, (18 * density).toInt()), null, null, null)
        else foundSmallText.setCompoundDrawablesRelativeWithIntrinsicBounds(if (isToGet) R.drawable.ic_film else if (isSearching) R.drawable.ic_search else when (note) { Found.Note.NONE -> R.drawable.ic_play; Found.Note.PROTECTED -> R.drawable.ic_secure; Found.Note.UNKNOWN -> R.drawable.ic_globe }, 0, 0, 0)
        if (isDrawerOpen != isLarge) { isDrawerOpen = isLarge; moveDrawer(isLarge, isMoving); saveButton.draw() }
        if (foundSmall.isVisible != isSmall) {
            foundSmall.isVisible = isSmall
            if (isSmall && isMoving) { foundSmall.alpha = 0f; foundSmall.animate().alpha(1f).setDuration(160).setStartDelay(100) } else { foundSmall.animate().cancel(); foundSmall.alpha = 1f }
        }
    }

    /** The bookmark on the card: filled once the page is kept. A private tab keeps nothing, so it has none. */
    private fun markLater(video: Video) = view.foundLater.run {
        isVisible = !video.isPrivate
        val isKept = Later.has(video.page)
        isActivated = isKept
        setImageResource(if (isKept) R.drawable.ic_later_on else R.drawable.ic_later)
        imageTintList = ColorStateList.valueOf(context.getColor(if (isKept) R.color.white else R.color.on_accent))
        contentDescription = context.getString(if (isKept) R.string.later_remove else R.string.later_add)
        tooltipText = contentDescription
    }

    private fun switchLater(video: Video) {
        if (video.isPrivate) return
        if (Later.has(video.page)) return forgetLater(video.page)
        Later.add(video.page, video.title)
        takeLaterPicture(video.page)
        markLater(video)
        tell(getString(R.string.later_added), "Show", onAction = ::showLater)
    }

    /** The upper part of the page, where its player is. */
    private fun takeLaterPicture(page: String) {
        if (view.page.isInvisible || !tab.session.isOpen) return
        runCatching { view.page.capturePixels().accept({ shot ->
            if (shot == null || shot.width <= 0 || !Later.has(page)) return@accept
            val top = runCatching { Bitmap.createBitmap(shot, 0, 0, shot.width, minOf(shot.height, shot.width * 9 / 16)) }.getOrNull() ?: return@accept
            Pictures.keepLater(Later.pictureKey(page), top) { if (!isDestroyed) refresh() }
        }, {}) }
    }

    private fun forgetLater(page: String) {
        val before = Memory.later
        Later.remove(page)
        refresh()
        offerUndo(getString(R.string.later_removed), { Later.restore(before); refresh() }) { if (!Later.has(page)) Pictures.forget(Later.pictureKey(page)) }
    }

    private fun showLater() = Later.show(this, ::openFromLater, ::showKept, ::refresh)

    private fun openFromLater(page: String) {
        go(Screen.WEB)
        if (tab.isHome) openInNewTab(page) else openBeside(page)
    }

    private fun showKept(kept: Memory.Visit) {
        val sheet = Sheet(this, kept.title, shortAddress(kept.url)).setPicture(Later.picture(kept.url))
        sheet.show(listOf(
            Row("Open its page", "Play or save it there", R.drawable.ic_globe, onClick = { sheet.close(); openFromLater(kept.url) }),
            Row("Share", icon = R.drawable.ic_share, onClick = { sheet.close(); share(kept.url) }),
            Row(getString(R.string.later_remove), icon = R.drawable.ic_close, onClick = { sheet.close(); forgetLater(kept.url) }),
        ))
    }

    private var isDrawerOpen = false

    /** The card comes up in one piece, so it is never seen empty. */
    private fun moveDrawer(isOpening: Boolean, isMoving: Boolean) = view.run {
        val down = resources.getDimension(R.dimen.drawer)
        found.animate().cancel()
        if (!isMoving) { found.translationY = 0f; found.alpha = 1f; drawer.isVisible = isOpening; return@run }
        if (isOpening) {
            if (!drawer.isVisible) { found.translationY = down; found.alpha = 0f }
            drawer.isVisible = true
            found.animate().translationY(0f).alpha(1f).setDuration(260).setInterpolator(DecelerateInterpolator(2f)).withEndAction(null)
        } else found.animate().translationY(down).alpha(0f).setDuration(160).setInterpolator(AccelerateInterpolator()).withEndAction { if (!isDrawerOpen) drawer.isVisible = false }
        Unit
    }

    private fun fillHome() {
        if (tab.isPrivate) home.showPrivate(Memory.sites) else home.show(Memory.films, Memory.sites, Memory.visits.distinctBy { Uri.parse(it.url).host }.take(6), Memory.later)
        home.showShield(Engine.shield)
    }

    private fun fillTabs() {
        // The button says which kind of tab it opens. When every tab is private it is the only one: the second would do the same.
        val allPrivate = Memory.has(Memory.Rule.PRIVATE)
        val name = getString(if (allPrivate) R.string.new_private_tab else R.string.new_tab)
        view.newTabLabel.text = name
        view.newTab.contentDescription = name
        view.newPrivate.isVisible = !allPrivate
        openTabs.show(Tabs.pages, Tabs.closed, tab, resources.configuration.screenWidthDp, Memory.sites)
    }

    /** Goes on where the film stopped: from the phone, from the link that is still known, or on its page. */
    private fun continueFilm(film: Memory.Film, startsOver: Boolean = false) {
        val download = if (film.isSaved) Downloads.find(film.key) else null
        val known = PlayerActivity.last?.takeIf { it.key == film.key }
        // "Continue watching" says what it does, so it goes on where the film was, whatever is chosen for other videos.
        // Earlier versions showed a place on the card that they had not kept, for a film left in its first half minute.
        // A film of a website keeps its place by itself, beside those of the other videos of that page.
        if (!startsOver && (film.isSaved || film.isOnPhone) && Memory.position(film.key) == 0L && film.position > 0) Memory.setPosition(film.key, film.position)
        when {
            download != null -> saved.play(download, continues = true, startsOver = startsOver)
            known != null -> PlayerActivity.open(this, known.apply { continues = true; this.startsOver = startsOver })
            film.isOnPhone -> PlayerActivity.open(this, PlayerActivity.Item(Video(film.key, ON_PHONE, title = film.title), null).apply { continues = true; this.startsOver = startsOver })
            film.isSaved -> { Memory.forgetFilm(film.key); refresh() }
            else -> { openInNewTab(film.key); tell("Opening its page. Play appears as soon as the video is ready.") }
        }
    }

    private fun showFilm(film: Memory.Film) {
        val sheet = Sheet(this, film.title, film.left).setPicture(Pictures.of(film.key))
        sheet.show(listOfNotNull(
            Row("Continue", icon = R.drawable.ic_play, onClick = { sheet.close(); continueFilm(film) }),
            // A film of a page that was closed meanwhile starts where its page says, so it is not offered there.
            if (film.isSaved || film.isOnPhone || PlayerActivity.last?.key == film.key) Row(getString(R.string.start_over), icon = R.drawable.ic_reload, onClick = { sheet.close(); continueFilm(film, startsOver = true) }) else null,
            if (film.key.startsWith("http") && !film.isSaved) Row("Open its page", icon = R.drawable.ic_globe, onClick = { sheet.close(); openInNewTab(film.key) }) else null,
            Row("Remove from the start screen", icon = R.drawable.ic_close, onClick = { sheet.close(); forgetFilms(listOf(film)) }),
        ))
    }

    /** Takes films off the start screen. Saved films stay saved. The stills of the others go once Undo is no longer offered. */
    private fun forgetFilms(gone: List<Memory.Film>) {
        val before = Memory.films
        gone.forEach { Memory.forgetFilm(it.key) }
        refresh()
        offerUndo(gone.singleOrNull()?.let { "Removed ${it.title}" } ?: "Cleared ${gone.size} videos", { before.reversed().forEach(Memory::watched); refresh() }) {
            gone.filter { film -> !film.isSaved && Memory.films.none { it.key == film.key } }.forEach { Pictures.forget(it.key) }
        }
    }

    /** Adds a website to the start screen, and removes the ones that are there. */
    private fun addSite() {
        val sheet = Sheet(this, "Your websites", "They stay on the start screen. Tap one to rename or move it.")
        val field = AddSiteBinding.inflate(layoutInflater)
        fun fill() {
            fun remove(site: Memory.Visit) {
                val before = Memory.sites
                keepSites(before - site)
                fill()
                sheet.offerUndo("Removed ${site.title}") { keepSites(before); fill() }
            }
            sheet.show(Memory.sites.map { site -> Row(site.title, site.url.substringAfter("://").removePrefix("www.").trimEnd('/'), R.drawable.ic_globe, action = R.drawable.ic_close, actionLabel = "Remove ${site.title}",
                onAction = { remove(site) }, onClick = { editSite(site, remove = ::remove, done = ::fill) }) })
        }
        fun add() {
            val url = websiteFrom(field.address.text.toString()) ?: return sheet.setNote("Type an address, such as archive.org.")
            keepSites(Memory.sites.filter { it.url != url } + Memory.Visit(url, Home.siteName(url)))
            field.address.text.clear()
            fill()
        }
        field.add.setOnClickListener { add() }
        field.address.setOnEditorActionListener { _, _, _ -> add(); true }
        sheet.add(field.root)
        fill()
    }

    private fun keepSites(sites: List<Memory.Visit>) { Memory.sites = sites; SiteIcons.gather(); refresh() }

    /** The name, the address and the place of a website on the start screen. */
    private fun editSite(site: Memory.Visit, remove: (Memory.Visit) -> Unit = ::removeSite, done: () -> Unit = {}) {
        val sheet = Sheet(this, "Edit website").onClose(done)
        val field = EditSiteBinding.inflate(layoutInflater)
        field.name.setText(site.title)
        field.address.setText(site.url)
        fun save() {
            val url = websiteFrom(field.address.text.toString()) ?: return sheet.setNote("Type an address, such as archive.org.")
            keepSites(Memory.sites.changed(site, url, field.name.text.toString()))
            sheet.close()
        }
        fun fill() {
            val place = Memory.sites.indexOf(site)
            sheet.setNote("Place ${place + 1} of ${Memory.sites.size}")
            fun move(by: Int) { keepSites(Memory.sites.moved(site, by)); fill() }
            sheet.show(listOfNotNull(
                if (place > 0) Row("Move earlier", icon = R.drawable.ic_up, onClick = { move(-1) }) else null,
                if (place < Memory.sites.lastIndex) Row("Move later", icon = R.drawable.ic_down, onClick = { move(1) }) else null,
                Row("Remove from the start screen", icon = R.drawable.ic_close, onClick = { sheet.close(); remove(site) }),
            ))
        }
        field.save.setOnClickListener { save() }
        field.address.setOnEditorActionListener { _, _, _ -> save(); true }
        sheet.add(field.root)
        fill()
    }

    private fun suggest(text: String) {
        val typed = text.trim()
        val isUntouched = typed == tab.url
        fun fits(url: String, title: String) = isUntouched || typed.isEmpty() || url.contains(typed, true) || title.contains(typed, true)
        val open = if (typed.isEmpty() || isUntouched) emptyList() else Tabs.pages.filter { it !== tab && it.isPrivate == tab.isPrivate && fits(it.url, it.title) }.take(3)
        val visits = Memory.suggestions(tab.isPrivate).filter { page -> fits(page.url, page.title) && open.none { it.url == page.url } }.take(8)
        val kept = if (typed.isEmpty() || isUntouched) emptyList() else Memory.bookmarks.filter { mark -> fits(mark.url, mark.title) && open.none { it.url == mark.url } && visits.none { it.url == mark.url } }.take(3)
        val rows = buildList {
            if (typed.isNotEmpty() && !isUntouched) add(Row(typed, "Open or search", R.drawable.ic_search, onClick = { go(typed) }))
            open.forEach { add(Row(it.name, "Open tab · ${it.host}", R.drawable.ic_tabs, onClick = { stopTyping(); show(it) })) }
            kept.forEach { mark -> add(Row(mark.title, "Bookmark · ${Uri.parse(mark.url).host.orEmpty().removePrefix("www.")}", R.drawable.ic_star, onClick = { go(mark.url) })) }
            visits.forEach { page -> add(page.toRow({ go(page.url) }, { stopTyping(); showPage(page.title, page.url) }) {
                val gone = Memory.forgetVisits { it.url == page.url }
                suggest(view.address.text.toString())
                offerUndo("Removed from the history", { Memory.returnVisits(gone); suggest(view.address.text.toString()) })
            }) }
        }
        // What the search engine proposes comes a moment later, under what was typed. Addresses are not sent anywhere.
        val isWords = Memory.suggests && !tab.isPrivate && !isUntouched && typed != pasted && typed.length in 2..100 && Address.read(typed).let { !it.isGuess && !typed.startsWith("http", true) }
        val ways = if (isWords) proposed.takeIf { it.first == typed }?.second.orEmpty().filter { !it.equals(typed, true) } else emptyList()
        suggestions.submitList(if (ways.isEmpty()) rows else rows.take(1) + ways.map { Row(it, "Search", R.drawable.ic_search, onClick = { go(it) }) } + rows.drop(1))
        offerStart(isNothing = rows.isEmpty() && isTyping)
        view.root.removeCallbacks(propose)
        if (isWords && proposed.first != typed) view.root.postDelayed(propose, 250)
    }

    /** What was last proposed, and for which letters. */
    private var proposed = "" to emptyList<String>()
    private var proposing: okhttp3.Call? = null
    private val propose = Runnable {
        val typed = view.address.text.toString().trim()
        val address = Memory.searchEngine.proposals(typed)
        proposing?.cancel()
        if (address != null && isTyping && !tab.isPrivate && typed != pasted) proposing = Suggestions.ask(address) { found ->
            runOnUiThread { if (!isDestroyed && isTyping && view.address.text.toString().trim() == typed) { proposed = typed to found; suggest(typed) } }
        }
    }

    /** With nothing to suggest yet, the screen above the keyboard offers the user's websites and the link that was copied. */
    private fun offerStart(isNothing: Boolean) = view.typingEmpty.run {
        root.isVisible = isNothing
        if (!isNothing) return@run
        note.text = if (tab.isPrivate) getString(R.string.where_to_private) else getString(R.string.where_to_note, Memory.searchEngine.title)
        art.isVisible = !resources.configuration.isShort
        websites.showSites(Memory.sites) { go(it) }
        copied.isVisible = hasCopiedLink()
    }

    /** Only what Android says about the clipboard is looked at. The text itself is read on a tap, and nowhere else. */
    private fun hasCopiedLink(): Boolean {
        val about = getSystemService(ClipboardManager::class.java).primaryClipDescription ?: return false
        if (about.hasMimeType(ClipDescription.MIMETYPE_TEXT_URILIST)) return true
        return Build.VERSION.SDK_INT >= 31 && about.classificationStatus == ClipDescription.CLASSIFICATION_COMPLETE && about.getConfidenceScore(TextClassifier.TYPE_URL) > 0.5f
    }

    /** A link may have been copied in another app since the field was opened. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && isTyping) suggest(view.address.text.toString())
    }

    /** Says something above the bar. [otherwise] happens when the message goes and [action] was not taken. */
    private fun tell(text: String, action: String = "", otherwise: () -> Unit = {}, onAction: () -> Unit = {}) =
        notices.say(Notice(text, action, otherwise = otherwise, onAction = onAction))

    private fun showNotice(notice: Notice) {
        val action = notice.action
        view.messageText.text = notice.text
        view.messageAction.text = action
        view.messageAction.isVisible = action.isNotEmpty()
        view.messageAction.setOnClickListener { notices.take() }
        view.message.isVisible = true
        // Whoever needs more time to read or to reach the button has set that in Android.
        val time = getSystemService(AccessibilityManager::class.java).getRecommendedTimeoutMillis(if (action.isEmpty()) 4000 else 7000, AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_CONTROLS)
        view.root.postDelayed(hideMessage, time.toLong())
    }

    private fun offerUndo(text: String, undo: () -> Unit, otherwise: () -> Unit = {}) = notices.say(Notice(text, "Undo", isUndo = true, otherwise = otherwise, onAction = undo))

    // Finding a word in the page

    private var isFinding = false

    private fun startFinding() {
        isFinding = true
        view.findText.text.clear()
        view.findCount.text = ""
        refresh()
        view.findText.requestFocus()
        view.findText.post { getSystemService(InputMethodManager::class.java).showSoftInput(view.findText, 0) }
    }

    private fun stopFinding() {
        if (!isFinding) return
        isFinding = false
        tab.session.finder.clear()
        view.findText.clearFocus()
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(view.root.windowToken, 0)
    }

    private fun findInPage(text: String) {
        if (text.isEmpty()) { tab.session.finder.clear(); view.findCount.text = ""; return }
        tab.session.finder.displayFlags = GeckoSession.FINDER_DISPLAY_HIGHLIGHT_ALL
        tab.session.finder.find(text, 0).accept({ showFindCount(it) }, {})
    }

    private fun findAgain(isBack: Boolean) { if (view.findText.text.isNotEmpty()) tab.session.finder.find(null, if (isBack) GeckoSession.FINDER_FIND_BACKWARDS else GeckoSession.FINDER_FIND_FORWARD).accept({ showFindCount(it) }, {}) }

    private fun showFindCount(result: GeckoSession.FinderResult?) { if (isFinding) view.findCount.text = if (result?.found != true) "None" else if (result.total > 0) "${result.current}/${result.total}" else "" }

    // Videos

    private fun showOptions() { videosHere().ifEmpty { null }?.let { Options(this, it, ::play, ::save).show() } }

    /** A film that was started on the page goes on in Oriel's player, at the same moment. */
    private fun takeIntoPlayer() {
        if (!Memory.playsInOriel || screen != Screen.WEB || isTyping || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        val (video, position) = Found.takeWatched(tab.number, videosHere()) ?: return
        if (isFullScreen) tab.session.exitFullScreen()
        // A film that only just began goes on where Oriel last had it, if it had it.
        play(video, Wish(), position.takeIf { it > PlayerActivity.STEP && !video.live } ?: 0)
    }

    private fun play(video: Video) = play(video, Wish())
    private fun play(video: Video, wish: Wish, from: Long = 0) {
        // Otherwise the page would start playing again on the way back.
        tab.media?.pause()
        PlayerActivity.open(this, PlayerActivity.Item(video, null, wish, video.isPrivate).apply { startsAt = from })
    }

    private fun save(video: Video) = save(video, Wish())
    private fun save(video: Video, wish: Wish) {
        if (video.live) return switchRecording(video)
        askForNotifications()
        fun start(waitsForWifi: Boolean) {
            tell("Getting ready to save")
            val answered = saveButton.saving(video, wish)
            Downloads.add(video, wish.heightForSaving, wish.languages, waitsForWifi) { message ->
                if (isDestroyed) return@add
                answered(message)
                tell(message, if (message in IN_LIST) "Show" else "", onAction = ::showSavedList)
            }
        }
        // What is held already uses no data, so there is nothing to ask: saving only says so.
        if (Downloads.isHeld(video, wish.heightForSaving)) start(false) else askAboutData(this, video.sizeIn(wish.heightForSaving), save = ::start)
    }

    private fun showSavedList() { videos.reveal(); go(Screen.VIDEOS) }

    /** Starts recording a live stream, or stops the recording of it. */
    private fun switchRecording(video: Video) {
        if (Recording.isRecording(video)) return Recording.stop()
        Recording.refusal(video)?.let { return tell(it) }
        askForNotifications()
        val start = { Recording.start(this, video)?.let(::tell) ?: tell("Recording. Stop it here or in the notification.") }
        if (!Downloads.isOnData || !Memory.asksOnData) return start()
        Sheet(this, "Record over mobile data?").question(this, "A recording keeps using data until you stop it.", "Record", "Cancel") { start() }
    }

    private val saveButton by lazy {
        SaveButton(view.foundSave, view.foundSaveText, { isDrawerOpen }, ::save) { words, isInList -> tell(words, if (isInList) "Show" else "", onAction = ::showSavedList) }
    }

    /** The website offered a file instead of a page. */
    private fun receiveFile(tab: Tab, response: WebResponse) {
        val type = Export.header(response, "content-type").substringBefore(';').trim()
        if (type.startsWith("video/") || type.startsWith("audio/") && !type.contains("mpegurl")) {
            response.body?.close()
            val offered = Export.nameOf(Export.header(response, "content-disposition"), response.uri)
            val name = if (offered == "download") cleanTitle(tab.name, tab.url) else offered.substringBeforeLast('.')
            val video = Found.of(tab.number).firstOrNull { it.url == response.uri } ?: Video(response.uri, "file", type, Export.header(response, "content-length").toLongOrNull() ?: 0, referer = Network.refererFor(tab.url, response.uri))
            return askToSave(name, video.size) { save(video.copy(title = name, page = tab.url, isPrivate = tab.isPrivate)) }
        }
        val name = Export.nameOf(Export.header(response, "content-disposition"), response.uri)
        val length = Export.header(response, "content-length").toLongOrNull()?.takeIf { Export.header(response, "content-encoding").isEmpty() } ?: 0
        // The file waits for an answer, and is let go when there is none.
        // Taking the same file twice fills the phone without a word.
        val has = Memory.files.any { it.name == name && (length == 0L || it.size == length) && runCatching { contentResolver.openFileDescriptor(Uri.parse(it.uri), "r")!!.close() }.isSuccess }
        askToSave(name, length, has, otherwise = { runCatching { response.body?.close() } }) {
            askForNotifications()
            tell("Downloading", "Show", onAction = ::openFiles)
            keep(response, tab.isPrivate, Network.refererFor(tab.url, response.uri))
        }
    }

    private var fileQuestion: Sheet? = null

    /** A question of its own, which no passing message covers. It waits for as long as it takes. */
    private fun askToSave(name: String, bytes: Long, has: Boolean = false, otherwise: () -> Unit = {}, onYes: () -> Unit) {
        fileQuestion?.close()
        var isKept = false
        fileQuestion = Sheet(this, "Save file?").onClose { if (!isKept) otherwise() }.apply {
            question(this@BrowserActivity, listOfNotNull("You already have this file.".takeIf { has }, name, bytes.takeIf { it > 0 }?.let(::readableSize)).joinToString("\n"), if (has) "Download again" else "Save", "Cancel") { isKept = true; onYes() }
        }
    }

    private var filesSheet: Sheet? = null

    private fun openFiles() {
        filesSheet?.close()
        filesSheet = showFiles(this, tab.isPrivate, ::showSavedList) { tell(it) }
    }

    /** Saves a file that a website handed over, and then offers to open it. */
    private fun keep(response: WebResponse, isPrivate: Boolean, referrer: String = "") {
        var place: Uri? = null
        Export.save(response, { place = it }, isPrivate, referrer.orEmpty()) { if (!isDestroyed) tellSaved(it, place) }
    }

    /** With "Open", so that nobody has to go looking. An app's installer is left to the phone's own files, never one tap from a website. */
    private fun tellSaved(said: String, place: Uri?) {
        val type = place?.let { runCatching { contentResolver.getType(it) }.getOrNull() }
        if (type == null || type == "application/vnd.android.package-archive") return tell(said)
        tell(said, "Open") {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(place, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }.onFailure { tell("No app on this phone can open it.") }
        }
    }

    // Sheets

    private fun showLink(tab: Tab, element: GeckoSession.ContentDelegate.ContextElement) {
        val link = element.linkUri?.takeIf { it.startsWith("http") }
        val source = element.srcUri?.takeIf { it.startsWith("http") }
        val picture = source.takeIf { element.type == GeckoSession.ContentDelegate.ContextElement.TYPE_IMAGE }
        val media = source.takeIf { element.type == GeckoSession.ContentDelegate.ContextElement.TYPE_VIDEO || element.type == GeckoSession.ContentDelegate.ContextElement.TYPE_AUDIO }
        val url = link ?: media ?: picture ?: return
        val name = listOf(element.linkText, element.altText, element.title).firstNotNullOfOrNull { it?.trim()?.ifEmpty { null } }
        val sheet = Sheet(this, name ?: if (link != null) "Link" else if (picture != null) "Picture" else "Video", shortAddress(url))
        sheet.show(listOfNotNull(
            media?.let { address -> Row("Play in Oriel", icon = R.drawable.ic_play, onClick = { sheet.close(); play((Found.of(tab.number).firstOrNull { it.url == address || it.asked == address } ?: Video(address, "file", referer = Network.refererFor(tab.url, address))).let { it.copy(title = cleanTitle(tab.name, tab.url), page = tab.url, isPrivate = tab.isPrivate) }) }) },
        ) + (if (link != null) linkRows(sheet, name.orEmpty(), link) else emptyList()) + listOfNotNull(
            picture?.let { Row("Save the picture", icon = R.drawable.ic_picture, onClick = { sheet.close(); savePicture(tab, it) }) },
            picture?.takeIf { link == null }?.let { Row("Open the picture", icon = R.drawable.ic_add, onClick = { sheet.close(); openBeside(it) }) },
        ))
    }

    /** What can be done with a link, wherever it is held: in a page, in the history or on the start screen. */
    private fun linkRows(sheet: Sheet, name: String, url: String) = listOfNotNull(
        Row("Open in the background", "What you see now stays", R.drawable.ic_behind, onClick = { sheet.close(); openBehind(url, name) }),
        Row("Open in a new tab", icon = R.drawable.ic_add, onClick = { sheet.close(); openBeside(url) }),
        if (tab.isPrivate) null else Row("Open in a private tab", icon = R.drawable.ic_private, onClick = { sheet.close(); openBeside(url, isPrivate = true) }),
        Row("Copy the link", icon = R.drawable.ic_copy, onClick = { sheet.close(); copy(url) }),
        Row("Share", icon = R.drawable.ic_share, onClick = { sheet.close(); share(url) }),
    )

    /** For a page in the history or a website on the start screen. */
    private fun showPage(title: String, url: String) {
        val sheet = Sheet(this, title, shortAddress(url))
        val site = Memory.sites.firstOrNull { it.url == url }
        val isVisited = Memory.visits.any { it.url == url }
        sheet.show(linkRows(sheet, title, url) + listOfNotNull(
            site?.let { Row("Edit", "Its name, address and place", R.drawable.ic_text, onClick = { sheet.close(); editSite(it) }) },
            site?.let { Row("Remove from the start screen", icon = R.drawable.ic_close, onClick = { sheet.close(); removeSite(it) }) },
            if (isVisited && site == null) Row("Remove from the history", icon = R.drawable.ic_close, onClick = { sheet.close(); history.clear { it.url == url } }) else null,
        ))
    }

    private fun removeSite(site: Memory.Visit) {
        val sites = Memory.sites
        keepSites(sites - site)
        offerUndo("Removed ${site.title}", { keepSites(sites) })
    }

    private fun copy(text: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Link", text))
        // Newer versions of Android say so themselves.
        if (Build.VERSION.SDK_INT < 33) tell("Copied")
    }

    private fun savePicture(from: Tab, url: String) {
        val question = WebRequest.Builder(url).referrer(from.url).build()
        GeckoWebExecutor(Engine.runtime).fetch(question, if (from.isPrivate) GeckoWebExecutor.FETCH_FLAGS_PRIVATE else GeckoWebExecutor.FETCH_FLAGS_NONE)
            .accept({ answer -> if (answer != null) keep(answer, from.isPrivate) }, { tell("The website did not hand over this picture.") })
    }

    private fun share(url: String) = startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url), null))

    private fun showTabs() = takePicture { if (screen != Screen.TABS) openTabs.arrive(); go(Screen.TABS) }

    /** Hold the number of tabs for the shortest way to the usual things. */
    private fun showTabMenu() {
        val sheet = Sheet(this, "Tabs")
        val last = Tabs.closed.firstOrNull()
        sheet.show(listOfNotNull(
            // While every tab is private, there is only the one kind.
            if (Memory.has(Memory.Rule.PRIVATE)) null else Row("New tab", icon = R.drawable.ic_add, onClick = { sheet.close(); goHome(false) }),
            Row("New private tab", "Keeps no history, cookies or sign-ins", R.drawable.ic_private, onClick = { sheet.close(); goHome(true) }),
            last?.let { Row("Open the last closed tab", it.name, R.drawable.ic_undo, onClick = { sheet.close(); tabActions.reopen(it) }) },
            if (screen == Screen.WEB && !tab.isHome) Row("Close this tab", icon = R.drawable.ic_close, onClick = { sheet.close(); closeForNow(listOf(tab)) }) else null,
            if (Tabs.pages.size > 1) Row("Close all ${Tabs.pages.size} tabs", icon = R.drawable.ic_delete, onClick = { sheet.close(); closeForNow(Tabs.pages) }) else null,
        ))
    }

    /** Hold the back button to jump to any earlier page of this tab. */
    private fun showWay() {
        val way = tab.state?.toList().orEmpty()
        val here = tab.state?.currentIndex ?: return
        if (way.size < 2) return
        val sheet = Sheet(this, "Pages in this tab")
        sheet.show(way.mapIndexed { index, page ->
            Row(page.title.ifBlank { page.uri }, Uri.parse(page.uri).host.orEmpty().removePrefix("www."), letter = Home.letters(Home.siteName(page.uri)), isChosen = index == here, onClick = { sheet.close(); if (index != here) tab.session.gotoHistoryIndex(index) })
        }.reversed())
    }

    private fun showMenu() {
        val isPage = screen == Screen.WEB && !tab.isHome
        // The menu always says where one is, whatever the page calls itself.
        val address = if (tab.url.startsWith("http://")) "http://${tab.host}" else tab.host.removePrefix("www.")
        val sheet = Sheet(this, if (isPage) tab.name else "More", if (isPage) listOfNotNull(address, Services.note(tab.host) ?: videoNote()).filter { it.isNotEmpty() }.joinToString("\n") else "")
        fun choose(action: () -> Unit) = { sheet.close(); action() }
        val textSize = Row("Website text size", "${Memory.textSize}%", R.drawable.ic_text, onClick = choose(::chooseTextSize))
        val pages = Row("History", icon = R.drawable.ic_clock, onClick = choose(history::show))
        val bookmarks = Row("Bookmarks", "Pages you kept", R.drawable.ic_star, onClick = choose(::showBookmarks))
        if (isPage) {
            val kept = Memory.sites.firstOrNull { it.url == tab.url }
            sheet.setTools(
                Sheet.Tool("Forward", R.drawable.ic_forward, isOn = tab.canGoForward) { tab.session.goForward() },
                if (tab.progress < 100) Sheet.Tool("Stop", R.drawable.ic_close) { tab.session.stop() } else Sheet.Tool("Reload", R.drawable.ic_reload) { tab.prepare(tab.url); tab.session.reload() },
                Sheet.Tool(if (kept == null) "Add to Home" else "On Home", if (kept == null) R.drawable.ic_add else R.drawable.ic_check) {
                    if (kept != null) return@Tool removeSite(kept)
                    val sites = Memory.sites
                    keepSites(sites + Memory.Visit(tab.url, Home.siteName(tab.url)))
                    offerUndo("Added to the start screen", { keepSites(sites) })
                },
                Sheet.Tool("Find", R.drawable.ic_find, onClick = ::startFinding),
                Sheet.Tool("Share", R.drawable.ic_share) { share(tab.url) },
            )
        }
        // Kept while the menu is open, so a bookmark switched off and on again stays in its folder.
        var folder = ""
        // Kept too, so that a yes that was just taken back can be given again.
        val home = tab.host.removePrefix("www.")
        val protectedPlayers = Memory.protectedPlayersOf(home)
        // What is used most comes first, so that it shows without scrolling.
        val tiles = listOf(
            if (Memory.has(Memory.Rule.PRIVATE)) Row("New private tab", "Keeps no history, cookies or sign-ins", R.drawable.ic_private, onClick = choose { goHome(true) })
            else Row("tabs", kind = Row.Kind.PAIR, pair = listOf(
                Row("New tab", "Start fresh", R.drawable.ic_add, onClick = choose { goHome(false) }),
                Row("Private tab", "Keeps no history", R.drawable.ic_private, onClick = choose { goHome(true) }),
            )),
            // What was saved, then where one has been. Each keeps its place, whatever is going on.
            Row("saved", kind = Row.Kind.PAIR, pair = listOf(
                Row("Videos", "Saved and on phone", R.drawable.ic_film, onClick = choose { go(Screen.VIDEOS) }),
                Row("Downloads", "Files from websites", R.drawable.ic_download, onClick = choose(::openFiles)),
            )),
            Row("places", kind = Row.Kind.PAIR, pair = listOf(
                Row("History", "Pages you visited", R.drawable.ic_clock, onClick = choose(history::show)),
                Row("Bookmarks", "Pages you kept", R.drawable.ic_star, onClick = choose(::showBookmarks)),
            )),
        )
        fun fill() { sheet.show(if (isPage) tiles + listOfNotNull(
            if (Engine.shield != Engine.Shield.ON) null
            else if (tab.isAdsAllowed) Row("Off", "ads are allowed on this site", kind = Row.Kind.BANNER, onClick = choose { go(Screen.PROTECTION) })
            else (tab.isUnprotected && Memory.has(Memory.Rule.FOLLOWING)).let { isTracked -> Row(tab.blocker?.badgeText.orEmpty().ifEmpty { "0" }, if (isTracked) "ads blocked here" else "ads and trackers blocked here",
                icon = if (isTracked) R.drawable.ic_shield_off else R.drawable.ic_shield, kind = Row.Kind.BANNER, onClick = choose { go(Screen.PROTECTION) }) },
            if (!tab.url.startsWith("http")) null
            else Bookmarks.find(tab.url).let { kept ->
                Row("Bookmark", when { kept == null -> "Keep this page"; kept.folder.isEmpty() -> "Kept in Bookmarks"; else -> "Kept in ${kept.folder}" }, R.drawable.ic_star, isOn = kept != null, onClick = {
                    if (kept == null) Bookmarks.add(tab.url, tab.title, folder) else { folder = kept.folder; Bookmarks.remove(tab.url) }
                    fill()
                })
            },
            if (protectedPlayers.isEmpty() || tab.isPrivate) null
            else Memory.protectedPlayersOf(home).isNotEmpty().let { isAllowed ->
                Row("Protected video", if (isAllowed) "Allowed on this website" else "Oriel asks before it plays", R.drawable.ic_film, isOn = isAllowed, onClick = {
                    Memory.setProtected(home, if (isAllowed) emptyList() else protectedPlayers)
                    fill()
                })
            },
            if (!tab.url.startsWith("http")) null
            else Row("Desktop site", "Show ${tab.host} as on a computer", R.drawable.ic_desktop, isOn = tab.isDesktop, onClick = choose(::switchDesktop)),
            if (!canAskExtractor()) null
            else Row("Get video with yt-dlp", "Asks it what this page has", R.drawable.ic_film, onClick = choose { askExtractor() }),
            if (!canLookHarder()) null
            else Row(getString(R.string.look_harder), "No video found here yet. Try what may bring it out", R.drawable.ic_search, onClick = choose(::lookHarder)),
            if (!tab.url.startsWith("http")) null
            else Row("This site does not work?", if (tab.isUnprotected) "Tracking protection is off here" else "Switch off what may break it, for this site only", R.drawable.ic_shield_off, onClick = choose(::helpWithSite)),
            Row("Home", "Where you search", R.drawable.ic_home, onClick = choose(::goHome)),
            // Also by holding Back, which nothing on the screen says.
            if ((tab.state?.size ?: 0) < 2) null else Row("Pages in this tab", "Go back several pages at once", R.drawable.ic_back, onClick = choose(::showWay)),
            textSize,
            Row("Settings", "Theme, playback, saving and text size", R.drawable.ic_settings, onClick = choose(settings::show)),
        ) else listOfNotNull(
            Updates.next?.let { Row("Update to Oriel ${it.name}", readableSize(it.toGet), R.drawable.ic_download, onClick = choose { showUpdate(it) }) },
            pages,
            bookmarks,
            Row("Downloads", "Files from websites", R.drawable.ic_download, onClick = choose(::openFiles)),
            Row("Clear history", icon = R.drawable.ic_delete, onClick = choose(history::chooseClear)),
            Row("Protection", "Ads, trackers, pop-ups and private tabs", R.drawable.ic_shield, onClick = choose { go(Screen.PROTECTION) }),
            Row("Your websites", "Change what is on the start screen", R.drawable.ic_globe, onClick = choose(::addSite)),
            Row("Settings", "Theme, playback, saving and text size", R.drawable.ic_settings, onClick = choose(settings::show)),
            if (Updates.isPossible && Updates.next == null) Row("Check for updates", "This is Oriel ${BuildConfig.VERSION_NAME}", R.drawable.ic_reload, onClick = choose(::checkForUpdate)) else null,
        )) }
        fill()
    }

    /** Among many tabs, typing a few letters is quicker than looking. */
    private fun findTab() {
        val sheet = Sheet(this, "Find a tab")
        val search = app.visor.databinding.SearchBinding.inflate(layoutInflater, FrameLayout(this), false)
        search.root.setBackgroundResource(R.drawable.field)
        search.text.setHint(R.string.find_tabs)
        fun fill() {
            val typed = search.text.text.toString().trim()
            fun fits(it: Tab) = typed.isEmpty() || it.name.contains(typed, true) || it.url.contains(typed, true)
            val open = Tabs.pages.filter(::fits)
            val closed = Tabs.closed.filter(::fits)
            search.empty.isVisible = typed.isNotEmpty()
            fun row(it: Tab, isClosed: Boolean) = Row(it.name, listOfNotNull("Private".takeIf { _ -> it.isPrivate }, it.host).joinToString(" · "), letter = Home.letters(Home.siteName(it.url)),
                isChosen = it === tab, onClick = { sheet.close(); if (isClosed) tabActions.reopen(it) else tabActions.open(it) })
            val rows = open.map { row(it, false) } + if (closed.isEmpty()) emptyList() else listOf(Row("Closed lately", kind = Row.Kind.HEADING)) + closed.map { row(it, true) }
            sheet.show(rows.ifEmpty { listOf(Row("Nothing with \"$typed\"", kind = Row.Kind.WELCOME)) })
        }
        search.text.doAfterTextChanged { fill() }
        search.empty.setOnClickListener { search.text.text.clear() }
        sheet.add(search.root)
        fill()
    }

    private fun showBookmarks() = Bookmarks.show(this, historyActions::open, ::openBeside, ::refresh)

    // Backup

    private fun chooseBackup() {
        val sheet = Sheet(this, "Back up and restore", "Bookmarks, history, websites, open tabs, watch later and settings, in one file. Nothing of private tabs or private videos is in it, and saved videos stay on this phone.")
        sheet.show(listOf(
            Row("Export", "Writes the file where you choose. Anyone who has it can read your history.", R.drawable.ic_share, onClick = {
                sheet.close()
                runCatching { saveBackup.launch(Backup.name()) }.onFailure { tell("This phone has no app to save a file with.") }
            }),
            Row("Import", "Adds what a file holds. Nothing here is removed.", R.drawable.ic_download, onClick = {
                sheet.close()
                // Some apps call such a file plain text or bytes, so any file can be picked, and a wrong one is said to be wrong.
                runCatching { pickBackup.launch(arrayOf("*/*")) }.onFailure { tell("This phone has no app to pick a file with.") }
            }),
        ))
    }

    private fun writeBackup(place: Uri) {
        Tabs.remember()
        val saved = Downloads.whole() ?: return tell("Your saved videos could not be read, so no backup was made. Try again.")
        val hidden = saved.filter { Downloads.video(it.request).isPrivate }.map { it.request.id }.toSet()
        val text = Backup.write(hidden)
        kotlin.concurrent.thread {
            val isDone = runCatching { contentResolver.openOutputStream(place, "wt")!!.use { it.write(text.toByteArray()) } }.isSuccess
            runOnUiThread { if (!isDestroyed) tell(if (isDone) "Backup saved" else "The file could not be written.") }
        }
    }

    private fun readBackup(place: Uri) {
        kotlin.concurrent.thread {
            val content = runCatching {
                contentResolver.openInputStream(place)!!.use { input ->
                    val bytes = java.io.ByteArrayOutputStream()
                    val part = ByteArray(65536)
                    while (true) {
                        val length = input.read(part)
                        if (length < 0) break
                        bytes.write(part, 0, length)
                        require(bytes.size() <= Backup.MOST)
                    }
                    bytes.toString("UTF-8")
                }
            }.getOrNull()?.let(Backup::read)
            runOnUiThread { if (!isDestroyed) content?.let(::offerRestore) ?: tell("This is not a backup of Oriel.") }
        }
    }

    private fun offerRestore(content: Backup.Content) {
        val made = if (content.made > 0) "Made on ${android.text.format.DateFormat.getMediumDateFormat(this).format(java.util.Date(content.made))}. " else ""
        val sheet = Sheet(this, "Restore this backup?", made + content.describe() + ". Nothing on this phone is removed. Your settings become those of the file.")
        sheet.show(listOf(Row("Restore", icon = R.drawable.ic_check, onClick = { sheet.close(); restore(content) })))
    }

    private fun restore(content: Backup.Content) {
        val theme = Memory.theme
        Backup.restore(content)
        content.tabs.filter { page -> Tabs.all.none { it.url == page.url && !it.isPrivate } }.forEach { page ->
            Tabs.all += Tab(page.url, page.title).apply { waiting = page.url }.also(::connect)
        }
        Tabs.remember()
        SiteIcons.gather()
        Downloads.followNetwork()
        Downloads.parallelChanged()
        Downloads.chargingChanged()
        Engine.applyRules()
        Engine.applyTextSize()
        tell("Restored")
        if (Memory.theme != theme) chooseTheme(Memory.theme) else refresh()
    }

    private fun chooseTextSize(done: () -> Unit = {}) {
        val sheet = Sheet(this, "Website text size", "Oriel's own text follows the size you chose in Android.").onClose(done)
        sheet.show(listOf(80, 90, 100, 110, 125, 150).map { size -> Row("$size%", if (size == 100) "Normal" else "", isChosen = size == Memory.textSize, onClick = { sheet.close(); Memory.textSize = size; Engine.applyTextSize() }) })
    }

    /** Says why there is no orange card, for whoever looks for it here. */
    private fun videoNote() = when {
        videosHere().isNotEmpty() -> ""
        Found.hasProtected(tab.number) -> "The video here is protected. It plays on the page and cannot be saved."
        Found.note(tab.number) == Found.Note.UNKNOWN -> "This page plays its video in its own way, which Oriel cannot read. It can be watched here and not be saved."
        else -> "No video found yet. Play it on the page for a moment."
    }

    /** Only where there may be a video that Oriel is allowed to take: not on pages with a note of their own, and not where it is protected. */
    private fun canLookHarder() = tab.url.startsWith("http") && Services.note(tab.host) == null && !tab.host.endsWith("youtube.com") && videosHere().isEmpty() && !Found.hasProtected(tab.number)

    private val isSearchingHarder get() = tab.harder?.site == Address.site(tab.url) && canLookHarder()

    /** Where yt-dlp may be asked: a page without a video so far, whose video is not protected. */
    private fun canAskExtractor() = !tab.isHome && tab.url.startsWith("http") && !Services.isProtected(tab.host) && !Found.hasProtected(tab.number) && videosHere().isEmpty()

    /** Where asking yt-dlp is the way to the video, so the button is there without being looked for. */
    private val isOffered get() = Services.isYouTubeVideo(tab.url) && canAskExtractor()

    // Asking yt-dlp

    private class Asking(val tab: Tab, val page: String, val job: Extractor.Job)
    private var asking: Asking? = null
    private val isAsking get() = asking?.let { it.tab === tab && it.page == tab.url } == true

    private fun stopAsking() {
        asking?.job?.stop()
        asking = null
        showFound(isMoving = true)
    }

    private fun askExtractor() {
        asking?.job?.stop()
        val asked = tab
        val page = asked.url
        val job = Extractor.ask(page, Found.session(asked.number, page), GeckoSession.getDefaultUserAgent(), Services.isYouTubeList(page)) { answer ->
            asking = null
            if (isDestroyed) return@ask
            // An answer for a page that was left meanwhile is nothing to show.
            if (asked.url == page) when (answer) {
                is Extractor.Answer.Film -> { asked.isFoundSmall = false; asked.harder = null; Found.offer(asked.number, page, answer.video) }
                is Extractor.Answer.Several -> if (asked === tab) showList(answer)
                // A newer yt-dlp often helps, except where the video is protected.
                is Extractor.Answer.Problem -> if (asked === tab) tell(answer.text, if ("protected" in answer.text) "" else "Update yt-dlp") { tell("Looking for a newer yt-dlp…"); Extractor.update { if (!isDestroyed) tell(it) } }
            }
            showFound(isMoving = true)
        }
        asking = Asking(asked, page, job)
        tell("Looking for the video. This can take up to a minute.")
        showFound(isMoving = true)
    }

    // Saving a whole list: yt-dlp is asked about one video after the other, and each is handed to the downloads.

    /** "Video 3 of 12" while a list is being saved, or null. */
    private var listProgress: String? = null
    private var listJob: Extractor.Job? = null

    private fun saveList(entries: List<Extractor.Entry>) {
        listJob?.stop()
        val isPrivate = tab.isPrivate
        askForNotifications()
        askAboutData(this, 0, isMany = true) { waitsForWifi ->
            var saving = 0
            fun end(words: String) {
                listProgress = null
                listJob = null
                showFound(isMoving = true)
                tell(words, if (saving > 0) "Show" else "", onAction = ::showSavedList)
            }
            fun next(index: Int) {
                if (isDestroyed) return
                val entry = entries.getOrNull(index) ?: return end("$saving of ${entries.size} videos are on your saved list.")
                listProgress = "Video ${index + 1} of ${entries.size}"
                showFound()
                listJob = Extractor.ask(entry.page, null, GeckoSession.getDefaultUserAgent()) { answer ->
                    val video = (answer as? Extractor.Answer.Film)?.video ?: return@ask next(index + 1)
                    Downloads.add(video.copy(title = video.title.ifBlank { entry.title }, isPrivate = isPrivate), Memory.downloadHeight, emptySet(), waitsForWifi) { message ->
                        // A full phone stays full for the rest of the list too.
                        if (message.startsWith("There is not enough free space")) return@add end(message)
                        if (message in IN_LIST) saving++
                        next(index + 1)
                    }
                }
            }
            next(0)
        }
    }

    private fun stopList() {
        listJob?.stop()
        listJob = null
        listProgress = null
        showFound(isMoving = true)
        tell("Stopped. What was saved so far stays.", "Show", onAction = ::showSavedList)
    }

    /** The videos of a playlist: each opens its page, where it can be got. */
    private fun showList(list: Extractor.Answer.Several) {
        val sheet = Sheet(this, list.title.ifBlank { "Playlist" }, "${list.entries.size} videos. Tap one to open it.")
        val all = Row("Save all ${list.entries.size}", "One after the other, in your quality for saving", R.drawable.ic_download, onClick = { sheet.close(); saveList(list.entries) })
        sheet.show(listOf(all) + list.entries.map { entry ->
            Row(entry.title.ifBlank { entry.page }, if (entry.duration > 0) readableLength(entry.duration) else "", R.drawable.ic_film, onClick = { sheet.close(); load(tab, entry.page) })
        })
    }

    /** Says why the page's video cannot be taken, and offers to look harder where that may help. */
    private fun explainNote() {
        val asked = tab
        asked.isNoteRead = true
        if (!canLookHarder()) tell(videoNote()) else {
            val sheet = Sheet(this, "No video to take yet", videoNote())
            // Weaker protection is said before the tap, not after it.
            val how = if (searchOf(asked).unprotectsNext(canUnprotect(asked))) "First tries without tracking protection on ${Address.site(asked.url)}" else "Tries what may bring it out, on this website only"
            sheet.show(listOf(Row(getString(R.string.look_harder), how, R.drawable.ic_search, onClick = { sheet.close(); if (asked === tab) lookHarder(isTold = true) })))
        }
        showFound(isMoving = true)
    }

    /** One more try each time it is tapped. When nothing is left, what was changed goes back. */
    private fun lookHarder(isTold: Boolean = false) {
        val asked = tab
        val search = searchOf(asked).also { asked.harder = it }
        val canUnprotect = canUnprotect(asked)
        if (!isTold && search.unprotectsNext(canUnprotect)) return explainNote()
        when (search.next(canUnprotect, asked.isDesktop, Found.player(asked.number)?.takeIf { it != asked.url }, canAskExtractor())) {
            LookHarder.Step.PROTECTION -> { switchTracking(asked); tell("Tracking protection is off for this website. Now play the video.", "Turn on") { if (asked.isUnprotected) switchTracking(asked) } }
            LookHarder.Step.DESKTOP -> { asked.chooseDesktop(true); tell("Trying the page as on a computer. Now play the video on it.") }
            // The player is told which page it comes from, as it would be inside that page.
            LookHarder.Step.PLAYER -> { asked.session.load(GeckoSession.Loader().uri(Found.player(asked.number)!!).referrer(asked.url)); tell("The page's player is opening on its own. Play the video in it.") }
            LookHarder.Step.EXTRACTOR -> askExtractor()
            LookHarder.Step.NONE -> {
                asked.harder = null
                if (LookHarder.Step.PROTECTION in search.tried && asked.isUnprotected) switchTracking(asked)
                if (LookHarder.Step.DESKTOP in search.tried && asked.isDesktop) asked.chooseDesktop(false)
                tell("Nothing more to try here. This video can only be watched on the page.")
            }
        }
        showFound(isMoving = true)
    }

    private fun searchOf(of: Tab) = Address.site(of.url).let { site -> of.harder?.takeIf { it.site == site } ?: LookHarder(site) }

    private fun canUnprotect(of: Tab) = Memory.has(Memory.Rule.FOLLOWING) && of.tracking != null && !of.isUnprotected

    private fun switchDesktop() {
        tab.chooseDesktop(!tab.isDesktop)
        tell("Desktop site is ${if (tab.isDesktop) "on" else "off"} for ${Address.site(tab.url)}")
    }

    private fun helpWithSite() {
        val asked = tab
        SiteHelp.show(this, asked.host,
            isUnprotected = asked.isUnprotected.takeIf { Memory.has(Memory.Rule.FOLLOWING) && asked.tracking != null },
            isAllowed = asked.isAdsAllowed.takeIf { Engine.shield == Engine.Shield.ON },
            switchTracking = { switchTracking(asked) }, switchAds = ::allowAds)
    }

    /** For this one website. In a private tab, the choice goes when Oriel closes. */
    private fun switchTracking(asked: Tab) {
        val entry = asked.tracking ?: return
        val isOff = !asked.isUnprotected
        Engine.runtime.storageController.setPermission(entry,
            if (isOff) GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW else GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY)
        asked.isUnprotected = isOff
        asked.prepare(asked.url)
        asked.session.reload()
        tell(if (isOff) "Tracking protection is off for ${asked.host}" else "${asked.host} is protected again")
    }

    /** The bar of what is only heard stands above the places to go, and makes way for the keyboard. */
    private fun showListening() {
        val isShown = Listening.item != null && view.bar.isVisible && !isTyping && !isFinding
        if (isShown) Listening.show(view.listening)
        if (view.listening.root.isVisible == isShown) return
        view.listening.root.isVisible = isShown
        if (isShown) view.listening.root.appear(24f)
    }

    private fun qualityName(height: Int) = if (height == ORIGINAL) "Original" else "Up to ${height}p"

    private fun chooseQuality(done: () -> Unit = {}) {
        val sheet = Sheet(this, "Quality for saving", "Used when you tap Save. Original keeps the full picture and sound. The others save space and data.").onClose(done)
        sheet.show(listOf(ORIGINAL, 1080, 720, 480).map { height ->
            Row(qualityName(height), isChosen = height == Memory.downloadHeight, onClick = { Memory.downloadHeight = height; sheet.close() })
        })
    }

    private fun clearEverything() {
        notices.leave()
        Memory.clear()
        PlayerActivity.last = null
        Listening.stop(keepsPlace = false)
        Downloads.whole()?.let { list -> Pictures.clearAllBut(list.map { it.request.id }) }
        Tabs.all.toList().forEach(::close)
        Tabs.closed.clear()
        Engine.runtime.storageController.clearData(StorageController.ClearFlags.ALL).accept({ tell("Everything is cleared") }, { tell("Some of it could not be cleared") })
    }

    // Updates

    private var updateSheet: UpdateSheet? = null

    /** Asks on the start screen, never over a page or while someone types. "Later" means tomorrow. */
    private fun offerUpdate() {
        val version = Updates.next ?: return
        // Before onResume, or behind another app, nobody would see it.
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        val isOpen = updateSheet?.isOpen == true
        // Back from Android's settings. Android may have closed Oriel on the way, so the wish is kept on the phone.
        if (Memory.waitingUpdate == version.code) {
            Memory.waitingUpdate = 0
            if (isOpen) updateSheet?.refresh() else showUpdate(version)
            if (packageManager.canRequestPackageInstalls()) Updates.install()
        } else if (!isOpen && screen == Screen.WEB && tab.isHome && !isTyping && System.currentTimeMillis() > Memory.askAboutUpdateAt) showUpdate(version)
    }

    private fun showUpdate(version: Updates.Version) { updateSheet = updateSheet(version).show() }

    private fun updateSheet(version: Updates.Version?) = UpdateSheet(this, version, ::installUpdate) { if (!isChangingConfigurations) Memory.askAboutUpdateAt = System.currentTimeMillis() + 24 * 60 * 60 * 1000L }

    private fun installUpdate(version: Updates.Version) {
        if (packageManager.canRequestPackageInstalls()) return Updates.install()
        Memory.waitingUpdate = version.code
        runCatching { startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))) }
    }

    /** The sheet is there at once and says what is going on, however long the answer takes. */
    private fun checkForUpdate() {
        notices.leave()
        val sheet = updateSheet(null)
        updateSheet = sheet
        fun look() {
            val since = SystemClock.uptimeMillis()
            Updates.check(isAsking = true) { worked ->
                // Long enough to be read, so that a quick answer does not only flash by.
                view.root.postDelayed({
                    if (isDestroyed || !sheet.isOpen) return@postDelayed
                    val version = Updates.next
                    if (!worked) sheet.failed { sheet.look(); look() } else if (version == null) sheet.upToDate() else sheet.found(version)
                }, (since + 700 - SystemClock.uptimeMillis()).coerceAtLeast(0))
            }
        }
        sheet.show()
        look()
    }

    // Privacy

    /** The empty start screen changes at once. Pages that are open stay as they are. */
    private fun switchPrivate(isOn: Boolean) {
        if (tab.isHome && tab.isPrivate != isOn) { val old = tab; show(homeTab(isOn)); close(old) }
        tell(if (isOn) "New tabs are private now. They keep no history, cookies or sign-ins." else "New tabs keep your history and sign-ins again.")
    }

    /** Switching the lock on or off takes the fingerprint or the screen lock, or it would protect nothing. */
    private fun switchLock(on: Boolean) {
        // The switch stays where it was until Android has answered.
        refresh()
        fun set() {
            Memory.locksPrivate = on
            PrivateLock.lock()
            refresh()
            tell(if (on) "Private videos are locked now" else "Private videos are no longer locked")
        }
        if (!PrivateLock.canAsk(this)) return if (on) tell("Set a screen lock on your phone first.", "Settings") { runCatching { startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) } } else set()
        PrivateLock.ask(this, if (on) getString(R.string.rule_lock) else "Stop locking private videos") { isOwner -> if (isOwner && !isDestroyed) set() }
    }

    private fun showAccess() {
        val sheet = Sheet(this, "What Oriel can see", Privacy.closed())
        sheet.show(listOfNotNull(
            Row("Internet", "To open websites and save videos", R.drawable.ic_globe),
            Row("Your videos", when (PhoneVideos.access(this)) { PhoneVideos.Access.NONE -> "No. Oriel asks only when you tap Show my videos."; PhoneVideos.Access.SOME -> "Only the ones you picked, to play them"; PhoneVideos.Access.ALL -> "Yes, to list and play them. Websites cannot see them." }, R.drawable.ic_film),
            if (Build.VERSION.SDK_INT < 37) null else Row("Devices at home",
                if (checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED) "Yes, for addresses like your router's that you open" else "No. Oriel asks when you open an address at home.", R.drawable.ic_globe),
            Row("Notifications", "Only to show how saving goes, and new versions of Oriel", R.drawable.ic_download),
            Row("Its own updates", "Android checks that each one comes from the same maker", R.drawable.ic_reload),
            if (!Memory.locksPrivate) null else Row("Fingerprint or screen lock", "Only to unlock private videos. Android tells Oriel yes or no.", R.drawable.ic_fingerprint),
            Row("Check it in Android's settings", icon = R.drawable.ic_settings, onClick = { sheet.close(); showAppSettings() }),
        ))
    }

    private fun showBlockerSettings() {
        val page = Engine.blocker?.metaData?.optionsPageUrl?.ifEmpty { null } ?: return tell("The ad blocker is not ready yet.")
        // uBlock's own page. It is no website, so nothing of it is ever kept, private tabs or not.
        val there = Tabs.all.firstOrNull { it.isHome && !it.isPrivate } ?: newTab(false)
        blockerSettings = there to tab
        load(there, page)
    }

    /** The tab with uBlock's settings, and the one that they were opened from. */
    private var blockerSettings: Pair<Tab, Tab>? = null
    private val isOnBlockerSettings get() = blockerSettings?.first === tab && tab.url.startsWith("moz-extension:")

    /** Back to the protection screen, as if the settings had been a part of it. */
    private fun leaveBlockerSettings() {
        val (there, from) = blockerSettings ?: return
        blockerSettings = null
        show(from.takeIf { it !== there && it in Tabs.all } ?: homeTab(from.isPrivate))
        close(there)
        go(Screen.PROTECTION)
    }

    // Ad blocking

    private fun connectBlocker() {
        val blocker = Engine.blocker ?: return
        blocker.setTabDelegate(object : WebExtension.TabDelegate {
            override fun onNewTab(extension: WebExtension, details: WebExtension.CreateTabDetails): GeckoResult<GeckoSession> {
                val opened = newTab(false).apply { url = details.url.orEmpty().ifEmpty { "about:blank" }; title = "uBlock Origin" }
                showWhenOpen(opened)
                return GeckoResult.fromValue(opened.session)
            }
        })
        blocker.setActionDelegate(object : WebExtension.ActionDelegate {
            override fun onBrowserAction(extension: WebExtension, session: GeckoSession?, action: WebExtension.Action) { defaultBlocker = action }
            override fun onTogglePopup(extension: WebExtension, action: WebExtension.Action) = blockerPanel()
            override fun onOpenPopup(extension: WebExtension, action: WebExtension.Action) = blockerPanel()
        })
    }

    private var defaultBlocker: WebExtension.Action? = null

    private fun offerReload() { if (!tab.isHome) tell("Reload the page to see the change", "Reload") { go(Screen.WEB); tab.session.reload() } }

    /** uBlock Origin puts "(off)" after its name for a page on which the user has switched it off. */
    private val Tab.isAdsAllowed get() = blocker?.title?.endsWith("(off)") == true

    /** Waits, while uBlock's own panel is open, for the switch to be turned. */
    private var onBlockerSwitched: () -> Unit = {}

    private fun allowAds() {
        val fallback = defaultBlocker
        val action = if (fallback == null) tab.blocker else tab.blocker?.withDefault(fallback) ?: fallback
        if (action == null) tell("Open the page again, then try once more.") else action.click()
    }

    /** uBlock Origin's own panel: what it blocked, and a switch for this website. */
    private fun blockerPanel(): GeckoResult<GeckoSession> {
        val session = GeckoSession()
        val panel = GeckoView(this)
        val asked = tab
        val wasAllowed = asked.isAdsAllowed
        val sheet = Sheet(this, "${if (wasAllowed) "Block" else "Allow"} ads on ${asked.host}", "Tap the large button to switch blocking ${if (wasAllowed) "on" else "off"} for this website. The page then reloads by itself.")
        session.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onCloseRequest(session: GeckoSession) = sheet.close()
        }
        session.open(Engine.runtime)
        panel.setSession(session)
        onBlockerSwitched = {
            if (asked === tab && asked.isAdsAllowed != wasAllowed) {
                sheet.close()
                asked.prepare(asked.url)
                asked.session.reload()
                tell(if (wasAllowed) "Ads are blocked on ${asked.host} again" else "Ads are allowed on ${asked.host}")
            }
        }
        sheet.onClose { onBlockerSwitched = {}; panel.releaseSession(); session.close() }.show(panel, resources.displayMetrics.heightPixels / 2)
        return GeckoResult.fromValue(session)
    }
}
