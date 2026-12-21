package app.flowi.data.security

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import javax.crypto.Cipher

/** Result of checking a PIN. */
sealed interface PinResult {
    data object Ok : PinResult
    /** Wrong PIN; [lockoutMs] > 0 when this failure started a wait. */
    data class Wrong(val attemptsLeft: Int, val lockoutMs: Long) : PinResult
    /** Too many wrong PINs: nothing is checked until the wait is over. */
    data class LockedOut(val remainingMs: Long) : PinResult
    /** The Keystore key is gone, so no PIN can be checked any more. */
    data object KeyMissing : PinResult
}

/** When the app has to ask for the PIN again. Pure, so it can be tested. */
object LockPolicy {
    /** A system screen opened by Flowi (file picker...) longer than this still locks. */
    const val PAUSE_CAP_MS = 10 * 60_000L

    /**
     * Decision when the app comes back to the foreground.
     * @param stoppedAt elapsedRealtime when it went to the background, null if it did not
     * @param pausedAt elapsedRealtime when Flowi opened a system screen, null if none is open
     */
    fun shouldLockOnStart(lockEnabled: Boolean, grace: LockGrace, stoppedAt: Long?, pausedAt: Long?, now: Long): Boolean {
        if (!lockEnabled) return false
        if (pausedAt != null) return now - pausedAt > PAUSE_CAP_MS
        if (stoppedAt == null) return false
        return grace == LockGrace.IMMEDIATELY || now - stoppedAt > grace.ms
    }

    /** A new process always starts locked: the unlocked state lives only in memory. */
    fun lockedOnColdStart(lockEnabled: Boolean): Boolean = lockEnabled
}

/**
 * App lock for the whole process. Observes ProcessLifecycleOwner, so rotation
 * and moving between screens never lock; only leaving the app for longer than
 * the grace period does.
 */
class LockManager(
    private val prefs: SecurityPrefs,
    private val hasher: PinHasher,
    private val clock: DeviceClock,
    private val biometricKey: BiometricKeyStore? = null,
    private val iterations: () -> Int = { PinHasher.calibrate() },
    private val hashDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : DefaultLifecycleObserver {

    private val _config = MutableStateFlow(prefs.config())
    val config: StateFlow<SecurityConfig> = _config.asStateFlow()

    private val _locked = MutableStateFlow(LockPolicy.lockedOnColdStart(_config.value.lockEnabled))
    val locked: StateFlow<Boolean> = _locked.asStateFlow()

    val lockout = LockoutTracker(prefs, clock)

    private var stoppedAt: Long? = null
    private var pausedAt: Long? = null
    private var pauses = 0

    // ── Process lifecycle ──

    override fun onStop(owner: LifecycleOwner) {
        stoppedAt = clock.elapsedRealtime()
        lockout.checkpoint()
    }

    override fun onStart(owner: LifecycleOwner) {
        val now = clock.elapsedRealtime()
        if (LockPolicy.shouldLockOnStart(_config.value.lockEnabled, _config.value.grace, stoppedAt, pausedAt, now)) {
            _locked.value = true
            pausedAt = null; pauses = 0
        }
        stoppedAt = null
    }

    /** Flowi is opening a system screen (file picker, share sheet...): do not lock for it. */
    fun pause() {
        if (pauses++ == 0) pausedAt = clock.elapsedRealtime()
    }

    /** The system screen has returned its result. */
    fun resume() {
        if (pauses > 0 && --pauses == 0) pausedAt = null
    }

    // ── PIN ──

    /** Checks [pin] against the stored one, counting wrong attempts. */
    suspend fun checkPin(pin: String): PinResult {
        val record = prefs.pin() ?: return PinResult.Ok
        val wait = lockout.remainingMs()
        if (wait > 0) return PinResult.LockedOut(wait)
        val ok = try {
            withContext(hashDispatcher) { hasher.verify(pin, record) }
        } catch (_: PinKeyMissingException) {
            return PinResult.KeyMissing
        }
        if (ok) { lockout.recordSuccess(); return PinResult.Ok }
        val delay = lockout.recordFailure()
        return PinResult.Wrong(LockoutPolicy.attemptsBeforeLockout(lockout.failures), delay)
    }

    /** Lock screen: unlocks on the right PIN. */
    suspend fun unlock(pin: String): PinResult = checkPin(pin).also { if (it == PinResult.Ok) _locked.value = false }

    /** Sets a new PIN (lock turned on, or PIN changed). The app stays unlocked. */
    suspend fun setPin(pin: String) {
        val record = withContext(hashDispatcher) { hasher.create(pin, iterations()) }
        prefs.setPin(record)
        lockout.recordSuccess()
        refresh()
    }

    /** Changes the PIN after checking the current one. */
    suspend fun changePin(current: String, new: String): PinResult =
        checkPin(current).also { if (it == PinResult.Ok) setPin(new) }

    /** Turns the lock off after checking the current PIN. */
    suspend fun disable(current: String): PinResult =
        checkPin(current).also {
            if (it == PinResult.Ok) {
                prefs.clearLock()
                runCatching { biometricKey?.delete() }
                refresh()
                _locked.value = false
            }
        }

    /** Length of the stored PIN, so the lock screen can check it as soon as it is typed. */
    val pinLength: Int get() = prefs.pin()?.length ?: 0

    // ── Fingerprint / face ──

    /**
     * The cipher for one fingerprint/face authentication, or null when the
     * key was invalidated because the phone's biometrics changed. Then
     * biometric unlock is turned off and [SecurityConfig.biometricInvalidated] set.
     */
    fun biometricCipher(): Cipher? {
        val key = biometricKey ?: return null
        return try {
            key.cipher()
        } catch (_: BiometricKeyInvalidException) {
            runCatching { key.delete() }
            prefs.setBiometric(enabled = false, invalidated = true)
            refresh()
            null
        }
    }

    /** A new key for turning biometric unlock on; confirm with [enableBiometric]. */
    fun newBiometricCipher(): Cipher? {
        val key = biometricKey ?: return null
        return runCatching { key.create(); key.cipher() }.getOrNull()
    }

    /** True if [cipher] was really unlocked by a strong biometric. */
    private fun authenticated(cipher: Cipher): Boolean =
        runCatching { cipher.doFinal(ByteArray(16)) }.isSuccess

    /** After the prompt for turning it on succeeded. */
    fun enableBiometric(cipher: Cipher): Boolean {
        if (!_config.value.lockEnabled || !authenticated(cipher)) return false
        prefs.setBiometric(enabled = true, invalidated = false)
        refresh()
        return true
    }

    fun disableBiometric() {
        runCatching { biometricKey?.delete() }
        prefs.setBiometric(enabled = false, invalidated = false)
        refresh()
    }

    /** Lock screen: unlocks after a successful fingerprint/face prompt. */
    fun unlockWithBiometric(cipher: Cipher): Boolean {
        if (!_config.value.biometricEnabled || !authenticated(cipher)) return false
        lockout.recordSuccess()
        _locked.value = false
        return true
    }

    /** The user has read that biometric unlock was turned off. */
    fun dismissBiometricNotice() {
        prefs.setBiometric(enabled = _config.value.biometricEnabled, invalidated = false)
        refresh()
    }

    // ── Other settings ──

    fun setGrace(grace: LockGrace) { prefs.setGrace(grace); refresh() }

    fun setHideInRecents(hide: Boolean) { prefs.setHideInRecents(hide); refresh() }

    fun setAmountsInWidgets(show: Boolean) { prefs.setAmountsInWidgets(show); refresh() }

    fun refresh() { _config.value = prefs.config() }
}
