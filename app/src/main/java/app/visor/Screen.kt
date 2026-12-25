package app.visor

import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.view.View
import android.view.WindowManager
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

/**
 * Keeps private content out of the list of open apps, which shows a picture of each one.
 * Android before 13 knows only a flag that also stops screenshots while that content is on the screen.
 */
fun Activity.keepOutOfRecents(isPrivate: Boolean) {
    if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(!isPrivate)
    else if (isPrivate) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
}

fun Activity.showBars(visible: Boolean) = WindowInsetsControllerCompat(window, window.decorView).run {
    systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    if (visible) show(WindowInsetsCompat.Type.systemBars()) else hide(WindowInsetsCompat.Type.systemBars())
}

/** Downloads work without this permission. It only lets their progress show in the notifications. */
fun Activity.askForNotifications() {
    if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
        requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
}
