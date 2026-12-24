package app.visor

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.util.Base64
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import app.visor.databinding.AddSiteBinding
import app.visor.databinding.BrowserBinding
import org.json.JSONObject
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.MediaSession
import org.mozilla.geckoview.OrientationController
import org.mozilla.geckoview.StorageController
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebRequestError
import org.mozilla.geckoview.WebResponse

class BrowserActivity : ComponentActivity() {
    /** [WEB] is a page, or the start screen for a tab without one. */
    private enum class Screen { WEB, SAVED, PROTECTION }

    private companion object { var screen = Screen.WEB }

    private lateinit var view: BrowserBinding
    private lateinit var home: Home
    private lateinit var saved: Saved
    private lateinit var protection: Protection
    private lateinit var suggestions: Rows
    private lateinit var prompts: Prompts
    private val hideMessage = Runnable { view.message.isVisible = false }
    private var isFullScreen = false
    private var isKeyboardOpen = false
    /** Websites whose new windows the user has allowed, until the app closes. */
    private val allowedWindows = mutableSetOf<String>()
    private val tab get() = Tabs.current
    private val isTyping get() = view.address.hasFocus()

    // Starting and closing

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        view = BrowserBinding.inflate(layoutInflater)
        setContentView(view.root)
        view.root.keepClearOfBars { isOpen -> isKeyboardOpen = isOpen; layBar() }
        prompts = Prompts(this)
        home = Home(view.home, ::openInNewTab, ::addSite)
        saved = Saved(view.saved, this) { tell(it) }
        protection = Protection(view.protection, ::offerReload, ::allowAds, ::confirmClear, ::switchPrivate, ::showBlockerSettings, ::showAccess)
        suggestions = view.suggestions.showRows(fromBottom = true)
        connectButtons()
        placeBar()
        view.page.coverUntilFirstPaint(getColor(R.color.background))

        Engine.start(this)
        Engine.onChange = { Tabs.all.forEach(::connectAddons); connectBlocker(); refresh() }
        Found.onChange = { number -> if (number == tab.number) showFound(isMoving = true) }
        Engine.runtime.orientationController.setDelegate(object : OrientationController.OrientationDelegate {
            override fun onOrientationLock(orientation: Int): GeckoResult<AllowOrDeny> { requestedOrientation = orientation; return GeckoResult.allow() }
            override fun onOrientationUnlock() { requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
        })

        val isNew = Tabs.all.isEmpty()
        if (isNew) {
            Memory.openTabs.forEach { visit -> Tabs.all += Tab(visit.url, visit.title, false).apply { waiting = visit.url } }
            Tabs.all += Tab()
        }
        Tabs.all.forEach(::connect)
        connectBlocker()
        show(if (isNew) Tabs.all.last() else tab)
        openLink(intent)
        Downloads.continueUnfinished()
        Updates.onChange = { updateSheet?.refresh(); offerUpdate() }
        onBackPressedDispatcher.addCallback(this) { goBack() }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); openLink(intent) }

    /** Links from other apps, and web addresses shared to Visor. The notifications open the saved videos. */
    private fun openLink(intent: Intent) {
        if (intent.action == SHOW_SAVED) { intent.action = Intent.ACTION_MAIN; return go(Screen.SAVED) }
        val text = if (intent.action == Intent.ACTION_SEND) intent.getStringExtra(Intent.EXTRA_TEXT) else intent.dataString
        val link = Regex("""https?://\S+""").find(text.orEmpty())?.value ?: return
        intent.action = Intent.ACTION_MAIN
        load(homeTab(Memory.has(Memory.Rule.PRIVATE)), link)
    }

    override fun onStart() { super.onStart(); if (!tab.isHome) tab.session.setActive(true); go(screen) }
    override fun onResume() { super.onResume(); Updates.check(); offerUpdate() }
    override fun onStop() { super.onStop(); saved.stop(); Tabs.remember(); tab.session.setActive(false) }
    override fun onDestroy() { super.onDestroy(); view.page.releaseSession() }

    override fun onConfigurationChanged(config: Configuration) { super.onConfigurationChanged(config); placeBar(); refresh() }

    private fun go(next: Screen) {
        screen = next
        if (next == Screen.SAVED) saved.start() else saved.stop()
        refresh()
    }

    // Buttons

    private fun connectButtons() = view.run {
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
        this.home.status.setOnClickListener { go(Screen.PROTECTION) }
        this.home.visor.setOnClickListener { continueFilm() }
        this.home.visor.setOnLongClickListener { forgetFilm() }
        foundPlay.setOnClickListener { videosHere().firstOrNull()?.let(::play) }
        foundSave.setOnClickListener { videosHere().firstOrNull()?.let(::save) }
        foundOptions.setOnClickListener { showOptions() }
        foundHide.setOnClickListener { tab.isFoundSmall = true; showFound(isMoving = true) }
        foundSmall.setOnClickListener { if (isLow) showOptions() else { tab.isFoundSmall = false; tab.scrolled = -1; showFound(isMoving = true) } }
        navHome.setOnClickListener { goHome() }
        listOf(tabs, navTabs).forEach { it.setOnClickListener { showTabs() } }
        navSaved.setOnClickListener { go(Screen.SAVED) }
        listOf(menu, navMore).forEach { it.setOnClickListener { showMenu() } }
        // The lists end above the bar, but pass behind it while they move.
        bar.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            val space = bottom - top + (24 * resources.displayMetrics.density).toInt()
            listOf(this.home.root, saved, protection.root, suggestions).forEach { list -> if (list.paddingBottom != space) list.post { list.updatePadding(bottom = space) } }
        }
    }

    /** On a wide screen the bar stays as wide as two thumbs reach. */
    private fun placeBar() = view.stack.updateLayoutParams<FrameLayout.LayoutParams> {
        gravity = android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL
        width = if (resources.configuration.screenWidthDp > 576) (576 * resources.displayMetrics.density).toInt() else FrameLayout.LayoutParams.MATCH_PARENT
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
        go(Regex("""https?://\S+""").find(text)?.value ?: text.take(500))
    }

    private fun goHome(isPrivate: Boolean = tab.isPrivate) { screen = Screen.WEB; saved.stop(); show(homeTab(isPrivate)); offerUpdate() }

    private fun goBack() {
        when {
            isTyping -> stopTyping()
            isFullScreen -> tab.session.exitFullScreen()
            screen != Screen.WEB -> go(Screen.WEB)
            tab.canGoBack -> tab.session.goBack()
            tab.isHome && (!tab.isPrivate || Memory.has(Memory.Rule.PRIVATE)) -> moveTaskToBack(true)
            // From a page to its start screen, and from the private start screen to the usual one.
            else -> { val old = tab; show(homeTab(old.isPrivate && !old.isHome)); close(old) }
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
        tab.url = url
        tab.title = ""
        tab.waiting = url
        tab.progress = 5
        screen = Screen.WEB
        saved.stop()
        show(tab)
    }

    private fun openInNewTab(url: String) = load(homeTab(tab.isPrivate), url)

    private fun newTab(isPrivate: Boolean) = Tab(isPrivate = isPrivate).also { Tabs.all += it; connect(it) }

    private fun homeTab(isPrivate: Boolean) = Tabs.all.firstOrNull { it.isHome && it.isPrivate == isPrivate } ?: newTab(isPrivate)

    private fun show(next: Tab) {
        if (Tabs.all.any { it === next } && view.page.session !== next.session) {
            view.page.releaseSession()?.let { it.setActive(false); Engine.runtime.webExtensionController.setTabActive(it, false) }
            Tabs.current = next
            if (!next.session.isOpen) next.session.open(Engine.runtime)
            view.page.setSession(next.session)
            next.session.setActive(true)
            Engine.runtime.webExtensionController.setTabActive(next.session, true)
            // The list of open apps shows a picture of each. A private page stays out of it.
            if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(!next.isPrivate)
        }
        if (!next.session.isOpen) next.session.open(Engine.runtime)
        next.waiting?.let { next.session.loadUri(it) }
        next.waiting = null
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
        if (old === tab) show(Tabs.all.getOrNull(index - 1) ?: Tabs.all.firstOrNull() ?: newTab(Memory.has(Memory.Rule.PRIVATE)))
        old.session.close()
        if (old.isPrivate && Tabs.all.none { it.isPrivate }) Network.forgetCookies()
        Tabs.remember()
        refresh()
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
                tab.url = url
                refresh()
            }

            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) { tab.canGoBack = canGoBack }
            override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) { tab.canGoForward = canGoForward }

            override fun onLoadRequest(session: GeckoSession, request: GeckoSession.NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny> = when (Uri.parse(request.uri).scheme) {
                "http", "https", "about", "data", "blob", "moz-extension", "javascript" -> GeckoResult.allow()
                "mailto", "tel" -> { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(request.uri))) }; GeckoResult.deny() }
                else -> { tell("This page tried to open another app. Visor stayed here."); GeckoResult.deny() }
            }

            override fun onNewSession(session: GeckoSession, url: String): GeckoResult<GeckoSession>? = openWindow(tab, url)
            override fun onLoadError(session: GeckoSession, url: String?, error: WebRequestError): GeckoResult<String>? = explain(tab, url.orEmpty(), error)
        }
        tab.session.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) { tab.progress = 5; tab.isFoundSmall = false; tab.scrolled = -1; refresh() }
            override fun onProgressChange(session: GeckoSession, progress: Int) { tab.progress = progress; refresh() }
            override fun onPageStop(session: GeckoSession, success: Boolean) {
                tab.progress = 100
                if (success && !tab.isPrivate) Memory.visited(tab.url, tab.title)
                refresh()
            }
            override fun onSecurityChange(session: GeckoSession, info: GeckoSession.ProgressDelegate.SecurityInformation) { tab.isSecure = info.isSecure; refresh() }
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
            override fun onTitleChange(session: GeckoSession, title: String?) { tab.title = title.orEmpty(); refresh() }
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
                    refresh()
                    return null
                }
            }, "tab")
        }
        Engine.blocker?.let { blocker ->
            addons.setActionDelegate(blocker, object : WebExtension.ActionDelegate {
                override fun onBrowserAction(extension: WebExtension, session: GeckoSession?, action: WebExtension.Action) { tab.blocker = action; refresh() }
                override fun onTogglePopup(extension: WebExtension, action: WebExtension.Action) = blockerPanel()
                override fun onOpenPopup(extension: WebExtension, action: WebExtension.Action) = blockerPanel()
            })
        }
    }

    /** Memory ran out or the page failed. Its address is kept and opens again when the tab is shown. */
    private fun revive(old: Tab, reason: String?) {
        old.waiting = old.url.ifEmpty { null }
        old.progress = 100
        if (old !== tab) return
        if (reason == null) show(old) else tell(reason, "Reload") { show(old) }
    }

    /** New windows on the same website open as a tab. Windows to other websites are mostly advertising, so those ask first. */
    private fun openWindow(from: Tab, url: String): GeckoResult<GeckoSession>? {
        val site = Network.site(from.host)
        val isAllowed = !Memory.has(Memory.Rule.POPUPS)
        val target = Uri.parse(url).host.orEmpty()
        val isSignIn = target in listOf("accounts.google.com", "appleid.apple.com", "www.facebook.com", "login.microsoftonline.com", "github.com")
        if (isAllowed || site in allowedWindows || isSignIn || target.isNotEmpty() && Network.site(target) == site) {
            val opened = newTab(from.isPrivate).apply { this.url = url.takeIf { it.startsWith("http") } ?: from.url }
            showWhenOpen(opened)
            return GeckoResult.fromValue(opened.session)
        }
        if (target.isNotEmpty()) tell("Stopped a new window to ${target.removePrefix("www.")}", "Open") { openInNewTab(url) }
        else tell("Stopped a new window", "Allow here") { allowedWindows += site; tell("New windows are allowed on ${from.host}. Tap the link again.") }
        return null
    }

    private fun explain(tab: Tab, url: String, error: WebRequestError): GeckoResult<String>? {
        tab.progress = 100
        if (url == tab.guessed && (error.category == WebRequestError.ERROR_CATEGORY_NETWORK || error.code == WebRequestError.ERROR_SECURITY_SSL) && error.code != WebRequestError.ERROR_OFFLINE) {
            tab.guessed = null
            view.root.post { load(tab, "http://" + url.removePrefix("https://")) }
            return null
        }
        val host = Uri.parse(url).host.orEmpty().removePrefix("www.").replace(Regex("[^A-Za-z0-9.:-]"), "")
        val (title, detail) = when {
            error.code == WebRequestError.ERROR_OFFLINE -> "You are offline" to "Check your connection, then reload. Your saved videos still play."
            error.code == WebRequestError.ERROR_UNKNOWN_HOST -> "$host was not found" to "Check the address for a typing mistake. Your internet provider may also block this website."
            error.category == WebRequestError.ERROR_CATEGORY_SAFEBROWSING -> "$host is reported as dangerous" to "This website may try to steal passwords or install harmful software."
            error.category == WebRequestError.ERROR_CATEGORY_SECURITY -> "The connection to $host is not safe" to "Its security certificate is wrong or out of date, so someone could read what you send."
            else -> "$host did not answer" to "The website may be down or very busy. Reload to try again."
        }
        val isLight = resources.getBoolean(R.bool.is_light)
        val (ground, ink, soft) = if (isLight) Triple("#e6f4fc", "#0b1538", "#3d4d7a") else Triple("#0b1538", "#ffffff", "#bccaee")
        val page = """<!doctype html><html lang="en"><meta name="viewport" content="width=device-width"><title>$title</title>
            <body style="margin:0;min-height:90vh;display:grid;place-content:center;padding:28px;background:$ground;color:$ink;font:17px/1.5 sans-serif">
            <h1 style="font-size:24px;line-height:1.25;margin:0 0 8px">$title</h1><p style="margin:0;color:$soft;max-width:36ch">$detail</p>"""
        return GeckoResult.fromValue("data:text/html;charset=utf-8;base64," + Base64.encodeToString(page.toByteArray(), Base64.NO_WRAP))
    }

    private fun setFullScreen(on: Boolean) {
        isFullScreen = on
        showBars(!on)
        if (!on) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        refresh()
    }

    // What the screen shows

    private fun refresh() {
        if (view.page.session == null) return
        val isWeb = screen == Screen.WEB
        view.page.isInvisible = !isWeb || tab.isHome
        view.home.root.isVisible = isWeb && tab.isHome
        view.saved.isVisible = screen == Screen.SAVED
        view.protection.root.isVisible = screen == Screen.PROTECTION
        view.suggestions.isVisible = isTyping
        val blocked = tab.blocker?.badgeText.orEmpty()
        if (view.home.root.isVisible) fillHome()
        if (screen == Screen.PROTECTION) protection.show(Engine.shield, tab.host, blocked)

        val isLoading = tab.progress < 100 && !tab.isHome
        view.progress.isInvisible = !isLoading || !isWeb || isFullScreen
        view.progress.progress = tab.progress
        view.host.text = tab.host
        view.host.setCompoundDrawablesRelativeWithIntrinsicBounds(if (!tab.isSecure) R.drawable.ic_globe_small else if (tab.isPrivate) R.drawable.ic_private_small else R.drawable.ic_secure_small, 0, 0, 0)
        view.place.contentDescription = "Address: ${tab.host}" + (if (tab.isSecure) ", secure" else "") + if (tab.isPrivate) ", private tab" else ""
        val isOn = Engine.shield == Engine.Shield.ON
        view.shield.text = if (isOn) blocked else ""
        view.shield.setCompoundDrawablesRelativeWithIntrinsicBounds(if (isOn) R.drawable.ic_shield else R.drawable.ic_shield_off, 0, 0, 0)
        view.shield.contentDescription = if (!isOn) "Protection is off" else if (blocked.isEmpty()) "Protection" else "Protection, $blocked blocked"
        view.tabs.contentDescription = "Tabs, ${Tabs.all.size} open"
        view.navTabs.contentDescription = view.tabs.contentDescription
        layBar()
    }

    /** The bar at the bottom changes with what is above it: search and places to go, or the address of a page and its video. */
    private fun layBar() {
        if (view.page.session == null) return
        val isPage = screen == Screen.WEB && !tab.isHome
        val hasBar = !isFullScreen && (isTyping || !isKeyboardOpen)
        view.bar.isVisible = hasBar
        view.pageRow.isVisible = isPage && !isTyping
        view.field.isVisible = isTyping || screen == Screen.WEB && tab.isHome
        view.nav.isVisible = !isPage && !isTyping
        if (isPage && !isTyping) view.stack.background = null else view.stack.setBackgroundResource(R.drawable.fade)
        view.navHome.mark(screen == Screen.WEB)
        view.navSaved.mark(screen == Screen.SAVED)
        view.navTabs.mark(false)
        view.navMore.mark(false)
        view.nav.updatePadding(top = if (view.field.isVisible) 0 else (10 * resources.displayMetrics.density).toInt())
        val room = if (hasBar) resources.getDimensionPixelSize(R.dimen.page_bar) else 0
        if ((view.page.layoutParams as FrameLayout.LayoutParams).bottomMargin != room) view.page.updateLayoutParams<FrameLayout.LayoutParams> { bottomMargin = room }
        showFieldButton()
        showFound()
    }

    private fun View.mark(isHere: Boolean) { isActivated = isHere; isSelected = isHere }

    private fun showFieldButton() {
        val hasText = isTyping && view.address.text.isNotEmpty()
        view.paste.isVisible = !hasText
        view.clear.isVisible = hasText
    }

    private fun videosHere() = if (tab.isHome || Services.note(tab.host) != null) emptyList() else Found.of(tab.number).map { it.copy(title = tab.name, page = tab.url) }

    /** With the phone sideways there is no room for the whole panel. */
    private val isLow get() = resources.configuration.screenHeightDp < 480

    /** The orange panel around the address: a video is ready, and one tap plays or saves it. */
    private fun showFound(isMoving: Boolean = false) = view.run {
        val videos = if (screen == Screen.WEB && !isTyping && bar.isVisible) videosHere() else emptyList()
        val isSmall = videos.isNotEmpty() && (tab.isFoundSmall || isLow)
        val isLarge = videos.isNotEmpty() && !isSmall
        val title = if (videos.size > 1) "${videos.size} videos ready" else "Video ready"
        if (isMoving && (found.isVisible != isLarge || foundSmall.isVisible != isSmall)) TransitionManager.beginDelayedTransition(stack, AutoTransition().setDuration(200))
        found.isVisible = isLarge
        foundSmall.isVisible = isSmall
        foundSmall.text = title
        videos.firstOrNull()?.let { first ->
            if (foundTitle.text != title) foundTitle.text = title
            foundDetail.text = first.describe()
            foundSave.isVisible = !first.live
        }
        val space = if (isLarge) (10 * resources.displayMetrics.density).toInt() else 0
        bar.setPadding(space, space, space, space)
        bar.setBackgroundResource(if (isLarge) R.drawable.found else R.drawable.bar)
        if (isLarge) pageRow.setBackgroundResource(R.drawable.row_page) else pageRow.background = null
    }

    private fun fillHome() {
        val film = Memory.last
        if (tab.isPrivate) home.showPrivate(Memory.sites) else home.show(film, film?.let { Pictures.of(it.key) }, Memory.sites, Memory.visits.distinctBy { Uri.parse(it.url).host }.take(5))
        home.showShield(Engine.shield)
    }

    /** Goes on where the film stopped: from the phone, from the link that is still known, or on its page. */
    private fun continueFilm() {
        val film = Memory.last.takeIf { !tab.isPrivate } ?: return startTyping()
        val download = if (film.isSaved) Downloads.find(film.key) else null
        val known = PlayerActivity.last?.takeIf { it.key == film.key }
        when {
            download != null -> saved.play(download)
            known != null -> PlayerActivity.open(this, known)
            film.isSaved -> { Memory.last = null; refresh() }
            else -> { openInNewTab(film.key); tell("Opening its page. Play appears as soon as the video is ready.") }
        }
    }

    private fun forgetFilm(): Boolean {
        val film = Memory.last.takeIf { !tab.isPrivate } ?: return false
        val sheet = Sheet(this, film.title)
        sheet.show(listOf(Row("Remove from the start screen", icon = R.drawable.ic_close, onClick = { sheet.close(); if (!film.isSaved) Pictures.forget(film.key); Memory.last = null; refresh() })))
        return true
    }

    /** Adds a website to the start screen, and removes the ones that are there. */
    private fun addSite() {
        val sheet = Sheet(this, "Your websites", "They stay on the start screen, one tap away.")
        val field = AddSiteBinding.inflate(layoutInflater)
        fun fill() { sheet.show(Memory.sites.map { site -> Row(site.title, site.url.substringAfter("://").removePrefix("www.").trimEnd('/'), R.drawable.ic_globe, action = R.drawable.ic_close, actionLabel = "Remove ${site.title}", onAction = { keepSites(Memory.sites - site); fill() }) }) }
        fun add() {
            val address = Address.read(field.address.text.toString())
            if (!address.isGuess && !field.address.text.trim().startsWith("http", true)) return sheet.setNote("Type an address, such as archive.org.")
            keepSites(Memory.sites.filter { it.url != address.url } + Memory.Visit(address.url, Home.siteName(address.url)))
            field.address.text.clear()
            fill()
        }
        field.add.setOnClickListener { add() }
        field.address.setOnEditorActionListener { _, _, _ -> add(); true }
        sheet.add(field.root)
        fill()
    }

    private fun keepSites(sites: List<Memory.Visit>) { Memory.sites = sites; refresh() }

    private fun suggest(text: String) {
        val typed = text.trim()
        val isUntouched = typed == tab.url
        val matches = Memory.visits.filter { isUntouched || typed.isEmpty() || it.url.contains(typed, true) || it.title.contains(typed, true) }.take(8)
        suggestions.submitList(buildList {
            if (typed.isNotEmpty() && !isUntouched) add(Row(typed, "Open or search", R.drawable.ic_search, onClick = { go(typed) }))
            matches.forEach { add(Row(it.title, it.url.substringAfter("://").removePrefix("www."), R.drawable.ic_clock, onClick = { go(it.url) })) }
        })
    }

    private fun tell(text: String, action: String = "", onAction: () -> Unit = {}) {
        view.root.removeCallbacks(hideMessage)
        view.messageText.text = text
        view.messageAction.text = action
        view.messageAction.isVisible = action.isNotEmpty()
        view.messageAction.setOnClickListener { hideMessage.run(); onAction() }
        view.message.isVisible = true
        view.root.postDelayed(hideMessage, if (action.isEmpty()) 5000 else 8000)
    }

    // Videos

    private fun showOptions() { videosHere().ifEmpty { null }?.let { Options(this, it, ::play, ::save).show() } }

    private fun play(video: Video) = play(video, Wish())
    private fun play(video: Video, wish: Wish) {
        // Otherwise the page would start playing again on the way back.
        tab.media?.pause()
        PlayerActivity.open(this, PlayerActivity.Item(video, null, wish, tab.isPrivate))
    }

    private fun save(video: Video) = save(video, Wish())
    private fun save(video: Video, wish: Wish) {
        askForNotifications()
        tell("Getting ready to save")
        Downloads.add(video, wish.heightForSaving, wish.languages) { message -> if (!isDestroyed) tell(message, if (message == SAVING) "Show" else "") { go(Screen.SAVED) } }
    }

    /** The website offered a file instead of a page. */
    private fun receiveFile(tab: Tab, response: WebResponse) {
        val type = Export.header(response, "content-type").substringBefore(';').trim()
        if (type.startsWith("video/") || type.startsWith("audio/") && !type.contains("mpegurl")) {
            response.body?.close()
            val name = Uri.parse(response.uri).lastPathSegment?.substringBeforeLast('.') ?: tab.name
            val video = Found.of(tab.number).firstOrNull { it.url == response.uri } ?: Video(response.uri, "file", type, Export.header(response, "content-length").toLongOrNull() ?: 0, referer = tab.url)
            return tell(name, "Save") { save(video.copy(title = name, page = tab.url)) }
        }
        val name = Uri.parse(response.uri).lastPathSegment ?: "this file"
        // The file waits for an answer, and is let go when there is none.
        var isAnswered = false
        tell("Save $name?", "Save") { isAnswered = true; tell("Saving"); Export.save(response) { if (!isDestroyed) tell(it) } }
        view.root.postDelayed({ if (!isAnswered) runCatching { response.body?.close() } }, 8500)
    }

    // Sheets

    private fun showLink(tab: Tab, element: GeckoSession.ContentDelegate.ContextElement) {
        val link = element.linkUri
        val media = element.srcUri?.takeIf { it.startsWith("http") && element.type != GeckoSession.ContentDelegate.ContextElement.TYPE_IMAGE && element.type != GeckoSession.ContentDelegate.ContextElement.TYPE_NONE }
        if (link == null && media == null) return
        val sheet = Sheet(this, element.linkText?.trim()?.ifEmpty { null } ?: "Link", (link ?: media).orEmpty().take(140))
        sheet.show(listOfNotNull(
            media?.let { url -> Row("Play in Visor", icon = R.drawable.ic_play, onClick = { sheet.close(); play(Found.of(tab.number).firstOrNull { it.url == url } ?: Video(url, "file", title = tab.name, page = tab.url, referer = tab.url)) }) },
            link?.let { Row("Open in a new tab", icon = R.drawable.ic_add, onClick = { sheet.close(); load(newTab(tab.isPrivate), it) }) },
            link?.let { Row("Copy the link", icon = R.drawable.ic_globe, onClick = { sheet.close(); getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Link", it)) }) },
            link?.let { Row("Share", icon = R.drawable.ic_share, onClick = { sheet.close(); share(it) }) },
        ))
    }

    private fun share(url: String) = startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url), null))

    private fun showTabs() {
        val sheet = Sheet(this, "Tabs")
        fun fill() {
            val isAlwaysPrivate = Memory.has(Memory.Rule.PRIVATE)
            sheet.show(listOfNotNull(
                Row("New tab", if (isAlwaysPrivate) "Private" else "", R.drawable.ic_add, onClick = { sheet.close(); goHome(isAlwaysPrivate) }),
                if (isAlwaysPrivate) null else Row("New private tab", "Keeps no history, cookies or sign-ins", R.drawable.ic_private, onClick = { sheet.close(); goHome(true) }),
            ) + Tabs.all.map { item ->
                    Row(item.name, listOfNotNull("Private".takeIf { item.isPrivate && !item.isHome }, item.host.ifEmpty { null }).joinToString(" · "), if (item.isPrivate) R.drawable.ic_private else if (item.isHome) R.drawable.ic_home else R.drawable.ic_globe, isChosen = item === tab && screen == Screen.WEB, action = R.drawable.ic_close, actionLabel = "Close ${item.name}",
                        onAction = { close(item); fill() }, onClick = { sheet.close(); screen = Screen.WEB; saved.stop(); show(item) })
                })
        }
        fill()
    }

    private fun showMenu() {
        val isPage = screen == Screen.WEB && !tab.isHome
        val sheet = Sheet(this, if (isPage) tab.name else "More", if (isPage) Services.note(tab.host) ?: videoNote() else "")
        fun choose(action: () -> Unit) = { sheet.close(); action() }
        val isKept = Memory.sites.any { it.url == tab.url }
        sheet.show(if (isPage) listOfNotNull(
            if (tab.progress < 100) Row("Stop loading", icon = R.drawable.ic_close, onClick = choose { tab.session.stop() }) else Row("Reload", icon = R.drawable.ic_reload, onClick = choose { tab.session.reload() }),
            if (tab.canGoForward) Row("Forward", icon = R.drawable.ic_forward, onClick = choose { tab.session.goForward() }) else null,
            Row("Home", icon = R.drawable.ic_home, onClick = choose(::goHome)),
            Row("Saved videos", icon = R.drawable.ic_download, onClick = choose { go(Screen.SAVED) }),
            Row(if (isKept) "Remove from the start screen" else "Add to the start screen", icon = if (isKept) R.drawable.ic_close else R.drawable.ic_add, onClick = choose {
                keepSites(if (isKept) Memory.sites.filter { it.url != tab.url } else Memory.sites + Memory.Visit(tab.url, Home.siteName(tab.url)))
                tell(if (isKept) "Removed from the start screen" else "Added to the start screen")
            }),
            Row("Share", icon = R.drawable.ic_share, onClick = choose { share(tab.url) }),
            Row("Desktop version", if (tab.isDesktop) "On for this tab" else "Off for this tab", R.drawable.ic_globe, isChosen = tab.isDesktop, onClick = choose(::switchDesktop)),
        ) else listOfNotNull(
            Updates.next?.let { Row("Update to Visor ${it.name}", readableSize(it.toGet), R.drawable.ic_download, onClick = choose { showUpdate(it) }) },
            Row("Protection", "Ads, trackers, pop-ups and private tabs", R.drawable.ic_shield, onClick = choose { go(Screen.PROTECTION) }),
            Row("Quality for saving", qualityName(Memory.downloadHeight), R.drawable.ic_settings, onClick = choose(::chooseQuality)),
            Row("Your websites", "Change what is on the start screen", R.drawable.ic_globe, onClick = choose(::addSite)),
            Row("Clear history", "Closes tabs, signs you out of websites and forgets what you watched", R.drawable.ic_delete, onClick = choose(::confirmClear)),
            if (Updates.isPossible && Updates.next == null) Row("Check for updates", "This is Visor ${BuildConfig.VERSION_NAME}", R.drawable.ic_reload, onClick = choose(::checkForUpdate)) else null,
        ))
    }

    /** Says why there is no orange panel, for whoever looks for it here. */
    private fun videoNote() = when {
        videosHere().isNotEmpty() -> ""
        Found.hasProtected(tab.number) -> "The video here is protected. It plays on the page and cannot be saved."
        else -> "No video found yet. Start it on the page, and Play and Save appear."
    }

    private fun switchDesktop() {
        tab.isDesktop = !tab.isDesktop
        tab.session.settings.userAgentMode = if (tab.isDesktop) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP else GeckoSessionSettings.USER_AGENT_MODE_MOBILE
        tab.session.settings.viewportMode = if (tab.isDesktop) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP else GeckoSessionSettings.VIEWPORT_MODE_MOBILE
        tab.session.reload()
    }

    private fun qualityName(height: Int) = if (height == ORIGINAL) "Original" else "Up to ${height}p"

    private fun chooseQuality() {
        val sheet = Sheet(this, "Quality for saving", "Used when you tap Save. Original keeps the full picture and sound. The others save space and data.")
        sheet.show(listOf(ORIGINAL, 1080, 720, 480).map { height ->
            Row(qualityName(height), isChosen = height == Memory.downloadHeight, onClick = { Memory.downloadHeight = height; sheet.close() })
        })
    }

    private fun confirmClear() {
        val sheet = Sheet(this, "Clear history?", "Your tabs close, websites forget you, and the start screen forgets what you watched. Saved videos stay.")
        sheet.show(listOf(Row("Clear", icon = R.drawable.ic_delete, onClick = {
            sheet.close()
            Memory.clear()
            PlayerActivity.last = null
            Network.forgetCookies()
            Pictures.clear(Downloads.all().map { it.request.id })
            Tabs.all.toList().forEach(::close)
            Engine.runtime.storageController.clearData(StorageController.ClearFlags.ALL).accept({ tell("History cleared") }, { tell("Some of it could not be cleared") })
        })))
    }

    // Updates

    private var updateSheet: UpdateSheet? = null

    /** Asks on the start screen, never over a page or while someone types. "Later" means tomorrow. */
    private fun offerUpdate() {
        val version = Updates.next ?: return
        // Before onResume, or behind another app, nobody would see it.
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        val isOpen = updateSheet?.isOpen == true
        // Back from Android's settings. Android may have closed Visor on the way, so the wish is kept on the phone.
        if (Memory.waitingUpdate == version.code) {
            Memory.waitingUpdate = 0
            if (isOpen) updateSheet?.refresh() else showUpdate(version)
            if (packageManager.canRequestPackageInstalls()) Updates.install()
        } else if (!isOpen && screen == Screen.WEB && tab.isHome && !isTyping && System.currentTimeMillis() > Memory.askAboutUpdateAt) showUpdate(version)
    }

    private fun showUpdate(version: Updates.Version) {
        updateSheet = UpdateSheet(this, version, { installUpdate(version) }) { if (!isChangingConfigurations) Memory.askAboutUpdateAt = System.currentTimeMillis() + 24 * 60 * 60 * 1000L }.show()
    }

    private fun installUpdate(version: Updates.Version) {
        if (packageManager.canRequestPackageInstalls()) return Updates.install()
        Memory.waitingUpdate = version.code
        runCatching { startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))) }
    }

    private fun checkForUpdate() {
        tell("Looking for a newer Visor")
        Updates.check(isAsking = true) { worked ->
            if (isDestroyed) return@check
            val version = Updates.next
            if (!worked) tell("Could not look for updates. Check your internet.") else if (version == null) tell("Visor is up to date") else { hideMessage.run(); if (updateSheet?.isOpen != true) showUpdate(version) }
        }
    }

    // Privacy

    /** The empty start screen changes at once. Pages that are open stay as they are. */
    private fun switchPrivate(isOn: Boolean) {
        if (tab.isHome && tab.isPrivate != isOn) { val old = tab; show(homeTab(isOn)); close(old) }
        tell(if (isOn) "New tabs are private now. They keep no history, cookies or sign-ins." else "New tabs keep your history and sign-ins again.")
    }

    private fun showAccess() {
        val sheet = Sheet(this, "What Visor can see", "Your photos, files, contacts, messages, location, camera, microphone and other apps are closed to Visor, and to every website in it. Android makes sure of that.")
        sheet.show(listOf(
            Row("Internet", "To open websites and save videos", R.drawable.ic_globe),
            Row("Notifications", "Only to show how saving goes, and new versions of Visor", R.drawable.ic_download),
            Row("Its own updates", "Android checks that each one comes from the same maker", R.drawable.ic_reload),
            Row("Check it in Android's settings", icon = R.drawable.ic_settings, onClick = { sheet.close(); runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) } }),
        ))
    }

    private fun showBlockerSettings() {
        val page = Engine.blocker?.metaData?.optionsPageUrl?.ifEmpty { null } ?: return tell("The ad blocker is not ready yet.")
        load(homeTab(false), page)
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

    private fun allowAds() {
        val fallback = defaultBlocker
        val action = if (fallback == null) tab.blocker else tab.blocker?.withDefault(fallback) ?: fallback
        if (action == null) tell("Open the page again, then try once more.") else action.click()
    }

    /** uBlock Origin's own panel: what it blocked, and a switch for this website. */
    private fun blockerPanel(): GeckoResult<GeckoSession> {
        val session = GeckoSession()
        val panel = GeckoView(this)
        val sheet = Sheet(this, "Allow ads on ${tab.host}", "Tap the large button to switch blocking off here, then reload the page.")
        session.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onCloseRequest(session: GeckoSession) = sheet.close()
        }
        session.open(Engine.runtime)
        panel.setSession(session)
        sheet.onClose { panel.releaseSession(); session.close() }.show(panel, resources.displayMetrics.heightPixels / 2)
        return GeckoResult.fromValue(session)
    }
}
