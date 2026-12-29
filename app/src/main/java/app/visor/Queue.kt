package app.visor

import androidx.media3.common.Tracks
import androidx.media3.extractor.metadata.id3.ChapterFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import kotlin.random.Random

/** Nothing again, this video again, or the whole list again. */
enum class Repeat { OFF, ONE, ALL }

/** The order in which the videos of a list are played: as the list is, or mixed once, so that "previous" goes back the way it came. */
class PlayOrder {
    private var mixed: List<PlayerActivity.Item>? = null
    val isShuffled get() = mixed != null

    /** The one that plays stays first, the rest follow in a new order. */
    fun shuffle(current: PlayerActivity.Item, random: Random = Random) { mixed = listOf(current) + current.list.filter { it !== current }.shuffled(random) }
    fun straight() { mixed = null }

    /** A mix ends where a video of another list is opened. */
    fun leave(current: PlayerActivity.Item) { if (mixed?.contains(current) == false) mixed = null }

    /** A video that was opened from another list is not held to the old mix. */
    fun of(current: PlayerActivity.Item): List<PlayerActivity.Item> = mixed?.takeIf { current in it } ?: current.list

    /** The next one towards [step], passing over what is locked. With [wraps], the end of the list leads to its start. */
    fun beside(current: PlayerActivity.Item, step: Int, wraps: Boolean): PlayerActivity.Item? {
        val list = of(current)
        val from = list.indexOf(current)
        if (from < 0) return null
        for (far in 1 until list.size) {
            val at = from + step * far
            val next = if (wraps) list[at.mod(list.size)] else list.getOrNull(at) ?: return null
            return next
        }
        return null
    }
}

/** The chapters that a sound file brings in its tags, as audiobooks and podcasts do. */
fun chaptersOf(tracks: Tracks): List<Chapter> = tracks.groups.asSequence().mapNotNull { it.getTrackFormat(0).metadata }.flatMap { all -> (0 until all.length()).asSequence().map(all::get) }
    .filterIsInstance<ChapterFrame>().map { frame ->
        val name = (0 until frame.subFrameCount).map(frame::getSubFrame).filterIsInstance<TextInformationFrame>().firstOrNull { it.id == "TIT2" }?.values?.firstOrNull()
        Chapter(frame.startTimeMs.toLong(), name.orEmpty())
    }.sortedBy { it.at }.distinctBy { it.at }.toList()
