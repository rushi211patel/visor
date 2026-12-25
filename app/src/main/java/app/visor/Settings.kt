package app.visor

import android.app.UiModeManager
import android.content.res.Configuration
import android.os.Build
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import app.visor.databinding.ChoiceBinding
import app.visor.databinding.SettingsBinding

/** Android 10 and 11 cannot keep a choice of light or dark for one app, so each screen asks for it itself, before anything is drawn. */
fun ContextThemeWrapper.wearTheme() {
    if (Build.VERSION.SDK_INT >= 31 || Memory.theme == Memory.Theme.SYSTEM) return
    val night = if (Memory.theme == Memory.Theme.DARK) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
    // Only light or dark. The size of the text and everything else stay the phone's.
    applyOverrideConfiguration(Configuration().apply { fontScale = 0f; uiMode = night })
}

/** Light or dark for all of Visor, and for the websites that have both. */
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

/** What can be chosen about Visor, on one sheet: the theme, how videos open and what is remembered. */
class Settings(
    private val activity: ComponentActivity,
    /** The quality for saving, in words. */
    private val quality: () -> String,
    private val chooseQuality: (done: () -> Unit) -> Unit,
    private val chooseTextSize: (done: () -> Unit) -> Unit,
) {
    private var sheet: Sheet? = null
    val isOpen get() = sheet?.isOpen == true

    fun show() {
        val view = SettingsBinding.inflate(activity.layoutInflater)
        // With the phone lying on its side, or with large text, there is more here than the screen holds, so all of it scrolls together.
        val sheet = Sheet(activity, "Settings").addAbove(view.root)
        this.sheet = sheet
        choices(view.theme, Memory.Theme.entries, Memory.theme, ::themeName) { activity.chooseTheme(it) }
        fun explain() {
            view.startNote.text = when (Memory.start) {
                Memory.Start.RESUME -> "Goes on where you stopped. Start over is a tap away."
                Memory.Start.BEGINNING -> "Starts at the beginning. Resume is a tap away."
                Memory.Start.ASK -> "Asks, when a video was stopped partway."
            } + " Continue watching always resumes."
        }
        choices(view.start, Memory.Start.entries, Memory.start, ::startName) { Memory.start = it; explain() }
        explain()
        fun fill() {
            sheet.show(listOf(
                Row("Search engine", Memory.searchEngine.title, R.drawable.ic_search, onClick = { chooseSearch { fill() } }),
                Row("Brightness and volume", "Kept for the next video. Speaker and headphones apart.", R.drawable.ic_sun, isOn = Memory.keepsLevels,
                    onClick = { Memory.keepsLevels = !Memory.keepsLevels; fill() }),
                Row("Play with the screen off", "The sound goes on, with controls on the lock screen", R.drawable.ic_sound, isOn = Memory.playsScreenOff,
                    onClick = { Memory.playsScreenOff = !Memory.playsScreenOff; fill() }),
                Row("Ask before saving on mobile data", "A large video can wait for Wi-Fi", R.drawable.ic_download, isOn = Memory.asksOnData,
                    onClick = { Memory.asksOnData = !Memory.asksOnData; Downloads.followNetwork(); fill() }),
                Row("Quality for saving", quality(), R.drawable.ic_download, onClick = { chooseQuality { fill() } }),
                Row("Text size of websites", "${Memory.textSize}%", R.drawable.ic_text, onClick = { chooseTextSize { fill() } }),
                Row("Desktop site", "Show every website as on a computer", R.drawable.ic_desktop, isOn = Memory.allDesktop, onClick = { Memory.allDesktop = !Memory.allDesktop; fill() }),
            ))
        }
        fill()
    }

    private fun chooseSearch(done: () -> Unit) {
        val sheet = Sheet(activity, "Search engine", "For what you type that is not an address.")
        sheet.show(SearchEngine.entries.map { engine ->
            Row(engine.title, isChosen = engine == Memory.searchEngine, onClick = { Memory.searchEngine = engine; sheet.close(); done() })
        })
    }

    private fun themeName(theme: Memory.Theme) = when (theme) { Memory.Theme.SYSTEM -> "System"; Memory.Theme.LIGHT -> "Light"; Memory.Theme.DARK -> "Dark" }

    private fun startName(start: Memory.Start) = when (start) { Memory.Start.RESUME -> "Resume"; Memory.Start.BEGINNING -> "Start over"; Memory.Start.ASK -> "Ask me" }

    private fun <T> choices(into: LinearLayout, all: List<T>, chosen: T, name: (T) -> String, choose: (T) -> Unit) = showChoiceLine(into, all, chosen, name, choose)
}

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
