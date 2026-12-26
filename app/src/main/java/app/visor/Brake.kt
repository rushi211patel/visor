package app.visor

import android.os.SystemClock
import androidx.media3.datasource.DataSource

/** Holds saving to the speed that was chosen, over all its connections together, so that others on the same internet keep theirs. */
object Brake {
    /** The time until which everything taken so far is paid for. */
    private var paidUntil = 0L

    /** How long to wait after [bytes] more, at [most] bytes a second. 0 is no limit. */
    @Synchronized
    fun wait(bytes: Int, most: Long, now: Long): Long {
        if (most <= 0 || bytes <= 0) return 0
        paidUntil = maxOf(paidUntil, now) + bytes * 1000L / most
        return paidUntil - now
    }

    fun on(source: DataSource.Factory) = DataSource.Factory {
        val from = source.createDataSource()
        object : DataSource by from {
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int = from.read(buffer, offset, length).also {
                val wait = wait(it, Memory.savingSpeed, SystemClock.elapsedRealtime())
                // Short ones are left to add up.
                if (wait > 20) try { Thread.sleep(wait) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
            }
        }
    }
}
