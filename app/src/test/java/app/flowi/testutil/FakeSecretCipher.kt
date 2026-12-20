package app.flowi.testutil

import app.flowi.data.crypto.SecretBox
import app.flowi.data.crypto.SecretCipher
import kotlin.random.Random

/**
 * Stand-in for the Keystore cipher (Robolectric has no AndroidKeyStore):
 * a random 12-byte "IV" followed by the bytes XORed with it. Not secure, only
 * shape-compatible.
 */
class FakeSecretCipher : SecretCipher {
    override fun encrypt(plain: ByteArray): ByteArray {
        val iv = Random.nextBytes(12)
        return iv + ByteArray(plain.size) { i -> (plain[i].toInt() xor iv[i % 12].toInt()).toByte() }
    }

    override fun decrypt(data: ByteArray): ByteArray {
        require(data.size >= 12) { "too short" }
        val iv = data.copyOfRange(0, 12)
        return ByteArray(data.size - 12) { i -> (data[12 + i].toInt() xor iv[i % 12].toInt()).toByte() }
    }
}

fun fakeSecretBox() = SecretBox(FakeSecretCipher())

/** HMAC-SHA256 with a fixed in-memory key instead of the Keystore; counts its calls. */
class FakePinMac(var keyPresent: Boolean = true) : app.flowi.data.security.PinMac {
    var calls = 0
    private val key = javax.crypto.spec.SecretKeySpec(ByteArray(32) { it.toByte() }, "HmacSHA256")
    override fun ensureKey() { keyPresent = true }
    override fun mac(data: ByteArray): ByteArray {
        calls++
        if (!keyPresent) throw app.flowi.data.security.PinKeyMissingException()
        return javax.crypto.Mac.getInstance("HmacSHA256").run { init(key); doFinal(data) }
    }
}

/** elapsedRealtime and boot count under the test's control. */
class FakeDeviceClock(var elapsed: Long = 1_000_000L, var boot: Int = 7) : app.flowi.data.security.DeviceClock {
    override fun elapsedRealtime() = elapsed
    override fun bootCount() = boot
    fun advance(ms: Long) { elapsed += ms }
    /** Reboot: elapsedRealtime starts again near zero, the boot count goes up (or stays unknown). */
    fun reboot(knownBootCount: Boolean = true) { elapsed = 5_000L; if (knownBootCount) boot++ }
}
