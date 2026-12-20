package app.flowi.data.security

import android.content.ContentResolver
import android.os.SystemClock
import android.provider.Settings

/** Time that cannot be moved by the user: time since boot, and which boot it is. */
interface DeviceClock {
    fun elapsedRealtime(): Long
    /** Settings.Global.BOOT_COUNT, or -1 when the phone does not report it. */
    fun bootCount(): Int
}

class AndroidDeviceClock(private val resolver: ContentResolver) : DeviceClock {
    override fun elapsedRealtime(): Long = SystemClock.elapsedRealtime()
    override fun bootCount(): Int =
        runCatching { Settings.Global.getInt(resolver, Settings.Global.BOOT_COUNT, -1) }.getOrDefault(-1)
}

/** Waiting time after wrong PINs. */
object LockoutPolicy {
    /** Wrong PINs allowed before the first wait. */
    const val FREE_ATTEMPTS = 5

    /** The wait after the [failures]-th wrong PIN in a row. */
    fun delayMs(failures: Int): Long = when {
        failures < FREE_ATTEMPTS -> 0L
        failures == 5 -> 30_000L
        failures == 6 -> 60_000L
        failures == 7 -> 5 * 60_000L
        failures == 8 -> 15 * 60_000L
        failures == 9 -> 30 * 60_000L
        else -> 60 * 60_000L
    }

    /** Wrong PINs left before the next wait starts. */
    fun attemptsBeforeLockout(failures: Int): Int = (FREE_ATTEMPTS - failures).coerceAtLeast(0)
}

/**
 * Wrong-PIN counter and the current wait, kept in [SecurityPrefs] so killing
 * the app does not reset them. The wait is measured with elapsedRealtime, so
 * changing the phone's clock does not shorten it. After a reboot (elapsedRealtime
 * starts again from zero) the remaining wait, as last saved, starts again.
 */
class LockoutTracker(private val prefs: SecurityPrefs, private val clock: DeviceClock) {

    val failures: Int get() = prefs.failures

    /** Milliseconds left to wait before another PIN may be tried. */
    fun remainingMs(): Long {
        val stored = prefs.lockRemainingMs
        if (stored <= 0) return 0
        val now = clock.elapsedRealtime()
        val boot = clock.bootCount()
        val sameBoot = boot == prefs.lockBoot && now >= prefs.lockAnchor
        if (!sameBoot) {
            // rebooted: the wait starts again from what was left
            prefs.setLockout(stored, now, boot)
            return stored
        }
        val left = stored - (now - prefs.lockAnchor)
        if (left <= 0) { prefs.setLockout(0, 0, boot); return 0 }
        return left
    }

    /** Counts a wrong PIN; returns the wait it starts (0 if none). */
    fun recordFailure(): Long {
        val n = prefs.failures + 1
        prefs.failures = n
        val delay = LockoutPolicy.delayMs(n)
        if (delay > 0) prefs.setLockout(delay, clock.elapsedRealtime(), clock.bootCount())
        return delay
    }

    fun recordSuccess() {
        prefs.failures = 0
        prefs.setLockout(0, 0, clock.bootCount())
    }

    /** Saves what is left now, so after a reboot only that is waited again. */
    fun checkpoint() {
        val left = remainingMs()
        if (left > 0) prefs.setLockout(left, clock.elapsedRealtime(), clock.bootCount())
    }
}
