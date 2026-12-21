package app.flowi.data.crypto

import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Password encryption for large files (full backups with photos), in pieces,
 * so the file never has to fit in memory. Same key derivation and cipher as
 * [BackupCrypto].
 *
 * ```
 *   "FLOWIZIP"   8 bytes  magic
 *   version      1 byte   = 1
 *   iterations   4 bytes  PBKDF2-HMAC-SHA256 iteration count
 *   salt        16 bytes  random
 *   prefix       8 bytes  random, first part of every IV
 *   pieces       …        last flag (1 byte), length (4 bytes), AES-256-GCM ciphertext
 * ```
 * IV of piece n = prefix + n (4 bytes). Each piece authenticates the header,
 * its number and its last flag, so pieces cannot be changed, moved, dropped
 * or cut off at the end without an error.
 */
object StreamCrypto {
    val MAGIC = "FLOWIZIP".toByteArray(Charsets.US_ASCII)
    private const val VERSION: Byte = 1
    private const val SALT_BYTES = 16
    private const val PREFIX_BYTES = 8
    private const val PIECE = 256 * 1024
    private const val TAG = 16
    private const val MAX_ITERATIONS = 10_000_000
    private val HEADER_BYTES = MAGIC.size + 1 + 4 + SALT_BYTES + PREFIX_BYTES
    private val random = SecureRandom()

    fun isEncrypted(start: ByteArray): Boolean = start.size >= MAGIC.size && start.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)

    private fun cipher(mode: Int, key: SecretKeySpec, header: ByteArray, n: Int, last: Boolean): Cipher {
        val prefix = header.copyOfRange(HEADER_BYTES - PREFIX_BYTES, HEADER_BYTES)
        val iv = ByteBuffer.allocate(PREFIX_BYTES + 4).put(prefix).putInt(n).array()
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, key, GCMParameterSpec(TAG * 8, iv))
            updateAAD(header)
            updateAAD(byteArrayOf(if (last) 1 else 0))
        }
    }

    /** Encrypts what is written to the result into [out]. Closing it finishes the file and closes [out]. */
    fun encrypting(out: OutputStream, password: CharArray, iterations: Int = BackupCrypto.DEFAULT_ITERATIONS): OutputStream {
        require(password.isNotEmpty()) { "empty password" }
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val prefix = ByteArray(PREFIX_BYTES).also(random::nextBytes)
        val header = ByteBuffer.allocate(HEADER_BYTES).put(MAGIC).put(VERSION).putInt(iterations).put(salt).put(prefix).array()
        val key = BackupCrypto.deriveKey(password, salt, iterations)
        out.write(header)
        return object : OutputStream() {
            private val buf = ByteArray(PIECE)
            private var used = 0
            private var n = 0
            private var closed = false

            private fun flushPiece(last: Boolean) {
                val ct = cipher(Cipher.ENCRYPT_MODE, key, header, n, last).doFinal(buf, 0, used)
                out.write(ByteBuffer.allocate(5).put(if (last) 1 else 0).putInt(ct.size).array())
                out.write(ct)
                n = Math.addExact(n, 1)
                used = 0
            }

            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

            override fun write(b: ByteArray, off: Int, len: Int) {
                var o = off
                var left = len
                while (left > 0) {
                    if (used == PIECE) flushPiece(last = false)
                    val take = minOf(left, PIECE - used)
                    System.arraycopy(b, o, buf, used, take)
                    used += take
                    o += take
                    left -= take
                }
            }

            override fun close() {
                if (closed) return
                closed = true
                flushPiece(last = true)
                out.close()
            }
        }
    }

    /**
     * Decrypts all of [input] into [out]. Throws [BackupDecryptionException]
     * for a wrong password or a changed or cut file; [out] is then unusable.
     */
    fun decrypt(input: InputStream, out: OutputStream, password: CharArray) {
        try {
            val d = DataInputStream(input)
            val header = ByteArray(HEADER_BYTES).also { d.readFully(it) }
            if (!isEncrypted(header)) throw BackupDecryptionException("not an encrypted full backup")
            val b = ByteBuffer.wrap(header)
            b.position(MAGIC.size)
            if (b.get() != VERSION) throw BackupDecryptionException("unsupported version")
            val iterations = b.getInt()
            if (iterations !in 1..MAX_ITERATIONS) throw BackupDecryptionException("corrupt header")
            val salt = ByteArray(SALT_BYTES).also { b.get(it) }
            val key = BackupCrypto.deriveKey(password, salt, iterations)
            var n = 0
            while (true) {
                val last = when (d.readByte().toInt()) { 0 -> false; 1 -> true; else -> throw BackupDecryptionException("corrupt piece") }
                val size = d.readInt()
                if (size !in TAG..(PIECE + TAG)) throw BackupDecryptionException("corrupt piece")
                val ct = ByteArray(size).also { d.readFully(it) }
                out.write(cipher(Cipher.DECRYPT_MODE, key, header, n, last).doFinal(ct))
                n = Math.addExact(n, 1)
                if (last) break
            }
            if (d.read() != -1) throw BackupDecryptionException("data after the end")
        } catch (e: EOFException) {
            throw BackupDecryptionException("file is truncated", e)
        } catch (e: GeneralSecurityException) {
            throw BackupDecryptionException("wrong password or damaged file", e)
        }
    }
}
