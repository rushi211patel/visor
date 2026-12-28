package app.visor

import android.net.Uri
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.UriUtil
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Records a live HLS stream, from the newest piece on: the pieces are put one after another into a file, as a player would play them.
 * A stream that keeps its sound apart gets a second file for it. Where the stream starts anew, such as around an advert, so do the files.
 */
@androidx.annotation.OptIn(UnstableApi::class)
class LiveRecorder(
    private val video: Video,
    private val folder: File,
    /** The picture to record, at most this high, or [ORIGINAL] for the best. */
    private val height: Int,
    private val isStopped: () -> Boolean,
    private val hasRoom: () -> Boolean,
    /** Told after every piece: the seconds recorded so far. */
    private val progress: (Long) -> Unit,
    private val pause: (Long) -> Unit = Thread::sleep,
) {
    enum class End { STOPPED, ENDED, STALLED, FULL, PROTECTED, FAILED }

    /** One stretch of the recording: a file for the picture, and one for the sound where the stream keeps it apart. */
    class Part(val picture: File, val sound: File?)

    private class Track(var address: Uri, val name: String) {
        var playlist: HlsMediaPlaylist? = null
        var next = -1L
        var lastStart: String? = null
        var file: FileOutputStream? = null
        var part = -1
    }

    private val web = Network.source(video)
    private var microseconds = 0L
    private var keys = HashMap<String, ByteArray>()

    fun record(): Pair<List<Part>, End> {
        folder.mkdirs()
        val tracks = try { chooseTracks() } catch (_: Protected) { return emptyList<Part>() to End.PROTECTED } catch (_: Exception) { return emptyList<Part>() to End.FAILED }
        val end = try { follow(tracks) } catch (_: Protected) { End.PROTECTED } catch (_: IOException) { End.FAILED } finally { tracks.forEach { it.file?.close() } }
        return partsIn(folder) to end
    }

    private class Protected : Exception()

    private fun chooseTracks(): List<Track> {
        val first = parse(video.url.toUri(), null)
        if (first is HlsMediaPlaylist) return listOf(Track(video.url.toUri(), "v").also { it.playlist = first })
        val master = first as HlsMultivariantPlaylist
        val most = video.usual(height)
        val fits = master.variants.filter { most == ORIGINAL || it.format.height <= most }.ifEmpty { listOf(master.variants.minBy { it.format.height }) }
        val best = fits.maxWith(compareBy({ it.format.height }, { it.format.bitrate }))
        val sounds = master.audios.filter { it.groupId == best.audioGroupId && it.url != null && it.url != best.url }
        val wanted = Memory.audioLanguage?.let(::languageName)
        val sound = sounds.firstOrNull { wanted != null && it.format.language?.let(::languageName) == wanted }
            ?: sounds.firstOrNull { it.format.selectionFlags and C.SELECTION_FLAG_DEFAULT != 0 } ?: sounds.firstOrNull()
        multivariant = master
        return listOfNotNull(Track(best.url, "v"), sound?.url?.let { Track(it, "a") })
    }

    private var multivariant: HlsMultivariantPlaylist? = null

    private fun follow(tracks: List<Track>): End {
        var quiet = 0L
        while (true) {
            var isNew = false
            val playlists = tracks.map { track ->
                val playlist = if (track.playlist != null && track.next < 0) track.playlist!!
                    else try { parse(track.address, multivariant) as HlsMediaPlaylist } catch (_: IOException) { null }
                playlist?.also { track.playlist = it }
            }
            if (playlists.all { it != null }) {
                if (tracks.any { it.next < 0 }) start(tracks)
                for (track in tracks) {
                    val playlist = track.playlist!!
                    if (playlist.protectionSchemes != null) throw Protected()
                    // Fallen behind: the pieces that left the list are lost, and it goes on with the oldest one still there.
                    track.next = maxOf(track.next, playlist.mediaSequence)
                    while (track.next < playlist.mediaSequence + playlist.segments.size) {
                        if (isStopped()) return End.STOPPED
                        if (!hasRoom()) return End.FULL
                        add(track, playlist, (track.next - playlist.mediaSequence).toInt())
                        track.next++
                        isNew = true
                    }
                }
                if (tracks.all { it.playlist!!.hasEndTag && it.next >= it.playlist!!.mediaSequence + it.playlist!!.segments.size }) return End.ENDED
            }
            if (isStopped()) return End.STOPPED
            val length = (tracks.first().playlist?.targetDurationUs?.takeIf { it > 0 } ?: 4_000_000L) / 1000
            val wait = (length / 2).coerceIn(500, 6000)
            quiet = if (isNew) 0 else quiet + wait
            if (quiet > maxOf(3 * length, 40_000)) return End.STALLED
            pause(wait)
        }
    }

    /** Recording begins with the newest piece that every track already has, so that picture and sound start together. */
    private fun start(tracks: List<Track>) {
        val lasts = tracks.map { it.playlist!!.run { mediaSequence + segments.size - 1 } }
        val together = lasts.min()
        tracks.forEachIndexed { index, track ->
            // Tracks whose numbers have nothing to do with each other each begin at their own newest piece.
            track.next = maxOf(if (lasts.max() - together <= 3) together else lasts[index], track.playlist!!.mediaSequence)
        }
    }

    private fun add(track: Track, playlist: HlsMediaPlaylist, index: Int) {
        val segment = playlist.segments[index]
        if (segment.drmInitData != null) throw Protected()
        val part = playlist.discontinuitySequence + segment.relativeDiscontinuitySequence
        val start = segment.initializationSegment
        // A piece that cannot be had after a few tries is left out, as a player would skip it.
        val bytes = runCatching { piece(playlist, segment, track.next) }.getOrNull() ?: return
        if (track.file == null || part != track.part) {
            track.file?.close()
            val ending = if (start != null) "mp4" else segment.url.substringBefore('?').substringAfterLast('.').lowercase().takeIf { it == "aac" } ?: "ts"
            track.file = FileOutputStream(File(folder, "${track.name}$part.$ending"), true)
            track.part = part
            track.lastStart = null
        }
        if (start != null) {
            val mark = "${start.url} ${start.byteRangeOffset}"
            if (mark != track.lastStart) track.file!!.write(piece(playlist, start, track.next))
            track.lastStart = mark
        }
        track.file!!.write(bytes)
        if (track.name == "v") {
            microseconds += segment.durationUs
            progress(microseconds / 1_000_000)
        }
    }

    private fun piece(playlist: HlsMediaPlaylist, segment: HlsMediaPlaylist.Segment, number: Long): ByteArray {
        val address = UriUtil.resolveToUri(playlist.baseUri, segment.url)
        var bytes = fetch(address, segment.byteRangeOffset, segment.byteRangeLength)
        val keyAddress = segment.fullSegmentEncryptionKeyUri ?: return bytes
        // Ordinary encryption, with a key that the website gives openly to whoever may watch.
        val key = keys.getOrPut(UriUtil.resolve(playlist.baseUri, keyAddress)) { fetch(UriUtil.resolveToUri(playlist.baseUri, keyAddress), most = LARGEST_KEY) }
        val mark = ByteArray(16)
        val given = segment.encryptionIV?.removePrefix("0x")?.removePrefix("0X")?.padStart(32, '0')
        if (given != null) for (i in 0 until 16) mark[i] = given.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        else for (i in 0 until 8) mark[15 - i] = (number ushr (8 * i)).toByte()
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(mark))
        bytes = cipher.doFinal(bytes)
        return bytes
    }

    private fun parse(address: Uri, master: HlsMultivariantPlaylist?): HlsPlaylist {
        val parser = if (master == null) HlsPlaylistParser() else HlsPlaylistParser(master, null)
        val text = fetch(address, tries = 1, most = LARGEST_LIST)
        // Only the ordinary kind of encryption, whose key the website gives openly. Anything else is a licence, which stays with its page.
        if (String(text).lineSequence().any { line -> line.startsWith("#EXT-X-") && "KEY:" in line && ("METHOD=SAMPLE-AES" in line || LICENSED.containsMatchIn(line)) }) throw Protected()
        return parser.parse(address, ByteArrayInputStream(text))
    }

    private fun fetch(address: Uri, offset: Long = 0, length: Long = C.LENGTH_UNSET.toLong(), tries: Int = 3, most: Int = LARGEST_PIECE): ByteArray {
        var problem: IOException? = null
        repeat(tries) { attempt ->
            if (attempt > 0) pause(1000)
            val source = web.createDataSource()
            try {
                source.open(DataSpec.Builder().setUri(address).setPosition(offset).setLength(length).build())
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    val count = source.read(buffer, 0, buffer.size)
                    if (count == C.RESULT_END_OF_INPUT) break
                    out.write(buffer, 0, count)
                    if (out.size() > most) throw IOException("A piece that does not end")
                }
                return out.toByteArray()
            } catch (failed: IOException) { problem = failed } finally { runCatching { source.close() } }
        }
        throw problem!!
    }

    companion object {
        // A piece is held in memory: ten seconds of 4K are about 30 MB.
        private const val LARGEST_PIECE = 100_000_000
        private const val LARGEST_LIST = 10_000_000
        private const val LARGEST_KEY = 4_096
        private val LICENSED = Regex("""KEYFORMAT="(?!identity")""")

        /** The stretches that lie in [folder], in their order. */
        fun partsIn(folder: File): List<Part> {
            val files = folder.listFiles().orEmpty().mapNotNull { file -> Regex("""([va])(\d+)\.\w+""").matchEntire(file.name)?.let { Triple(it.groupValues[1], it.groupValues[2].toInt(), file) } }
            return files.filter { it.first == "v" && it.third.length() > 0 }.sortedBy { it.second }.map { (_, number, picture) ->
                Part(picture, files.firstOrNull { it.first == "a" && it.second == number && it.third.length() > 0 }?.third)
            }
        }
    }
}
