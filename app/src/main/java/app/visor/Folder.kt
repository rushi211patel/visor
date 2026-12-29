package app.visor

import android.content.ContentValues
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.core.net.toUri

/** Where finished files go: Download/Oriel, or a folder that the user chose with Android's own picker. */
object Folder {
    val USUAL = "${Environment.DIRECTORY_DOWNLOADS}/Oriel"
    private val resolver get() = App.context.contentResolver

    /** The chosen folder, while Android still lets Oriel write there. */
    private val chosen: Uri? get() = Memory.saveFolder?.toUri()?.takeIf { tree -> resolver.persistedUriPermissions.any { it.uri == tree && it.isWritePermission } }

    /** The folder's path as a person knows it, such as "Download/Oriel". */
    val name: String get() = chosen?.let { pathOf(it) } ?: USUAL

    private fun pathOf(tree: Uri) = runCatching { DocumentsContract.getTreeDocumentId(tree).substringAfter(':').ifEmpty { "Phone storage" } }.getOrDefault("Your folder")

    /** A new file, unseen by others until [publish] where the phone can do that. A name that is taken gets a number, so nothing is written over. */
    fun create(name: String, type: String): Uri? {
        chosen?.let { tree ->
            runCatching {
                val folder = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
                DocumentsContract.createDocument(resolver, folder, type.ifEmpty { "application/octet-stream" }, name)
            }.getOrNull()?.let { return it }
            // The folder was deleted meanwhile: the file is not lost for that.
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            if (type.isNotEmpty()) put(MediaStore.MediaColumns.MIME_TYPE, type)
            put(MediaStore.MediaColumns.RELATIVE_PATH, USUAL)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        return resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
    }

    private fun isDocument(place: Uri) = place.authority != MediaStore.AUTHORITY

    fun publish(place: Uri): Boolean = isDocument(place) || resolver.update(place, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) == 1

    /**
     * A video is known by its address in the phone's list of videos, and through that Android lets no app change a file that
     * went into a chosen folder. Through the folder it does, so the file's address there is used where the other is refused.
     */
    private fun inFolder(place: Uri): Uri? = if (isDocument(place) || chosen == null) null else runCatching { MediaStore.getDocumentUri(App.context, place) }.getOrNull()

    fun delete(place: Uri): Boolean = runCatching {
        if (isDocument(place)) DocumentsContract.deleteDocument(resolver, place) else resolver.delete(place, null, null) > 0
    }.getOrDefault(false) || inFolder(place)?.let { runCatching { DocumentsContract.deleteDocument(resolver, it) }.getOrDefault(false) } == true

    /** Returns the address that the file has from now on, or null where Android refused. */
    fun rename(place: Uri, name: String): Uri? = runCatching {
        if (isDocument(place)) DocumentsContract.renameDocument(resolver, place, name)
        else place.takeIf { resolver.update(it, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, name) }, null, null) == 1 }
    }.getOrNull() ?: inFolder(place)?.let { document -> runCatching { DocumentsContract.renameDocument(resolver, document, name) }.getOrNull()?.let(::media) }

    /** The address under which the phone's own list of videos knows a video, or else [place] as it is. */
    fun media(place: Uri): Uri {
        val found = if (isDocument(place)) runCatching { MediaStore.getMediaUri(App.context, place) }.getOrNull() ?: return place else place
        val isVideo = runCatching { resolver.getType(place) }.getOrNull().orEmpty().startsWith("video/")
        val listed = if (!isVideo) found else android.content.ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, android.content.ContentUris.parseId(found))
        // Without leave to see videos, Android refuses that address for a file from a chosen folder. Oriel would take the file for
        // gone and write it once more each time.
        return if (listed == place || isShown(listed)) listed else place
    }

    private fun isShown(listed: Uri) = runCatching { resolver.query(listed, arrayOf(MediaStore.MediaColumns._ID), null, null, null)?.use { it.moveToFirst() } == true }.getOrDefault(false)
}
