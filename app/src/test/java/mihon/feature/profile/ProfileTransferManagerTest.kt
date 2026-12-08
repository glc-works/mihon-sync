package mihon.feature.profile

import eu.kanade.domain.manga.interactor.UpdateManga
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.category.interactor.CreateCategoryWithName
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.category.interactor.SetMangaCategories
import tachiyomi.domain.category.model.Category
import tachiyomi.domain.history.interactor.GetHistory
import tachiyomi.domain.history.model.HistoryWithRelations
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.manga.interactor.GetLibraryManga
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga

class ProfileTransferManagerTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun `verifyProfileByPin resolves stealth profile without switching activeProfileId`() {
        val manager = ProfileManager(InMemoryPrefStore(), json)
        val stealth = manager.createProfile(
            displayName = "Stealth Vault",
            authPolicy = ProfileAuthPolicy.APP_PIN,
            pin = "7788",
            isHidden = true,
            categoryIds = setOf(50L),
        ).getOrThrow()

        manager.activeProfile.isDefault.shouldBeTrue()

        val resolved = manager.verifyProfileByPin("7788")
        resolved.shouldNotBeNull()
        resolved.profileId shouldBe stealth.profileId
        // Must remain on Main!
        manager.activeProfile.isDefault.shouldBeTrue()

        manager.verifyProfileByPin("0000").shouldBeNull()
    }

    @Test
    fun `moveMangaToProfile moves favorite and non-library history items into custom profile and back to Main`() =
        runBlocking {
            val manager = ProfileManager(InMemoryPrefStore(), json)
            val vault = manager.createProfile(
                displayName = "Vault",
                authPolicy = ProfileAuthPolicy.APP_PIN,
                pin = "2468",
                isHidden = true,
                categoryIds = setOf(20L),
            ).getOrThrow()

            val getCategories = mockk<GetCategories>()
            val createCategoryWithName = mockk<CreateCategoryWithName>()
            val getLibraryManga = mockk<GetLibraryManga>()
            val getHistory = mockk<GetHistory>()
            val getManga = mockk<GetManga>()
            val updateManga = mockk<UpdateManga>()
            val setMangaCategories = mockk<SetMangaCategories>()

            val mainCat = Category(id = 10L, name = "Reading", order = 0L, flags = 0L)
            val vaultCat = Category(id = 20L, name = "Vault", order = 1L, flags = 0L)
            coEvery { getCategories.await() } returns listOf(mainCat, vaultCat)

            val favManga = mockk<Manga>(relaxed = true) {
                every { id } returns 100L
                every { favorite } returns true
            }
            val historyOnlyManga = mockk<Manga>(relaxed = true) {
                every { id } returns 200L
                every { favorite } returns false
            }
            coEvery { getManga.await(100L) } returns favManga
            coEvery { getManga.await(200L) } returns historyOnlyManga
            coEvery { updateManga.awaitUpdateFavorite(any(), any()) } returns true
            coEvery { setMangaCategories.await(any(), any()) } returns Unit

            val transfer = ProfileTransferManager(
                profileManager = manager,
                getCategories = getCategories,
                createCategoryWithName = createCategoryWithName,
                getLibraryManga = getLibraryManga,
                getHistory = getHistory,
                getManga = getManga,
                updateManga = updateManga,
                setMangaCategories = setMangaCategories,
            )

            // Move both a library manga and a non-library history manga into Vault
            val toVault = transfer.moveMangaToProfile(listOf(100L, 200L), vault.profileId).getOrThrow()
            toVault.movedCount shouldBe 2
            toVault.targetProfileName shouldBe "Vault"

            coVerify(exactly = 0) { updateManga.awaitUpdateFavorite(100L, true) }
            coVerify(exactly = 1) { updateManga.awaitUpdateFavorite(200L, true) }
            coVerify(exactly = 1) { setMangaCategories.await(100L, listOf(20L)) }
            coVerify(exactly = 1) { setMangaCategories.await(200L, listOf(20L)) }

            // Move 100L back to Main: strips custom category 20L while keeping any Main category 10L
            coEvery { getCategories.await(100L) } returns listOf(mainCat, vaultCat)
            val toMain = transfer.moveMangaToProfile(listOf(100L), DEFAULT_PROFILE_ID).getOrThrow()
            toMain.movedCount shouldBe 1
            coVerify(exactly = 1) { setMangaCategories.await(100L, listOf(10L)) }
        }

    @Test
    fun `moveMangaToProfile auto-creates and attaches a category when destination custom profile has none`() =
        runBlocking {
            val manager = ProfileManager(InMemoryPrefStore(), json)
            val emptyCustom = manager.createProfile(
                displayName = "Second Profile",
                authPolicy = ProfileAuthPolicy.NONE,
                categoryIds = emptySet(),
            ).getOrThrow()

            val getCategories = mockk<GetCategories>()
            val createCategoryWithName = mockk<CreateCategoryWithName>()
            val getLibraryManga = mockk<GetLibraryManga>()
            val getHistory = mockk<GetHistory>()
            val getManga = mockk<GetManga>()
            val updateManga = mockk<UpdateManga>()
            val setMangaCategories = mockk<SetMangaCategories>()

            val createdCat = Category(id = 77L, name = "Second Profile", order = 0L, flags = 0L)
            coEvery { getCategories.await() } returnsMany listOf(emptyList(), listOf(createdCat))
            coEvery { createCategoryWithName.await("Second Profile") } returns CreateCategoryWithName.Result.Success
            val manga = mockk<Manga>(relaxed = true) {
                every { id } returns 300L
                every { favorite } returns true
            }
            coEvery { getManga.await(300L) } returns manga
            coEvery { setMangaCategories.await(any(), any()) } returns Unit

            val transfer = ProfileTransferManager(
                profileManager = manager,
                getCategories = getCategories,
                createCategoryWithName = createCategoryWithName,
                getLibraryManga = getLibraryManga,
                getHistory = getHistory,
                getManga = getManga,
                updateManga = updateManga,
                setMangaCategories = setMangaCategories,
            )

            val summary = transfer.moveMangaToProfile(listOf(300L), emptyCustom.profileId).getOrThrow()
            summary.movedCount shouldBe 1
            coVerify(exactly = 1) { setMangaCategories.await(300L, listOf(77L)) }
            manager.state.value.registry.findById(emptyCustom.profileId)!!.categoryIds shouldContain 77L
        }

    @Test
    fun `moveAllFromActiveProfile transfers visible library and non-library history and blocks same-profile move`() =
        runBlocking {
            val manager = ProfileManager(InMemoryPrefStore(), json)
            val second = manager.createProfile(
                displayName = "Profile 2",
                authPolicy = ProfileAuthPolicy.NONE,
                categoryIds = setOf(20L),
            ).getOrThrow()

            val getCategories = mockk<GetCategories>()
            val createCategoryWithName = mockk<CreateCategoryWithName>()
            val getLibraryManga = mockk<GetLibraryManga>()
            val getHistory = mockk<GetHistory>()
            val getManga = mockk<GetManga>()
            val updateManga = mockk<UpdateManga>()
            val setMangaCategories = mockk<SetMangaCategories>()

            val mainManga = mockk<Manga>(relaxed = true) {
                every { id } returns 1L
                every { favorite } returns true
            }
            val secondManga = mockk<Manga>(relaxed = true) {
                every { id } returns 2L
                every { favorite } returns true
            }
            val historyOnlyManga = mockk<Manga>(relaxed = true) {
                every { id } returns 3L
                every { favorite } returns false
            }

            val libMain = mockk<LibraryManga>(relaxed = true) {
                every { manga } returns mainManga
                every { categories } returns listOf(0L)
            }
            val libSecond = mockk<LibraryManga>(relaxed = true) {
                every { manga } returns secondManga
                every { categories } returns listOf(20L)
            }
            val histMain = mockk<HistoryWithRelations>(relaxed = true) { every { mangaId } returns 1L }
            val histOnly = mockk<HistoryWithRelations>(relaxed = true) { every { mangaId } returns 3L }

            coEvery { getLibraryManga.await() } returns listOf(libMain, libSecond)
            every { getHistory.subscribe("") } returns flowOf(listOf(histMain, histOnly))
            coEvery { getCategories.await() } returns
                listOf(Category(id = 20L, name = "Profile 2", order = 0L, flags = 0L))
            coEvery { getManga.await(1L) } returns mainManga
            coEvery { getManga.await(3L) } returns historyOnlyManga
            coEvery { updateManga.awaitUpdateFavorite(3L, true) } returns true
            coEvery { setMangaCategories.await(any(), any()) } returns Unit

            val transfer = ProfileTransferManager(
                profileManager = manager,
                getCategories = getCategories,
                createCategoryWithName = createCategoryWithName,
                getLibraryManga = getLibraryManga,
                getHistory = getHistory,
                getManga = getManga,
                updateManga = updateManga,
                setMangaCategories = setMangaCategories,
            )

            // Active profile is Main: counts should include 1 library manga (1L) and 1 history-only (3L), never 2L
            val counts = transfer.countTransferableInActiveProfile()
            counts.libraryCount shouldBe 1
            counts.nonLibraryHistoryCount shouldBe 1

            // Same-profile move fails cleanly
            transfer.moveAllFromActiveProfile(
                targetProfileId = DEFAULT_PROFILE_ID,
                includeLibrary = true,
                includeNonLibraryHistory = true,
            ).isSuccess.shouldBeFalse()

            // Bulk move Main -> Profile 2 moves 1L and 3L (never touching 2L)
            val summary = transfer.moveAllFromActiveProfile(
                targetProfileId = second.profileId,
                includeLibrary = true,
                includeNonLibraryHistory = true,
            ).getOrThrow()
            summary.movedCount shouldBe 2
            coVerify(exactly = 1) { setMangaCategories.await(1L, listOf(20L)) }
            coVerify(exactly = 1) { updateManga.awaitUpdateFavorite(3L, true) }
            coVerify(exactly = 1) { setMangaCategories.await(3L, listOf(20L)) }
            coVerify(exactly = 0) { setMangaCategories.await(2L, any()) }
        }

    private class InMemoryPrefStore : PreferenceStore {
        private val map = HashMap<String, String>()

        override fun getString(key: String, defaultValue: String): Preference<String> = object : Preference<String> {
            override fun key(): String = key
            override fun get(): String = map[key] ?: defaultValue
            override fun set(value: String) {
                map[key] = value
            }
            override fun isSet(): Boolean = key in map
            override fun delete() {
                map.remove(key)
            }
            override fun defaultValue(): String = defaultValue
            override fun changes(): Flow<String> = MutableStateFlow(get())
            override fun stateIn(scope: CoroutineScope): StateFlow<String> = MutableStateFlow(get())
        }

        override fun getLong(key: String, defaultValue: Long): Preference<Long> = throw UnsupportedOperationException()
        override fun getInt(key: String, defaultValue: Int): Preference<Int> = throw UnsupportedOperationException()
        override fun getFloat(key: String, defaultValue: Float): Preference<Float> =
            throw UnsupportedOperationException()
        override fun getBoolean(key: String, defaultValue: Boolean): Preference<Boolean> =
            throw UnsupportedOperationException()
        override fun getStringSet(key: String, defaultValue: Set<String>): Preference<Set<String>> =
            throw UnsupportedOperationException()
        override fun <T> getObjectFromString(
            key: String,
            defaultValue: T,
            serializer: (T) -> String,
            deserializer: (String) -> T,
        ): Preference<T> = throw UnsupportedOperationException()

        override fun <T> getObjectFromInt(
            key: String,
            defaultValue: T,
            serializer: (T) -> Int,
            deserializer: (Int) -> T,
        ): Preference<T> = throw UnsupportedOperationException()

        override fun <T> getObjectSetFromStringSet(
            key: String,
            defaultValue: Set<T>,
            serializer: (T) -> String,
            deserializer: (String) -> T?,
        ): Preference<Set<T>> = throw UnsupportedOperationException()

        override fun getAll(): Map<String, *> = map.toMap()
    }
}
