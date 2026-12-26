package app.visor

import android.content.Context
import android.media.MediaExtractor
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.MediaFormatUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.inspector.MediaExtractorCompat
import androidx.media3.muxer.BufferInfo
import androidx.media3.muxer.Mp4Muxer
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer

/**
 * Puts a picture and a sound into one MP4 file, without converting either, so nothing gets worse. Without [sound], both are taken from
 * [picture], which only changes what kind of file it is. Without [picture], the file holds only the sound.
 * Returns false, and leaves no file, when this cannot be done.
 */
@androidx.annotation.OptIn(UnstableApi::class)
fun join(context: Context, picture: Uri?, sound: Uri?, out: File, sources: DataSource.Factory = DefaultDataSource.Factory(context), /** The sound of each becomes one more track, such as another language. */ more: List<Uri> = emptyList()): Boolean {
    // For each file that is read, which track of the new file each of its tracks goes into.
    val readers = mutableMapOf<MediaExtractorCompat, MutableMap<Int, Int>>()
    var isDone = false
    try {
        FileOutputStream(out).use { file ->
            val muxer = Mp4Muxer.Builder(file).build()
            try {
                fun take(from: Uri, kinds: List<String>) {
                    val reader = MediaExtractorCompat(DefaultExtractorsFactory(), sources)
                    val into = readers.getOrPut(reader) { mutableMapOf() }
                    reader.setDataSource(from, 0)
                    for (kind in kinds) {
                        val index = (0 until reader.trackCount).firstOrNull { reader.getTrackFormat(it).getString("mime")?.startsWith(kind) == true } ?: continue
                        reader.selectTrack(index)
                        into[index] = muxer.addTrack(MediaFormatUtil.createFormatFromMediaFormat(reader.getTrackFormat(index)))
                    }
                    check(into.isNotEmpty())
                }
                if (picture != null) take(picture, if (sound == null) listOf("video/", "audio/") else listOf("video/"))
                if (sound != null) take(sound, listOf("audio/"))
                more.forEach { take(it, listOf("audio/")) }
                var buffer = ByteBuffer.allocateDirect(1 shl 20)
                val open = readers.keys.toMutableList()
                // Always the file that is furthest behind, so that picture and sound lie side by side in the new one.
                while (open.isNotEmpty()) {
                    val reader = open.minBy { it.sampleTime }
                    val size = reader.sampleSize.toInt()
                    if (size < 0) { open.remove(reader); continue }
                    if (size > buffer.capacity()) buffer = ByteBuffer.allocateDirect(size + size / 4)
                    buffer.clear()
                    val count = reader.readSampleData(buffer, 0)
                    if (count < 0) { open.remove(reader); continue }
                    check(reader.sampleFlags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED == 0)
                    buffer.position(0).limit(count)
                    val flags = if (reader.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) C.BUFFER_FLAG_KEY_FRAME else 0
                    muxer.writeSampleData(readers.getValue(reader).getValue(reader.sampleTrackIndex), buffer, BufferInfo(reader.sampleTime.coerceAtLeast(0), count, flags))
                    if (!reader.advance()) open.remove(reader)
                }
            } finally { muxer.close() }
        }
        isDone = true
    } catch (_: Exception) {
        // A kind of picture or sound that an MP4 cannot hold, or a file that is not whole.
    } finally {
        readers.keys.forEach { runCatching { it.release() } }
        if (!isDone) out.delete()
    }
    return isDone
}
