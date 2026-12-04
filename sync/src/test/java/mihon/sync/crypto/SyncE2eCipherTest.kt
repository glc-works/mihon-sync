package mihon.sync.crypto

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Test
import java.security.GeneralSecurityException
import java.util.Base64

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

    @Test
    fun `decrypts independent msync-core MSE2 vector with non-ASCII passphrase`() {
        // Generated independently by msync-core (msync-profile::encrypt_sync_payload_mse2 via WASM)
        val vectorEnvelope = Base64.getDecoder().decode(
            "TVNFMpS4d22t6PodxC4LJaOH0iT9mqvRECmZLyF0EP2aLFbovvKUbGZMVp8fUk8En9A35F9XaBVxywm7mNydpT7DpMZyPD66aJ9heXGpvHc52ijXPVA8nIF0YVBYc1RTOmpMcQdj",
        )
        SyncE2eCipher.isMse2Envelope(vectorEnvelope).shouldBeTrue()
        val decrypted = SyncE2eCipher.decrypt("kunci-rahasia-日本語-🔐", vectorEnvelope)
        decrypted.toString(Charsets.UTF_8) shouldBe "msync-core cross-platform MSE2 vector — Halo 世界!"
    }
}
