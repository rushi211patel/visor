package app.visor

import android.view.LayoutInflater
import android.view.View
import androidx.core.view.isVisible
import app.visor.databinding.JumpBinding

/** Hours, minutes and seconds to type, for a video of [length]. [go] is told the place in it, in milliseconds. */
fun jumpPanel(inflater: LayoutInflater, length: Long, go: (Long) -> Unit): View {
    val view = JumpBinding.inflate(inflater)
    // A video of less than an hour has no hours to type.
    view.hoursBox.isVisible = length >= 3_600_000
    fun typed() = listOf(view.hours to 3600L, view.minutes to 60L, view.seconds to 1L).sumOf { (field, worth) -> (field.text.toString().toLongOrNull() ?: 0) * worth } * 1000
    fun take() {
        if (listOf(view.hours, view.minutes, view.seconds).any { it.text.isNotEmpty() }) go(typed())
    }
    view.go.setOnClickListener { take() }
    view.seconds.setOnEditorActionListener { _, _, _ -> take(); true }
    // The "0" of an empty box leaves while the box is typed in, or the cursor runs through it.
    listOf(view.hours, view.minutes, view.seconds).forEach { field -> field.setOnFocusChangeListener { _, isHere -> field.hint = if (isHere) "" else "0" } }
    val first = if (view.hoursBox.isVisible) view.hours else view.minutes
    first.requestFocus()
    first.post { first.context.getSystemService(android.view.inputmethod.InputMethodManager::class.java).showSoftInput(first, 0) }
    return view.root
}
