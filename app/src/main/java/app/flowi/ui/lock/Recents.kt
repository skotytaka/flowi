package app.flowi.ui.lock

import android.app.Activity
import android.os.Build
import android.view.WindowManager

/** How "Hide content in recent apps" is done on a given Android version. */
enum class RecentsMode { SHOWN, NO_SCREENSHOT, FLAG_SECURE }

object RecentsPolicy {
    /**
     * Android 13+ can leave the app out of the recent-apps thumbnail alone.
     * Older versions only have FLAG_SECURE, which also blocks screenshots.
     */
    fun mode(sdk: Int, hide: Boolean): RecentsMode = when {
        !hide -> RecentsMode.SHOWN
        sdk >= Build.VERSION_CODES.TIRAMISU -> RecentsMode.NO_SCREENSHOT
        else -> RecentsMode.FLAG_SECURE
    }

    /** Whether the setting also blocks screenshots on this phone. */
    fun blocksScreenshots(sdk: Int = Build.VERSION.SDK_INT): Boolean = mode(sdk, true) == RecentsMode.FLAG_SECURE
}

fun Activity.applyHideInRecents(hide: Boolean) {
    val mode = RecentsPolicy.mode(Build.VERSION.SDK_INT, hide)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        setRecentsScreenshotEnabled(mode != RecentsMode.NO_SCREENSHOT)
    }
    if (mode == RecentsMode.FLAG_SECURE) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
}
