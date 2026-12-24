package app.visor

import android.content.ContentValues
import android.net.Uri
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
import java.io.InputStream
import kotlin.concurrent.thread

/** Copies downloads to the phone's own folders, where the gallery and other players find them. */
object Export {
    private val main = Handler(Looper.getMainLooper())

    /** An ordinary file is copied as it is. A stream becomes one MP4 with the chosen language and no loss of quality. */
    fun toPhone(request: DownloadRequest, language: String?, progress: (Int) -> Unit, done: (String) -> Unit) {
        val video = Video.from(request.data)
        if (video.kind == "file") {
            val source = Downloads.source(video).setUpstreamDataSourceFactory(null).createDataSource()
            return store(DataSourceInputStream(source, DataSpec(request.uri)), fileName(video.title, video.extension()), video.type, video.isAudio, done)
        }
        val copy = File(App.context.externalCacheDir ?: App.context.cacheDir, "export.mp4")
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
                store(copy.inputStream(), fileName(video.title, "mp4"), "video/mp4", false) { copy.delete(); done(it) }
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
    fun save(response: WebResponse, done: (String) -> Unit) {
        val body = response.body ?: return done("The website sent an empty file.")
        val type = header(response, "content-type").substringBefore(';').trim()
        val offered = Regex("""filename\*?=(?:UTF-8'')?"?([^";]+)""", RegexOption.IGNORE_CASE).find(header(response, "content-disposition"))?.groupValues?.get(1)
        val name = Uri.decode(offered ?: Uri.parse(response.uri).lastPathSegment ?: "download")
        store(body, name.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), " ").trim().takeLast(120).ifEmpty { "download" }, type, null, done)
    }

    fun header(response: WebResponse, name: String) = response.headers.entries.firstOrNull { it.key.equals(name, true) }?.value.orEmpty()

    fun fileName(title: String, extension: String) =
        title.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), " ").replace(Regex("""\s+"""), " ").trim().trimEnd('.').take(90).ifEmpty { "Video" } + ".$extension"

    /** [isAudio] is null for a file that is neither video nor music. */
    private fun store(input: InputStream, name: String, type: String, isAudio: Boolean?, done: (String) -> Unit) { thread {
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
        val message = runCatching {
            place = files.insert(collection, values)
            input.use { from -> files.openOutputStream(place!!)!!.use { from.copyTo(it, 1 shl 18) } }
            files.update(place!!, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            "Saved in the ${folder.substringBefore('/')} folder"
        }.getOrElse {
            place?.let { unfinished -> runCatching { files.delete(unfinished, null, null) } }
            "The file could not be saved. Check the free space on your phone."
        }
        main.post { done(message) }
    } }
}
