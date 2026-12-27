package app.visor

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.exoplayer.offline.Downloader
import androidx.media3.exoplayer.offline.ProgressiveDownloader
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLongArray

/**
 * Saves one file over several connections at once. Many websites limit the speed of each connection, so one alone is slow.
 * [measure] gives the size of a file that the website hands over in parts, or 0 when it does not. [web] asks the website, past what is saved.
 */
class PartsDownloader(private val item: MediaItem, private val source: CacheDataSource.Factory, private val web: DataSource.Factory, private val threads: ExecutorService, private val measure: () -> Long) : Downloader {
    private companion object {
        const val SMALLEST_PART = 2L shl 20
        const val MOST_PARTS = 64
        /** How much of a saved stretch is compared with the website before a download goes on. */
        const val COMPARED = 64L shl 10
        /** What a website answers that wants fewer connections. */
        val TOO_MANY = listOf(429, 503, 509)
    }

    private val whole = ProgressiveDownloader(item, source, threads)
    private val running = CopyOnWriteArrayList<ProgressiveDownloader>()
    private val key = item.localConfiguration!!.run { customCacheKey ?: uri.toString() }
    @Volatile private var isCanceled = false
    /** Told when what was saved before no longer fits what the website hands over, so that it begins again. */
    var onStartedAgain: () -> Unit = {}

    override fun download(listener: Downloader.ProgressListener?) {
        val size = measure()
        // Another file has taken the place of the one that was begun. Halves of two films make none.
        source.cache!!.run {
            if (size > 0 && ContentMetadata.getContentLength(getContentMetadata(key)).let { it != C.LENGTH_UNSET.toLong() && it != size } || !isStillTheSame(size)) {
                if (getCachedSpans(key).isNotEmpty()) onStartedAgain()
                removeResource(key)
            }
        }
        if (size > SMALLEST_PART) try { downloadParts(size, listener) } catch (_: IOException) {
            // Some websites accept only one connection. It goes on with what is missing, once the website has noticed that the others are gone.
            if (!isCanceled) Thread.sleep(1000)
        }
        // Finds nothing left to do after the parts, or saves the whole file by itself.
        if (!isCanceled) whole.download(listener)
    }

    /**
     * Whether the website still hands over the file that was begun, also when it has the same size. A few saved stretches are compared with it:
     * the end of the first, of the middle one and of the last. A website that does not hand over parts is asked about the start only.
     */
    private fun isStillTheSame(size: Long): Boolean {
        val spans = source.cache!!.getCachedSpans(key).toList()
        val compared = if (size > 0) listOfNotNull(spans.firstOrNull(), spans.getOrNull(spans.size / 2), spans.lastOrNull()).distinct() else spans.take(1).filter { it.position == 0L }
        return compared.all { span ->
            val length = minOf(span.length, COMPARED)
            val from = if (size > 0) span.length - length else 0
            val saved = ByteArray(length.toInt())
            RandomAccessFile(span.file!!, "r").use { it.seek(from); it.readFully(saved) }
            saved.contentEquals(handedOver(span.position + from, length.toInt()))
        }
    }

    /** The [length] bytes at [position] as the website has them now. Fewer when its file ends before that. */
    private fun handedOver(position: Long, length: Int, triesLeft: Int = 2): ByteArray {
        val data = web.createDataSource()
        try {
            data.open(DataSpec.Builder().setUri(item.localConfiguration!!.uri).setPosition(position).setLength(length.toLong()).build())
            val bytes = ByteArray(length)
            var count = 0
            while (count < length) count += data.read(bytes, count, length - count).takeIf { it != C.RESULT_END_OF_INPUT } ?: break
            return bytes.copyOf(count)
        } catch (problem: IOException) {
            // A website that allows one connection may still be counting the one before. Nothing is added to what is saved without having looked.
            if (triesLeft == 0 || isCanceled) throw problem
            Thread.sleep(700)
            return handedOver(position, length, triesLeft - 1)
        } finally { data.close() }
    }

    private fun downloadParts(size: Long, listener: Downloader.ProgressListener?) {
        val cache = source.cache!!
        // Without the length, the player would ask the website where the file ends, even offline.
        cache.applyContentMetadataMutations(key, ContentMetadataMutations().also { ContentMetadataMutations.setContentLength(it, size) })
        // Google's video servers slow a request for a long stretch down, and hand short ones over at full speed.
        val step = maxOf(SMALLEST_PART, size / MOST_PARTS + 1).let { if (item.localConfiguration!!.uri.host.orEmpty().endsWith(".googlevideo.com")) minOf(it, 10L shl 20) else it }
        val parts = (0 until size step step).map { start -> start to minOf(step, size - start) }
        val saved = AtomicLongArray(LongArray(parts.size) { cache.getCachedBytes(key, parts[it].first, parts[it].second) })
        val waiting = ConcurrentLinkedQueue(parts.indices.toList())
        val inUse = AtomicInteger(CONNECTIONS)
        val connections = List(CONNECTIONS) { number ->
            threads.submit {
                var refusals = 0
                while (!isCanceled) {
                    val index = waiting.poll() ?: break
                    val (start, length) = parts[index]
                    val part = ProgressiveDownloader(item, source, { it.run() }, start, length)
                    running += part
                    try {
                        if (!isCanceled) part.download { _, bytes, _ ->
                            saved.set(index, bytes)
                            val total = (0 until saved.length()).sumOf(saved::get)
                            listener?.onProgress(size, total, total * 100f / size)
                        }
                        refusals = 0
                    } catch (problem: IOException) {
                        val status = generateSequence<Throwable>(problem) { it.cause }.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode
                        if (status !in TOO_MANY) throw problem
                        waiting += index
                        // Many websites count a connection for a moment longer than it lasts, so the first refusal may be a mistake.
                        // After the second one the website gets the fewer connections that it wants: this one ends, and the others take over its part.
                        if (++refusals > 1) { if (inUse.decrementAndGet() < 1) throw problem; break }
                        // Each waits a little longer than the one before, so that they do not all come back at once.
                        Thread.sleep(300L + 90 * number)
                    } finally { running -= part }
                }
            }
        }
        try { connections.forEach { it.get() } } catch (problem: ExecutionException) { throw IOException(problem.cause) } finally {
            // Whatever ended the loop, no connection may still be writing when this returns.
            waiting.clear()
            running.forEach { it.cancel() }
            connections.forEach { runCatching { it.get() } }
        }
    }

    override fun cancel() {
        isCanceled = true
        running.forEach { it.cancel() }
        whole.cancel()
    }

    override fun remove() = whole.remove()
}
