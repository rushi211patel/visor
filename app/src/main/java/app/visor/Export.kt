package app.visor

import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.offline.Download
import org.mozilla.geckoview.WebResponse
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlin.concurrent.thread

/** Puts files that websites hand over into [Folder], and knows about copies that earlier versions made. */
object Export {
    private const val COPY = "copy-"
    private const val MEASURE_EVERY = 8_000_000L
    const val CANCELLED = "Cancelled. Nothing was kept."
    private val main = Handler(Looper.getMainLooper())
    private val folder get() = App.context.externalCacheDir ?: App.context.cacheDir

    /** Copies that were cut off when Android closed the app. Nothing is being copied yet when this is called. */
    fun clearLeftovers() { folder.listFiles().orEmpty().filter { it.name.startsWith(COPY) || it.name == "export.mp4" }.forEach { it.deleteRecursively() } }

    /** Puts a finished file of Oriel's own, such as a recording, into [Folder]. [kept] learns where it is, before [done] hears that it is there. */
    fun keepFile(file: File, name: String, type: String, kept: (Uri) -> Unit, done: (String) -> Unit) =
        store(file.inputStream(), name, type, done, file.length(), kept = kept)

    /** Saves a file, such as a document, that a website offered for download. */
    fun save(response: WebResponse, /** Learns where the file is, before [done] hears that it is there. */ placed: (Uri) -> Unit = {}, /** From a private tab, so its sign-in is its own. */ isPrivate: Boolean = false,
        /** The page that offered it, which some websites want to see again when the download goes on. */ referrer: String = "", done: (String) -> Unit) {
        val body = response.body ?: return done("The website sent an empty file.")
        val type = header(response, "content-type").substringBefore(';').trim()
        // The length of a packed answer is that of the parcel, so it says nothing about the file.
        val length = header(response, "content-encoding").let { if (it.isEmpty() || it.equals("identity", true)) header(response, "content-length").toLongOrNull() else null } ?: 0
        if (length > 0 && !Downloads.fits(length)) {
            runCatching { body.close() }
            return done("There is not enough free space for this file.")
        }
        val name = nameOf(header(response, "content-disposition"), response.uri)
        // A weak name for a version does not say that the bytes are the same, so the date does then.
        val tag = header(response, "etag").takeUnless { it.startsWith("W/") }.orEmpty().ifEmpty { header(response, "last-modified") }
        receive(Part("file ${System.nanoTime()}", name, response.uri, referrer, type, length, tag, isPrivate), body, 0, placed, done)
    }

    /** Writes what [body] holds into the file of [part], from [from] on. What stops partway is kept, to be gone on with. */
    fun receive(part: Part, body: InputStream, from: Long, placed: (Uri) -> Unit = {}, done: (String) -> Unit) {
        val task = Work.of(part.id) ?: Work.begin(part.id, part.name, isCopy = false)
        // What can be asked for again, and has a known end to reach.
        val canContinue = part.url.startsWith("http") && part.total > 0
        task?.length = part.total
        task?.canPause = canContinue
        task?.bytes = from
        val begun = SystemClock.elapsedRealtime()
        // Also while nothing arrives, a tap on Pause or Cancel is heard.
        task?.stop = { thread { runCatching { body.close() } } }
        var now = part
        var total = 0L
        val ended = { said: String ->
            task?.let(Work::end)
            // A quick one has been said on the screen already, and a pause was asked for.
            if (said != CANCELLED && said != Unfinished.PAUSED && SystemClock.elapsedRealtime() - begun >= 3000) announceFile(part.name, said)
            done(said)
        }
        store(body, part.name, part.type, ended, part.total, fromWeb = true, task = task, expected = part.total,
            into = part.place.takeIf { it.isNotEmpty() }?.let(Uri::parse), from = from,
            began = { place -> now = part.copy(place = place.toString()); if (canContinue) Unfinished.keep(now) },
            stood = { written, isCutShort, isFull ->
                val why = when {
                    task?.isCancelled == true || !canContinue -> null
                    task?.isPaused == true -> Unfinished.PAUSED
                    isFull -> "Your phone is almost full"
                    isCutShort -> ""
                    else -> null
                }
                if (why == null) { Unfinished.forget(part.id); null } else {
                    Unfinished.keep(now.copy(done = written, why = why))
                    when { why == Unfinished.PAUSED -> Unfinished.PAUSED; isFull -> "Your phone is almost full. Free some space, then resume."; else -> "The download stopped. You can resume it in Downloads." }
                }
            }) { place ->
            total = task?.bytes ?: part.total
            Unfinished.forget(part.id)
            // A second file of one name is given a number by the phone, and the list says the same.
            val name = nameAt(place, part.name)
            main.post {
                Memory.keepFiles(listOf(Memory.Kept(name, place.toString(), maxOf(total, part.total), System.currentTimeMillis())) + Memory.files)
            }
            placed(place)
        }
    }

    /** What the phone calls the file at [place], or [usual] where it does not say. */
    fun nameAt(place: Uri, usual: String): String = runCatching {
        App.context.contentResolver.query(place, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()?.takeIf { it.substringAfterLast('.') == usual.substringAfterLast('.') } ?: usual

    /** Whether the file lies in Android's bin. Its own app can still open it there for a month, so that says nothing. */
    fun isBinned(place: Uri) = android.os.Build.VERSION.SDK_INT >= 30 && runCatching {
        App.context.contentResolver.query(place, arrayOf(MediaStore.MediaColumns.IS_TRASHED), null, null, null)?.use { it.moveToFirst() && it.getInt(it.getColumnIndexOrThrow(MediaStore.MediaColumns.IS_TRASHED)) == 1 } == true
    }.getOrDefault(false)

    fun header(response: WebResponse, name: String) = response.headers.entries.firstOrNull { it.key.equals(name, true) }?.value.orEmpty()

    /** The name that the website gives its file, in [disposition], or else the last part of the address. Safe as a file name. */
    fun nameOf(disposition: String, address: String): String {
        // The form with a star names the file in full, also with letters outside English, so it goes first.
        val offered = Regex("""filename\*\s*=\s*(?:UTF-8'[^']*')?"?([^";]+)""", RegexOption.IGNORE_CASE).find(disposition)?.groupValues?.get(1)
            ?: Regex("""filename\s*=\s*(?:"([^"]*)"|([^;]+))""", RegexOption.IGNORE_CASE).find(disposition)?.run { groupValues[1].ifEmpty { groupValues[2] } }
        val name = Uri.decode(offered?.trim()?.ifEmpty { null } ?: Uri.parse(address).lastPathSegment ?: "download")
        return safe(name).takeLast(120).trimStart('.', ' ').ifEmpty { "download" }
    }

    fun fileName(title: String, extension: String) =
        // Some videos go by the name of the website's file, whose ending would stand there twice or say what the new file is not.
        safe(title).replace(Regex("""\.(mp4|m4v|m4a|mkv|webm|mov|ts|m3u8|mpd)$""", RegexOption.IGNORE_CASE), "").replace(Regex("""\s+"""), " ").trim().trim('.').take(90).trim().ifEmpty { "Video" } + ".$extension"

    /**
     * Without the signs that no folder allows, and without the unseen ones that turn the direction of letters round, which can
     * make "gpj.exe" read as a picture. A name that begins with a dot would be hidden, which [fileName] and [nameOf] see to.
     */
    private fun safe(name: String) = name.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), " ").replace(Regex("[\u200E\u200F\u061C\u202A-\u202E\u2066-\u2069]"), "").trim()

    /**
     * Whether the copy of a saved video is still in the gallery. It may have been deleted there since.
     * One in the bin does not count: Android removes it for good after a while, so it is no second copy.
     */
    fun hasCopy(id: String): Boolean = Memory.copy(id)?.let { place ->
        val hasBin = Build.VERSION.SDK_INT >= 30
        runCatching {
            App.context.contentResolver.query(Uri.parse(place), arrayOf(if (hasBin) MediaStore.MediaColumns.IS_TRASHED else MediaStore.MediaColumns._ID), null, null, null)
                ?.use { it.moveToFirst() && (!hasBin || it.getInt(0) == 0) }
        }.getOrNull()
    } == true

    /**
     * What the copy in the gallery does not hold of the saved video, in words. Empty when nothing is missing.
     * A stream becomes one file with one sound language and no subtitles.
     */
    fun lacking(download: Download, video: Video): List<String> {
        val apart = video.subtitles.isNotEmpty() && !Memory.hasWords(download.request.id)
        if (video.kind == "file") return listOfNotNull("the subtitles".takeIf { apart })
        val kept = download.request.streamKeys
        val languages = video.languages.distinct().size
        // HLS says which part is a subtitle. In DASH, anything beyond the picture and the sounds is one.
        val hasSubtitles = if (video.kind == "hls") kept.any { it.groupIndex == HlsMultivariantPlaylist.GROUP_INDEX_SUBTITLE }
            else kept.groupBy { it.periodIndex }.values.any { period -> period.map { it.groupIndex }.distinct().size > 1 + maxOf(languages, 1) }
        return listOfNotNull("the other sound languages".takeIf { languages > 1 && !Memory.hasAllSound(download.request.id) }, "the subtitles".takeIf { hasSubtitles || apart }, "the original quality".takeIf { Memory.isConverted(download.request.id) })
    }

    /** [kept] learns where the file is, once it is there. */
    private fun store(input: InputStream, name: String, type: String, done: (String) -> Unit, /** How long the file has to be, or 0. */ length: Long = 0, fromWeb: Boolean = false,
        task: Work.Task? = null, /** How long it is likely to be, for the progress. */ expected: Long = 0,
        /** The unfinished file to go on with, which holds [from] bytes already. */ into: Uri? = null, from: Long = 0,
        began: (Uri) -> Unit = {}, /** What to say where the unfinished file is kept, or null to remove it. */ stood: (written: Long, isCutShort: Boolean, isFull: Boolean) -> String? = { _, _, _ -> null },
        kept: (Uri) -> Unit = {}) { thread {
        var place: Uri? = null
        var isCutShort = false
        var isFull = false
        var reached = from
        val message = runCatching {
            place = into ?: Folder.create(name, type)
            if (into == null) began(place!!)
            val written = input.use { source ->
                val files = App.context.contentResolver
                val out = if (into == null) files.openOutputStream(place!!)!! else ParcelFileDescriptor.AutoCloseOutputStream(files.openFileDescriptor(into, if (from > 0) "wa" else "wt")!!)
                out.use { to ->
                    val buffer = ByteArray(1 shl 18)
                    var total = from
                    var measureAt = 0L
                    var told = 0L
                    while (true) {
                        check(task?.isCancelled != true && task?.isPaused != true)
                        // A few times a second at most, so that the screen is not flooded.
                        if (task != null && SystemClock.elapsedRealtime() - told >= 400) {
                            told = SystemClock.elapsedRealtime()
                            val done = total
                            main.post { Work.moved(task, if (expected > 0) minOf(99, (done * 100 / expected).toInt()) else -1, done) }
                        }
                        // A website may send far more than it said. The room that the phone needs for everything else stays free.
                        if (fromWeb && total >= measureAt) {
                            isFull = !Downloads.fits(0)
                            check(!isFull)
                            measureAt = total + MEASURE_EVERY
                        }
                        // Whatever breaks while reading from a website is the website's end of it, not the phone's room.
                        val count = try { source.read(buffer) } catch (problem: IOException) { isCutShort = fromWeb; throw problem }
                        if (count < 0) break
                        to.write(buffer, 0, count)
                        total += count
                        reached = total
                    }
                    if (task != null) task.bytes = total
                    total
                }
            }
            check(task?.isCancelled != true && task?.isPaused != true)
            isCutShort = written < length
            check(!isCutShort)
            // Until this has worked, the file stays unseen, and Android throws it away after some days.
            check(Folder.publish(place!!))
            kept(place!!)
            "Saved in ${Folder.name}"
        }.getOrElse {
            place?.let { stood(reached, isCutShort, isFull) } ?: run {
            place?.let(Folder::delete)
            if (task?.isCancelled == true) CANCELLED else if (isFull) "There is not enough free space for this file." else if (isCutShort) "The website did not send all of the file. Try again." else "The file could not be saved. Check the free space on your phone."
            }
        }
        main.post { done(message) }
    } }
}
