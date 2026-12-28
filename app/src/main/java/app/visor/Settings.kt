package app.visor

import android.app.UiModeManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.os.Build
import android.view.ContextThemeWrapper
import android.widget.ScrollView
import android.widget.TextView
import android.view.LayoutInflater
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import app.visor.databinding.ChoiceBinding
import app.visor.databinding.RenameBinding
import app.visor.databinding.RowBinding
import app.visor.databinding.SettingsBinding
import app.visor.databinding.SkipLengthBinding

/** Android 10 and 11 cannot keep a choice of light or dark for one app, so each screen asks for it itself, before anything is drawn. */
fun ContextThemeWrapper.wearTheme() {
    if (Build.VERSION.SDK_INT >= 31 || Memory.theme == Memory.Theme.SYSTEM) return
    val night = if (Memory.theme == Memory.Theme.DARK) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
    // Only light or dark. The size of the text and everything else stay the phone's.
    applyOverrideConfiguration(Configuration().apply { fontScale = 0f; uiMode = night })
}

/** Light or dark for all of Oriel, and for the websites that have both. */
fun ComponentActivity.chooseTheme(theme: Memory.Theme) {
    Memory.theme = theme
    Engine.applyTheme()
    if (Build.VERSION.SDK_INT < 31) return recreate()
    getSystemService(UiModeManager::class.java).setApplicationNightMode(when (theme) {
        Memory.Theme.LIGHT -> UiModeManager.MODE_NIGHT_NO
        Memory.Theme.DARK -> UiModeManager.MODE_NIGHT_YES
        // For one app, Android takes this as: no choice of its own, follow the phone.
        Memory.Theme.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
    })
}

/**
 * Another theme builds the screen anew, which would show the start screen for a moment and slide the settings in again. Instead,
 * a picture of the settings as they were stays in view until the new ones are there under it, and then fades away.
 */
object Repaint {
    var picture: Bitmap? = null
    var scrolled = 0
}

/** What can be chosen about Oriel, on a page of its own, in groups. */
class Settings(
    private val activity: ComponentActivity,
    /** The quality for saving, in words. */
    private val quality: () -> String,
    private val chooseQuality: (done: () -> Unit) -> Unit,
    private val chooseTextSize: (done: () -> Unit) -> Unit,
    private val backUp: () -> Unit,
    /** The start screen is to show other parts. */
    private val homeChanged: () -> Unit = {},
) {
    private var sheet: Sheet? = null
    val isOpen get() = sheet?.isOpen == true

    /** [old] is what the page looked like before the screen was built anew. */
    fun show(old: Bitmap? = null, covered: () -> Unit = {}) {
        val view = SettingsBinding.inflate(activity.layoutInflater)
        val sheet = Sheet(activity, "Settings", isWhole = true).addAbove(view.root)
        this.sheet = sheet
        // So that the rows of a group keep within its round corners, also while they are pressed.
        listOf(view.look, view.videos, view.websites, view.saving, view.data, view.about).forEach { it.clipToOutline = true }
        choices(view.theme, Memory.Theme.entries, Memory.theme, ::themeName) { theme -> changeTheme(sheet, theme) }
        fun explain() {
            view.startNote.text = when (Memory.start) {
                Memory.Start.RESUME -> "Goes on where you stopped. Start over is a tap away."
                Memory.Start.BEGINNING -> "Starts at the beginning. Resume is a tap away."
                Memory.Start.ASK -> "Asks, when a video was stopped partway."
            } + " Continue watching always resumes."
        }
        choices(view.start, Memory.Start.entries, Memory.start, ::startName) { Memory.start = it; explain() }
        explain()
        var ytdlp: String? = null
        var isUpdating = false
        // Each row is made once and filled again after a tap, so that a screen reader stays on it.
        val lines = HashMap<String, RowBinding>()
        fun put(into: LinearLayout, row: Row) = lines.getOrPut(row.title) { RowBinding.inflate(activity.layoutInflater, into, true) }.fill(row)
        fun fill() {
            val parts = Memory.HomePart.entries.count(Memory::shows)
            put(view.look, Row("Home screen", if (parts == Memory.HomePart.entries.size) "All parts shown" else "$parts of ${Memory.HomePart.entries.size} parts shown", R.drawable.ic_home,
                onClick = { chooseHome { fill(); homeChanged() } }))

            put(view.videos, Row("Gestures and skipping", "Skips ${Memory.skipSeconds} seconds · " + Memory.Gesture.entries.count(Memory::has).let { if (it == Memory.Gesture.entries.size) "all gestures on" else "$it of ${Memory.Gesture.entries.size} gestures on" }, R.drawable.ic_forward, onClick = { chooseGestures { fill() } }))
            put(view.videos, Row("Play web videos in Oriel", "Press play on a website and it opens here", R.drawable.ic_play, isOn = Memory.playsInOriel,
                onClick = { Memory.playsInOriel = !Memory.playsInOriel; fill() }))
            put(view.videos, Row("Play with the screen off", "The sound goes on, with controls on the lock screen", R.drawable.ic_sound, isOn = Memory.playsScreenOff,
                onClick = { Memory.playsScreenOff = !Memory.playsScreenOff; fill() }))
            put(view.videos, Row("Brightness and volume", "Kept for the next video. Speaker and headphones apart.", R.drawable.ic_sun, isOn = Memory.keepsLevels,
                onClick = { Memory.keepsLevels = !Memory.keepsLevels; fill() }))

            put(view.websites, Row("Search engine", searchName(), R.drawable.ic_search, onClick = { chooseSearch { fill() } }))
            put(view.websites, Row("Search suggestions", if (Memory.searchEngine == SearchEngine.OWN) "Your own search proposes none" else "${Memory.searchEngine.title} sees what you type. Not in private tabs.", R.drawable.ic_list,
                isOn = Memory.suggests && Memory.searchEngine != SearchEngine.OWN, onClick = { if (Memory.searchEngine != SearchEngine.OWN) { Memory.suggests = !Memory.suggests; fill() } }))
            put(view.websites, Row("Website text size", "${Memory.textSize}%", R.drawable.ic_text, onClick = { chooseTextSize { fill() } }))
            put(view.websites, Row("Desktop site", "Show every website as on a computer", R.drawable.ic_desktop, isOn = Memory.allDesktop, onClick = { Memory.allDesktop = !Memory.allDesktop; fill() }))

            put(view.saving, Row("Quality for saving", quality(), R.drawable.ic_picture, onClick = { chooseQuality { fill() } }))
            put(view.saving, Row("Videos saved at once", "${Memory.parallelSaves}. The others wait for their turn.", R.drawable.ic_download, onClick = { chooseParallel { fill() } }))
            put(view.saving, Row("Saving speed", speedName(Memory.savingSpeed), R.drawable.ic_speed, onClick = { chooseSavingSpeed { fill() } }))
            put(view.saving, Row("Save only while charging", "Videos wait until the phone is plugged in", R.drawable.ic_bolt, isOn = Memory.savesOnlyCharging,
                onClick = { Memory.savesOnlyCharging = !Memory.savesOnlyCharging; Downloads.chargingChanged(); fill() }))
            put(view.saving, Row("Ask before saving on mobile data", "A large video can wait for Wi-Fi", R.drawable.ic_download, isOn = Memory.asksOnData,
                onClick = { Memory.asksOnData = !Memory.asksOnData; Downloads.followNetwork(); fill() }))

            put(view.data, Row("Back up and restore", "Bookmarks, history and settings in one file", R.drawable.ic_folder, onClick = { sheet.close(); backUp() }))

            put(view.about, Row("Oriel ${BuildConfig.VERSION_NAME}", "Free software under the GNU General Public License 3. Tap for the licences.", R.drawable.ic_shield, onClick = ::showLicences))
            put(view.about, Row("Update yt-dlp", ytdlp ?: "Version ${Extractor.version}. It finds videos on YouTube and other websites.", R.drawable.ic_reload, onClick = {
                if (!isUpdating) {
                    isUpdating = true
                    ytdlp = "Looking for a newer one…"
                    fill()
                    Extractor.update { said -> isUpdating = false; ytdlp = said; if (sheet.isOpen) fill() }
                }
            }))
        }
        fill()
        if (old != null) sheet.setSliding(false)
        sheet.show(emptyList())
        if (old != null) sheet.comeFrom(old, Repaint.scrolled, covered)
    }

    private fun changeTheme(sheet: Sheet, theme: Memory.Theme) {
        if (theme == Memory.theme) return
        sheet.picture { old ->
            Repaint.picture = old
            Repaint.scrolled = sheet.scrolled
            // It leaves without sliding out. The picture takes its place, also on the screen behind it, which goes a moment later.
            sheet.setSliding(false)
            val behind = activity.window.decorView as ViewGroup
            val cover = old?.let(behind::cover)
            activity.chooseTheme(theme)
            // Not every choice builds the screen anew, as when the phone already looks that way. The picture is then of no use.
            Handler(Looper.getMainLooper()).postDelayed({
                if (Repaint.picture === old) Repaint.picture = null
                cover?.let(behind::removeView)
                if (sheet.isOpen) sheet.setSliding(true)
            }, 1500)
        }
    }

    private fun chooseHome(done: () -> Unit) {
        val sheet = Sheet(activity, "Home screen", "The question and the search always stay.")
        fun fill() {
            sheet.show(Memory.HomePart.entries.map { part ->
                Row(part.title, part.detail, isOn = Memory.shows(part), onClick = { Memory.setShows(part, !Memory.shows(part)); done(); fill() })
            })
        }
        fill()
    }

    private fun chooseParallel(done: () -> Unit) {
        val sheet = Sheet(activity, "Videos saved at once", "Fewer can help a slow internet.")
        sheet.show(listOf(1, 2, 3, 5).map { count -> Row(count.toString(), if (count == 3) "Usual" else "", isChosen = count == Memory.parallelSaves, onClick = { sheet.close(); Memory.parallelSaves = count; Downloads.parallelChanged(); done() }) })
    }

    private fun speedName(speed: Long) = if (speed == 0L) "As fast as it goes" else "At most ${if (speed < 1_000_000) "${speed / 1000} KB" else "${speed / 1_000_000} MB"} a second"

    private fun chooseSavingSpeed(done: () -> Unit) {
        val sheet = Sheet(activity, "Saving speed", "A limit leaves room for others on the same internet.")
        sheet.show(listOf(0L, 500_000L, 1_000_000L, 2_000_000L, 5_000_000L).map { speed -> Row(speedName(speed), isChosen = speed == Memory.savingSpeed, onClick = { sheet.close(); Memory.savingSpeed = speed; done() }) })
    }

    private fun chooseGestures(done: () -> Unit) {
        val sheet = Sheet(activity, "Gestures", "For videos in Oriel's player.")
        val view = SkipLengthBinding.inflate(activity.layoutInflater)
        showChoiceLine(view.lengths, Memory.SKIPS, Memory.skipSeconds, { "$it s" }) { Memory.skipSeconds = it; done() }
        sheet.addAbove(view.root)
        fun fill() {
            sheet.show(Memory.Gesture.entries.map { gesture ->
                Row(gesture.title, gesture.detail, isOn = Memory.has(gesture), onClick = { Memory.set(gesture, !Memory.has(gesture)); done(); fill() })
            })
        }
        fill()
    }

    /** "Your own" says which website it is. */
    private fun searchName() = if (Memory.searchEngine == SearchEngine.OWN && SearchEngine.isOwn(Memory.ownSearch)) android.net.Uri.parse(Memory.ownSearch).host.orEmpty().removePrefix("www.") else Memory.searchEngine.title

    private fun chooseSearch(done: () -> Unit) {
        val sheet = Sheet(activity, "Search engine", "For what you type that is not an address.")
        sheet.show(SearchEngine.entries.map { engine ->
            val isOwn = engine == SearchEngine.OWN
            Row(engine.title, if (!isOwn) "" else Memory.ownSearch.ifEmpty { "Any website that has a search" }, isChosen = engine == Memory.searchEngine, onClick = {
                sheet.close()
                if (isOwn) writeSearch(done) else { Memory.searchEngine = engine; done() }
            })
        })
    }

    private fun writeSearch(done: () -> Unit) {
        val note = "The address of a search there, with %s where your words go."
        val sheet = Sheet(activity, "Your own search", note)
        val view = RenameBinding.inflate(activity.layoutInflater)
        view.name.hint = "https://example.com/search?q=%s"
        view.name.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        view.name.setText(Memory.ownSearch)
        fun save() {
            val address = view.name.text.toString().trim()
            if (!SearchEngine.isOwn(address)) return sheet.setNote("It has to begin with https:// and hold %s once, after the website's name.")
            Memory.ownSearch = address
            Memory.searchEngine = SearchEngine.OWN
            sheet.close()
            done()
        }
        view.save.setOnClickListener { save() }
        view.name.setOnEditorActionListener { _, _, _ -> save(); true }
        sheet.add(view.root).show(emptyList())
    }

    /** What Oriel is made of, and the two licence texts that have to come with it. */
    private fun showLicences() {
        val sheet = Sheet(activity, "Licences", "Oriel is free software under the GNU General Public License 3, without any warranty.")
        fun read(title: String, file: String) = Row(title, "Read the licence", R.drawable.ic_text, onClick = {
            val words = TextView(activity).apply {
                setTextAppearance(R.style.Text_Body)
                textSize = 13f
                val edge = (20 * resources.displayMetrics.density).toInt()
                setPadding(edge, 0, edge, edge)
                text = reflow(activity.assets.open(file).bufferedReader().use { it.readText() })
            }
            Sheet(activity, title).show(ScrollView(activity).apply { addView(words) }, activity.resources.displayMetrics.heightPixels * 2 / 3)
        })
        fun part(name: String, licence: String) = Row(name, licence)
        sheet.show(listOf(
            read("GNU GPL 3.0", "GPL-3.0.txt"),
            read("Urbanist font: Open Font License", "urbanist-license.txt"),
            part("NextLib with FFmpeg", "GPL 3.0"),
            part("uBlock Origin, from Mozilla's store", "GPL 3.0"),
            part("GeckoView", "Mozilla Public License 2.0"),
            part("Media3, AndroidX and OkHttp", "Apache 2.0"),
            part("yt-dlp", "Unlicense, with yt-dlp-ejs (Unlicense, MIT, ISC)"),
            part("Chaquopy, Python and certifi", "MIT, PSF and MPL 2.0"),
        ))
    }

    private fun themeName(theme: Memory.Theme) = when (theme) { Memory.Theme.SYSTEM -> "System"; Memory.Theme.LIGHT -> "Light"; Memory.Theme.DARK -> "Dark" }

    private fun startName(start: Memory.Start) = when (start) { Memory.Start.RESUME -> "Resume"; Memory.Start.BEGINNING -> "Start over"; Memory.Start.ASK -> "Ask me" }

    private fun <T> choices(into: LinearLayout, all: List<T>, chosen: T, name: (T) -> String, choose: (T) -> Unit) = showChoiceLine(into, all, chosen, name, choose)
}

/** Licence files are wrapped by hand for a wide page. A full line runs on into the next; headings, rules and blank lines stay. */
fun reflow(text: String) = text.lines().joinToString("\n") { it.trim() }.replace(Regex("(?m)(?<=^.{55,200})(?<!-{5})\n(?=.)"), " ")

/** One line of choices, with the one in use in orange. */
fun <T> showChoiceLine(into: LinearLayout, all: List<T>, chosen: T, name: (T) -> String, choose: (T) -> Unit) {
    val buttons = all.map { value -> value to ChoiceBinding.inflate(LayoutInflater.from(into.context), into, true).root }
    // Selected as well, which a screen reader says aloud.
    fun mark(on: T) = buttons.forEach { (value, button) -> button.isActivated = value == on; button.isSelected = value == on }
    buttons.forEach { (value, button) ->
        button.squeezeToFit()
        button.text = name(value)
        button.setOnClickListener { mark(value); choose(value) }
    }
    mark(chosen)
}
