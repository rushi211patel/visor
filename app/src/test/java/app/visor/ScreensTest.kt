package app.visor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.activity.ComponentActivity
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.media3.common.C
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadProgress
import androidx.media3.exoplayer.offline.DownloadRequest
import app.visor.databinding.BrowserBinding
import app.visor.databinding.PlayerBinding
import app.visor.databinding.SegmentBinding
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File

/** Draws the real layouts to build/screens, to look at them without a phone. The size is that of a Pixel 6a. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class ScreensTest(private val theme: String) {
    @Config(sdk = [36], qualifiers = "w411dp-h860dp-night-xhdpi") class Dark : ScreensTest("dark")
    @Config(sdk = [36], qualifiers = "w411dp-h860dp-notnight-xhdpi") class Light : ScreensTest("light")

    private val activity by lazy {
        Robolectric.buildActivity(ComponentActivity::class.java).also { it.get().setTheme(R.style.Theme_Visor) }.setup().get()
    }

    private fun picture(name: String): Bitmap = javaClass.getResourceAsStream("/$name.png")!!.use { BitmapFactory.decodeStream(it) }

    private fun draw(view: View, name: String, width: Int = 822, height: Int = 1720) {
        shadowOf(activity.mainLooper).idle()
        val tall = if (height > 0) View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY) else View.MeasureSpec.makeMeasureSpec(1700, View.MeasureSpec.AT_MOST)
        repeat(3) { view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), tall); view.layout(0, 0, width, view.measuredHeight); shadowOf(activity.mainLooper).idle() }
        val picture = Bitmap.createBitmap(width, view.measuredHeight, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(picture).apply { drawColor(activity.getColor(R.color.background)) })
        File("build/screens").apply { mkdirs() }.resolve("$name-$theme.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun drawSheet(name: String) { shadowOf(activity.mainLooper).idle(); draw(ShadowDialog.getLatestDialog().window!!.decorView, name, height = 0) }

    private fun browser() = BrowserBinding.inflate(activity.layoutInflater).apply {
        page.isInvisible = true
        home.root.isVisible = false
        pageRow.isVisible = false
        field.isVisible = false
        nav.isVisible = false
        stack.setBackgroundResource(R.drawable.fade)
    }

    @Test fun home() {
        for ((name, film) in listOf("home" to Memory.Film("Sintel", "a", true, 510_000, 888_000), "home-long" to Memory.Film("Night of the Living Dead", "a", true, 1_960_000, 5_760_000), "home-first" to null)) {
            val view = browser()
            view.home.root.isVisible = true
            view.field.isVisible = true
            view.nav.isVisible = true
            view.navHome.isActivated = true
            val home = Home(view.home, {}, {})
            home.show(film, if (film == null) null else picture(if (film.title == "Sintel") "sintel" else "night"), Memory.sites + if (film?.title == "Sintel") emptyList() else listOf(Memory.Visit("https://nasa.gov", "Nasa")),
                if (film == null) emptyList() else listOf(Memory.Visit("https://archive.org/details/sintel", "Sintel, a short film"), Memory.Visit("https://www.nasa.gov/live", "NASA Live")))
            home.showShield(if (film == null) Engine.Shield.GETTING else Engine.Shield.ON)
            draw(view.root, name)
        }
        val view = browser()
        view.home.root.isVisible = true
        view.field.isVisible = true
        view.nav.isVisible = true
        view.navHome.isActivated = true
        Home(view.home, {}, {}).run { showPrivate(Memory.sites); showShield(Engine.Shield.ON) }
        draw(view.root, "home-private")
    }

    @Test fun page() {
        for (isSmall in listOf(false, true)) {
            val view = browser()
            view.root.setBackgroundColor(android.graphics.Color.WHITE)
            view.stack.background = null
            view.pageRow.isVisible = true
            view.host.text = "archive.org"
            view.host.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_secure_small, 0, 0, 0)
            view.shield.text = "31"
            view.found.isVisible = !isSmall
            view.foundSmall.isVisible = isSmall
            view.foundSmall.text = "Video ready"
            view.foundTitle.text = "Video ready"
            view.foundDetail.text = "Up to 1080p · Hindi, English"
            if (!isSmall) { view.bar.setPadding(20, 20, 20, 20); view.bar.setBackgroundResource(R.drawable.found); view.pageRow.setBackgroundResource(R.drawable.row_page) }
            view.message.isVisible = isSmall
            view.messageText.text = "Stopped a new window to ads.example"
            view.messageAction.text = "Open"
            draw(view.root, if (isSmall) "page-small" else "page")
        }
    }

    @Test fun typing() {
        val view = browser()
        view.field.isVisible = true
        view.address.setText("arch")
        view.paste.isVisible = false
        view.clear.isVisible = true
        view.suggestions.isVisible = true
        view.suggestions.setPadding(0, 0, 0, 200)
        view.suggestions.showRows(fromBottom = true).submitList(listOf(Row("arch", "Open or search", R.drawable.ic_search, onClick = {}), Row("Feature films", "archive.org/details/feature_films", R.drawable.ic_clock, onClick = {})))
        draw(view.root, "typing", height = 1000)
    }

    @Test fun protection() {
        val view = browser()
        view.protection.root.isVisible = true
        view.nav.isVisible = true
        view.nav.setPadding(16, 20, 16, 20)
        val screen = Protection(view.protection, {}, {}, {}, {}, {}, {})
        screen.show(Engine.Shield.ON, "archive.org", "31")
        draw(view.root, "protection")
        screen.show(Engine.Shield.FAILED, "", "")
        draw(view.root, "protection-off")
    }

    private fun download(title: String, state: Int, percent: Float = 100f, bytes: Long = 1_200_000_000): Download {
        val video = Video("https://a.example/$title", "hls", title = title, languages = listOf("hi", "en"))
        val progress = DownloadProgress().apply { bytesDownloaded = bytes; percentDownloaded = percent }
        val reason = if (state == Download.STATE_FAILED) Download.FAILURE_REASON_UNKNOWN else Download.FAILURE_REASON_NONE
        return Download(DownloadRequest.Builder(title, android.net.Uri.parse(video.url)).setData(video.toBytes()).build(), state, 0, 0, C.LENGTH_UNSET.toLong(), if (state == Download.STATE_STOPPED) PAUSED_BY_USER else 0, reason, progress)
    }

    @Test fun saved() {
        val films = listOf("Sintel" to 888_000L, "A Trip to the Moon" to 840_000L, "Metropolis" to 8_880_000L)
        films.forEach { (title, length) -> Memory.setLength(title, length); Pictures.keep(title, picture(title.substringAfterLast(' ').lowercase())) }
        Pictures.keep("Night of the Living Dead", picture("night"))
        Memory.setPosition("Sintel", 510_000)
        val ready = films.map { download(it.first, Download.STATE_COMPLETED) }
        val lists = mapOf(
            "saved" to listOf(download("Night of the Living Dead", Download.STATE_DOWNLOADING, 62f, 740_000_000)) + ready,
            "saved-stopped" to listOf(download("Newton", Download.STATE_STOPPED, 40f), download("A film with a rather long name that needs a second line", Download.STATE_FAILED, 12f)) + ready.take(1),
            "saved-empty" to emptyList())
        for ((name, list) in lists) {
            val view = browser()
            view.saved.isVisible = true
            view.nav.isVisible = true
            view.nav.setPadding(16, 20, 16, 20)
            view.navSaved.isActivated = true
            Saved(view.saved, activity) {}.fill(list, 64_300_000_000)
            draw(view.root, name)
        }
    }

    @Test fun sheets() {
        val video = Video("https://media.example/x.m3u8", "hls", title = "Night of the Living Dead", heights = listOf(1080, 720, 480), languages = listOf("en", "hi", "ta"))
        Options(activity, listOf(video, Video("https://media.example/trailer.mp4", "file", "video/mp4", 24_000_000)), { _, _ -> }, { _, _ -> }).show()
        drawSheet("options")
        Options(activity, listOf(Video("https://media.example/x.mp4", "file", "video/mp4", 424_000_000, title = "Newton")), { _, _ -> }, { _, _ -> }).show()
        drawSheet("options-simple")
        Sheet(activity, "Language").show(listOf(Row("Hindi", isChosen = true, onClick = {}), Row("Tamil", onClick = {}), Row("English", "5.1 surround", onClick = {})))
        drawSheet("language")
        Sheet(activity, "Night of the Living Dead", "No video found yet. Start it on the page, and Play and Save appear.").show(listOf(Row("Reload", icon = R.drawable.ic_reload, onClick = {}), Row("Home", icon = R.drawable.ic_home, onClick = {}),
            Row("Add to the start screen", icon = R.drawable.ic_add, onClick = {}), Row("Desktop version", "On for this tab", R.drawable.ic_globe, isChosen = true, onClick = {})))
        drawSheet("more")
        Sheet(activity, "Tabs").show(listOf(Row("New tab", icon = R.drawable.ic_add, onClick = {}), Row("New private tab", "Keeps no history, cookies or sign-ins", R.drawable.ic_private, onClick = {}),
            Row("Sintel, a short film", "archive.org", R.drawable.ic_globe, action = R.drawable.ic_close, onClick = {}), Row("NASA Live", "Private · nasa.gov", R.drawable.ic_private, isChosen = true, action = R.drawable.ic_close, onClick = {})))
        drawSheet("tabs")
        val version = Updates.Version(7, "1.7", listOf("Original quality is now the rule for playing and saving", "Files save over several connections, which is faster"), 202_000_000, "", Updates.Part("small", 1_400_000), Updates.Part("whole", 95_000_000))
        UpdateSheet(activity, version, {}, {}).show()
        drawSheet("update")
        UpdateSheet(activity, version, {}, {}).show().fill(Updates.Step.GETTING, 43, "", true)
        drawSheet("update-running")
    }

    private fun tile(view: android.widget.TextView, name: String, value: String) {
        view.text = android.text.SpannableStringBuilder("$name\n$value").apply { setSpan(android.text.style.RelativeSizeSpan(0.8f), 0, name.length, 0); setSpan(android.text.style.ForegroundColorSpan(activity.getColor(R.color.soft)), 0, name.length, 0) }
    }

    @Test fun watching() {
        val view = PlayerBinding.inflate(activity.layoutInflater)
        view.title.text = "Night of the Living Dead"
        view.position.text = "32:40"; view.duration.text = "1:36:00"
        view.time.max = 5_760_000; view.time.progress = 1_960_000; view.time.secondaryProgress = 2_400_000
        tile(view.audio, "Language", "English"); tile(view.captions, "Subtitles", "Off"); tile(view.quality, "Quality", "1080p"); tile(view.speed, "Speed", "Normal")
        view.touch.background = android.graphics.drawable.BitmapDrawable(activity.resources, picture("night"))
        draw(view.root, "watching")
    }

    @Test fun player() {
        val shape = android.content.res.Configuration(activity.resources.configuration).apply { orientation = android.content.res.Configuration.ORIENTATION_LANDSCAPE; uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES }
        val view = PlayerBinding.inflate(android.view.LayoutInflater.from(android.view.ContextThemeWrapper(activity.createConfigurationContext(shape), R.style.Theme_Visor)))
        view.title.text = "Sintel"
        view.position.text = "8:35"; view.duration.text = "14:48"
        view.time.max = 888_000; view.time.progress = 515_000; view.time.secondaryProgress = 600_000
        listOf("English", "Hindi", "Tamil", "Telugu").forEach { SegmentBinding.inflate(activity.layoutInflater, view.languages!!, true).root.run { text = it; isActivated = it == "English" } }
        view.audio.isVisible = false
        view.captions.text = "Subtitles"; view.quality.text = "1080p"; view.speed.text = "Normal"
        view.touch.background = android.graphics.drawable.BitmapDrawable(activity.resources, picture("sintel"))
        draw(view.root, "player", 1720, 822)
        view.problemTitle.text = "This video is protected"
        view.problemDetail.text = "It plays only on its own page, where the service can check your access."
        view.problemRetry.isVisible = false
        view.problem.isVisible = true
        draw(view.root, "problem", 1720, 822)
    }

    @Test fun icon() {
        val view = FrameLayout(activity).apply { addView(ImageView(activity).apply { setImageResource(R.mipmap.ic_launcher) }, 432, 432) }
        draw(view, "icon", 432, 432)
    }
}
