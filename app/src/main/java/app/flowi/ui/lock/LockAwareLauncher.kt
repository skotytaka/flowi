package app.flowi.ui.lock

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import app.flowi.data.security.LockManager

/** The app lock, provided by MainActivity. */
val LocalLockManager = staticCompositionLocalOf<LockManager?> { null }

/** Starts a system screen without the app lock counting the time spent there. */
class LockAwareLauncher<I>(private val start: (I) -> Unit, private val lock: LockManager?) {
    fun launch(input: I) {
        lock?.pause()
        try {
            start(input)
        } catch (e: ActivityNotFoundException) {
            lock?.resume()
            throw e
        }
    }
}

/**
 * [rememberLauncherForActivityResult] for every system screen Flowi opens
 * (file pickers, folder picker, share sheet, camera...). The lock timer is
 * paused from launch until the result comes back, so the user is never asked
 * for the PIN in the middle of an import. A pause longer than
 * [app.flowi.data.security.LockPolicy.PAUSE_CAP_MS] still locks.
 */
@Composable
fun <I, O> rememberLockAwareLauncher(
    contract: ActivityResultContract<I, O>,
    onResult: (O) -> Unit,
): LockAwareLauncher<I> {
    val lock = LocalLockManager.current
    val latest by rememberUpdatedState(onResult)
    val launcher = rememberLauncherForActivityResult(contract) { result ->
        lock?.resume()
        latest(result)
    }
    return remember(launcher, lock) { LockAwareLauncher({ launcher.launch(it) }, lock) }
}
