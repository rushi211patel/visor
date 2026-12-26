package app.visor

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.IntentCompat
import okhttp3.Call
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.ZipException
import kotlin.concurrent.thread

/**
 * Finds a newer Visor where its builds are published, and installs it without a cable.
 * The finished app must match the published checksum, and Android refuses any app that is not signed with Visor's own key.
 */
object Updates {
    enum class Step { REST, GETTING, INSTALLING }

    class Part(val file: String, val size: Long)

    /** [small] holds only what differs from the installed version. [whole] fits every version. */
    class Version(val code: Int, val name: String, val notes: List<String>, val size: Long, val hash: String, val small: Part?, val whole: Part) {
        val toGet get() = (small ?: whole).size
    }

    /** The pieces did not add up to the published app. */
    class Mismatch : Exception()

    /** The website answered, but not with the file. */
    class Refused(code: Int) : IOException("Answer $code")

    private const val UPDATE_CHANNEL = "updates"
    private const val PAUSE_BETWEEN_CHECKS = 15 * 60 * 1000L
    /** In seconds. Whoever waits for the answer is told by then that it did not come. */
    private const val LONGEST_LOOK = 20L
    private const val LARGEST_APP = 600L shl 20
    private const val END = 0
    private const val KEEP = 1
    private const val NEW = 2

    private val context get() = App.context
    private val main = Handler(Looper.getMainLooper())
    private var checkedAt = 0L
    @Volatile private var isCanceled = false
    @Volatile private var call: Call? = null

    var next: Version? = null; private set
    var step = Step.REST; private set
    @Volatile var percent = 0; private set
    /** Why the last try failed, in words for the user. */
    var problem = ""; private set
    var onChange: () -> Unit = {}

    /** Empty for an app built on the laptop, which has no place to look. */
    val isPossible get() = BuildConfig.UPDATES.isNotEmpty()

    /** Where the list of the newest version is, or the files of version [code]. Visor Test has a place of its own, so neither app ever takes a version of the other. */
    fun placeOf(code: Int? = null, isTest: Boolean = BuildConfig.BUILD_TYPE == "trial") = if (isTest) "download/test" else if (code == null) "latest/download" else "download/v$code"

    // Looking

    /** Runs whenever Visor opens, but not again within minutes unless the user [isAsking]. [done] hears whether it worked. */
    fun check(isAsking: Boolean = false, done: (Boolean) -> Unit = {}) {
        val now = SystemClock.elapsedRealtime()
        if (!isPossible || step != Step.REST || !isAsking && checkedAt > 0 && now - checkedAt < PAUSE_BETWEEN_CHECKS) return
        checkedAt = now
        thread {
            val found = runCatching { get("${placeOf()}/version.json", within = LONGEST_LOOK).use { read(JSONObject(it.peekBody(1 shl 16).string()), BuildConfig.VERSION_CODE) } }
            main.post {
                found.onSuccess { next = it; onChange() }.onFailure { checkedAt = 0 }
                done(found.isSuccess)
            }
        }
    }

    /** Null when nothing is newer than the [installed] version. */
    fun read(json: JSONObject, installed: Int): Version? {
        fun part(from: JSONObject) = Part(from.getString("file").also { require(Regex("[A-Za-z0-9][A-Za-z0-9.-]*").matches(it)) }, from.getLong("size"))
        val code = json.getInt("code")
        val size = json.getLong("size")
        val hash = json.getString("sha256")
        require(size in 1..LARGEST_APP && Regex("[0-9a-f]{64}").matches(hash))
        if (code <= installed) return null
        return Version(code, json.getString("name").take(20), json.list("notes").take(5).map { it.take(200) }, size, hash, json.optJSONObject("from")?.optJSONObject("$installed")?.let(::part), part(json.getJSONObject("whole")))
    }

    /** [within] limits the whole request, in seconds. Zero is for the download, which takes as long as it takes. */
    private fun get(path: String, within: Long = 0): Response {
        val next = Network.plain.newCall(Request.Builder().url("${BuildConfig.UPDATES}/$path").build())
        next.timeout().timeout(within, TimeUnit.SECONDS)
        call = next
        val response = next.execute()
        if (!response.isSuccessful) { response.close(); throw Refused(response.code) }
        return response
    }

    // Installing

    fun install() {
        val version = next ?: return
        if (step != Step.REST) return
        isCanceled = false
        percent = 0
        go(Step.GETTING)
        thread {
            val result = runCatching {
                val session = smallOrWhole(version) { prepare(version, it) }
                main.post { finish(session) }
            }
            result.exceptionOrNull()?.let { error ->
                main.post { go(Step.REST, when {
                    isCanceled -> ""
                    error is Mismatch -> "The update arrived damaged, so it was not installed. Try again."
                    Downloads.freeSpace < version.size * 2 -> notEnoughSpace(version)
                    else -> "The update did not arrive. Check your internet, then try again."
                }) }
            }
        }
    }

    fun cancel() { if (step == Step.GETTING) { isCanceled = true; call?.cancel() } }

    /**
     * The small update fits only the exact app it was made for, and it may be missing or damaged. The whole one fits every version.
     * A lost connection is no reason to start the large download.
     */
    internal fun <T> smallOrWhole(version: Version, get: (Part) -> T): T {
        val small = version.small ?: return get(version.whole)
        return try { get(small) } catch (problem: Exception) {
            if (isCanceled || problem !is Mismatch && problem !is Refused && problem !is EOFException && problem !is ZipException) throw problem
            get(version.whole)
        }
    }

    /** Hands the new app to Android, unless the user [isStopped] it meanwhile. On the main thread, as "Stop" is, so neither slips past the other. */
    internal fun finish(session: Int, isStopped: Boolean = isCanceled) {
        val installer = context.packageManager.packageInstaller
        if (isStopped) {
            runCatching { installer.abandonSession(session) }
            return go(Step.REST)
        }
        go(Step.INSTALLING)
        runCatching {
            val receiver = PendingIntent.getBroadcast(context, session, Intent(context, UpdateReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            installer.openSession(session).use { it.commit(receiver.intentSender) }
        }.onFailure { go(Step.REST, "Android did not install the update. Try again.") }
    }

    private fun go(step: Step, problem: String = "") { this.step = step; this.problem = problem; onChange() }

    private fun notEnoughSpace(version: Version) = "There is not enough free space. The update needs ${readableSize(version.size * 2)} for a moment."

    /** Writes the new app straight into Android's installer, which starts only when all of it is right. */
    private fun prepare(version: Version, part: Part): Int {
        val installer = context.packageManager.packageInstaller
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        val id = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(version.size)
            // Android asks the first time. After that, Visor may update itself.
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        })
        try {
            installer.openSession(id).use { session ->
                session.openWrite("visor.apk", 0, version.size).use { out ->
                    get("${placeOf(version.code)}/${part.file}").use { response -> build(watch(response.body!!.byteStream(), part.size), File(context.packageCodePath), out, version.size, version.hash) }
                    session.fsync(out)
                }
            }
            return id
        } catch (problem: Exception) {
            runCatching { installer.abandonSession(id) }
            throw problem
        }
    }

    /** Reports the progress, and stops when the user does. */
    private fun watch(input: InputStream, size: Long) = object : java.io.FilterInputStream(input) {
        private var count = 0L
        private fun add(more: Int): Int {
            if (isCanceled) throw IOException("Canceled")
            if (more > 0) count += more
            val now = (count * 100 / size.coerceAtLeast(1)).toInt().coerceAtMost(100)
            if (now != percent) main.post { if (percent != now) { percent = now; onChange() } }
            return more
        }
        override fun read(): Int = super.read().also { add(if (it < 0) 0 else 1) }
        override fun read(into: ByteArray, from: Int, length: Int): Int = add(super.read(into, from, length))
    }

    /** An update file lists which stretches of the [installed] app stay and holds everything that is new. release/pack.mjs makes it. */
    fun build(update: InputStream, installed: File, out: OutputStream, size: Long, hash: String) {
        val digest = MessageDigest.getInstance("SHA-256")
        var left = size
        val piece = ByteArray(1 shl 16)
        fun copy(length: Long, read: (Int) -> Int) {
            if (length !in 0..left) throw Mismatch()
            var rest = length
            while (rest > 0) {
                val count = read(minOf(rest, piece.size.toLong()).toInt())
                if (count <= 0) throw Mismatch()
                out.write(piece, 0, count)
                digest.update(piece, 0, count)
                rest -= count
            }
            left -= length
        }
        RandomAccessFile(installed, "r").use { old ->
            val from = DataInputStream(GZIPInputStream(update, 1 shl 16).buffered(1 shl 16))
            while (true) when (from.readByte().toInt()) {
                KEEP -> { val start = from.readLong(); if (start !in 0..old.length()) throw Mismatch(); old.seek(start); copy(from.readLong()) { old.read(piece, 0, it) } }
                NEW -> copy(from.readLong()) { from.read(piece, 0, it) }
                END -> break
                else -> throw Mismatch()
            }
        }
        if (left != 0L || digest.digest().joinToString("") { "%02x".format(it) } != hash) throw Mismatch()
    }

    /** What Android's installer reports. After a success there is nobody to hear it, because the old app is gone. */
    fun hear(report: Intent) {
        when (val status = report.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> IntentCompat.getParcelableExtra(report, Intent.EXTRA_INTENT, Intent::class.java)?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            PackageInstaller.STATUS_SUCCESS -> go(Step.REST)
            else -> go(Step.REST, when (status) {
                PackageInstaller.STATUS_FAILURE_ABORTED -> ""
                PackageInstaller.STATUS_FAILURE_STORAGE -> next?.let(::notEnoughSpace).orEmpty()
                PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE, PackageInstaller.STATUS_FAILURE_INVALID -> "Android refused this update, because it does not fit the installed Visor."
                else -> "Android did not install the update. Try again."
            })
        }
    }

    /** Android closes an app to update it and does not open it again, so this is the way back. */
    fun announce() {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(UPDATE_CHANNEL, context.getString(R.string.updates), NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(context, 1, Intent().forBrowser(context), PendingIntent.FLAG_IMMUTABLE)
        manager.notify(UPDATE_CHANNEL.hashCode(), NotificationCompat.Builder(context, UPDATE_CHANNEL).setSmallIcon(R.drawable.notification).setContentTitle("Visor ${BuildConfig.VERSION_NAME} is installed").setContentText("Tap to open it.").setContentIntent(open).setAutoCancel(true).build())
    }
}

class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) Updates.announce() else Updates.hear(intent)
}
