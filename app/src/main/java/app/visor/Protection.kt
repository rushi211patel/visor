package app.visor

import android.content.res.ColorStateList
import android.widget.CompoundButton
import androidx.core.view.isVisible
import app.visor.databinding.ProtectionBinding

/** The protection screen: what was blocked on this page, the switches, and what Oriel may see on the phone. */
class Protection(private val view: ProtectionBinding, private val reload: () -> Unit, allowAds: () -> Unit, clearHistory: () -> Unit, switchPrivate: (Boolean) -> Unit, showBlocker: () -> Unit, showAccess: () -> Unit, switchLock: (Boolean) -> Unit = {}) {
    init {
        view.ads.whenSwitched { on -> if (Engine.blocker == null) Engine.getBlocker() else Engine.setBlocking(on); reload() }
        connect(view.popups, Memory.Rule.POPUPS)
        connect(view.danger, Memory.Rule.DANGER)
        connect(view.follow, Memory.Rule.FOLLOWING)
        view.alwaysPrivate.whenSwitched { on -> Memory.set(Memory.Rule.PRIVATE, on); switchPrivate(on) }
        view.lockPrivate.whenSwitched(switchLock)
        view.access.fill(Row("What Oriel can see", "No photos, contacts, location or other apps", R.drawable.ic_phone, onClick = showAccess))
        view.blocker.fill(Row("Ad blocker settings", "More filter lists, for example against cookie questions", R.drawable.ic_settings, onClick = showBlocker))
        listOf(view.access, view.blocker).forEach { it.root.asCard(view.root.resources.getDimensionPixelSize(R.dimen.gutter)) }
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

    /** [site] is empty on the start screen. [blocked] is the number that uBlock Origin shows for the page, [isAllowed] that ads are let through on [site], [isUnprotected] that tracking protection is off there. */
    fun show(shield: Engine.Shield, site: String, blocked: String, isAllowed: Boolean = false, isUnprotected: Boolean = false) = view.run {
        val isOn = shield == Engine.Shield.ON
        val isAllowedHere = isOn && isAllowed && site.isNotEmpty()
        val isGuarded = isOn && !isAllowedHere
        val isTracked = isGuarded && isUnprotected && site.isNotEmpty()
        title.setText(when { isAllowedHere -> R.string.ads_allowed; isTracked -> R.string.tracking_off; shield == Engine.Shield.ON -> R.string.protected_now; shield == Engine.Shield.GETTING -> R.string.setting_up; else -> R.string.not_protected })
        count.text = if (!isGuarded) "Off" else if (site.isEmpty()) "On" else blocked.ifEmpty { "0" }
        if (shield == Engine.Shield.GETTING) count.text = "…"
        detail.text = when {
            shield == Engine.Shield.GETTING -> "Getting the ad blocker. This happens once."
            shield == Engine.Shield.FAILED -> "The ad blocker could not be downloaded. Switch it on below to try again."
            !isOn -> "Ads and trackers are not blocked."
            isAllowedHere -> "ads are allowed\non $site"
            site.isEmpty() -> "Ads and trackers are blocked on every website."
            isTracked -> "ads blocked\non $site"
            else -> "ads and trackers blocked\non $site"
        }
        // Orange while the page is guarded, quiet when it is not.
        countCard.setBackgroundResource(if (isGuarded) R.drawable.card_accent else R.drawable.card_dim)
        val ink = root.context.getColor(if (isGuarded) R.color.on_accent else R.color.text)
        count.setTextColor(ink)
        detail.setTextColor(ink)
        shieldSign.setImageResource(if (isGuarded && !isTracked) R.drawable.ic_shield else R.drawable.ic_shield_off)
        shieldSign.setBackgroundResource(if (isGuarded) R.drawable.round_dark else R.drawable.round_well)
        shieldSign.imageTintList = ColorStateList.valueOf(root.context.getColor(if (isGuarded) R.color.white else R.color.text))
        isFillingIn = true
        ads.isChecked = isOn || shield == Engine.Shield.GETTING
        popups.isChecked = Memory.has(Memory.Rule.POPUPS)
        danger.isChecked = Memory.has(Memory.Rule.DANGER)
        follow.isChecked = Memory.has(Memory.Rule.FOLLOWING)
        alwaysPrivate.isChecked = Memory.has(Memory.Rule.PRIVATE)
        lockPrivate.isChecked = Memory.locksPrivate
        isFillingIn = false
        blocker.root.isVisible = isOn
        allow.isVisible = isOn && site.isNotEmpty()
        allowText.setText(if (isAllowedHere) R.string.block_ads_again else R.string.allow_ads)
    }
}
