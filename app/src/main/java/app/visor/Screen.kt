package app.visor

import android.app.Activity
import android.content.pm.PackageManager
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/** Keeps content clear of the status bar, the navigation bar, a camera cutout and the keyboard. While it [isFull], it has the whole screen, and only what lies [over] it keeps clear. */
fun View.keepClearOfBars(over: View, isFull: () -> Boolean, onKeyboard: (isOpen: Boolean) -> Unit) = ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
    val space = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
    if (isFull()) view.setPadding(0, 0, 0, 0) else view.setPadding(space.left, space.top, space.right, space.bottom)
    if (isFull()) over.setPadding(space.left, space.top, space.right, space.bottom) else over.setPadding(0, 0, 0, 0)
    onKeyboard(insets.isVisible(WindowInsetsCompat.Type.ime()))
    WindowInsetsCompat.CONSUMED
}

fun Activity.showBars(visible: Boolean) = WindowInsetsControllerCompat(window, window.decorView).run {
    systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    if (visible) show(WindowInsetsCompat.Type.systemBars()) else hide(WindowInsetsCompat.Type.systemBars())
}

/** Downloads work without this permission. It only lets their progress show in the notifications. */
fun Activity.askForNotifications() {
    if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
        requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
}
