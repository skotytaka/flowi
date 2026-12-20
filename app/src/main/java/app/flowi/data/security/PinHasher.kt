package app.flowi.data.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * A keyed MAC whose key never leaves the device. Behind an interface so tests
 * can use a fake: Robolectric has no AndroidKeyStore.
 */
interface PinMac {
    /** Creates the key if needed; called when a PIN is set. */
    fun ensureKey()
    fun mac(data: ByteArray): ByteArray
}

/** Raised when the Keystore key behind the PIN is gone, so no PIN can be checked. */
class PinKeyMissingException : IllegalStateException("PIN key missing")

/** HMAC-SHA256 with a non-exportable Keystore key ("flowi_pin_mac"). */
class KeystorePinMac(private val alias: String = ALIAS) : PinMac {

    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    override fun ensureKey() {
        if (keyStore().containsAlias(alias)) return
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore")
        gen.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN).build())
        gen.generateKey()
    }

    override fun mac(data: ByteArray): ByteArray {
        // Never created on the fly: a new key would silently make every PIN wrong
        val key = keyStore().getKey(alias, null) as? SecretKey ?: throw PinKeyMissingException()
        return Mac.getInstance("HmacSHA256").run { init(key); doFinal(data) }
    }

    companion object { const val ALIAS = "flowi_pin_mac" }
}

/** What is stored for a PIN: never the PIN itself. */
class PinRecord(val salt: ByteArray, val iterations: Int, val mac: ByteArray, val length: Int)

/**
 * PIN hash = HMAC-SHA256(Keystore key, PBKDF2-SHA256(PIN, salt, iterations)).
 * Without the Keystore key a copied record cannot be brute-forced off the phone.
 */
class PinHasher(private val pinMac: PinMac, private val random: SecureRandom = SecureRandom()) {

    fun create(pin: String, iterations: Int): PinRecord {
        require(isValidPin(pin)) { "PIN must be 4 to 6 digits" }
        pinMac.ensureKey()
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        return PinRecord(salt, iterations, compute(pin, salt, iterations), pin.length)
    }

    /**
     * True if [pin] matches. Every PIN, of any length, goes through the full
     * hash, and the result is compared in constant time.
     */
    fun verify(pin: String, record: PinRecord): Boolean {
        val candidate = compute(pin, record.salt, record.iterations)
        return MessageDigest.isEqual(candidate, record.mac)
    }

    private fun compute(pin: String, salt: ByteArray, iterations: Int): ByteArray {
        val chars = pin.toCharArray()
        val spec = PBEKeySpec(chars, salt, iterations, 256)
        val derived = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword(); chars.fill('\u0000')
        }
        return try { pinMac.mac(derived) } finally { derived.fill(0) }
    }

    companion object {
        const val SALT_BYTES = 16
        const val MIN_ITERATIONS = 50_000
        const val MAX_ITERATIONS = 2_000_000
        const val TARGET_MS = 250L

        fun isValidPin(pin: String): Boolean = pin.length in 4..6 && pin.all { it in '0'..'9' }

        /**
         * Iterations that take about [targetMs] on this phone, measured with a
         * short run. Stored with the PIN, so a later phone checks it the same way.
         */
        fun calibrate(targetMs: Long = TARGET_MS, probe: Int = 20_000, nanoTime: () -> Long = System::nanoTime): Int {
            val spec = PBEKeySpec("000000".toCharArray(), ByteArray(SALT_BYTES), probe, 256)
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            factory.generateSecret(spec)                       // warm-up
            val start = nanoTime()
            factory.generateSecret(spec)
            val tookNs = (nanoTime() - start).coerceAtLeast(1)
            return iterationsFor(probe, tookNs, targetMs)
        }

        /** Pure part of [calibrate]: scale [probe] iterations that took [tookNs] to [targetMs]. */
        fun iterationsFor(probe: Int, tookNs: Long, targetMs: Long): Int {
            val scaled = probe.toLong() * targetMs * 1_000_000 / tookNs.coerceAtLeast(1)
            return (scaled.coerceIn(MIN_ITERATIONS.toLong(), MAX_ITERATIONS.toLong()) / 1000 * 1000).toInt()
        }
    }
}
