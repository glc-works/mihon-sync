package mihon.feature.extension

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ExtensionStoreIconResolverTest {

    @Test
    fun `resolves GitHub owner avatar from raw githubusercontent index url`() {
        ExtensionStoreIconResolver.resolveOwnerAvatarUrl(
            indexUrl = "https://raw.githubusercontent.com/keiyoushi/extensions/repo/index.min.json",
        ) shouldBe "https://github.com/keiyoushi.png?size=96"
    }

    @Test
    fun `resolves GitHub owner avatar from github pages subdomain`() {
        ExtensionStoreIconResolver.resolveOwnerAvatarUrl(
            indexUrl = "https://glc-works.github.io/msync-plugins/index.min.json",
        ) shouldBe "https://github.com/glc-works.png?size=96"
    }

    @Test
    fun `falls back to contact website when index url is on a custom domain`() {
        ExtensionStoreIconResolver.resolveOwnerAvatarUrl(
            indexUrl = "https://plugins.example.org/index.min.json",
            websiteUrl = "https://github.com/glc-works/msync-plugins",
        ) shouldBe "https://github.com/glc-works.png?size=96"
    }

    @Test
    fun `returns null for non-github hosts, reserved paths, and malformed urls`() {
        ExtensionStoreIconResolver.resolveOwnerAvatarUrl(
            indexUrl = "https://plugins.example.org/index.min.json",
            websiteUrl = "https://example.org",
        ).shouldBeNull()

        ExtensionStoreIconResolver.resolveOwnerAvatarUrl(
            indexUrl = "https://github.com/explore",
        ).shouldBeNull()

        ExtensionStoreIconResolver.resolveOwnerAvatarUrl(
            indexUrl = "not a valid url",
        ).shouldBeNull()

        ExtensionStoreIconResolver.resolveOwnerAvatarUrl(
            indexUrl = "ftp://github.com/keiyoushi/extensions",
        ).shouldBeNull()
    }
}
