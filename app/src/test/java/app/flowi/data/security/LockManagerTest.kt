package app.flowi.data.security

import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.flowi.testutil.FakeDeviceClock
import app.flowi.testutil.FakePinMac
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LockManagerTest {

    private lateinit var ctx: Context
    private val clock = FakeDeviceClock()
    private val mac = FakePinMac()
    private val owner = object : LifecycleOwner {
        override val lifecycle: Lifecycle get() = error("not used")
    }

    /** A new process: everything in memory is new, the files stay. */
    private fun process() = LockManager(
        SecurityPrefs(ctx.getSharedPreferences(SecurityPrefs.FILE, Context.MODE_PRIVATE)),
        PinHasher(mac), clock, iterations = { 1_000 }, hashDispatcher = Dispatchers.Unconfined
    )

    @Before fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        ctx.getSharedPreferences(SecurityPrefs.FILE, Context.MODE_PRIVATE).edit().clear().commit()
    }

    // ── Pure decision ──

    @Test fun `grace period - background longer than the setting locks`() {
        val p = LockPolicy
        assertFalse(p.shouldLockOnStart(true, LockGrace.ONE_MINUTE, stoppedAt = 0, pausedAt = null, now = 60_000))
        assertTrue(p.shouldLockOnStart(true, LockGrace.ONE_MINUTE, 0, null, 60_001))
        assertFalse(p.shouldLockOnStart(true, LockGrace.FIVE_MINUTES, 0, null, 299_000))
        assertTrue(p.shouldLockOnStart(true, LockGrace.FIVE_MINUTES, 0, null, 300_001))
        assertTrue(p.shouldLockOnStart(true, LockGrace.IMMEDIATELY, 0, null, 0))
        assertFalse(p.shouldLockOnStart(false, LockGrace.IMMEDIATELY, 0, null, 999_999))
        assertFalse(p.shouldLockOnStart(true, LockGrace.IMMEDIATELY, stoppedAt = null, pausedAt = null, now = 5))
    }

    @Test fun `grace period - a system screen opened by Flowi does not lock, up to the safety cap`() {
        val p = LockPolicy
        assertFalse(p.shouldLockOnStart(true, LockGrace.IMMEDIATELY, stoppedAt = 0, pausedAt = 0, now = 9 * 60_000))
        assertTrue(p.shouldLockOnStart(true, LockGrace.IMMEDIATELY, 0, 0, LockPolicy.PAUSE_CAP_MS + 1))
    }

    @Test fun `cold start is locked exactly when the lock is on`() {
        assertTrue(LockPolicy.lockedOnColdStart(true))
        assertFalse(LockPolicy.lockedOnColdStart(false))
        assertFalse(process().locked.value)
        runBlocking { process().setPin("1234") }
        assertTrue(process().locked.value)
    }

    // ── Manager ──

    @Test fun `background and foreground follow the grace period`() = runBlocking {
        val lock = process()
        lock.setPin("2580")
        assertFalse(lock.locked.value)              // setting the PIN does not lock you out
        lock.onStop(owner); clock.advance(30_000); lock.onStart(owner)
        assertFalse(lock.locked.value)
        lock.onStop(owner); clock.advance(61_000); lock.onStart(owner)
        assertTrue(lock.locked.value)
        assertEquals(PinResult.Ok, lock.unlock("2580"))
        assertFalse(lock.locked.value)
        lock.setGrace(LockGrace.IMMEDIATELY)
        lock.onStop(owner); clock.advance(1); lock.onStart(owner)
        assertTrue(lock.locked.value)
    }

    @Test fun `a file picker does not lock, a forgotten one does`() = runBlocking {
        val lock = process()
        lock.setPin("2580"); lock.setGrace(LockGrace.IMMEDIATELY)
        lock.pause(); lock.onStop(owner); clock.advance(3 * 60_000); lock.onStart(owner); lock.resume()
        assertFalse(lock.locked.value)
        lock.onStop(owner); lock.onStart(owner)     // the pause is over: the next leave locks again
        assertTrue(lock.locked.value)
        lock.unlock("2580")
        lock.pause(); lock.onStop(owner); clock.advance(LockPolicy.PAUSE_CAP_MS + 1); lock.onStart(owner); lock.resume()
        assertTrue(lock.locked.value)
    }

    @Test fun `wrong PINs lead to a wait during which nothing is checked`() = runBlocking {
        val lock = process()
        lock.setPin("2580")
        repeat(4) { assertTrue(lock.unlock("0000") is PinResult.Wrong) }
        assertEquals(PinResult.Wrong(attemptsLeft = 0, lockoutMs = 30_000), lock.unlock("0000"))
        mac.calls = 0
        assertTrue(lock.unlock("2580") is PinResult.LockedOut)
        assertEquals(0, mac.calls)                  // not even the right PIN is tried
        clock.advance(30_001)
        assertEquals(PinResult.Ok, lock.unlock("2580"))
        assertEquals(0, lock.lockout.failures)
    }

    @Test fun `turning the lock off and changing the PIN need the current PIN`() = runBlocking {
        val lock = process()
        lock.setPin("1111")
        assertTrue(lock.disable("2222") is PinResult.Wrong)
        assertTrue(lock.config.value.lockEnabled)
        assertTrue(lock.changePin("2222", "3333") is PinResult.Wrong)
        assertEquals(PinResult.Ok, lock.changePin("1111", "333333"))
        assertEquals(6, lock.pinLength)
        assertEquals(PinResult.Ok, lock.disable("333333"))
        assertFalse(lock.config.value.lockEnabled)
        assertFalse(process().locked.value)
        assertEquals(0, process().pinLength)
    }

    @Test fun `a lost Keystore key is reported`() = runBlocking {
        val lock = process()
        lock.setPin("1234")
        mac.keyPresent = false
        assertEquals(PinResult.KeyMissing, lock.unlock("1234"))
        assertEquals(0, lock.lockout.failures)     // not counted as a wrong PIN
    }

    @Test fun `hide in recents follows the lock until the user chooses`() = runBlocking {
        val lock = process()
        assertFalse(lock.config.value.hideInRecents)
        lock.setPin("1234")
        assertTrue(lock.config.value.hideInRecents)
        lock.setHideInRecents(false)
        assertFalse(process().config.value.hideInRecents)
        lock.disable("1234"); lock.setHideInRecents(true)
        assertTrue(process().config.value.hideInRecents)
    }
}
