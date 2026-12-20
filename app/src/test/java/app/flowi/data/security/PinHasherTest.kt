package app.flowi.data.security

import app.flowi.testutil.FakePinMac
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PinHasherTest {

    private val mac = FakePinMac()
    private val hasher = PinHasher(mac)

    @Test fun `the right PIN matches and a wrong one does not`() {
        val r = hasher.create("482913", 1_000)
        assertTrue(hasher.verify("482913", r))
        assertFalse(hasher.verify("482914", r))
        assertFalse(hasher.verify("4829", r))
        assertEquals(6, r.length)
        assertEquals(1_000, r.iterations)
    }

    @Test fun `every PIN gets its own salt, so equal PINs give different records`() {
        val a = hasher.create("1234", 1_000)
        val b = hasher.create("1234", 1_000)
        assertEquals(PinHasher.SALT_BYTES, a.salt.size)
        assertFalse(a.salt.contentEquals(b.salt))
        assertFalse(a.mac.contentEquals(b.mac))
        assertTrue(hasher.verify("1234", b))
    }

    @Test fun `the record never contains the PIN`() {
        val r = hasher.create("123456", 1_000)
        val text = String(r.salt, Charsets.ISO_8859_1) + String(r.mac, Charsets.ISO_8859_1)
        assertFalse(text.contains("123456"))
        assertEquals(32, r.mac.size)
    }

    @Test fun `the result depends on the device key, not only on the PIN`() {
        val r = hasher.create("1234", 1_000)
        val other = object : PinMac {
            override fun ensureKey() {}
            override fun mac(data: ByteArray) = javax.crypto.Mac.getInstance("HmacSHA256").run {
                init(javax.crypto.spec.SecretKeySpec(ByteArray(32) { 9 }, "HmacSHA256")); doFinal(data)
            }
        }
        assertFalse(PinHasher(other).verify("1234", r))
    }

    @Test fun `wrong PINs of any length take the full hashing path`() {
        val r = hasher.create("1234", 1_000)
        mac.calls = 0
        listOf("", "1", "12345", "9999", "1234").forEach { hasher.verify(it, r) }
        assertEquals(5, mac.calls)        // hashed and MACed every time, nothing short-circuits
    }

    @Test fun `a missing Keystore key is reported, never treated as a match`() {
        val r = hasher.create("1234", 1_000)
        mac.keyPresent = false
        assertTrue(runCatching { hasher.verify("1234", r) }.exceptionOrNull() is PinKeyMissingException)
    }

    @Test fun `only 4 to 6 digits are accepted`() {
        listOf("1234", "12345", "123456").forEach { assertTrue(it, PinHasher.isValidPin(it)) }
        listOf("", "123", "1234567", "12a4", "١٢٣٤", " 1234").forEach { assertFalse(it, PinHasher.isValidPin(it)) }
    }

    @Test fun `calibration scales to the target time within limits`() {
        // 20 000 iterations in 50 ms -> 100 000 for 250 ms
        assertEquals(100_000, PinHasher.iterationsFor(20_000, 50_000_000, 250))
        assertEquals(PinHasher.MIN_ITERATIONS, PinHasher.iterationsFor(20_000, 5_000_000_000, 250))
        assertEquals(PinHasher.MAX_ITERATIONS, PinHasher.iterationsFor(20_000, 1_000, 250))
        assertNotEquals(0, PinHasher.calibrate(targetMs = 5, probe = 1_000))
    }
}
