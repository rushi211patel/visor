package app.visor

import androidx.media3.common.Tracks
import org.json.JSONObject

/** A sound or subtitle track, known again by what the video says about it, and by its place among the others. */
data class TrackPick(val language: String, val label: String, val at: Int)

/** What was chosen for one video, so that it is so again the next time. What was never chosen stays empty. */
data class Choices(
    val isCaptionOff: Boolean = false,
    val captions: TrackPick? = null,
    /** A subtitle file of the user's own, and its type. */
    val file: String = "",
    val fileType: String = "",
    val audio: TrackPick? = null,
    val speed: Float? = null,
    /** The name of the way the picture lies on the screen. */
    val zoom: String = "",
    val subtitlesMs: Long = 0,
) {
    fun write(): String? {
        if (this == Choices()) return null
        fun TrackPick.json() = JSONObject().put("language", language).put("label", label).put("at", at)
        return JSONObject().apply {
            if (isCaptionOff) put("off", true)
            captions?.let { put("captions", it.json()) }
            if (file.isNotEmpty()) put("file", file).put("type", fileType)
            audio?.let { put("audio", it.json()) }
            speed?.let { put("speed", it.toDouble()) }
            if (zoom.isNotEmpty()) put("zoom", zoom)
            if (subtitlesMs != 0L) put("delay", subtitlesMs)
        }.toString()
    }

    companion object {
        /** Anything that cannot be read is as if nothing was chosen. */
        fun read(text: String?): Choices = text?.let {
            runCatching {
                val all = JSONObject(it)
                fun pick(name: String) = all.optJSONObject(name)?.let { one -> TrackPick(one.optString("language"), one.optString("label"), one.optInt("at")) }
                Choices(all.optBoolean("off"), pick("captions"), all.optString("file"), all.optString("type"), pick("audio"),
                    all.optDouble("speed", 0.0).toFloat().takeIf { speed -> speed > 0 }, all.optString("zoom"), all.optLong("delay"))
            }.getOrNull()
        } ?: Choices()
    }
}

private fun Tracks.Group.isCalled(pick: TrackPick) = getTrackFormat(0).let { it.language.orEmpty() == pick.language && it.label.orEmpty() == pick.label }

/** How [group], one of these, is known again. */
fun List<Tracks.Group>.pickOf(group: Tracks.Group) = group.getTrackFormat(0).let { TrackPick(it.language.orEmpty(), it.label.orEmpty(), indexOf(group)) }

/** The track that was chosen before. Null where this video no longer has it, such as a website that dropped a language. */
fun List<Tracks.Group>.find(pick: TrackPick): Tracks.Group? =
    getOrNull(pick.at)?.takeIf { it.isCalled(pick) } ?: firstOrNull { it.isCalled(pick) }
        ?: firstOrNull { pick.language.isNotEmpty() && it.getTrackFormat(0).language == pick.language }
