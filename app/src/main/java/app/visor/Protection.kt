package app.visor

import android.widget.CompoundButton
import androidx.core.view.isVisible
import app.visor.databinding.ProtectionBinding

/** The protection screen: what was blocked on this page, and four switches. */
class Protection(private val view: ProtectionBinding, private val reload: () -> Unit, allowAds: () -> Unit, clearHistory: () -> Unit) {
    init {
        view.ads.whenSwitched { on -> if (Engine.blocker == null) Engine.getBlocker() else Engine.setBlocking(on); reload() }
        connect(view.popups, Memory.Rule.POPUPS)
        connect(view.danger, Memory.Rule.DANGER)
        connect(view.follow, Memory.Rule.FOLLOWING)
        view.allow.setOnClickListener { allowAds() }
        view.forget.setOnClickListener { clearHistory() }
    }

    private fun connect(button: CompoundButton, rule: Memory.Rule) = button.whenSwitched { on ->
        Memory.set(rule, on)
        Engine.applyRules()
        if (rule != Memory.Rule.POPUPS) reload()
    }

    private var isFillingIn = false

    /** Runs only for a change by the user, not when the screen is filled in. */
    private fun CompoundButton.whenSwitched(action: (Boolean) -> Unit) = setOnCheckedChangeListener { _, on -> if (!isFillingIn) action(on) }

    /** [site] is empty on the start screen. [blocked] is the number that uBlock Origin shows for the page. */
    fun show(shield: Engine.Shield, site: String, blocked: String) = view.run {
        val isOn = shield == Engine.Shield.ON
        title.setText(when (shield) { Engine.Shield.ON -> R.string.protected_now; Engine.Shield.GETTING -> R.string.setting_up; else -> R.string.not_protected })
        count.text = if (!isOn) "Off" else if (site.isEmpty()) "On" else blocked.ifEmpty { "0" }
        if (shield == Engine.Shield.GETTING) count.text = "…"
        detail.text = when {
            shield == Engine.Shield.GETTING -> "Getting the ad blocker. This happens once."
            shield == Engine.Shield.FAILED -> "The ad blocker could not be downloaded. Switch it on below to try again."
            !isOn -> "Ads and trackers are not blocked."
            site.isEmpty() -> "Ads and trackers are blocked on every website."
            else -> "ads and trackers blocked\non $site"
        }
        isFillingIn = true
        ads.isChecked = isOn || shield == Engine.Shield.GETTING
        popups.isChecked = Memory.has(Memory.Rule.POPUPS)
        danger.isChecked = Memory.has(Memory.Rule.DANGER)
        follow.isChecked = Memory.has(Memory.Rule.FOLLOWING)
        isFillingIn = false
        allow.isVisible = isOn && site.isNotEmpty()
    }
}
