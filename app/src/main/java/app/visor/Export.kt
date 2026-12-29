package app.visor

import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import androidx.media3.common.MediaItem
import androidx.media3.common.util.Clock
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultDecoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExoPlayerAssetLoader
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import org.mozilla.geckoview.WebResponse
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlin.concurrent.thread

/** Copies downloads to the phone's own folders, where the gallery and other players find them. */
object Export {
    private const val COPY = "copy-"
    private const val MEASURE_EVERY = 8_000_000L
    const val CANCELLED = "Cancelled. Nothing was kept."
    private val main = Handler(Looper.getMainLooper())
    private val folder get() = App.context.externalCacheDir ?: App.context.cacheDir

    /** Copies that were cut off when Android closed the app. Nothing is being copied yet when this is called. */
    fun clearLeftovers() { folder.listFiles().orEmpty().filter { it.name.startsWith(COPY) || it.name == "export.mp4" }.forEach { it.deleteRecursively() } }

    /** An ordinary file is copied as it is. A stream becomes one MP4 with the chosen language and no loss of quality. */
    fun toPhone(request: DownloadRequest, language: String?, bytes: Long, /** Where the copy's progress is told, and whether it was cancelled. */ task: Work.Task? = null, /** Learns where the copy is, before [done] hears that it is there. */ placed: (Uri) -> Unit = {}, /** For listening only: the sound goes into the Music folder. */ isSoundOnly: Boolean = false, /** Of a stream: the other sound languages, which go into the same file. */ others: List<String> = emptyList(), done: (String) -> Unit) {
        val video = Downloads.video(request)
        val sound = video.sound
        val isOneFile = video.kind == "file" && sound == null && !isSoundOnly
        // A stream is on the phone three times for a moment: in Oriel, as one file, and in the gallery. So is a film in two files.
        if (!Downloads.fits(bytes * (if (isOneFile) 1 else 2))) return done("There is not enough free space for a copy.")
        if (isOneFile) {
            val source = Downloads.source(video).setUpstreamDataSourceFactory(null).createDataSource()
            return store(DataSourceInputStream(source, DataSpec.Builder().setUri(request.uri).setKey(request.customCacheKey).build()), fileName(video.title, video.extension()), video.mimeType, video.isAudio, done, task = task, expected = bytes) {
                Memory.setCopy(request.id, it.toString()); Memory.setConverted(request.id, false); Memory.setAllSound(request.id, true); keepWords(request.id, video); placed(it)
            }
        }
        // Several copies can be made at the same time.
        val copy = runCatching { File.createTempFile(COPY, ".mp4", folder) }.getOrNull() ?: return done("This video could not be copied. Check the free space on your phone.")
        if (video.kind == "file") {
            // Tracks only move into another file, as they are, so nothing gets worse: picture and sound into one, or the sound alone.
            val key = request.customCacheKey ?: request.uri.toString()
            val saved = Downloads.source(video).setUpstreamDataSourceFactory(null).setCacheKeyFactory { if (it.uri == request.uri) key else soundKey(key) }
            val picture = request.uri.takeIf { !isSoundOnly }
            val from = if (sound != null) Uri.parse(sound.url) else request.uri.takeIf { isSoundOnly }
            thread {
                val isJoined = join(App.context, picture, from, copy, saved)
                main.post {
                    if (!isJoined) { copy.delete(); done("This video could not be copied. It still plays in Oriel.") }
                    else storeCopy(copy, video, request.id, false, isSoundOnly, true, task, placed, done)
                }
            }
            return
        }
        val failed = { listOf(copy).forEach { it.delete() }; done(if (task?.isCancelled == true) CANCELLED else "This video could not be copied. It still plays in Oriel.") }
        val passes = 1 + others.size
        transform(request, video, language, isSoundOnly, copy, task, 0, passes, failed) { changed ->
            if (others.isEmpty()) return@transform storeCopy(copy, video, request.id, changed, isSoundOnly, video.languages.distinct().size < 2, task, placed, done)
            val sounds = mutableListOf<File>()
            fun next(index: Int, isChanged: Boolean) {
                if (index < others.size) {
                    val sound = runCatching { File.createTempFile(COPY, ".m4a", folder) }.getOrNull() ?: run { sounds.forEach { it.delete() }; return failed() }
                    sounds += sound
                    transform(request, video, others[index], true, sound, task, index + 1, passes, { sounds.forEach { it.delete() }; failed() }) { next(index + 1, isChanged || it) }
                    return
                }
                val whole = runCatching { File.createTempFile(COPY, ".mp4", folder) }.getOrNull() ?: run { sounds.forEach { it.delete() }; return failed() }
                thread {
                    // Tracks only move into one file, as they are.
                    val isJoined = join(App.context, Uri.fromFile(copy), null, whole, more = sounds.map(Uri::fromFile))
                    main.post {
                        sounds.forEach { it.delete() }
                        copy.delete()
                        if (!isJoined || task?.isCancelled == true) { whole.delete(); failed() }
                        else storeCopy(whole, video, request.id, isChanged, false, true, task, placed, done)
                    }
                }
            }
            next(0, changed)
        }
    }

    /** One MP4 of a saved stream, or with [isSoundOnly] one M4A, in one language. [then] hears whether the phone had to convert anything. */
    private fun transform(request: DownloadRequest, video: Video, language: String?, isSoundOnly: Boolean, into: File, task: Work.Task?, pass: Int, passes: Int, failed: () -> Unit, then: (Boolean) -> Unit) {
        if (task?.isCancelled == true) return failed()
        val sources = DefaultMediaSourceFactory(App.context).setDataSourceFactory(Downloads.source(video).setUpstreamDataSourceFactory(null))
        val loader = ExoPlayerAssetLoader.Factory(App.context, DefaultDecoderFactory.Builder(App.context).build(), Clock.DEFAULT, sources, { context ->
            DefaultTrackSelector(context).apply { parameters = buildUponParameters().setForceHighestSupportedBitrate(true).setConstrainAudioChannelCountToDeviceCapabilities(false).setPreferredAudioLanguage(language).build() }
        }, null, null)
        val transformer = Transformer.Builder(App.context).setAssetLoaderFactory(loader).build()
        val watch = object : Runnable {
            override fun run() {
                val holder = ProgressHolder()
                if (task != null && transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) Work.moved(task, (pass * 100 + holder.progress) / passes)
                main.postDelayed(this, 500)
            }
        }
        transformer.addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, result: ExportResult) {
                main.removeCallbacks(watch)
                task?.stop = {}
                then(listOf(result.videoConversionProcess, result.audioConversionProcess).any { it == ExportResult.CONVERSION_PROCESS_TRANSCODED || it == ExportResult.CONVERSION_PROCESS_TRANSMUXED_AND_TRANSCODED })
            }

            override fun onError(composition: Composition, result: ExportResult, error: ExportException) {
                main.removeCallbacks(watch)
                task?.stop = {}
                into.delete()
                failed()
            }
        })
        // A phone may refuse already at the start. Then the list must not wait for a copy that never comes.
        runCatching { transformer.start(EditedMediaItem.Builder(request.toMediaItem()).setRemoveVideo(isSoundOnly).build(), into.path) }.onSuccess {
            // A cancelled pass says nothing more, so it is ended here.
            task?.stop = { main.removeCallbacks(watch); transformer.cancel(); into.delete(); task?.stop = {}; failed() }
            watch.run()
        }.onFailure {
            into.delete()
            failed()
        }
    }

    /** Puts the one file that was made of a saved video into the gallery. [changed] is true when the phone had to convert it. */
    private fun storeCopy(copy: File, video: Video, id: String, changed: Boolean, isSoundOnly: Boolean, hasAllSound: Boolean, task: Work.Task?, placed: (Uri) -> Unit, done: (String) -> Unit) =
        store(copy.inputStream(), fileName(video.title, if (isSoundOnly) "m4a" else "mp4"), if (isSoundOnly) "audio/mp4" else "video/mp4", isSoundOnly, done = { said ->
            copy.delete()
            // The picture and the sound are only put into another file. If this phone could not do that, it says so.
            done(if (changed && said != CANCELLED) "$said. Your phone had to convert it, so the original in Oriel is better." else said)
        }, task = task, expected = copy.length()) {
            // A copy of the sound alone is no copy of the video, so deleting the video still asks first.
            if (!isSoundOnly) { Memory.setCopy(id, it.toString()); Memory.setConverted(id, changed); Memory.setAllSound(id, hasAllSound); keepWords(id, video) }
            placed(it)
        }

    /**
     * Puts the subtitle files of a saved video beside its copy, under the same name, where other players look for them.
     * On a phone that takes no such file there, the copy goes without them, and deleting the video still says so.
     */
    private fun keepWords(id: String, video: Video) {
        val mine = video.subtitles.filter { it.url.startsWith("file:") }
        if (mine.isEmpty()) return
        thread {
            val resolver = App.context.contentResolver
            val name = fileName(video.title, "x").removeSuffix(".x")
            val kept = mine.withIndex().count { (index, subtitle) ->
                val file = File(Uri.parse(subtitle.url).path.orEmpty())
                val language = subtitle.language.ifEmpty { "${index + 1}" }
                var made: Uri? = null
                runCatching {
                    val entry = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, "$name.$language.${file.extension}")
                        put(MediaStore.MediaColumns.MIME_TYPE, when (file.extension) { "srt" -> "application/x-subrip"; "ass", "ssa" -> "text/x-ssa"; else -> "text/vtt" })
                        put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/Oriel")
                    }
                    made = resolver.insert(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), entry)!!
                    resolver.openOutputStream(made!!)!!.use { to -> file.inputStream().use { it.copyTo(to) } }
                }.onFailure { made?.let { runCatching { resolver.delete(it, null, null) } } }.isSuccess
            }
            if (kept == mine.size && kept == video.subtitles.size) main.post { Memory.setWords(id, true) }
        }
    }

    /** Puts a finished file of Oriel's own into the gallery. [kept] learns where it is, before [done] hears that it is there. */
    fun keepFile(file: File, name: String, type: String, isAudio: Boolean, kept: (Uri) -> Unit, done: (String) -> Unit) =
        store(file.inputStream(), name, type, isAudio, done, file.length(), kept = kept)

    /** Saves a file, such as a document, that a website offered for download. */
    fun save(response: WebResponse, /** Learns where the file is, before [done] hears that it is there. */ placed: (Uri) -> Unit = {}, /** From a private tab, so it is not listed. */ isPrivate: Boolean = false,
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
        val task = Work.of(part.id) ?: Work.begin(part.id, part.name, isCopy = false, isPrivate = part.isPrivate)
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
            if (said != CANCELLED && said != Unfinished.PAUSED && SystemClock.elapsedRealtime() - begun >= 3000) announceFile(part.name, said, part.isPrivate)
            done(said)
        }
        store(body, part.name, part.type, null, ended, part.total, fromWeb = true, task = task, expected = part.total,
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
            if (!part.isPrivate) main.post {
                Memory.keepFiles(listOf(Memory.Kept(name, place.toString(), maxOf(total, part.total), System.currentTimeMillis())) + Memory.files)
            }
            placed(place)
        }
    }

    /** What the phone calls the file at [place], or [usual] where it does not say. */
    fun nameAt(place: Uri, usual: String): String = runCatching {
        App.context.contentResolver.query(place, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()?.takeIf { it.substringAfterLast('.') == usual.substringAfterLast('.') } ?: usual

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
        safe(title).replace(Regex("""\s+"""), " ").trim().trim('.').take(90).trim().ifEmpty { "Video" } + ".$extension"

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

    /** [isAudio] is null for a file that is neither video nor music. [kept] learns where the file is, once it is there. */
    private fun store(input: InputStream, name: String, type: String, isAudio: Boolean?, done: (String) -> Unit, /** How long the file has to be, or 0. */ length: Long = 0, fromWeb: Boolean = false,
        task: Work.Task? = null, /** How long it is likely to be, for the progress. */ expected: Long = 0,
        /** The unfinished file to go on with, which holds [from] bytes already. */ into: Uri? = null, from: Long = 0,
        began: (Uri) -> Unit = {}, /** What to say where the unfinished file is kept, or null to remove it. */ stood: (written: Long, isCutShort: Boolean, isFull: Boolean) -> String? = { _, _, _ -> null },
        kept: (Uri) -> Unit = {}) { thread {
        val (collection, folder) = when (isAudio) {
            null -> MediaStore.Downloads.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_DOWNLOADS
            true -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to "${Environment.DIRECTORY_MUSIC}/Oriel"
            false -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI to "${Environment.DIRECTORY_MOVIES}/Oriel"
        }
        val files = App.context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            if (type.isNotEmpty()) put(MediaStore.MediaColumns.MIME_TYPE, type)
            put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        var place: Uri? = null
        var isCutShort = false
        var isFull = false
        var reached = from
        val message = runCatching {
            place = into ?: files.insert(collection, values)
            if (into == null) began(place!!)
            val written = input.use { source ->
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
            check(files.update(place!!, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) == 1)
            kept(place!!)
            "Saved in the ${folder.substringBefore('/')} folder"
        }.getOrElse {
            place?.let { stood(reached, isCutShort, isFull) } ?: run {
            place?.let { unfinished -> runCatching { files.delete(unfinished, null, null) } }
            if (task?.isCancelled == true) CANCELLED else if (isFull) "There is not enough free space for this file." else if (isCutShort) "The website did not send all of the file. Try again." else "The file could not be saved. Check the free space on your phone."
            }
        }
        main.post { done(message) }
    } }
}
