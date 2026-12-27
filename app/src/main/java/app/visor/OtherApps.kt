package app.visor

import android.content.Intent
import android.net.Uri

/** A link that another app has to open, made safe to hand over. [fallback] is the web page to open where that app is not there. */
class Outside(val intent: Intent?, val fallback: String?)

/** These are for the browser itself, or lead to files on the phone. No page gets another app to open them. */
private val notForApps = setOf("http", "https", "about", "data", "blob", "javascript", "file", "content", "android.resource", "resource", "chrome", "moz-extension", "visor")

/**
 * What [address] asks another app to do, or null where it asks for none. A page may only ask for what any link in a browser may:
 * never a part of an app by name, never a file of the phone, and nothing of [own], which is Oriel.
 */
fun outsideLink(address: String, own: String): Outside? {
    val scheme = Uri.parse(address).scheme?.lowercase() ?: return null
    if (scheme in notForApps) return null
    val intent = if (scheme == "intent" || scheme == "android-app") runCatching { Intent.parseUri(address, Intent.URI_INTENT_SCHEME or Intent.URI_ANDROID_APP_SCHEME) }.getOrNull() ?: return null
        else Intent(Intent.ACTION_VIEW, Uri.parse(address))
    val fallback = intent.getStringExtra("browser_fallback_url")?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
    val data = intent.data?.scheme?.lowercase()
    if (data == "file" || data == "content" || intent.`package` == own) return Outside(null, fallback)
    intent.removeExtra("browser_fallback_url")
    intent.component = null
    intent.selector = null
    intent.clipData = null
    intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
    intent.addCategory(Intent.CATEGORY_BROWSABLE)
    return Outside(intent, fallback)
}
