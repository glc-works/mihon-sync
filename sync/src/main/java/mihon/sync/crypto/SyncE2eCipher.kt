package mihon.sync.crypto

import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class E2ePassphraseRequiredException(message: String) : GeneralSecurityException(message)

/**
 * Cross-platform E2E payload cipher (`MSE2` envelope) interoperable with `msync-core` (Rust/WASM).
 *
 * Wire layout: `b"MSE2" (4) || salt (16) || nonce (12) || aes256GcmCiphertextWith16ByteTag`.
 * Key derivation: `PBKDF2WithHmacSHA256`, 120,000 iterations, 256-bit key.
 */
object SyncE2eCipher {
    private val MAGIC = byteArrayOf('M'.code.toByte(), 'S'.code.toByte(), 'E'.code.toByte(), '2'.code.toByte())
    private const val SALT_LEN = 16
    private const val NONCE_LEN = 12
    private const val TAG_BITS = 128
    private const val TAG_BYTES = TAG_BITS / 8
    private const val PBKDF2_ITERATIONS = 120_000
    private const val KEY_BITS = 256
    private const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"

    private val secureRandom = SecureRandom()

    fun isMse2Envelope(bytes: ByteArray): Boolean {
        if (bytes.size < MAGIC.size) return false
        return bytes[0] == MAGIC[0] &&
            bytes[1] == MAGIC[1] &&
            bytes[2] == MAGIC[2] &&
            bytes[3] == MAGIC[3]
    }

    fun encrypt(passphrase: String, plaintext: ByteArray): ByteArray {
        require(passphrase.isNotEmpty()) { "E2E passphrase cannot be empty" }
        val salt = ByteArray(SALT_LEN).also(secureRandom::nextBytes)
        val nonce = ByteArray(NONCE_LEN).also(secureRandom::nextBytes)
        val keyBytes = deriveKey(passphrase, salt)
        return try {
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(TAG_BITS, nonce))
            val ciphertext = cipher.doFinal(plaintext)
            ByteArray(MAGIC.size + SALT_LEN + NONCE_LEN + ciphertext.size).apply {
                MAGIC.copyInto(this, 0)
                salt.copyInto(this, MAGIC.size)
                nonce.copyInto(this, MAGIC.size + SALT_LEN)
                ciphertext.copyInto(this, MAGIC.size + SALT_LEN + NONCE_LEN)
            }
        } finally {
            keyBytes.fill(0)
        }
    }

    fun decrypt(passphrase: String, envelope: ByteArray): ByteArray {
        val headerLen = MAGIC.size + SALT_LEN + NONCE_LEN
        if (envelope.size < headerLen + TAG_BYTES || !isMse2Envelope(envelope)) {
            throw GeneralSecurityException("Invalid MSE2 encrypted envelope")
        }
        val salt = envelope.copyOfRange(MAGIC.size, MAGIC.size + SALT_LEN)
        val nonce = envelope.copyOfRange(MAGIC.size + SALT_LEN, headerLen)
        val ciphertext = envelope.copyOfRange(headerLen, envelope.size)
        val keyBytes = deriveKey(passphrase, salt)
        return try {
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(TAG_BITS, nonce))
            cipher.doFinal(ciphertext)
        } finally {
            keyBytes.fill(0)
        }
    }

    private fun deriveKey(passphrase: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, PBKDF2_ITERATIONS, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance(KDF_ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}
