package mihon.feature.profile

import androidx.compose.runtime.Immutable
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.manga.interactor.UpdateManga
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import tachiyomi.domain.category.interactor.CreateCategoryWithName
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.category.interactor.SetMangaCategories
import tachiyomi.domain.history.interactor.GetHistory
import tachiyomi.domain.manga.interactor.GetLibraryManga
import tachiyomi.domain.manga.interactor.GetManga

@Immutable
data class TransferableCounts(
    val libraryCount: Int = 0,
    val nonLibraryHistoryCount: Int = 0,
) {
    val totalCount: Int
        get() = libraryCount + nonLibraryHistoryCount
}

@Immutable
data class ProfileTransferSummary(
    val movedCount: Int,
    val targetProfileId: String,
    val targetProfileName: String,
)

/**
 * Moves manga (together with all reading history, read progress, chapters, and bookmarks tied to
 * each manga record) between local profiles by updating profile-owned category assignments.
 */
@Inject
@SingleIn(AppScope::class)
class ProfileTransferManager(
    private val profileManager: ProfileManager,
    private val getCategories: GetCategories,
    private val createCategoryWithName: CreateCategoryWithName,
    private val getLibraryManga: GetLibraryManga,
    private val getHistory: GetHistory,
    private val getManga: GetManga,
    private val updateManga: UpdateManga,
    private val setMangaCategories: SetMangaCategories,
) {

    /**
     * Counts library manga and non-library reading history items currently visible in the active
     * profile. Only inspects the currently active profile so locked profiles cannot be read.
     */
    suspend fun countTransferableInActiveProfile(): TransferableCounts = withContext(Dispatchers.IO) {
        val state = profileManager.state.value
        val active = state.activeProfile
        val library = getLibraryManga.await()
        val libraryIds = library.mapTo(HashSet()) { it.manga.id }
        val visibleLibraryCount = library.count { state.isMangaVisible(it.categories) }

        val nonLibraryHistoryCount = if (active.isDefault) {
            val historyEntries = getHistory.subscribe("").first()
            historyEntries
                .mapTo(HashSet()) { it.mangaId }
                .count { it !in libraryIds }
        } else {
            0
        }

        TransferableCounts(
            libraryCount = visibleLibraryCount,
            nonLibraryHistoryCount = nonLibraryHistoryCount,
        )
    }

    /**
     * Moves [mangaIds] and all of their associated reading history into [targetProfileId].
     *
     * When moving into a custom profile, non-library history items are added to the library inside
     * the destination profile's category so their history is strictly hidden from Main.
     */
    suspend fun moveMangaToProfile(
        mangaIds: Collection<Long>,
        targetProfileId: String,
        targetCategoryId: Long? = null,
    ): Result<ProfileTransferSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val uniqueIds = mangaIds.distinct()
            val state = profileManager.state.value
            val target = state.registry.findById(targetProfileId)
                ?: throw IllegalArgumentException("Destination profile not found: $targetProfileId")
            require(uniqueIds.isNotEmpty()) { "No items selected to move" }

            val claimedCustomIds = state.claimedCustomCategoryIds
            val destinationCategoryId = if (target.isDefault) {
                targetCategoryId?.takeIf { it != 0L && it !in claimedCustomIds }
            } else {
                resolveOrCreateCustomCategoryId(target, targetCategoryId)
            }

            var moved = 0
            for (mangaId in uniqueIds) {
                val manga = getManga.await(mangaId) ?: continue
                if (target.isDefault) {
                    val nextCategories = if (destinationCategoryId != null) {
                        listOf(destinationCategoryId)
                    } else {
                        getCategories.await(mangaId)
                            .map { it.id }
                            .filter { it != 0L && it !in claimedCustomIds }
                    }
                    setMangaCategories.await(mangaId, nextCategories)
                } else {
                    val destId = requireNotNull(destinationCategoryId)
                    if (!manga.favorite) {
                        updateManga.awaitUpdateFavorite(mangaId, true)
                    }
                    setMangaCategories.await(mangaId, listOf(destId))
                }
                moved++
            }

            ProfileTransferSummary(
                movedCount = moved,
                targetProfileId = target.profileId,
                targetProfileName = target.displayName,
            )
        }
    }

    /**
     * Bulk-transfers library manga and/or non-library history from the currently active profile
     * into [targetProfileId].
     */
    suspend fun moveAllFromActiveProfile(
        targetProfileId: String,
        includeLibrary: Boolean,
        includeNonLibraryHistory: Boolean,
        targetCategoryId: Long? = null,
    ): Result<ProfileTransferSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val state = profileManager.state.value
            val active = state.activeProfile
            require(targetProfileId != active.profileId) {
                "Destination profile must differ from the active profile"
            }

            val library = getLibraryManga.await()
            val allLibraryIds = library.mapTo(HashSet()) { it.manga.id }
            val toMove = LinkedHashSet<Long>()

            if (includeLibrary) {
                for (item in library) {
                    if (state.isMangaVisible(item.categories)) {
                        toMove += item.manga.id
                    }
                }
            }
            if (includeNonLibraryHistory && active.isDefault) {
                val historyEntries = getHistory.subscribe("").first()
                for (entry in historyEntries) {
                    if (entry.mangaId !in allLibraryIds) {
                        toMove += entry.mangaId
                    }
                }
            }

            moveMangaToProfile(
                mangaIds = toMove,
                targetProfileId = targetProfileId,
                targetCategoryId = targetCategoryId,
            ).getOrThrow()
        }
    }

    private suspend fun resolveOrCreateCustomCategoryId(
        target: ProfileConfig,
        preferredCategoryId: Long?,
    ): Long {
        val allCategories = getCategories.await().filterNot { it.isSystemCategory }
        val byId = allCategories.associateBy { it.id }

        if (preferredCategoryId != null && preferredCategoryId in target.categoryIds && preferredCategoryId in byId) {
            return preferredCategoryId
        }

        val existingOwned = target.categoryIds
            .mapNotNull { byId[it] }
            .minByOrNull { it.order }
        if (existingOwned != null) {
            return existingOwned.id
        }

        // Destination profile has no category yet — create one automatically and attach it.
        val baseName = target.displayName.trim().ifEmpty { target.profileId }
        val existingNames = allCategories.mapTo(HashSet()) { it.name.lowercase() }
        val candidateName = generateUniqueCategoryName(baseName, existingNames)
        val beforeIds = allCategories.mapTo(HashSet()) { it.id }

        when (val result = createCategoryWithName.await(candidateName)) {
            CreateCategoryWithName.Result.Success -> {
                val after = getCategories.await().filterNot { it.isSystemCategory }
                val created = after.firstOrNull { it.id !in beforeIds }
                    ?: after.firstOrNull { it.name.equals(candidateName, ignoreCase = true) }
                    ?: throw IllegalStateException(
                        "Failed to resolve created category for profile ${target.displayName}",
                    )
                profileManager.attachCategoriesToProfile(target.profileId, setOf(created.id))
                return created.id
            }
            is CreateCategoryWithName.Result.InternalError -> throw result.error
        }
    }

    private fun generateUniqueCategoryName(base: String, existingLowerNames: Set<String>): String {
        if (base.lowercase() !in existingLowerNames) return base
        for (suffix in 2..99) {
            val candidate = "$base ($suffix)"
            if (candidate.lowercase() !in existingLowerNames) return candidate
        }
        return "${base}_${System.currentTimeMillis() % 10000}"
    }
}
