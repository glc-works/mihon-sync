package mihon.feature.profile

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Salted PBKDF2-HMAC-SHA256 PIN hasher with constant-time verification.
 * Runs purely on JVM/Android crypto APIs with no Android Context dependency.
 */
object PinHasher {
    private const val ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val PREFIX = "pbkdf2-sha256"
    private const val DEFAULT_ITERATIONS = 120_000
    private const val SALT_BYTES = 16
    private const val KEY_BITS = 256

    private val secureRandom = SecureRandom()

    fun isValidPin(pin: String): Boolean {
        return pin.length in MIN_PROFILE_PIN_LENGTH..MAX_PROFILE_PIN_LENGTH &&
            pin.all { it.isDigit() }
    }

    fun hash(pin: String, iterations: Int = DEFAULT_ITERATIONS): String {
        require(isValidPin(pin)) {
            "PIN must be $MIN_PROFILE_PIN_LENGTH-$MAX_PROFILE_PIN_LENGTH digits"
        }
        val salt = ByteArray(SALT_BYTES).also(secureRandom::nextBytes)
        val derived = derive(pin, salt, iterations)
        val encoder = Base64.getEncoder().withoutPadding()
        return "$$PREFIX$$iterations$${encoder.encodeToString(salt)}$${encoder.encodeToString(derived)}"
    }

    fun verify(pin: String, storedHash: String?): Boolean {
        if (storedHash.isNullOrBlank() || pin.isEmpty()) return false
        val parts = storedHash.split('$')
        if (parts.size != 5 || parts[1] != PREFIX) return false
        val iterations = parts[2].toIntOrNull()?.takeIf { it in 1_000..1_000_000 } ?: return false
        val decoder = Base64.getDecoder()
        val salt = runCatching { decoder.decode(parts[3]) }.getOrNull() ?: return false
        val expected = runCatching { decoder.decode(parts[4]) }.getOrNull() ?: return false
        val actual = derive(pin, salt, iterations)
        return MessageDigest.isEqual(actual, expected)
    }

    private fun derive(pin: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}
