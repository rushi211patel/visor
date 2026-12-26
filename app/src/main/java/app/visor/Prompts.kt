package app.visor

import android.app.Activity
import android.net.Uri
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import app.visor.databinding.QuestionBinding
import app.visor.databinding.QuestionFieldBinding
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PermissionDelegate
import org.mozilla.geckoview.GeckoSession.PromptDelegate
import org.mozilla.geckoview.GeckoSession.PromptDelegate.AuthPrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.ButtonPrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.ChoicePrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.FilePrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptResponse

/** Questions a website asks: messages, drop-down lists, sign-in boxes, files and permissions. */
class Prompts(private val activity: ComponentActivity) : PromptDelegate, PermissionDelegate {
    private var onFiles: ((List<Uri>) -> Unit)? = null
    private val oneFile = activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { finishFiles(listOfNotNull(it)) }
    private val manyFiles = activity.registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { finishFiles(it) }

    private fun finishFiles(files: List<Uri>) { onFiles?.invoke(files); onFiles = null }

    /** Who is asking, so that a website's words are never taken for Visor's own. */
    private fun site(session: GeckoSession) = Tabs.all.firstOrNull { it.session === session }?.host?.ifEmpty { null } ?: "This website"

    /** Shows a sheet whose every way out answers the website, which otherwise waits forever. */
    private fun <T : Any> ask(title: String, otherwise: () -> T, build: Sheet.(answer: (() -> T) -> Unit) -> Unit): GeckoResult<T> {
        val result = GeckoResult<T>()
        var isAnswered = false
        // Gecko crashes the app on a second answer, so it is not even made: the sheet closing, or a second tap, comes to nothing.
        val answer = { make: () -> T -> if (!isAnswered) { isAnswered = true; result.complete(make()) } }
        if (activity.isFinishing) { answer(otherwise); return result }
        val sheet = Sheet(activity, title).onClose { answer(otherwise) }
        sheet.build(answer)
        // A screen that is being taken down shows nothing, so nothing would ever be answered.
        if (!sheet.isOpen) answer(otherwise)
        return result
    }

    private fun field(hint: String, value: String?) = QuestionFieldBinding.inflate(activity.layoutInflater).root.apply { this.hint = hint; setText(value.orEmpty()); setSelection(length()) }

    override fun onAlertPrompt(session: GeckoSession, prompt: PromptDelegate.AlertPrompt): GeckoResult<PromptResponse> =
        ask("${site(session)} says", prompt::dismiss) { question(activity, prompt.message, "OK", null) {} }

    override fun onButtonPrompt(session: GeckoSession, prompt: ButtonPrompt): GeckoResult<PromptResponse> = ask("${site(session)} asks", prompt::dismiss) { answer ->
        question(activity, prompt.message, "OK", "Cancel", onNo = { answer { prompt.confirm(ButtonPrompt.Type.NEGATIVE) } }) { answer { prompt.confirm(ButtonPrompt.Type.POSITIVE) } }
    }

    override fun onTextPrompt(session: GeckoSession, prompt: PromptDelegate.TextPrompt): GeckoResult<PromptResponse> = ask("${site(session)} asks", prompt::dismiss) { answer ->
        // Without words of its own, the field is labelled by what the website asks.
        val field = field("", prompt.defaultValue).apply { id = View.generateViewId() }
        question(activity, prompt.message, "OK", "Cancel", listOf(field)) { answer { prompt.confirm(field.text.toString()) } }
    }

    override fun onAuthPrompt(session: GeckoSession, prompt: AuthPrompt): GeckoResult<PromptResponse> = ask("Sign in", prompt::dismiss) { answer ->
        val needsName = prompt.authOptions.flags and AuthPrompt.AuthOptions.Flags.ONLY_PASSWORD == 0
        val name = field("User name", prompt.authOptions.username).apply { setAutofillHints(View.AUTOFILL_HINT_USERNAME) }
        val password = field("Password", prompt.authOptions.password).apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD; setAutofillHints(View.AUTOFILL_HINT_PASSWORD) }
        // The engine's sentence names who asks. The tab's site is added only when another one is asking, or nothing is said.
        val site = site(session)
        val words = prompt.message?.ifBlank { null }
        val who = if (words != null && site in words) words else listOfNotNull(site, words).joinToString("\n")
        question(activity, who, "Sign in", "Cancel", if (needsName) listOf(name, password) else listOf(password)) {
            answer { if (needsName) prompt.confirm(name.text.toString(), password.text.toString()) else prompt.confirm(password.text.toString()) }
        }
    }

    override fun onChoicePrompt(session: GeckoSession, prompt: ChoicePrompt): GeckoResult<PromptResponse> = ask(prompt.title?.ifBlank { null } ?: "Choose", prompt::dismiss) { answer ->
        fun flat(list: Array<ChoicePrompt.Choice>): List<ChoicePrompt.Choice> = list.flatMap { choice -> choice.items?.let { flat(it) } ?: listOf(choice) }
        val choices = flat(prompt.choices).filter { !it.disabled && !it.separator }
        if (prompt.type == ChoicePrompt.Type.MULTIPLE) {
            val chosen = BooleanArray(choices.size) { choices[it].selected }
            fun rows(): List<Row> = choices.mapIndexed { index, choice -> Row(choice.label, isChosen = chosen[index], onClick = { chosen[index] = !chosen[index]; show(rows()) }) }
            setWord("Done") { answer { prompt.confirm(choices.filterIndexed { index, _ -> chosen[index] }.toTypedArray()) }; close() }
            show(rows())
        } else {
            show(choices.map { choice -> Row(choice.label, isChosen = choice.selected, onClick = { answer { prompt.confirm(choice) }; close() }) })
            reveal(choices.indexOfFirst { it.selected })
        }
    }

    override fun onFilePrompt(session: GeckoSession, prompt: FilePrompt): GeckoResult<PromptResponse> {
        val result = GeckoResult<PromptResponse>()
        finishFiles(emptyList())
        onFiles = { files -> result.complete(if (files.isEmpty()) prompt.dismiss() else prompt.confirm(activity, files.toTypedArray())) }
        val types = prompt.mimeTypes?.filter { '/' in it }?.ifEmpty { null }?.toTypedArray() ?: arrayOf("*/*")
        val opened = runCatching { if (prompt.type == FilePrompt.Type.MULTIPLE) manyFiles.launch(types) else oneFile.launch(types) }
        if (opened.isFailure) finishFiles(emptyList())
        return result
    }

    /** Windows that open without a tap are advertising. */
    override fun onPopupPrompt(session: GeckoSession, prompt: PromptDelegate.PopupPrompt): GeckoResult<PromptResponse> = GeckoResult.fromValue(prompt.confirm(AllowOrDeny.DENY))

    override fun onBeforeUnloadPrompt(session: GeckoSession, prompt: PromptDelegate.BeforeUnloadPrompt): GeckoResult<PromptResponse> = GeckoResult.fromValue(prompt.confirm(AllowOrDeny.ALLOW))

    override fun onRepostConfirmPrompt(session: GeckoSession, prompt: PromptDelegate.RepostConfirmPrompt): GeckoResult<PromptResponse> =
        ask("Send the form again?", { prompt.confirm(AllowOrDeny.DENY) }) { answer ->
            question(activity, "This page is the result of a form you sent.", "Send again", "Cancel") { answer { prompt.confirm(AllowOrDeny.ALLOW) } }
        }

    override fun onContentPermissionRequest(session: GeckoSession, request: PermissionDelegate.ContentPermission): GeckoResult<Int> {
        val allow = PermissionDelegate.ContentPermission.VALUE_ALLOW
        val deny = PermissionDelegate.ContentPermission.VALUE_DENY
        val site = Uri.parse(request.uri).host.orEmpty().removePrefix("www.")
        fun permission(title: String, message: String, onAllow: () -> Unit = {}): GeckoResult<Int> = ask(title, { deny }) { answer ->
            question(activity, message, "Allow", "Don't allow") { onAllow(); answer { allow } }
        }
        /** A protected film would otherwise be asked about on every page of its service. A private tab keeps nothing, so it is asked there each time. */
        fun protectedVideo(): GeckoResult<Int> {
            val tab = Tabs.all.firstOrNull { it.session === session }
            val home = tab?.takeUnless { it.isPrivate }?.host.orEmpty().removePrefix("www.")
            val words = "Allow $site to play protected video on its page?"
            if (home.isEmpty()) return permission("Play protected video?", words)
            if (Memory.allowsProtected(home, site)) return GeckoResult.fromValue(allow)
            return permission("Play protected video?", "$words Visor remembers your yes. You can take it back in the menu.") { Memory.allowProtected(home, site) }
        }
        return when (request.permission) {
            PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE -> GeckoResult.fromValue(allow)
            // The service's own, licensed player needs this to show protected films on its page.
            PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS -> protectedVideo()
            PermissionDelegate.PERMISSION_STORAGE_ACCESS -> permission("Allow cookies?", "Allow ${Uri.parse(request.thirdPartyOrigin.orEmpty()).host ?: "another website"} to use its cookies on $site?")
            // Location, notifications, and other devices at home: Visor has no access to them or gives none.
            else -> GeckoResult.fromValue(deny)
        }
    }

    override fun onAndroidPermissionsRequest(session: GeckoSession, permissions: Array<String>?, callback: PermissionDelegate.Callback) = callback.reject()
}

/** The words, the fields and one or two answers. Without [no], there is nothing to decide. */
internal fun Sheet.question(activity: Activity, message: String?, yes: String, no: String?, fields: List<EditText> = emptyList(), onNo: () -> Unit = {}, onYes: () -> Unit) {
    val view = QuestionBinding.inflate(activity.layoutInflater)
    view.message.text = message.orEmpty()
    view.message.isVisible = !message.isNullOrBlank()
    fields.singleOrNull()?.takeIf { it.id != View.NO_ID }?.let { view.message.labelFor = it.id }
    val dp = activity.resources.displayMetrics.density
    fields.forEach { view.body.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (52 * dp).toInt()).apply { topMargin = (10 * dp).toInt() }) }
    view.yes.text = yes
    view.yes.setOnClickListener { onYes(); close() }
    view.no.isVisible = no != null
    view.no.text = no
    view.no.setOnClickListener { onNo(); close() }
    add(view.root).show(emptyList())
    view.scroll.post {
        val limit = activity.resources.displayMetrics.heightPixels * 2 / 5
        if (view.scroll.height > limit) view.scroll.updateLayoutParams { height = limit }
    }
    val first = fields.firstOrNull() ?: return
    fields.last().setOnEditorActionListener { _, _, _ -> onYes(); close(); true }
    first.requestFocus()
    first.post { activity.getSystemService(InputMethodManager::class.java).showSoftInput(first, 0) }
}
