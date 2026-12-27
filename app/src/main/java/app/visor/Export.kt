package app.visor

import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.media3.common.MediaItem
import androidx.media3.common.util.Clock
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultDecoderFactory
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
    private val main = Handler(Looper.getMainLooper())
    private val folder get() = App.context.externalCacheDir ?: App.context.cacheDir

    /** Copies that were cut off when Android closed the app. Nothing is being copied yet when this is called. */
    fun clearLeftovers() { folder.listFiles().orEmpty().filter { it.name.startsWith(COPY) || it.name == "export.mp4" }.forEach { it.delete() } }

    /** An ordinary file is copied as it is. A stream becomes one MP4 with the chosen language and no loss of quality. */
    fun toPhone(request: DownloadRequest, language: String?, bytes: Long, progress: (Int) -> Unit, /** Learns where the copy is, before [done] hears that it is there. */ placed: (Uri) -> Unit = {}, done: (String) -> Unit) {
        val video = Downloads.video(request)
        // A stream is on the phone three times for a moment: in Visor, as one file, and in the gallery.
        if (!Downloads.fits(bytes * (if (video.kind == "file") 1 else 2))) return done("There is not enough free space for a copy.")
        if (video.kind == "file") {
            val source = Downloads.source(video).setUpstreamDataSourceFactory(null).createDataSource()
            return store(DataSourceInputStream(source, DataSpec.Builder().setUri(request.uri).setKey(request.customCacheKey).build()), fileName(video.title, video.extension()), video.type, video.isAudio, done) { Memory.setCopy(request.id, it.toString()); placed(it) }
        }
        // Several copies can be made at the same time.
        val copy = File.createTempFile(COPY, ".mp4", folder)
        val sources = DefaultMediaSourceFactory(App.context).setDataSourceFactory(Downloads.source(video))
        val loader = ExoPlayerAssetLoader.Factory(App.context, DefaultDecoderFactory.Builder(App.context).build(), Clock.DEFAULT, sources, { context ->
            DefaultTrackSelector(context).apply { parameters = buildUponParameters().setForceHighestSupportedBitrate(true).setConstrainAudioChannelCountToDeviceCapabilities(false).setPreferredAudioLanguage(language).build() }
        }, null, null)
        val transformer = Transformer.Builder(App.context).setAssetLoaderFactory(loader).build()
        val watch = object : Runnable {
            override fun run() {
                val holder = ProgressHolder()
                if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) progress(holder.progress)
                main.postDelayed(this, 500)
            }
        }
        transformer.addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, result: ExportResult) {
                main.removeCallbacks(watch)
                val changed = listOf(result.videoConversionProcess, result.audioConversionProcess).any { it == ExportResult.CONVERSION_PROCESS_TRANSCODED || it == ExportResult.CONVERSION_PROCESS_TRANSMUXED_AND_TRANSCODED }
                store(copy.inputStream(), fileName(video.title, "mp4"), "video/mp4", false, done = { said ->
                    copy.delete()
                    // The picture and the sound are only put into another file. If this phone could not do that, it says so.
                    done(if (changed) "$said. Your phone had to convert it, so the original in Visor is better." else said)
                }) { Memory.setCopy(request.id, it.toString()); placed(it) }
            }

            override fun onError(composition: Composition, result: ExportResult, error: ExportException) {
                main.removeCallbacks(watch)
                copy.delete()
                done("This video could not be copied. It still plays in Visor.")
            }
        })
        transformer.start(request.toMediaItem(), copy.path)
        watch.run()
    }

    /** Saves a file, such as a document, that a website offered for download. */
    fun save(response: WebResponse, /** Learns where the file is, before [done] hears that it is there. */ placed: (Uri) -> Unit = {}, done: (String) -> Unit) {
        val body = response.body ?: return done("The website sent an empty file.")
        val type = header(response, "content-type").substringBefore(';').trim()
        // The length of a packed answer is that of the parcel, so it says nothing about the file.
        val length = header(response, "content-encoding").let { if (it.isEmpty() || it.equals("identity", true)) header(response, "content-length").toLongOrNull() else null } ?: 0
        store(body, nameOf(header(response, "content-disposition"), response.uri), type, null, done, length, fromWeb = true, kept = placed)
    }

    fun header(response: WebResponse, name: String) = response.headers.entries.firstOrNull { it.key.equals(name, true) }?.value.orEmpty()

    /** The name that the website gives its file, in [disposition], or else the last part of the address. Safe as a file name. */
    fun nameOf(disposition: String, address: String): String {
        // The form with a star names the file in full, also with letters outside English, so it goes first.
        val offered = Regex("""filename\*\s*=\s*(?:UTF-8'[^']*')?"?([^";]+)""", RegexOption.IGNORE_CASE).find(disposition)?.groupValues?.get(1)
            ?: Regex("""filename\s*=\s*(?:"([^"]*)"|([^;]+))""", RegexOption.IGNORE_CASE).find(disposition)?.run { groupValues[1].ifEmpty { groupValues[2] } }
        val name = Uri.decode(offered?.trim()?.ifEmpty { null } ?: Uri.parse(address).lastPathSegment ?: "download")
        return name.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), " ").trim().takeLast(120).ifEmpty { "download" }
    }

    fun fileName(title: String, extension: String) =
        title.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), " ").replace(Regex("""\s+"""), " ").trim().trimEnd('.').take(90).ifEmpty { "Video" } + ".$extension"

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

    /** [isAudio] is null for a file that is neither video nor music. [kept] learns where the file is, once it is there. */
    private fun store(input: InputStream, name: String, type: String, isAudio: Boolean?, done: (String) -> Unit, /** How long the file has to be, or 0. */ length: Long = 0, fromWeb: Boolean = false, kept: (Uri) -> Unit = {}) { thread {
        val (collection, folder) = when (isAudio) {
            null -> MediaStore.Downloads.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_DOWNLOADS
            true -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to "${Environment.DIRECTORY_MUSIC}/Visor"
            false -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI to "${Environment.DIRECTORY_MOVIES}/Visor"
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
        val message = runCatching {
            place = files.insert(collection, values)
            val written = input.use { from ->
                files.openOutputStream(place!!)!!.use { to ->
                    val buffer = ByteArray(1 shl 18)
                    var total = 0L
                    while (true) {
                        // Whatever breaks while reading from a website is the website's end of it, not the phone's room.
                        val count = try { from.read(buffer) } catch (problem: IOException) { isCutShort = fromWeb; throw problem }
                        if (count < 0) break
                        to.write(buffer, 0, count)
                        total += count
                    }
                    total
                }
            }
            isCutShort = written < length
            check(!isCutShort)
            files.update(place!!, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            kept(place!!)
            "Saved in the ${folder.substringBefore('/')} folder"
        }.getOrElse {
            place?.let { unfinished -> runCatching { files.delete(unfinished, null, null) } }
            if (isCutShort) "The website did not send all of the file. Try again." else "The file could not be saved. Check the free space on your phone."
        }
        main.post { done(message) }
    } }
}
