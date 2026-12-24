package app.visor

import androidx.media3.common.MediaItem
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.exoplayer.offline.Downloader
import androidx.media3.exoplayer.offline.ProgressiveDownloader
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLongArray

/**
 * Saves one file over several connections at once. Many websites limit the speed of each connection, so one alone is slow.
 * [measure] gives the size of a file that the website hands over in parts, or 0 when it does not.
 */
class PartsDownloader(private val item: MediaItem, private val source: CacheDataSource.Factory, private val threads: ExecutorService, private val measure: () -> Long) : Downloader {
    private companion object {
        const val SMALLEST_PART = 4L shl 20
        const val MOST_PARTS = 64
    }

    private val whole = ProgressiveDownloader(item, source, threads)
    private val running = CopyOnWriteArrayList<ProgressiveDownloader>()
    @Volatile private var isCanceled = false

    override fun download(listener: Downloader.ProgressListener?) {
        val size = measure()
        if (size > SMALLEST_PART) try { downloadParts(size, listener) } catch (_: IOException) {
            // Some websites accept only one connection. It goes on with what is missing, once the website has noticed that the others are gone.
            if (!isCanceled) Thread.sleep(1000)
        }
        // Finds nothing left to do after the parts, or saves the whole file by itself.
        if (!isCanceled) whole.download(listener)
    }

    private fun downloadParts(size: Long, listener: Downloader.ProgressListener?) {
        val cache = source.cache!!
        val key = item.localConfiguration!!.uri.toString()
        // Without the length, the player would ask the website where the file ends, even offline.
        cache.applyContentMetadataMutations(key, ContentMetadataMutations().also { ContentMetadataMutations.setContentLength(it, size) })
        val step = maxOf(SMALLEST_PART, size / MOST_PARTS + 1)
        val parts = (0 until size step step).map { start -> start to minOf(step, size - start) }
        val saved = AtomicLongArray(LongArray(parts.size) { cache.getCachedBytes(key, parts[it].first, parts[it].second) })
        val next = AtomicInteger()
        val connections = List(CONNECTIONS) {
            threads.submit {
                while (!isCanceled) {
                    val index = next.getAndIncrement()
                    val (start, length) = parts.getOrNull(index) ?: break
                    val part = ProgressiveDownloader(item, source, { it.run() }, start, length)
                    running += part
                    try {
                        if (!isCanceled) part.download { _, bytes, _ ->
                            saved.set(index, bytes)
                            val total = (0 until saved.length()).sumOf(saved::get)
                            listener?.onProgress(size, total, total * 100f / size)
                        }
                    } finally { running -= part }
                }
            }
        }
        try { connections.forEach { it.get() } } catch (problem: ExecutionException) { throw IOException(problem.cause) } finally {
            // Whatever ended the loop, no connection may still be writing when this returns.
            next.set(parts.size)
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
