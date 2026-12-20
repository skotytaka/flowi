package app.flowi.data.security

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.flowi.testutil.FakeDeviceClock
import app.flowi.testutil.FakePinMac
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** A software AES key standing in for the Keystore one; can be "invalidated". */
private class FakeBiometricKey : BiometricKeyStore {
    var key: SecretKey? = null
    var invalidated = false
    var deletes = 0
    override fun create() { key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey(); invalidated = false }
    override fun cipher(): Cipher {
        val k = key ?: throw BiometricKeyInvalidException()
        if (invalidated) throw BiometricKeyInvalidException()
        return Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, k) }
    }
    override fun delete() { key = null; deletes++ }
}

@RunWith(RobolectricTestRunner::class)
class BiometricUnlockTest {

    private lateinit var ctx: Context
    private val bio = FakeBiometricKey()
    private val clock = FakeDeviceClock()

    private fun process() = LockManager(
        SecurityPrefs(ctx.getSharedPreferences(SecurityPrefs.FILE, Context.MODE_PRIVATE)),
        PinHasher(FakePinMac()), clock, bio, iterations = { 1_000 }, hashDispatcher = Dispatchers.Unconfined
    )

    @Before fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        ctx.getSharedPreferences(SecurityPrefs.FILE, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test fun `biometric unlock needs the lock, a confirmed prompt and an authenticated cipher`() = runBlocking {
        val lock = process()
        assertFalse(lock.enableBiometric(lock.newBiometricCipher()!!))      // no PIN lock yet
        lock.setPin("1234")
        assertTrue(lock.enableBiometric(lock.newBiometricCipher()!!))
        assertTrue(lock.config.value.biometricEnabled)

        val cold = process()
        assertTrue(cold.locked.value)
        assertFalse(cold.unlockWithBiometric(Cipher.getInstance("AES/GCM/NoPadding")))   // not unlocked by a sensor
        assertTrue(cold.locked.value)
        assertTrue(cold.unlockWithBiometric(cold.biometricCipher()!!))
        assertFalse(cold.locked.value)
    }

    @Test fun `a fingerprint unlock also clears wrong PIN attempts`() = runBlocking {
        val lock = process()
        lock.setPin("1234"); lock.enableBiometric(lock.newBiometricCipher()!!)
        repeat(5) { lock.unlock("0000") }
        assertTrue(lock.lockout.remainingMs() > 0)
        assertTrue(lock.unlockWithBiometric(lock.biometricCipher()!!))
        assertEquals(0L, lock.lockout.remainingMs())
        assertEquals(0, lock.lockout.failures)
    }

    @Test fun `changed biometrics turn fingerprint unlock off and leave a notice`() = runBlocking {
        val lock = process()
        lock.setPin("1234"); lock.enableBiometric(lock.newBiometricCipher()!!)
        bio.invalidated = true                                     // a new fingerprint was added
        assertNull(lock.biometricCipher())
        val cfg = process().config.value
        assertFalse(cfg.biometricEnabled)
        assertTrue(cfg.biometricInvalidated)
        assertTrue(cfg.lockEnabled)                                // the PIN still works
        assertEquals(PinResult.Ok, lock.unlock("1234"))
        lock.dismissBiometricNotice()
        assertFalse(process().config.value.biometricInvalidated)
        assertTrue(lock.enableBiometric(lock.newBiometricCipher()!!))   // can be turned on again
        assertNotNull(lock.biometricCipher())
    }

    @Test fun `turning the lock off removes the fingerprint key`() = runBlocking {
        val lock = process()
        lock.setPin("1234"); lock.enableBiometric(lock.newBiometricCipher()!!)
        lock.disable("1234")
        assertNull(bio.key)
        assertFalse(process().config.value.biometricEnabled)
    }
}
