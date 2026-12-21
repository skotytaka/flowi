package app.flowi.data.crypto

import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** The file could not be decrypted: wrong password, or the file was changed or cut short. */
class BackupDecryptionException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Password-encrypted backup files (.flowi).
 *
 * Layout (the whole header is authenticated as AAD):
 * ```
 *   "FLOWIENC"   8 bytes  magic
 *   version      1 byte   = 1
 *   iterations   4 bytes  big-endian PBKDF2 iteration count
 *   salt        16 bytes  random
 *   iv          12 bytes  random
 *   ciphertext   …        AES-256-GCM, 128-bit tag at the end
 * ```
 * Key = PBKDF2WithHmacSHA256(password, salt, iterations, 256 bits).
 */
object BackupCrypto {
    val MAGIC = "FLOWIENC".toByteArray(Charsets.US_ASCII)
    const val VERSION: Byte = 1
    const val DEFAULT_ITERATIONS = 600_000
    private const val MAX_ITERATIONS = 10_000_000
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    val HEADER_BYTES = MAGIC.size + 1 + 4 + SALT_BYTES + IV_BYTES
    private val random = SecureRandom()

    fun isEncrypted(data: ByteArray): Boolean =
        data.size >= MAGIC.size && data.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)

    fun encrypt(plain: ByteArray, password: CharArray, iterations: Int = DEFAULT_ITERATIONS): ByteArray {
        require(password.isNotEmpty()) { "empty password" }
        require(iterations in 1..MAX_ITERATIONS) { "bad iteration count" }
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val header = ByteBuffer.allocate(HEADER_BYTES)
            .put(MAGIC).put(VERSION).putInt(iterations).put(salt).put(iv)
            .array()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, deriveKey(password, salt, iterations), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(header)
        return header + cipher.doFinal(plain)
    }

    /** Throws [BackupDecryptionException] for a wrong password, tampering or a truncated file. */
    fun decrypt(data: ByteArray, password: CharArray): ByteArray {
        if (!isEncrypted(data)) throw BackupDecryptionException("not an encrypted Flowi file")
        if (data.size < HEADER_BYTES + TAG_BITS / 8) throw BackupDecryptionException("file is truncated")
        val buf = ByteBuffer.wrap(data)
        buf.position(MAGIC.size)
        val version = buf.get()
        if (version != VERSION) throw BackupDecryptionException("unsupported version $version")
        val iterations = buf.getInt()
        if (iterations !in 1..MAX_ITERATIONS) throw BackupDecryptionException("corrupt header")
        val salt = ByteArray(SALT_BYTES).also { buf.get(it) }
        val iv = ByteArray(IV_BYTES).also { buf.get(it) }
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, deriveKey(password, salt, iterations), GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(data, 0, HEADER_BYTES)
            cipher.doFinal(data, HEADER_BYTES, data.size - HEADER_BYTES)
        } catch (e: GeneralSecurityException) {
            throw BackupDecryptionException("wrong password or damaged file", e)
        }
    }

    internal fun deriveKey(password: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, iterations, 256)
        try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            return SecretKeySpec(bytes, "AES")
        } finally {
            spec.clearPassword()
        }
    }
}
