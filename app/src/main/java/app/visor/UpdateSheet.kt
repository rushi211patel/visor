package app.visor

import android.app.Activity
import android.text.style.BulletSpan
import androidx.core.text.buildSpannedString
import androidx.core.text.inSpans
import androidx.core.view.isVisible
import app.visor.databinding.UpdateBinding

/** Offers a new version and shows how far it is. Closing it before the installation starts stops the update, so the app never closes by surprise. */
class UpdateSheet(private val activity: Activity, private val version: Updates.Version, private val install: () -> Unit, onClose: () -> Unit) {
    private val view = UpdateBinding.inflate(activity.layoutInflater)
    private val sheet = Sheet(activity, "Visor ${version.name} is ready").add(view.root).onClose { Updates.cancel(); onClose() }
    val isOpen get() = sheet.isOpen

    init {
        view.later.setOnClickListener { sheet.close() }
        view.install.setOnClickListener { install() }
    }

    fun show(): UpdateSheet { fill(Updates.step, Updates.percent, Updates.problem, activity.packageManager.canRequestPackageInstalls()); sheet.show(emptyList()); return this }
    fun refresh() = fill(Updates.step, Updates.percent, Updates.problem, activity.packageManager.canRequestPackageInstalls())

    fun fill(step: Updates.Step, percent: Int, problem: String, isAllowed: Boolean) = view.run {
        val size = readableSize(version.toGet)
        notes.text = buildSpannedString { version.notes.forEachIndexed { index, note -> if (index > 0) append("\n"); inSpans(BulletSpan((10 * root.resources.displayMetrics.density).toInt())) { append(note) } } }
        notes.isVisible = version.notes.isNotEmpty()
        val isBusy = step == Updates.Step.GETTING || step == Updates.Step.INSTALLING
        showWater(isBusy, if (step == Updates.Step.INSTALLING) 100 else percent)
        detail.text = when {
            step == Updates.Step.GETTING -> "Getting the update, $percent% of $size"
            step == Updates.Step.INSTALLING -> "Installing. Visor closes for a moment, then you can open it again."
            problem.isNotEmpty() -> problem
            !isAllowed -> "$size. Android asks once whether Visor may install its own updates. Switch that on, then come back."
            else -> "$size. Your tabs and saved videos stay."
        }
        buttons.isVisible = step != Updates.Step.INSTALLING
        install.isVisible = step == Updates.Step.REST
        install.setText(if (problem.isEmpty()) R.string.update else R.string.retry)
        later.setText(if (step == Updates.Step.GETTING) R.string.stop else R.string.later)
    }

    /** While the update comes in, the box with the words about it fills, with the water of the Save button. */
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
}
