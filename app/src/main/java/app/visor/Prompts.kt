package app.visor

import android.app.AlertDialog
import android.net.Uri
import android.text.InputType
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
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
    private var onPermission: ((Boolean) -> Unit)? = null
    private val permission = activity.registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answers ->
        onPermission?.invoke(answers.values.any { it })
        onPermission = null
    }

    private fun finishFiles(files: List<Uri>) { onFiles?.invoke(files); onFiles = null }

    /** Shows a dialog whose every way out answers the website, which otherwise waits forever. */
    private fun <T : Any> ask(title: String?, message: String?, otherwise: () -> T, build: AlertDialog.Builder.(answer: (T) -> Unit) -> Unit): GeckoResult<T> {
        val result = GeckoResult<T>()
        var isAnswered = false
        val answer = { value: T -> if (!isAnswered) { isAnswered = true; result.complete(value) } }
        val dialog = AlertDialog.Builder(activity).setTitle(title?.ifBlank { null }).setMessage(message?.ifBlank { null })
        dialog.build(answer)
        dialog.setOnDismissListener { if (!isAnswered) answer(otherwise()) }
        if (activity.isFinishing) answer(otherwise()) else dialog.show()
        return result
    }

    override fun onAlertPrompt(session: GeckoSession, prompt: PromptDelegate.AlertPrompt): GeckoResult<PromptResponse> =
        ask(prompt.title, prompt.message, prompt::dismiss) { setPositiveButton("OK", null) }

    override fun onButtonPrompt(session: GeckoSession, prompt: ButtonPrompt): GeckoResult<PromptResponse> = ask(prompt.title, prompt.message, prompt::dismiss) { answer ->
        setPositiveButton("OK") { _, _ -> answer(prompt.confirm(ButtonPrompt.Type.POSITIVE)) }
        setNegativeButton("Cancel") { _, _ -> answer(prompt.confirm(ButtonPrompt.Type.NEGATIVE)) }
    }

    override fun onTextPrompt(session: GeckoSession, prompt: PromptDelegate.TextPrompt): GeckoResult<PromptResponse> = ask(prompt.title, prompt.message, prompt::dismiss) { answer ->
        val field = field("", prompt.defaultValue)
        setView(stack(field))
        setPositiveButton("OK") { _, _ -> answer(prompt.confirm(field.text.toString())) }
        setNegativeButton("Cancel", null)
    }

    override fun onAuthPrompt(session: GeckoSession, prompt: AuthPrompt): GeckoResult<PromptResponse> = ask(prompt.title ?: "Sign in", prompt.message, prompt::dismiss) { answer ->
        val needsName = prompt.authOptions.flags and AuthPrompt.AuthOptions.Flags.ONLY_PASSWORD == 0
        val name = field("User name", prompt.authOptions.username)
        val password = field("Password", prompt.authOptions.password).apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
        setView(if (needsName) stack(name, password) else stack(password))
        setPositiveButton("Sign in") { _, _ -> answer(if (needsName) prompt.confirm(name.text.toString(), password.text.toString()) else prompt.confirm(password.text.toString())) }
        setNegativeButton("Cancel", null)
    }

    override fun onChoicePrompt(session: GeckoSession, prompt: ChoicePrompt): GeckoResult<PromptResponse> = ask(prompt.title, null, prompt::dismiss) { answer ->
        fun flat(list: Array<ChoicePrompt.Choice>): List<ChoicePrompt.Choice> = list.flatMap { choice -> choice.items?.let { flat(it) } ?: listOf(choice) }
        val choices = flat(prompt.choices).filter { !it.disabled && !it.separator }
        val labels = choices.map { it.label }.toTypedArray()
        if (prompt.type == ChoicePrompt.Type.MULTIPLE) {
            val chosen = BooleanArray(choices.size) { choices[it].selected }
            setMultiChoiceItems(labels, chosen) { _, index, isChecked -> chosen[index] = isChecked }
            setPositiveButton("Done") { _, _ -> answer(prompt.confirm(choices.filterIndexed { index, _ -> chosen[index] }.toTypedArray())) }
        } else setSingleChoiceItems(labels, choices.indexOfFirst { it.selected }) { dialog, index -> answer(prompt.confirm(choices[index])); dialog.dismiss() }
        setNegativeButton("Cancel", null)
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
        ask("Send the form again?", "This page is the result of a form you sent.", { prompt.confirm(AllowOrDeny.DENY) }) { answer ->
            setPositiveButton("Send again") { _, _ -> answer(prompt.confirm(AllowOrDeny.ALLOW)) }
            setNegativeButton("Cancel", null)
        }

    override fun onContentPermissionRequest(session: GeckoSession, request: PermissionDelegate.ContentPermission): GeckoResult<Int> {
        val allow = PermissionDelegate.ContentPermission.VALUE_ALLOW
        val deny = PermissionDelegate.ContentPermission.VALUE_DENY
        val site = Uri.parse(request.uri).host.orEmpty().removePrefix("www.")
        fun question(text: String): GeckoResult<Int> = ask(null, text, { deny }) { answer ->
            setPositiveButton("Allow") { _, _ -> answer(allow) }
            setNegativeButton("Don't allow", null)
        }
        return when (request.permission) {
            PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE -> GeckoResult.fromValue(allow)
            // The service's own, licensed player needs this to show protected films on its page.
            PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS -> question("Allow $site to play protected video on its page?")
            PermissionDelegate.PERMISSION_GEOLOCATION -> question("Allow $site to see your location?")
            PermissionDelegate.PERMISSION_STORAGE_ACCESS -> question("Allow ${Uri.parse(request.thirdPartyOrigin.orEmpty()).host ?: "another website"} to use its cookies on $site?")
            else -> GeckoResult.fromValue(deny)
        }
    }

    override fun onAndroidPermissionsRequest(session: GeckoSession, permissions: Array<String>?, callback: PermissionDelegate.Callback) {
        val wanted = permissions.orEmpty().filter { it == android.Manifest.permission.ACCESS_COARSE_LOCATION || it == android.Manifest.permission.ACCESS_FINE_LOCATION }
        if (wanted.isEmpty()) return callback.reject()
        onPermission = { if (it) callback.grant() else callback.reject() }
        permission.launch(wanted.toTypedArray())
    }

    private fun field(hint: String, value: String?) = EditText(activity).apply { this.hint = hint; setText(value.orEmpty()); isSingleLine = true }

    private fun stack(vararg fields: EditText) = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        val space = (20 * resources.displayMetrics.density).toInt()
        setPadding(space, space / 2, space, 0)
        fields.forEach { addView(it, MATCH_PARENT, WRAP_CONTENT) }
    }
}
