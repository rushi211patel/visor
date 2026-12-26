package app.visor

import android.app.Activity

/** "This site does not work?": what can break a website, each to be switched off for that one website only. */
object SiteHelp {
    /**
     * [isUnprotected] says whether tracking protection is off for [host], and is null when there is none to switch off.
     * [isAllowed] says the same about the ad blocker.
     */
    fun show(activity: Activity, host: String, isUnprotected: Boolean?, isAllowed: Boolean?, switchTracking: () -> Unit, switchAds: () -> Unit): Sheet {
        val isNothing = isUnprotected == null && isAllowed == null
        val sheet = Sheet(activity, "This site does not work?",
            if (isNothing) "Visor is not blocking anything on $host. Reload the page, or try it as a desktop site." else "Try one at a time. It changes $host only, and the page loads again.")
        return sheet.show(listOfNotNull(
            isUnprotected?.let { isOff ->
                Row(if (isOff) "Protect it from tracking again" else "Turn off tracking protection", if (isOff) "For now this website can follow you" else "For a sign-in, comments or a video that stays empty",
                    if (isOff) R.drawable.ic_shield else R.drawable.ic_shield_off, onClick = { sheet.close(); switchTracking() })
            },
            isAllowed?.let { isOn ->
                Row(if (isOn) "Block its ads again" else "Allow its ads", if (isOn) "Ads are let through here" else "Some pages stop when their ads are blocked",
                    if (isOn) R.drawable.ic_shield else R.drawable.ic_shield_off, onClick = { sheet.close(); switchAds() })
            },
        ))
    }
}
