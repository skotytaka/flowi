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
