package mihon.sync.engine

import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class SyncProfileScopeTest {

    @Test
    fun `default scope excludes claimed private categories while custom scope includes only its own`() {
        val defaultScope = SyncProfileScope(
            profileId = SyncProfileScope.DEFAULT_PROFILE_ID,
            devicesPrefix = "devices",
            claimedCustomCategoryIds = setOf(40L, 41L),
        )
        defaultScope.isDefault.shouldBeTrue()
        defaultScope.isE2eEnabled.shouldBeFalse()
        defaultScope.isCategoryInScope(1L).shouldBeTrue()
        defaultScope.isCategoryInScope(40L).shouldBeFalse()
        defaultScope.isMangaInScope(listOf(1L)).shouldBeTrue()
        defaultScope.isMangaInScope(listOf(1L, 40L)).shouldBeFalse()

        val privateScope = SyncProfileScope(
            profileId = "prof_nsfw",
            displayName = "Private Vault",
            devicesPrefix = "profiles/prof_nsfw/devices",
            categoryIds = setOf(40L, 41L),
            claimedCustomCategoryIds = setOf(40L, 41L),
            e2ePassphrase = "vault-secret-passphrase",
        )
        privateScope.isDefault.shouldBeFalse()
        privateScope.isE2eEnabled.shouldBeTrue()
        privateScope.isCategoryInScope(1L).shouldBeFalse()
        privateScope.isCategoryInScope(40L).shouldBeTrue()
        privateScope.isMangaInScope(listOf(1L)).shouldBeFalse()
        privateScope.isMangaInScope(listOf(40L)).shouldBeTrue()

        val holder = SyncProfileScopeHolder()
        holder.currentScope().isDefault.shouldBeTrue()
        holder.setProvider { privateScope }
        holder.currentScope().devicesPrefix shouldBe "profiles/prof_nsfw/devices"
    }
}
