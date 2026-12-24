package app.visor

import android.app.Activity
import android.text.style.ImageSpan
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.text.buildSpannedString
import androidx.core.text.inSpans
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.media3.common.TrackSelectionParameters
import app.visor.databinding.ChoiceBinding
import app.visor.databinding.OptionsBinding

/** The best picture and sound the website has. */
const val ORIGINAL = 0
/** Whatever the connection can carry at the moment. */
const val AUTO = -1

/** Normally Media3 lowers the quality for the screen and the connection. Here only [AUTO] does. */
fun <T : TrackSelectionParameters.Builder> T.setQuality(quality: Int): T = apply {
    setForceHighestSupportedBitrate(quality != AUTO)
    setMaxVideoSize(Int.MAX_VALUE, if (quality > 0) quality else Int.MAX_VALUE)
    if (quality == AUTO) setViewportSizeToPhysicalDisplaySize(true) else clearViewportSizeConstraints()
}

/** What the user picked for one video. Without a [height], it plays in the original quality and saves in the usual one. */
class Wish(val height: Int? = null, val languages: Set<String> = emptySet()) {
    val heightForSaving get() = height?.takeIf { it != AUTO } ?: Memory.downloadHeight
}

/** Everything to decide about the videos of a page, in one place: quality, languages, play or save, and the other videos. */
class Options(private val activity: Activity, private val videos: List<Video>, private val play: (Video, Wish) -> Unit, private val save: (Video, Wish) -> Unit) {
    fun show(): Sheet {
        val video = videos.first()
        val view = OptionsBinding.inflate(activity.layoutInflater)
        val names = video.languages.map(::languageName).distinct()
        var height = ORIGINAL
        val chosen = names.toMutableSet()

        val heights = video.heights.distinct().sortedDescending()
        view.qualityTitle.isVisible = heights.size > 1
        if (heights.size > 1) {
            // The original is the highest one. "Auto" is for slow connections, and saves in the quality from the settings.
            val buttons = mutableListOf<Pair<Int, TextView>>()
            grid(view.quality, listOf(ORIGINAL) + heights.drop(1) + AUTO, ::qualityName) { pick, button ->
                buttons += pick to button
                button.isActivated = pick == ORIGINAL
                button.setOnClickListener { height = pick; buttons.forEach { (other, its) -> its.isActivated = other == pick } }
            }
        }
        view.languagesTitle.isVisible = names.size > 1
        if (names.size > 1) grid(view.languages, names, { it }, mostInLine = 3) { name, button ->
            fun mark() { val isOn = name in chosen; button.isActivated = isOn; button.text = if (isOn) checked(name) else name; button.contentDescription = name + if (isOn) ", on" else ", off" }
            mark()
            button.setOnClickListener {
                // At least one language stays on.
                if (name !in chosen) chosen += name else if (chosen.size > 1) chosen -= name
                mark()
            }
        }

        val sheet = Sheet(activity, video.title, video.describe()).add(view.root)
        fun wish() = Wish(height, if (chosen.size == names.size) emptySet() else chosen.toSet())
        view.play.setOnClickListener { sheet.close(); play(video, wish()) }
        view.save.setOnClickListener { sheet.close(); save(video, wish()) }
        view.save.isVisible = !video.live
        val others = videos.drop(1)
        return sheet.show(others.mapIndexed { index, other ->
            Row(if (index == 0) "Also on this page" else "Video ${index + 2}", other.describe(), if (other.isAudio) R.drawable.ic_audio else R.drawable.ic_play,
                action = if (other.live) 0 else R.drawable.ic_download, actionLabel = "Save ${other.describe()}",
                onAction = { sheet.close(); save(other, Wish()) }, onClick = { sheet.close(); play(other, Wish()) })
        })
    }

    companion object {
        fun qualityName(height: Int) = when (height) { ORIGINAL -> "Original"; AUTO -> "Auto"; else -> "${height}p" }
    }

    private fun checked(name: String) = buildSpannedString {
        val check = activity.getDrawable(R.drawable.ic_check)!!.mutate().apply { setTint(activity.getColor(R.color.on_strong)); val size = (20 * activity.resources.displayMetrics.density).toInt(); setBounds(0, 0, size, size) }
        inSpans(ImageSpan(check, ImageSpan.ALIGN_CENTER)) { append(" ") }
        append(" ").append(name)
    }

    /** Even lines: four buttons in one or two lines, five in a line of three and one of two. */
    private fun <T> grid(into: ViewGroup, list: List<T>, label: (T) -> String, mostInLine: Int = 4, connect: (T, TextView) -> Unit) {
        val columns = if (list.size <= mostInLine) list.size else if (list.size == 4) 2 else 3
        list.chunked(columns).forEach { part -> line(into, columns, part, label, connect) }
    }

    private fun <T> line(into: ViewGroup, columns: Int, part: List<T>, label: (T) -> String, connect: (T, TextView) -> Unit) {
        val line = LinearLayout(activity).also(into::addView)
        repeat(columns) { place ->
            val button = ChoiceBinding.inflate(activity.layoutInflater, line, true).root
            button.squeezeToFit()
            button.isInvisible = place >= part.size
            if (place < part.size) { button.text = label(part[place]); connect(part[place], button) }
        }
    }
}
