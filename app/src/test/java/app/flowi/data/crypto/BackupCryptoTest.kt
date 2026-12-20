package app.flowi.data.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.ByteBuffer

/** The encrypted backup file format. Fast tests use a low iteration count. */
class BackupCryptoTest {

    private val plain = """{"format":"flowi-backup","version":2,"data":"ünïcödé ✓"}""".toByteArray()
    private val pw = "correct horse".toCharArray()
    private fun enc(iterations: Int = 1_000) = BackupCrypto.encrypt(plain, pw.copyOf(), iterations)

    private fun assertRejected(data: ByteArray, password: CharArray = pw.copyOf()) {
        try {
            BackupCrypto.decrypt(data, password)
            fail("must be rejected")
        } catch (_: BackupDecryptionException) { }
    }

    @Test fun `round trip`() {
        val e = enc()
        assertTrue(BackupCrypto.isEncrypted(e))
        assertFalse(BackupCrypto.isEncrypted(plain))
        assertArrayEquals(plain, BackupCrypto.decrypt(e, pw.copyOf()))
    }

    @Test fun `header layout and iteration count`() {
        val e = enc(1_234)
        assertEquals("FLOWIENC", String(e, 0, 8, Charsets.US_ASCII))
        assertEquals(1.toByte(), e[8])
        assertEquals(1_234, ByteBuffer.wrap(e, 9, 4).int)
        assertEquals(BackupCrypto.HEADER_BYTES + plain.size + 16, e.size)    // + GCM tag
    }

    @Test fun `same data and password give different files`() {
        assertFalse(enc().contentEquals(enc()))
    }

    @Test fun `wrong password is rejected`() {
        assertRejected(enc(), "wrong".toCharArray())
    }

    @Test fun `any changed byte is detected, header included`() {
        val e = enc()
        // magic is checked separately; every other byte is covered by the tag or AAD
        for (i in listOf(8, 10, 13, 20, 30, BackupCrypto.HEADER_BYTES, e.size / 2, e.size - 1)) {
            val t = e.copyOf()
            t[i] = (t[i].toInt() xor 0x01).toByte()
            assertRejected(t)
        }
    }

    @Test fun `truncated files are rejected`() {
        val e = enc()
        for (n in listOf(4, 8, BackupCrypto.HEADER_BYTES, BackupCrypto.HEADER_BYTES + 10, e.size - 1)) {
            assertRejected(e.copyOf(n))
        }
    }

    @Test fun `a plain file is not mistaken for an encrypted one`() {
        assertRejected(plain)
    }

    @Test fun `default strength is 600k iterations and works end to end`() {
        assertEquals(600_000, BackupCrypto.DEFAULT_ITERATIONS)
        val e = BackupCrypto.encrypt(plain, pw.copyOf())
        assertEquals(600_000, ByteBuffer.wrap(e, 9, 4).int)
        assertArrayEquals(plain, BackupCrypto.decrypt(e, pw.copyOf()))
    }

    @Test fun `empty password is refused`() {
        try {
            BackupCrypto.encrypt(plain, CharArray(0))
            fail("must throw")
        } catch (_: IllegalArgumentException) { }
    }
}
