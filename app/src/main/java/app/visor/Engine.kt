package app.visor

import android.content.Context
import org.json.JSONObject
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoPreferenceController
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController

/** Firefox's browser engine with two add-ons: uBlock Origin from Mozilla's store, and the app's own video finder. */
object Engine {
    enum class Shield { GETTING, ON, OFF, FAILED }

    private const val FINDER = "finder@visor.app"
    private const val UBLOCK = "uBlock0@raymondhill.net"
    private const val UBLOCK_ADDRESS = "https://addons.mozilla.org/firefox/downloads/latest/ublock-origin/latest.xpi"
    private const val DAY = 24 * 60 * 60 * 1000L

    /** Mozilla's lists of who follows people around the web. Its list of content is left out, because that one also stops video players. */
    private const val FOLLOWERS = ContentBlocking.AntiTracking.DEFAULT or ContentBlocking.AntiTracking.CRYPTOMINING or ContentBlocking.AntiTracking.FINGERPRINTING or ContentBlocking.AntiTracking.EMAIL
    /** Parts of an address that say who tapped a link, and nothing about the page. */
    private val marks = arrayOf("fbclid", "gclid", "dclid", "gbraid", "wbraid", "msclkid", "twclid", "ttclid", "igshid", "yclid", "mc_eid", "mkt_tok", "oly_anon_id", "oly_enc_id", "vero_id", "_hsenc", "__s")
    private val rules = mapOf(
        // Pages open encrypted wherever the website can do that.
        "dom.security.https_first" to true,
        // No website may read how the phone moves, what kind of connection it has or its address at home.
        "device.sensors.enabled" to false,
        "dom.netinfo.enabled" to false,
        "media.peerconnection.ice.default_address_only" to true,
        // A PDF that a website hands over as a file is offered for saving, like any other file. One it shows is still shown.
        "browser.download.open_pdf_attachments_inline" to false,
    )

    lateinit var runtime: GeckoRuntime private set
    var finder: WebExtension? = null; private set
    var blocker: WebExtension? = null; private set
    var shield = Shield.GETTING; private set
    var onChange: () -> Unit = {}

    fun start(context: Context) {
        if (::runtime.isInitialized) return
        val blocking = ContentBlocking.Settings.Builder().build()
        val settings = GeckoRuntimeSettings.Builder().contentBlocking(blocking).aboutConfigEnabled(false).consoleOutput(false).remoteDebuggingEnabled(false)
            // The internet provider does not see which websites are looked up. Without an answer, the phone's own way is used.
            .trustedRecursiveResolverMode(GeckoRuntimeSettings.TRR_MODE_FIRST).trustedRecursiveResolverUri(Lookup.PLACE).build()
        runtime = GeckoRuntime.create(context.applicationContext, settings)
        rules.forEach { (name, value) -> GeckoPreferenceController.setGeckoPref(name, value, GeckoPreferenceController.PREF_BRANCH_USER) }
        applyRules()
        applyTextSize()
        applyTheme()
        val addons = runtime.webExtensionController
        addons.setPromptDelegate(object : WebExtensionController.PromptDelegate {
            // Only these two add-ons may be installed. A website cannot add another.
            override fun onInstallPromptRequest(extension: WebExtension, permissions: Array<String>, origins: Array<String>, dataCollection: Array<String>) =
                GeckoResult.fromValue(WebExtension.PermissionPromptResponse(extension.id == UBLOCK, true, false))

            override fun onUpdatePrompt(extension: WebExtension, permissions: Array<String>, origins: Array<String>, dataCollection: Array<String>) =
                if (extension.id == UBLOCK) GeckoResult.allow() else GeckoResult.deny()

            override fun onOptionalPrompt(extension: WebExtension, permissions: Array<String>, origins: Array<String>, dataCollection: Array<String>): GeckoResult<AllowOrDeny> = GeckoResult.deny()
        })
        addons.ensureBuiltIn("resource://android/assets/finder/", FINDER).then(::allowInPrivate).accept({ extension ->
            finder = extension
            extension?.setMessageDelegate(object : WebExtension.MessageDelegate {
                override fun onMessage(app: String, message: Any, sender: WebExtension.MessageSender): GeckoResult<Any>? {
                    if (sender.environmentType == WebExtension.MessageSender.ENV_TYPE_EXTENSION && message is JSONObject) Found.receive(message)
                    return null
                }
            }, "finder")
            onChange()
        }, { onChange() })
        getBlocker()
    }

    /** Without this, private tabs would have ads and no videos. */
    private fun allowInPrivate(extension: WebExtension?): GeckoResult<WebExtension> =
        if (extension == null || extension.metaData.allowedInPrivateBrowsing) GeckoResult.fromValue(extension) else runtime.webExtensionController.setAllowedInPrivateBrowsing(extension, true)

    fun applyTextSize() { runtime.settings.setFontSizeFactor(Memory.textSize / 100f) }

    /** Websites that have a light and a dark look follow Visor's choice. */
    fun applyTheme() {
        if (!::runtime.isInitialized) return
        runtime.settings.preferredColorScheme = when (Memory.theme) {
            Memory.Theme.LIGHT -> GeckoRuntimeSettings.COLOR_SCHEME_LIGHT
            Memory.Theme.DARK -> GeckoRuntimeSettings.COLOR_SCHEME_DARK
            Memory.Theme.SYSTEM -> GeckoRuntimeSettings.COLOR_SCHEME_SYSTEM
        }
    }

    /** Follows the switches of the protection screen. */
    fun applyRules() {
        val isOn = Memory.has(Memory.Rule.FOLLOWING)
        runtime.settings.run {
            // Tells every website not to sell or share what it learns.
            setGlobalPrivacyControl(isOn)
            // Phones look alike, so a website cannot recognise this one without cookies.
            setBaselineFingerprintingProtection(isOn)
            setFingerprintingProtection(isOn)
            setFingerprintingProtectionPrivateBrowsing(isOn)
            // Websites cannot look for other devices at home.
            setLnaEnabled(isOn)
            setLnaBlocking(isOn)
        }
        runtime.settings.contentBlocking.run {
            setSafeBrowsing(if (Memory.has(Memory.Rule.DANGER)) ContentBlocking.SafeBrowsing.DEFAULT else ContentBlocking.SafeBrowsing.NONE)
            setAntiTracking(if (isOn) FOLLOWERS else ContentBlocking.AntiTracking.NONE)
            setEnhancedTrackingProtectionLevel(if (isOn) ContentBlocking.EtpLevel.DEFAULT else ContentBlocking.EtpLevel.NONE)
            val cookies = if (isOn) ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS else ContentBlocking.CookieBehavior.ACCEPT_ALL
            setCookieBehavior(cookies)
            setCookieBehaviorPrivateMode(cookies)
            setBounceTrackingProtectionMode(if (isOn) ContentBlocking.BounceTrackingProtectionMode.BOUNCE_TRACKING_PROTECTION_MODE_ENABLED else ContentBlocking.BounceTrackingProtectionMode.BOUNCE_TRACKING_PROTECTION_MODE_DISABLED)
            setQueryParameterStrippingStripList(*marks)
            setQueryParameterStrippingEnabled(isOn)
            setQueryParameterStrippingPrivateBrowsingEnabled(isOn)
        }
    }

    /** The browser remembers this choice itself. */
    fun setBlocking(on: Boolean) {
        val extension = blocker ?: return
        val addons = runtime.webExtensionController
        val user = WebExtensionController.EnableSource.USER
        (if (on) addons.enable(extension, user) else addons.disable(extension, user)).accept({ changed ->
            blocker = changed
            shield = if (on) Shield.ON else Shield.OFF
            onChange()
        }, { onChange() })
    }

    /** Installs uBlock Origin the first time, and lets it update once a day. Its filter lists update by themselves. */
    fun getBlocker() {
        val addons = runtime.webExtensionController
        shield = Shield.GETTING
        onChange()
        addons.list().then { installed ->
            installed?.firstOrNull { it.id == UBLOCK }?.let { GeckoResult.fromValue(it) } ?: addons.install(UBLOCK_ADDRESS)
        }.then(::allowInPrivate).accept({ extension ->
            blocker = extension
            shield = if (extension?.metaData?.enabled == true) Shield.ON else Shield.OFF
            onChange()
            if (extension != null && System.currentTimeMillis() - Memory.lastUpdateCheck > DAY) {
                Memory.lastUpdateCheck = System.currentTimeMillis()
                addons.update(extension).accept({ updated -> if (updated != null) { blocker = updated; onChange() } }, {})
            }
        }, {
            shield = Shield.FAILED
            onChange()
        })
    }
}
