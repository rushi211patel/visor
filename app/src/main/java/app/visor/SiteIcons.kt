package app.visor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * The pictures of the websites on the start screen. Each comes from the website itself, once it has been visited in an ordinary tab,
 * and never from another service, which would learn which websites those are.
 */
object SiteIcons {
    private const val MOST_BYTES = 512 * 1024L
    private const val MONTH = 30 * 24 * 60 * 60 * 1000L

    private val folder by lazy { File(App.context.filesDir, "icons").apply { mkdirs() } }
    /** Where the picture of each visited website is, as its pages said. In memory only. */
    private val told = HashMap<String, String>()
    /** Read from the phone once. Null for a website without a picture. */
    private val loaded = HashMap<String, Bitmap?>()
    private val asking = mutableSetOf<String>()
    private val worker = Executors.newSingleThreadExecutor()
    private val main by lazy { Handler(Looper.getMainLooper()) }
    /** A picture has just arrived. */
    var onChange: () -> Unit = {}

    /** "youtube.com" for "https://m.youtube.com/watch": the phone's page and the computer's page are one website. */
    fun nameOf(url: String) = Uri.parse(url).host.orEmpty().lowercase().removePrefix("www.").removePrefix("m.")

    /** The file's name says nothing about the website. */
    private fun file(name: String) = File(folder, MessageDigest.getInstance("SHA-256").digest(name.toByteArray()).take(16).joinToString("") { "%02x".format(it) } + ".png")

    fun of(url: String): Bitmap? {
        val name = nameOf(url)
        if (name !in loaded) loaded[name] = BitmapFactory.decodeFile(file(name).path)
        return loaded[name]
    }

    /** A page said where its website's picture is. Only an encrypted address outside the home network is ever asked. */
    fun seen(page: String, address: String) {
        if (!address.startsWith("https://") || Address.isAtHome(address)) return
        told[nameOf(page)] = address
        gather()
    }

    /** Fetches what is missing for the websites on the start screen, also right after one was added. */
    fun gather(sites: List<Memory.Visit> = Memory.sites) {
        for (name in sites.map { nameOf(it.url) }.distinct()) {
            val address = told[name] ?: continue
            if (name in asking || System.currentTimeMillis() - file(name).lastModified() < MONTH) continue
            asking += name
            worker.execute {
                val picture = runCatching { fetch(address) }.getOrNull()
                main.post { asking -= name; picture?.let { keep(name, it) } }
            }
        }
    }

    fun keep(name: String, picture: Bitmap) {
        runCatching { file(name).outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        loaded[name] = picture
        onChange()
    }

    /** Leaves only the pictures of [sites]. */
    fun keepOnly(sites: List<Memory.Visit>) {
        val stay = sites.map { file(nameOf(it.url)).name }.toSet()
        loaded.clear()
        worker.execute { folder.listFiles().orEmpty().filter { it.name !in stay }.forEach { it.delete() } }
    }

    private val client by lazy {
        // Also after a redirect, nothing at home is asked.
        Network.plain.newBuilder().addNetworkInterceptor { chain ->
            if (Address.isAtHome(chain.request().url.toString())) throw IOException("A device at home")
            chain.proceed(chain.request())
        }.build()
    }

    private fun fetch(address: String): Bitmap? = client.newCall(Request.Builder().url(address).build()).execute().use { answer ->
        if (!answer.isSuccessful) return null
        val source = answer.body?.source() ?: return null
        if (source.request(MOST_BYTES + 1)) return null
        picture(source.buffer.readByteArray())
    }

    /** A picture that is worth showing: not so small that it would blur, not so large that it fills the memory. */
    fun picture(bytes: ByteArray): Bitmap? {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
        if (minOf(size.outWidth, size.outHeight) < 32 || maxOf(size.outWidth, size.outHeight) > 2048) return null
        var step = 1
        while (maxOf(size.outWidth, size.outHeight) / step > 256) step *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = step })
    }
}
