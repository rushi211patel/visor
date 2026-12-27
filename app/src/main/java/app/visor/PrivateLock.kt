package app.visor

import android.app.Activity
import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal

/**
 * Keeps saved private videos out of sight until Android has seen the fingerprint or the screen lock.
 * It hides them in Visor's lists. The files themselves stay as they are.
 */
object PrivateLock {
    /** Opened with the fingerprint or the screen lock, until Visor is left. */
    var isOpen = false
        private set

    /** Without a screen lock, anyone can open the phone anyway, and nobody could ever unlock. Then nothing is locked. */
    fun canAsk(context: Context = App.context) = context.getSystemService(KeyguardManager::class.java).isDeviceSecure

    val isLocked get() = Memory.locksPrivate && !isOpen && canAsk()

    /** Whether the lock is switched on and can work. */
    val isOn get() = Memory.locksPrivate && canAsk()

    fun lock() { isOpen = false }

    /** Android's own box. Tests answer in its place. */
    var prompt: (Activity, String, (Boolean) -> Unit) -> Unit = ::askAndroid
    private var isAsking = false

    /** Asks whether it is the owner of the phone. [done] hears it once. */
    fun ask(activity: Activity, title: String, done: (Boolean) -> Unit) {
        if (isAsking) return
        isAsking = true
        prompt(activity, title) { isOwner -> isAsking = false; done(isOwner) }
    }

    fun unlock(activity: Activity, refused: () -> Unit = {}, done: () -> Unit) = ask(activity, activity.getString(R.string.unlock_private)) { isOwner -> if (isOwner) { isOpen = true; done() } else refused() }

    private fun askAndroid(activity: Activity, title: String, done: (Boolean) -> Unit) {
        runCatching {
            val box = BiometricPrompt.Builder(activity).setTitle(title)
            if (Build.VERSION.SDK_INT >= 30) box.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            else @Suppress("DEPRECATION") box.setDeviceCredentialAllowed(true)
            box.build().authenticate(CancellationSignal(), activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = done(true)
                // A finger that is not known is tried again by the box itself. This is the end of it.
                override fun onAuthenticationError(code: Int, message: CharSequence) = done(false)
            })
        }.onFailure { done(false) }
    }

    /** Locks again as soon as nothing of Visor is on the screen, also when the screen goes off. */
    fun watch(app: Application) = app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
        private val shown = mutableSetOf<Activity>()
        override fun onActivityStarted(activity: Activity) { shown += activity }
        override fun onActivityStopped(activity: Activity) {
            shown -= activity
            // A video in the small window stays on the screen after Visor was left, so it does not count.
            // While the screen is built anew, for another theme, nobody has left.
            if (shown.all { it.isInPictureInPictureMode } && !activity.isChangingConfigurations) lock()
        }
        override fun onActivityCreated(activity: Activity, state: Bundle?) {}
        override fun onActivityResumed(activity: Activity) {}
        override fun onActivityPaused(activity: Activity) {}
        override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) {}
        override fun onActivityDestroyed(activity: Activity) {}
    })
}
