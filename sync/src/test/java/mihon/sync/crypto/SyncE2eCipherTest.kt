package mihon.sync.crypto

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Test
import java.security.GeneralSecurityException

class SyncE2eCipherTest {

    @Test
    fun `encrypts and decrypts MSE2 envelope and rejects wrong key or tampering`() {
        val plaintext = """{"opId":"op-1","type":"MANGA_FAVORITE"}""".toByteArray(Charsets.UTF_8)
        val e1 = SyncE2eCipher.encrypt("secret-passphrase", plaintext)
        val e2 = SyncE2eCipher.encrypt("secret-passphrase", plaintext)

        SyncE2eCipher.isMse2Envelope(e1).shouldBeTrue()
        SyncE2eCipher.isMse2Envelope(plaintext).shouldBeFalse()
        e1.contentEquals(e2).shouldBeFalse()

        val decrypted = SyncE2eCipher.decrypt("secret-passphrase", e1)
        decrypted.toString(Charsets.UTF_8) shouldBe plaintext.toString(Charsets.UTF_8)

        shouldThrow<GeneralSecurityException> {
            SyncE2eCipher.decrypt("wrong-passphrase", e1)
        }

        val tampered = e1.copyOf()
        tampered[tampered.lastIndex] = (tampered[tampered.lastIndex].toInt() xor 0x01).toByte()
        shouldThrow<GeneralSecurityException> {
            SyncE2eCipher.decrypt("secret-passphrase", tampered)
        }
    }
}
