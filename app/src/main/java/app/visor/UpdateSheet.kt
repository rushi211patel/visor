package app.visor

import android.app.Activity
import android.content.res.ColorStateList
import android.text.style.BulletSpan
import android.view.Gravity
import android.view.View
import androidx.core.text.buildSpannedString
import androidx.core.text.inSpans
import androidx.core.view.isVisible
import app.visor.databinding.UpdateBinding

/**
 * Everything about a new version, in one sheet that changes in place: looking for one, offering it, and showing how far it is.
 * Without a [version] it starts by looking. Closing it before the installation starts stops the update, so the app never closes by surprise.
 */
class UpdateSheet(private val activity: Activity, private var version: Updates.Version?, private val install: (Updates.Version) -> Unit, onClose: () -> Unit) {
    private val view = UpdateBinding.inflate(activity.layoutInflater)
    // Only an offer that was closed is put off until tomorrow.
    private val sheet: Sheet = Sheet(activity, "").add(view.root).onClose { stopRising(); Updates.cancel(); if (version != null) onClose() }
    val isOpen get() = sheet.isOpen
    private var again = {}
    private var level = 0
    private val rise = object : Runnable {
        override fun run() {
            // Fast at first and ever slower, so it moves for as long as the answer takes and is never full before it.
            level += (FULLEST - level) / 7
            view.detail.background?.level = level
            view.detail.postDelayed(this, 450)
        }
    }
    private val slow = Runnable { view.detail.text = "Still looking. The connection is slow." }

    init {
        view.later.setOnClickListener { sheet.close() }
        view.install.setOnClickListener { version?.let(install) ?: again() }
    }

    fun show(): UpdateSheet {
        version?.let(::found) ?: look()
        sheet.show(emptyList())
        return this
    }

    /** While the newest version is being asked for. */
    fun look() {
        stopRising()
        sheet.setTitle("Checking for updates")
        sheet.setNote("This is Visor ${BuildConfig.VERSION_NAME}")
        view.run {
            mark.isVisible = false
            notes.isVisible = false
            buttons.isVisible = false
            showWater(true, 0)
            say("Looking for a newer Visor", isCentred = true)
        }
        level = 0
        rise.run()
        view.detail.postDelayed(slow, 6000)
    }

    fun found(found: Updates.Version) {
        stopRising()
        version = found
        sheet.setTitle("Visor ${found.name} is ready")
        sheet.setNote("")
        view.mark.isVisible = false
        refresh()
    }

    fun upToDate() = result("Visor is up to date", "Version ${BuildConfig.VERSION_NAME} is the newest one.", R.drawable.ic_check, R.string.done)

    fun failed(tryAgain: () -> Unit) {
        again = tryAgain
        result("Could not check", "Check your internet, then try again.", R.drawable.ic_reload, R.string.close, R.string.retry)
    }

    private fun result(title: String, words: String, icon: Int, leave: Int, act: Int? = null) {
        stopRising()
        sheet.setTitle(title)
        sheet.setNote("")
        view.run {
            showWater(false, 0)
            mark.isVisible = true
            mark.setImageResource(icon)
            // Orange is for good news. What did not work is told quietly, and does not look like a button.
            mark.setBackgroundResource(if (act == null) R.drawable.round_accent else R.drawable.round_well)
            mark.imageTintList = ColorStateList.valueOf(activity.getColor(if (act == null) R.color.on_accent else R.color.text))
            say(words, isCentred = true)
            buttons.isVisible = true
            later.setText(leave)
            install.isVisible = act != null
            act?.let(install::setText)
        }
    }

    private fun stopRising() {
        view.detail.removeCallbacks(rise)
        view.detail.removeCallbacks(slow)
    }

    /** The one line of words. A screen reader reads it out when it changes, but not for every percent of a download. */
    private fun UpdateBinding.say(words: String, isCentred: Boolean = false, isRead: Boolean = true) {
        detail.accessibilityLiveRegion = if (isRead) View.ACCESSIBILITY_LIVE_REGION_POLITE else View.ACCESSIBILITY_LIVE_REGION_NONE
        detail.gravity = if (isCentred) Gravity.CENTER_HORIZONTAL else Gravity.START
        detail.text = words
    }

    fun refresh() = fill(Updates.step, Updates.percent, Updates.problem, activity.packageManager.canRequestPackageInstalls())

    fun fill(step: Updates.Step, percent: Int, problem: String, isAllowed: Boolean) {
        val version = version ?: return
        view.run {
            val size = readableSize(version.toGet)
            notes.text = buildSpannedString { version.notes.forEachIndexed { index, note -> if (index > 0) append("\n"); inSpans(BulletSpan((10 * root.resources.displayMetrics.density).toInt())) { append(note) } } }
            notes.isVisible = version.notes.isNotEmpty()
            val isBusy = step == Updates.Step.GETTING || step == Updates.Step.INSTALLING
            showWater(isBusy, if (step == Updates.Step.INSTALLING) 100 else percent)
            say(when {
                step == Updates.Step.GETTING -> "Getting the update, $percent% of $size"
                step == Updates.Step.INSTALLING -> "Installing. Visor closes for a moment, then you can open it again."
                problem.isNotEmpty() -> problem
                !isAllowed -> "$size. Android asks once whether Visor may install its own updates. Switch that on, then come back."
                else -> "$size. Your tabs and saved videos stay."
            }, isRead = step != Updates.Step.GETTING)
            if (!isBusy) detail.setTextColor(activity.getColor(if (problem.isNotEmpty()) R.color.bad else R.color.soft))
            buttons.isVisible = step != Updates.Step.INSTALLING
            install.isVisible = step == Updates.Step.REST
            install.setText(if (problem.isEmpty()) R.string.update else R.string.retry)
            later.setText(if (step == Updates.Step.GETTING) R.string.stop else R.string.later)
        }
    }

    /** While something is under way, the box with the words about it fills, with the water of the Save button. */
    private fun UpdateBinding.showWater(isBusy: Boolean, percent: Int) {
        if (isBusy != (detail.background != null)) {
            detail.background = if (isBusy) activity.getDrawable(R.drawable.water_card) else null
            val room = if (isBusy) (16 * detail.resources.displayMetrics.density).toInt() else 0
            detail.setPadding(room, room, room, room)
            detail.setTextColor(activity.getColor(if (isBusy) R.color.text else R.color.soft))
        }
        if (!isBusy) return
        detail.water(R.color.saving_fill, detail.resources.getDimension(R.dimen.radius_m), swell = 4f)?.isMoving = true
        detail.background.level = percent * 100
    }

    private companion object {
        /** How far the water rises while looking, of 10000. */
        const val FULLEST = 9200
    }
}
