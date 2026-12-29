package app.visor

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Typeface
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.text.buildSpannedString
import androidx.core.text.inSpans
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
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
        // Only a quality that was tapped is saved. Without one, saving goes by the settings.
        var picked: Int? = null
        fun nameSave() {
            if (video.live) return
            val label = view.save.getChildAt(0) as TextView
            val to = savedHeight(video.offered, picked, video.usual(Memory.downloadHeight))
            label.text = if (to == null) activity.getString(R.string.save) else activity.getString(R.string.save_quality, to)
        }
        val chosen = names.toMutableSet()

        val heights = video.offered.distinct().sortedDescending()
        view.qualityTitle.isVisible = heights.size > 1
        if (heights.size > 1) {
            // The original is the highest one. "Auto" is for slow connections, and saves in the quality from the settings. Only a stream has it.
            // Where the highest one is more than the phone plays, each goes by its height, and the best that does play is marked.
            val picks = (if (video.most > 0) heights else listOf(ORIGINAL) + heights.drop(1)) + if (video.kind == "file") emptyList() else listOf(AUTO)
            val details = picks.associateWith { pick -> video.sizeIn(pick).takeIf { it > 0 && pick != AUTO }?.let { (if (video.kind == "file") "" else "≈ ") + readableSize(it) } ?: if (pick == ORIGINAL) "${heights.first()}p" else "" }
            val buttons = mutableListOf<Pair<Int, TextView>>()
            fun mark() = buttons.forEach { (pick, button) -> button.isActivated = pick == video.usual(height); button.isSelected = pick == video.usual(height) }
            grid(view.quality, picks, { nameAndDetail(qualityName(it), details.getValue(it)) }) { pick, button ->
                buttons += pick to button
                button.contentDescription = listOf(qualityName(pick), details.getValue(pick).replace(" · ", ", ").replace("≈", "about")).filter { it.isNotEmpty() }.joinToString(", ")
                button.setOnClickListener { height = pick; picked = pick; mark(); nameSave() }
            }
            mark()
            // The second line needs a little more room.
            if (details.values.any { it.isNotEmpty() }) buttons.forEach { (_, button) -> button.maxLines = 2; button.updateLayoutParams { this.height = (58 * activity.resources.displayMetrics.density).toInt() } }
        }
        view.languagesTitle.isVisible = names.size > 1
        if (names.size > 1) grid(view.languages, names, { it }, mostInLine = 3) { name, button ->
            fun mark() { val isOn = name in chosen; button.isActivated = isOn; button.text = name; button.contentDescription = name + if (isOn) ", on" else ", off" }
            mark()
            button.setOnClickListener {
                // At least one language stays on.
                if (name !in chosen) chosen += name else if (chosen.size > 1) chosen -= name
                mark()
            }
        }

        val isShort = activity.resources.configuration.run { orientation == Configuration.ORIENTATION_LANDSCAPE && screenHeightDp < 600 }
        // Its length is what most often tells one video of a page from another, such as a trailer from its film.
        fun words(of: Video) = listOfNotNull(of.duration.takeIf { it > 0 && !of.live }?.let(::readableLength), of.describe()).joinToString(" · ")
        val sheet = Sheet(activity, video.title, words(video))
        // Held sideways, a phone is short. There Play and Save stand first and stay, and no number of choices pushes them away.
        if (isShort) {
            view.root.removeView(view.buttons)
            sheet.add(view.buttons)
        }
        // Everything else scrolls, together with the other videos of the page.
        sheet.addAbove(view.root)
        fun wish() = Wish(height, if (chosen.size == names.size) emptySet() else chosen.toSet())
        view.play.setOnClickListener { sheet.close(); play(video, wish()) }
        view.save.setOnClickListener { sheet.close(); save(video, Wish(picked, wish().languages)) }
        nameSave()
        // A live stream is recorded in place of being saved.
        view.save.isVisible = !video.live || video.kind == "hls"
        if (video.live) (view.save.getChildAt(0) as TextView).run {
            val isRecording = Recording.isRecording(video)
            setText(if (isRecording) R.string.stop else R.string.record)
            setCompoundDrawablesRelativeWithIntrinsicBounds(if (isRecording) R.drawable.ic_stop else R.drawable.ic_record, 0, 0, 0)
            view.save.contentDescription = if (isRecording) text else activity.getString(R.string.record_live)
        }
        val others = videos.drop(1)
        // For listening only, where the website has the sound apart: nothing of the picture is loaded.
        val soundRow = video.soundAlone()?.let { alone -> Row("Save only the sound", "For listening, " + readableSize(alone.size).takeIf { alone.size > 0 }.orEmpty().ifEmpty { "a small file" }, R.drawable.ic_audio, onClick = { sheet.close(); save(alone, Wish()) }) }
        var fill = {}
        // A picture that arrives after the list was closed must not open it again.
        val stills = Stills(activity, videos) { if (sheet.isOpen) fill() }
        fill = {
            if (!isShort) stills.of(video).let { sheet.setPicture(it, isComing = it == null && stills.isComing(video)) }
            sheet.show(listOfNotNull(soundRow) + others.mapIndexed { index, other ->
                // Its own name where the link has one in words, or else its place in the list.
                val name = Stills.nameFromLink(other.url).ifEmpty { if (index == 0) "Also on this page" else "Video ${index + 2}" }
                Row(name, words(other), if (other.isAudio) R.drawable.ic_audio else R.drawable.ic_play, hasPicture = true, picture = stills.of(other),
                    action = if (!other.live) R.drawable.ic_download else if (other.kind == "hls") R.drawable.ic_record else 0, actionLabel = (if (other.live) "Record " else "Save ") + "$name, ${words(other)}",
                    onAction = { sheet.close(); save(other, Wish()) }, onClick = { sheet.close(); play(other, Wish()) })
            })
        }
        sheet.onClose { stills.close() }
        fill()
        return sheet
    }

    companion object {
        /** The quality that "Save" gets, to stand on its button. Null where the video has only one. */
        fun savedHeight(offered: List<Int>, picked: Int?, setting: Int): Int? {
            val heights = offered.distinct().sortedDescending()
            val wanted = picked?.takeIf { it != AUTO } ?: setting
            return if (heights.size < 2) null else heights.firstOrNull { wanted <= 0 || it <= wanted } ?: heights.last()
        }

        fun qualityName(height: Int) = when (height) { ORIGINAL -> "Original"; AUTO -> "Auto"; else -> "${height}p" }
    }

    /** "720p" with its size in small letters below. */
    private fun nameAndDetail(name: String, detail: String): CharSequence = if (detail.isEmpty()) name else buildSpannedString {
        append(name).append("\n")
        inSpans(RelativeSizeSpan(0.84f), StyleSpan(Typeface.NORMAL)) { append(detail) }
    }

    /** Even lines: four buttons in one or two lines, five in a line of three and one of two. With large text, no more than three in a line. */
    private fun <T> grid(into: ViewGroup, list: List<T>, label: (T) -> CharSequence, mostInLine: Int = activity.resources.configuration.run { if (fontScale <= 1.15f) 4 else if (isNarrow) 2 else 3 }, connect: (T, TextView) -> Unit) {
        // Large words on a small phone stand two beside each other, so that none has to be narrowed.
        val columns = if (list.size <= mostInLine) list.size else if (list.size == 4) 2 else minOf(3, mostInLine)
        list.chunked(columns).forEach { part -> line(into, columns, part, label, connect) }
    }

    private fun <T> line(into: ViewGroup, columns: Int, part: List<T>, label: (T) -> CharSequence, connect: (T, TextView) -> Unit) {
        // Buttons with one and with two lines of text stay at the same height.
        val line = LinearLayout(activity).apply { isBaselineAligned = false }.also(into::addView)
        repeat(columns) { place ->
            val button = ChoiceBinding.inflate(activity.layoutInflater, line, true).root
            button.squeezeToFit()
            button.isInvisible = place >= part.size
            if (place < part.size) { button.text = label(part[place]); connect(part[place], button) }
        }
    }
}
