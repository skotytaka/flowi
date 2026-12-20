package app.flowi.data.crypto

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts small secrets (API keys, the auto-backup password) for storage in
 * the database. Behind an interface so tests can use a fake: Robolectric has
 * no AndroidKeyStore.
 */
interface SecretCipher {
    /** Returns iv || ciphertext-with-tag. */
    fun encrypt(plain: ByteArray): ByteArray
    fun decrypt(data: ByteArray): ByteArray
}

/**
 * AES-256-GCM with a non-exportable key in the Android Keystore. The key is
 * not bound to user authentication, so scheduled work (auto backup) can use it.
 */
class KeystoreSecretCipher(private val alias: String = ALIAS) : SecretCipher {

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return gen.generateKey()
    }

    override fun encrypt(plain: ByteArray): ByteArray {
        val c = Cipher.getInstance(TRANSFORMATION)
        c.init(Cipher.ENCRYPT_MODE, key())          // the Keystore picks a random IV
        val iv = c.iv
        require(iv.size == IV_BYTES) { "unexpected IV size ${iv.size}" }
        return iv + c.doFinal(plain)
    }

    override fun decrypt(data: ByteArray): ByteArray {
        require(data.size > IV_BYTES) { "ciphertext too short" }
        val c = Cipher.getInstance(TRANSFORMATION)
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, data, 0, IV_BYTES))
        return c.doFinal(data, IV_BYTES, data.size - IV_BYTES)
    }

    companion object {
        const val ALIAS = "flowi_secrets"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128
    }
}

/** Text form of an encrypted secret: "v1:" + base64(iv || ciphertext). */
class SecretBox(private val cipher: SecretCipher) {

    fun seal(plain: String): String =
        PREFIX + Base64.getEncoder().encodeToString(cipher.encrypt(plain.toByteArray(Charsets.UTF_8)))

    /** Throws if the value is not in the expected form or cannot be decrypted. */
    fun open(sealed: String): String {
        require(sealed.startsWith(PREFIX)) { "unknown secret format" }
        val bytes = Base64.getDecoder().decode(sealed.removePrefix(PREFIX))
        return String(cipher.decrypt(bytes), Charsets.UTF_8)
    }

    companion object {
        const val PREFIX = "v1:"
    }
}
