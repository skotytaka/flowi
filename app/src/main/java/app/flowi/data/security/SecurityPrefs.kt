package app.flowi.data.security

import android.content.SharedPreferences
import java.util.Base64

/** How long Flowi may stay in the background before it asks for the PIN again. */
enum class LockGrace(val key: String, val ms: Long) {
    IMMEDIATELY("0", 0L), ONE_MINUTE("1m", 60_000L), FIVE_MINUTES("5m", 300_000L);

    companion object {
        val DEFAULT = ONE_MINUTE
        fun of(key: String?) = entries.firstOrNull { it.key == key } ?: DEFAULT
    }
}

/** The security settings the UI shows. */
data class SecurityConfig(
    val lockEnabled: Boolean = false,
    val biometricEnabled: Boolean = false,
    val grace: LockGrace = LockGrace.DEFAULT,
    /** null: follow the lock (on when the lock is on). */
    val hideInRecentsChoice: Boolean? = null,
    /** Fingerprint/face unlock was turned off because the phone's biometrics changed. */
    val biometricInvalidated: Boolean = false,
    /** With the lock on, widgets hide amounts unless this is on. */
    val amountsInWidgets: Boolean = false,
) {
    val hideInRecents: Boolean get() = hideInRecentsChoice ?: lockEnabled
}

/**
 * Lock settings, the PIN record and the wrong-PIN state. Kept in their own
 * SharedPreferences file ("flowi_security"), outside the database, so they
 * are readable before anything else starts and never travel in backups.
 * Every write is committed at once.
 */
class SecurityPrefs(private val p: SharedPreferences) {

    fun config(): SecurityConfig {
        val lock = p.getBoolean(LOCK_ENABLED, false) && pin() != null
        return config(lock)
    }

    private fun config(lock: Boolean) = SecurityConfig(
        lockEnabled = lock,
        biometricEnabled = lock && p.getBoolean(BIO_ENABLED, false),
        grace = LockGrace.of(p.getString(GRACE, null)),
        hideInRecentsChoice = if (p.contains(HIDE_RECENTS)) p.getBoolean(HIDE_RECENTS, true) else null,
        biometricInvalidated = p.getBoolean(BIO_INVALIDATED, false),
        amountsInWidgets = p.getBoolean(WIDGET_AMOUNTS, false),
    )

    fun pin(): PinRecord? {
        val salt = p.getString(PIN_SALT, null) ?: return null
        val mac = p.getString(PIN_MAC, null) ?: return null
        val it = p.getInt(PIN_ITER, 0).takeIf { it > 0 } ?: return null
        val b64 = Base64.getDecoder()
        return PinRecord(b64.decode(salt), it, b64.decode(mac), p.getInt(PIN_LEN, 0))
    }

    fun setPin(r: PinRecord) {
        val b64 = Base64.getEncoder()
        p.edit().putString(PIN_SALT, b64.encodeToString(r.salt)).putInt(PIN_ITER, r.iterations)
            .putString(PIN_MAC, b64.encodeToString(r.mac)).putInt(PIN_LEN, r.length)
            .putBoolean(LOCK_ENABLED, true).commit()
    }

    /** Turns the lock off and forgets the PIN and fingerprint unlock. */
    fun clearLock() {
        p.edit().remove(PIN_SALT).remove(PIN_ITER).remove(PIN_MAC).remove(PIN_LEN)
            .putBoolean(LOCK_ENABLED, false).putBoolean(BIO_ENABLED, false).remove(BIO_INVALIDATED).commit()
    }

    fun setBiometric(enabled: Boolean, invalidated: Boolean = false) {
        p.edit().putBoolean(BIO_ENABLED, enabled).putBoolean(BIO_INVALIDATED, invalidated).commit()
    }

    fun setAmountsInWidgets(show: Boolean) { p.edit().putBoolean(WIDGET_AMOUNTS, show).commit() }

    fun setGrace(g: LockGrace) { p.edit().putString(GRACE, g.key).commit() }

    fun setHideInRecents(hide: Boolean) { p.edit().putBoolean(HIDE_RECENTS, hide).commit() }

    var failures: Int
        get() = p.getInt(FAILURES, 0)
        set(v) { p.edit().putInt(FAILURES, v).commit() }

    val lockRemainingMs: Long get() = p.getLong(LOCK_REMAINING, 0)
    val lockAnchor: Long get() = p.getLong(LOCK_ANCHOR, 0)
    val lockBoot: Int get() = p.getInt(LOCK_BOOT, -1)

    fun setLockout(remainingMs: Long, anchorElapsed: Long, boot: Int) {
        p.edit().putLong(LOCK_REMAINING, remainingMs).putLong(LOCK_ANCHOR, anchorElapsed)
            .putInt(LOCK_BOOT, boot).commit()
    }

    fun clearAll() { p.edit().clear().commit() }

    companion object {
        const val FILE = "flowi_security"
        private const val LOCK_ENABLED = "lock_enabled"
        private const val PIN_SALT = "pin_salt"
        private const val PIN_ITER = "pin_iterations"
        private const val PIN_MAC = "pin_mac"
        private const val PIN_LEN = "pin_length"
        private const val BIO_ENABLED = "biometric_enabled"
        private const val BIO_INVALIDATED = "biometric_invalidated"
        private const val GRACE = "grace"
        private const val HIDE_RECENTS = "hide_in_recents"
        private const val WIDGET_AMOUNTS = "widget_amounts"
        private const val FAILURES = "pin_failures"
        private const val LOCK_REMAINING = "lockout_remaining_ms"
        private const val LOCK_ANCHOR = "lockout_anchor_elapsed"
        private const val LOCK_BOOT = "lockout_boot_count"
    }
}
