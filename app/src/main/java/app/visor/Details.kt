package app.visor

import android.app.Activity

/** What there is to know about one video, on one sheet. What is not known is left out. */
fun showDetails(activity: Activity, vararg facts: Pair<String, String?>): Sheet {
    return Sheet(activity, "Details").show(facts.mapNotNull { (label, value) -> value?.takeIf { it.isNotEmpty() }?.let { Row(label, it) } })
}

/** "MKV" for "video/x-matroska". Where the type says nothing, the end of the file's name may. */
fun formatName(type: String, fileName: String = ""): String = when (type.lowercase()) {
    "video/mp4" -> "MP4"
    "video/x-matroska" -> "MKV"
    "video/webm", "audio/webm" -> "WEBM"
    "video/quicktime" -> "MOV"
    "video/3gpp" -> "3GP"
    "video/x-msvideo", "video/avi" -> "AVI"
    "video/mp2t" -> "TS"
    "audio/mp4", "audio/x-m4a" -> "M4A"
    "audio/mpeg" -> "MP3"
    "audio/ogg" -> "OGG"
    else -> fileName.substringAfterLast('.', "").takeIf { it.length in 2..4 && it.all(Char::isLetterOrDigit) }?.uppercase().orEmpty()
}
