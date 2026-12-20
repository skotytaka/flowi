package app.flowi.data.security

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** The fingerprint/face key is gone or was invalidated (biometrics changed). */
class BiometricKeyInvalidException(cause: Throwable? = null) : Exception("biometric key invalid", cause)

/**
 * The Keystore key that fingerprint/face unlock goes through. Using it needs a
 * strong biometric authentication, and the phone deletes it when fingerprints
 * or faces are added or removed. Behind an interface for tests.
 */
interface BiometricKeyStore {
    fun create()
    /** A cipher ready for one authentication. Throws [BiometricKeyInvalidException]. */
    fun cipher(): Cipher
    fun delete()
}

class AndroidBiometricKey(private val alias: String = BIOMETRIC_KEY_ALIAS) : BiometricKeyStore {

    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    override fun create() {
        delete()
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)
        // Before Android 11 an auth-bound key already needs a biometric for every use
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            spec.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
        }
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(spec.build()); generateKey()
        }
    }

    override fun cipher(): Cipher {
        val key = keyStore().getKey(alias, null) as? SecretKey ?: throw BiometricKeyInvalidException()
        return try {
            Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
        } catch (e: KeyPermanentlyInvalidatedException) {
            throw BiometricKeyInvalidException(e)
        }
    }

    override fun delete() {
        val ks = keyStore()
        if (ks.containsAlias(alias)) ks.deleteEntry(alias)
    }
}
