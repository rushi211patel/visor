package app.visor

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Plays over several connections at once, as saving does: many websites limit the speed of each connection.
 * A file is asked for in pieces, which arrive side by side and are handed on in order. Nothing in them is changed.
 * [whole] asks over one connection, as the player would by itself. That is what happens with a website that wants it so.
 * [pieces] asks over connections of their own, which the newer protocol would not give.
 */
class FastSource(private val whole: DataSource.Factory, private val pieces: DataSource.Factory) : DataSource {
    companion object {
        /** A large file is asked for in pieces of this size. A small one, like a part of a stream, in smaller ones, so that every connection has some of it. */
        private const val LARGEST = 2L shl 20
        private const val SMALLEST = 512L shl 10
        /** Read this much before asking for more side by side: often the player only looks into a file and goes elsewhere. */
        private const val LOOK = 256 shl 10
        /** What a website answers that wants fewer connections. */
        private val TOO_MANY = listOf(429, 503, 509)
        private val workers = Executors.newCachedThreadPool()
        /** Websites that hand over no pieces, or refused several connections. Until the app closes. */
        val oneByOne: MutableSet<String> = ConcurrentHashMap.newKeySet()
    }

    private class Piece(val from: Long, val size: Int) {
        val bytes = ByteArray(size)
        private val lock = ReentrantLock()
        private val more = lock.newCondition()
        private var filled = 0
        private var problem: IOException? = null

        fun add(count: Int) = lock.withLock { filled += count; more.signalAll() }
        fun fail(why: IOException) = lock.withLock { problem = why; more.signalAll() }

        /** How many bytes after the first [taken] are there, waiting until there are some. Throws once none will come. */
        fun ready(taken: Int): Int = lock.withLock {
            while (filled <= taken) {
                problem?.let { throw it }
                // The player interrupts whoever is loading, to seek or to close.
                try { more.await() } catch (_: InterruptedException) { Thread.currentThread().interrupt(); throw InterruptedIOException() }
            }
            filled - taken
        }
    }

    /** What belongs to one opening. Its connections end once it is over. */
    private class Run(val end: Long, val step: Long) {
        @Volatile var isOver = false
        /** The website refused one of the connections, so no more are asked for. */
        @Volatile var isRefused = false
        val queue = ArrayDeque<Piece>()
        /** The first byte that no piece has been made for. */
        var next = 0L
    }

    private val listeners = CopyOnWriteArrayList<TransferListener>()
    private lateinit var spec: DataSpec
    private var run: Run? = null
    private var single: DataSource? = null
    private var at = 0L
    private var address: Uri? = null
    private var headers = emptyMap<String, List<String>>()

    override fun addTransferListener(listener: TransferListener) { listeners += listener }

    override fun open(dataSpec: DataSpec): Long {
        spec = dataSpec
        at = dataSpec.position
        // Lists and keys are small, and asked for as they are.
        if (dataSpec.httpMethod != DataSpec.HTTP_METHOD_GET || dataSpec.isFlagSet(DataSpec.FLAG_ALLOW_GZIP) || dataSpec.uri.scheme?.startsWith("http") != true || host() in oneByOne) return openSingle(dataSpec)
        val length = dataSpec.length
        val wanted = if (length == C.LENGTH_UNSET.toLong()) SMALLEST else minOf(SMALLEST, length)
        // Whatever goes wrong here is said by the usual way of asking, so that the player hears what it always heard.
        val first = try { connect(pieces, part(at, wanted)) } catch (_: IOException) { return openSingle(dataSpec) }
        val answered = first.responseHeaders
        val total = answered.entries.firstOrNull { it.key.equals("Content-Range", true) }?.value?.firstOrNull()?.substringAfterLast('/')?.toLongOrNull()
        if (total == null || total <= at) {
            first.close()
            if (total == null) oneByOne += host()
            return openSingle(dataSpec)
        }
        address = first.uri
        headers = answered
        val end = if (length == C.LENGTH_UNSET.toLong()) total else minOf(total, at + length)
        val size = minOf(wanted, end - at)
        val opened = Run(end, ((end - at - size) / CONNECTIONS + 1).coerceIn(SMALLEST, LARGEST))
        run = opened
        val piece = Piece(at, size.toInt())
        opened.next = at + piece.size
        opened.queue += piece
        workers.execute { fetch(opened, piece, first) }
        // A short rest, such as the index at the end of a film, is asked for at once and not after the first piece.
        if (opened.end - opened.next in 1..SMALLEST) fill(opened)
        return opened.end - at
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        single?.let { return it.read(buffer, offset, length) }
        val now = run ?: return C.RESULT_END_OF_INPUT
        if (length == 0) return 0
        if (at >= now.end) return C.RESULT_END_OF_INPUT
        val piece = now.queue.first()
        val taken = (at - piece.from).toInt()
        val count = try { minOf(length, piece.ready(taken)) } catch (problem: IOException) {
            if (problem is InterruptedIOException) throw problem
            goOnSingle(problem)
            return single!!.read(buffer, offset, length)
        }
        piece.bytes.copyInto(buffer, offset, taken, taken + count)
        at += count
        if (taken + count == piece.size) now.queue.removeFirst()
        if (at - spec.position >= LOOK) fill(now)
        return count
    }

    /** As many pieces ahead of the player as there are connections. */
    private fun fill(now: Run) {
        // After a refusal no more, except that there is always one to read from.
        while ((!now.isRefused || now.queue.isEmpty()) && now.queue.size < CONNECTIONS && now.next < now.end) {
            val piece = Piece(now.next, minOf(now.step, now.end - now.next).toInt())
            now.next += piece.size
            now.queue += piece
            workers.execute { fetch(now, piece, null) }
        }
    }

    private fun fetch(now: Run, piece: Piece, opened: DataSource?) {
        var source = opened
        try {
            if (now.isOver) return
            val from = source ?: connect(pieces, part(piece.from, piece.size.toLong())).also { source = it }
            var filled = 0
            while (filled < piece.size && !now.isOver) {
                val count = from.read(piece.bytes, filled, minOf(64 shl 10, piece.size - filled))
                if (count == C.RESULT_END_OF_INPUT) throw IOException("The website ended early")
                filled += count
                piece.add(count)
            }
        } catch (problem: Exception) {
            if (isRefusal(problem)) now.isRefused = true
            piece.fail(problem as? IOException ?: IOException(problem))
        } finally { source?.let(::closeQuietly) }
    }

    /** A piece did not arrive. What is left comes over one connection. */
    private fun goOnSingle(problem: IOException) {
        // Refused, not merely lost on the way: this website gets one connection from now on.
        if (isRefusal(problem)) oneByOne += host()
        val rest = spec.subrange(at - spec.position)
        end()
        openSingle(rest)
    }

    private fun isRefusal(problem: Throwable) = generateSequence(problem) { it.cause }.any { it is HttpDataSource.InvalidResponseCodeException }

    private fun openSingle(part: DataSpec, triesLeft: Int = 2): Long {
        val source = whole.createDataSource()
        listeners.forEach(source::addTransferListener)
        // Kept before it opens, so that close() also reaches one that failed to.
        single = source
        return try { source.open(part) } catch (problem: HttpDataSource.InvalidResponseCodeException) {
            if (problem.responseCode !in TOO_MANY || triesLeft == 0) throw problem
            closeQuietly(source)
            // The website may still count the connections that have just ended.
            try { Thread.sleep(700) } catch (_: InterruptedException) { Thread.currentThread().interrupt(); throw InterruptedIOException() }
            openSingle(part, triesLeft - 1)
        }
    }

    private fun connect(with: DataSource.Factory, part: DataSpec): DataSource {
        val source = with.createDataSource()
        listeners.forEach(source::addTransferListener)
        try { source.open(part) } catch (problem: IOException) { closeQuietly(source); throw problem }
        return source
    }

    /** For a connection that is being left behind: how it ends changes nothing. */
    private fun closeQuietly(source: DataSource) = try { source.close() } catch (_: IOException) { }

    private fun part(from: Long, length: Long) = spec.buildUpon().setPosition(from).setLength(length).build()

    private fun host() = spec.uri.host.orEmpty()

    private fun end() {
        run?.isOver = true
        run = null
    }

    override fun getUri(): Uri? = single?.uri ?: address

    override fun getResponseHeaders(): Map<String, List<String>> = single?.responseHeaders ?: headers

    override fun close() {
        end()
        address = null
        headers = emptyMap()
        val open = single ?: return
        single = null
        open.close()
    }
}
