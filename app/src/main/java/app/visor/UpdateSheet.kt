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
    private val sheet: Sheet = Sheet(activity, "").add(view.root).onClose { stopWaiting(); Updates.cancel(); if (version != null) onClose() }
    val isOpen get() = sheet.isOpen
    private var again = {}
    private val slow = Runnable { view.detail.text = "Still looking. The connection is slow." }

    init {
        val density = activity.resources.displayMetrics.density
        view.ring.setImageDrawable(Ring(activity.getColor(R.color.mark), 3 * density, (36 * density).toInt()))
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
        stopWaiting()
        sheet.setTitle("Checking for updates")
        sheet.setNote("This is Oriel ${BuildConfig.VERSION_NAME}")
        view.run {
            mark.isVisible = false
            notes.isVisible = false
            buttons.isVisible = false
            showProgress(isWaiting = true)
            say("Looking for a newer Oriel", isCentred = true)
        }
        view.detail.postDelayed(slow, 6000)
    }

    fun found(found: Updates.Version) {
        stopWaiting()
        version = found
        sheet.setTitle("Oriel ${found.name} is ready")
        sheet.setNote("")
        view.mark.isVisible = false
        refresh()
    }

    fun upToDate() = result("Oriel is up to date", "Version ${BuildConfig.VERSION_NAME} is the newest one.", R.drawable.ic_check, R.string.done)

    fun failed(tryAgain: () -> Unit) {
        again = tryAgain
        result("Could not check", "Check your internet, then try again.", R.drawable.ic_reload, R.string.close, R.string.retry)
    }

    private fun result(title: String, words: String, icon: Int, leave: Int, act: Int? = null) {
        stopWaiting()
        sheet.setTitle(title)
        sheet.setNote("")
        view.run {
            showProgress()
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

    private fun stopWaiting() {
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
            showProgress(isWaiting = step == Updates.Step.INSTALLING, percent = percent.takeIf { step == Updates.Step.GETTING })
            say(when {
                step == Updates.Step.GETTING -> "Getting the update, $percent% of $size"
                step == Updates.Step.INSTALLING -> "Installing. Oriel closes for a moment, then you can open it again."
                problem.isNotEmpty() -> problem
                !isAllowed -> "$size. Android asks once whether Oriel may install its own updates. Switch that on, then come back."
                else -> "$size. Your tabs and saved videos stay."
            }, isCentred = step == Updates.Step.INSTALLING, isRead = step != Updates.Step.GETTING)
            if (!isBusy) detail.setTextColor(activity.getColor(if (problem.isNotEmpty()) R.color.bad else R.color.soft))
            buttons.isVisible = step != Updates.Step.INSTALLING
            install.isVisible = step == Updates.Step.REST
            install.setText(if (problem.isEmpty()) R.string.update else R.string.retry)
            later.setText(if (step == Updates.Step.GETTING) R.string.stop else R.string.later)
        }
    }

    /** A ring while nobody knows how long it takes. While the [percent] is known, the box with the words about it fills. */
    private fun UpdateBinding.showProgress(isWaiting: Boolean = false, percent: Int? = null) {
        ring.isVisible = isWaiting
        val isFilling = percent != null
        if (isFilling != (detail.background != null)) {
            detail.background = if (isFilling) activity.getDrawable(R.drawable.fill_card) else null
            val room = if (isFilling) (16 * detail.resources.displayMetrics.density).toInt() else 0
            detail.setPadding(room, room, room, room)
        }
        detail.setTextColor(activity.getColor(if (isWaiting || isFilling) R.color.text else R.color.soft))
        if (percent == null) return
        detail.filling(R.color.saving_fill, detail.resources.getDimension(R.dimen.radius_m))
        detail.background.level = percent * 100
    }}
