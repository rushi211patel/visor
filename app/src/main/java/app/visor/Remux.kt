package app.visor

import androidx.annotation.Keep

/** FFmpeg, as far as moving picture and sound into one file as they are. The code is in native/remux. */
object Remux {
    /** Told how many bytes are through. False stops it. */
    fun interface Told {
        // Called by its name from the native side.
        @Keep fun moved(bytes: Long): Boolean
    }

    /** Puts [gathered] into the file at [into], an "mp4" or a "matroska" one. Returns the times of its sections, or null where it failed. */
    fun join(gathered: Pieces.Gathered, into: String, format: String, told: Told): LongArray? {
        val sources = gathered.sections.flatten()
        val times = LongArray(gathered.sections.size * 2)
        val answer = run(sources.map { it.file.path }, sources.map { it.takes }, sources.map { longCode(it.language) }, gathered.sections.first().size, into, format, told, times)
        // Why, for the log: FFmpeg's number, and the size and first bytes of each file.
        if (answer != 0) android.util.Log.w("Oriel", "Not made into one $format: $answer " + sources.joinToString { source ->
            val head = runCatching { source.file.inputStream().use { input -> ByteArray(16).also { input.read(it) } } }.getOrNull()
            "${source.takes} ${source.file.length()} ${head?.joinToString("") { "%02x".format(it) }}"
        })
        return times.takeIf { answer == 0 }
    }

    /** A file says its languages in three letters. */
    fun longCode(language: String): String = if (language.isEmpty()) "" else runCatching { java.util.Locale.forLanguageTag(language).isO3Language }.getOrDefault("")

    /** The native work, which tests on a computer stand in for. */
    var run: (List<String>, List<String>, List<String>, Int, String, String, Told, LongArray) -> Int = { files, takes, languages, count, into, format, told, times ->
        loaded
        join(files.toTypedArray(), takes.toTypedArray(), languages.toTypedArray(), count, into, format, told, times)
    }

    private val loaded by lazy { System.loadLibrary("oremux") }

    private external fun join(files: Array<String>, takes: Array<String>, languages: Array<String>, count: Int, into: String, format: String, told: Told, times: LongArray): Int
}
