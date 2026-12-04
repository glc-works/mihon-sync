package mihon.feature.search

import androidx.compose.runtime.Immutable
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tachiyomi.domain.manga.interactor.GetFavorites
import java.util.concurrent.ConcurrentHashMap

enum class FilterBindingKind {
    TRI_STATE,
    CHECK_BOX,
    SELECT,
}

data class SourceFilterBinding(
    val canonicalId: String,
    val rawLabel: String,
    val kind: FilterBindingKind,
    val supportsExclude: Boolean,
    val topLevelIndex: Int,
    val childIndex: Int?,
    val selectOptionIndex: Int?,
)

@Immutable
data class CanonicalTag(
    val id: String,
    val displayName: String,
    val aliases: Set<String>,
    val supportedSourceIds: Set<Long>,
    val excludeSupportedSourceIds: Set<Long>,
    val libraryFrequency: Int = 0,
) {
    val supportedSourceCount: Int
        get() = supportedSourceIds.size
}

enum class TagMatchCompatibility {
    FULL,
    PARTIAL,
    UNSUPPORTED,
}

data class FilterMappingResult(
    val filterList: FilterList,
    val matchedIncludeIds: Set<String>,
    val unmatchedIncludeIds: Set<String>,
    val matchedExcludeIds: Set<String>,
    val unmatchedExcludeIds: Set<String>,
    val compatibility: TagMatchCompatibility,
) {
    val matchedTotal: Int
        get() = matchedIncludeIds.size + matchedExcludeIds.size

    val requestedTotal: Int
        get() = matchedIncludeIds.size + unmatchedIncludeIds.size + matchedExcludeIds.size + unmatchedExcludeIds.size
}

data class SourceTagHandoff(
    val query: String?,
    val includeTagIds: List<String>,
    val excludeTagIds: List<String>,
)

/**
 * Pure, extension-safe tag extraction and per-source FilterList mapping logic.
 * Operates strictly on `:source-api` [FilterList] instances with zero network calls.
 */
object SourceTagIndexer {

    private val STRONG_IGNORED_GROUP_KEYWORDS = listOf(
        "sort",
        "order",
        "status",
        "language",
        "lang",
        "year",
        "rating",
        "age",
        "chapter",
        "update",
        "publish",
        "date",
        "scanlator",
        "direction",
        "view",
        "author",
        "artist",
        "urutkan",
        "bahasa",
        "tahun",
    )

    private val WEAK_IGNORED_GROUP_KEYWORDS = listOf(
        "search",
    )

    private val TAG_GROUP_KEYWORDS = listOf(
        "genre",
        "tag",
        "theme",
        "category",
        "kategori",
        "format",
        "demographic",
        "demografi",
        "content",
        "label",
        "subject",
        "tema",
    )

    private val NEUTRAL_SELECT_OPTIONS = setOf(
        "",
        "all",
        "any",
        "none",
        "semua",
        "default",
        "-",
        "---",
        "select",
        "pilih",
    )

    fun extractBindings(filterList: FilterList): List<SourceFilterBinding> {
        val bindings = mutableListOf<SourceFilterBinding>()
        filterList.forEachIndexed { topIndex, filter ->
            when (filter) {
                is Filter.Group<*> -> {
                    if (!isTagGroup(filter)) return@forEachIndexed
                    filter.state.forEachIndexed { childIndex, child ->
                        when (child) {
                            is Filter.TriState -> {
                                val ref = TagNormalizer.canonicalize(child.name) ?: return@forEachIndexed
                                bindings += SourceFilterBinding(
                                    canonicalId = ref.id,
                                    rawLabel = child.name,
                                    kind = FilterBindingKind.TRI_STATE,
                                    supportsExclude = true,
                                    topLevelIndex = topIndex,
                                    childIndex = childIndex,
                                    selectOptionIndex = null,
                                )
                            }
                            is Filter.CheckBox -> {
                                val ref = TagNormalizer.canonicalize(child.name) ?: return@forEachIndexed
                                bindings += SourceFilterBinding(
                                    canonicalId = ref.id,
                                    rawLabel = child.name,
                                    kind = FilterBindingKind.CHECK_BOX,
                                    supportsExclude = false,
                                    topLevelIndex = topIndex,
                                    childIndex = childIndex,
                                    selectOptionIndex = null,
                                )
                            }
                            else -> Unit
                        }
                    }
                }
                is Filter.Select<*> -> {
                    if (!isTagSelect(filter)) return@forEachIndexed
                    filter.values.forEachIndexed { optionIndex, rawValue ->
                        val label = rawValue?.toString()?.trim().orEmpty()
                        if (optionIndex == 0 && label.lowercase() in NEUTRAL_SELECT_OPTIONS) {
                            return@forEachIndexed
                        }
                        if (label.lowercase() in NEUTRAL_SELECT_OPTIONS) return@forEachIndexed
                        val ref = TagNormalizer.canonicalize(label) ?: return@forEachIndexed
                        bindings += SourceFilterBinding(
                            canonicalId = ref.id,
                            rawLabel = label,
                            kind = FilterBindingKind.SELECT,
                            supportsExclude = false,
                            topLevelIndex = topIndex,
                            childIndex = null,
                            selectOptionIndex = optionIndex,
                        )
                    }
                }
                else -> Unit
            }
        }
        return bindings
    }

    /**
     * Maps canonical include/exclude tag IDs onto a fresh [filterList] instance for a single source.
     */
    fun applyTagsToFilterList(
        filterList: FilterList,
        includeTagIds: Collection<String>,
        excludeTagIds: Collection<String>,
    ): FilterMappingResult {
        val cleanIncludes = includeTagIds.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
        val cleanExcludes = excludeTagIds.map { it.trim().lowercase() }
            .filter { it.isNotEmpty() && it !in cleanIncludes }
            .distinct()

        if (cleanIncludes.isEmpty() && cleanExcludes.isEmpty()) {
            return FilterMappingResult(
                filterList = filterList,
                matchedIncludeIds = emptySet(),
                unmatchedIncludeIds = emptySet(),
                matchedExcludeIds = emptySet(),
                unmatchedExcludeIds = emptySet(),
                compatibility = TagMatchCompatibility.FULL,
            )
        }

        val bindingsById = extractBindings(filterList).groupBy { it.canonicalId }
        val matchedIncludes = linkedSetOf<String>()
        val unmatchedIncludes = linkedSetOf<String>()
        val matchedExcludes = linkedSetOf<String>()
        val unmatchedExcludes = linkedSetOf<String>()
        val usedSelectTopIndices = hashSetOf<Int>()

        for (tagId in cleanIncludes) {
            val candidates = bindingsById[tagId].orEmpty()
            val applied = applySingleInclude(filterList, candidates, usedSelectTopIndices)
            if (applied) {
                matchedIncludes += tagId
            } else {
                unmatchedIncludes += tagId
            }
        }

        for (tagId in cleanExcludes) {
            val candidates = bindingsById[tagId].orEmpty()
            val applied = applySingleExclude(filterList, candidates)
            if (applied) {
                matchedExcludes += tagId
            } else {
                unmatchedExcludes += tagId
            }
        }

        val compatibility = when {
            unmatchedIncludes.isEmpty() && unmatchedExcludes.isEmpty() -> TagMatchCompatibility.FULL
            matchedIncludes.isEmpty() && matchedExcludes.isEmpty() -> TagMatchCompatibility.UNSUPPORTED
            else -> TagMatchCompatibility.PARTIAL
        }

        return FilterMappingResult(
            filterList = filterList,
            matchedIncludeIds = matchedIncludes,
            unmatchedIncludeIds = unmatchedIncludes,
            matchedExcludeIds = matchedExcludes,
            unmatchedExcludeIds = unmatchedExcludes,
            compatibility = compatibility,
        )
    }

    fun buildCatalog(
        sourceBindings: Map<Long, List<SourceFilterBinding>>,
        libraryGenreCounts: Map<String, Int>,
    ): Map<String, CanonicalTag> {
        val aliasesById = linkedMapOf<String, MutableSet<String>>()
        val supportedById = linkedMapOf<String, MutableSet<Long>>()
        val excludeSupportedById = linkedMapOf<String, MutableSet<Long>>()

        for ((sourceId, bindings) in sourceBindings) {
            for (binding in bindings) {
                aliasesById.getOrPut(binding.canonicalId) { linkedSetOf() }.add(binding.rawLabel)
                supportedById.getOrPut(binding.canonicalId) { linkedSetOf() }.add(sourceId)
                if (binding.supportsExclude) {
                    excludeSupportedById.getOrPut(binding.canonicalId) { linkedSetOf() }.add(sourceId)
                }
            }
        }

        val libraryFreqById = hashMapOf<String, Int>()
        for ((rawGenre, count) in libraryGenreCounts) {
            val ref = TagNormalizer.canonicalize(rawGenre) ?: continue
            aliasesById.getOrPut(ref.id) { linkedSetOf() }.add(rawGenre)
            libraryFreqById[ref.id] = (libraryFreqById[ref.id] ?: 0) + count
        }

        return aliasesById.mapValues { (id, aliases) ->
            CanonicalTag(
                id = id,
                displayName = TagNormalizer.displayNameFor(id, aliases),
                aliases = aliases.toSet(),
                supportedSourceIds = supportedById[id].orEmpty().toSet(),
                excludeSupportedSourceIds = excludeSupportedById[id].orEmpty().toSet(),
                libraryFrequency = libraryFreqById[id] ?: 0,
            )
        }
    }

    fun recommendTags(
        catalog: Map<String, CanonicalTag>,
        query: String?,
        selectedTagIds: Set<String>,
        requireSourceSupport: Boolean = true,
        limit: Int = 12,
    ): List<CanonicalTag> {
        val cleanQuery = query?.trim().orEmpty()
        val normalizedQuery = if (cleanQuery.isNotEmpty()) TagNormalizer.normalizeKey(cleanQuery) else ""
        val candidates = catalog.values.filter { tag ->
            tag.id !in selectedTagIds && (!requireSourceSupport || tag.supportedSourceIds.isNotEmpty())
        }

        if (cleanQuery.isEmpty()) {
            return candidates
                .sortedWith(
                    compareByDescending<CanonicalTag> { it.libraryFrequency > 0 }
                        .thenByDescending { it.supportedSourceCount }
                        .thenByDescending { it.libraryFrequency }
                        .thenBy { it.displayName.lowercase() },
                )
                .take(limit)
        }

        val lowerQuery = cleanQuery.lowercase()
        val canonicalQueryId = TagNormalizer.canonicalize(cleanQuery)?.id
        val scored = candidates.mapNotNull { tag ->
            val lowerName = tag.displayName.lowercase()
            val aliasMatches = tag.aliases.map { it.lowercase() }
            val knownSynonyms = TagNormalizer.knownSynonymsFor(tag.id)
            val matchTier = when {
                lowerName == lowerQuery || tag.id == normalizedQuery || tag.id == canonicalQueryId -> 4
                aliasMatches.any { it == lowerQuery } || knownSynonyms.any { it == lowerQuery } -> 3
                lowerName.startsWith(lowerQuery) ||
                    (normalizedQuery.isNotEmpty() && tag.id.startsWith(normalizedQuery)) ||
                    aliasMatches.any { it.startsWith(lowerQuery) } ||
                    knownSynonyms.any { it.startsWith(lowerQuery) } ||
                    (normalizedQuery.isNotEmpty() && knownSynonyms.any { it.startsWith(normalizedQuery) }) -> 2
                lowerName.contains(lowerQuery) ||
                    (normalizedQuery.isNotEmpty() && tag.id.contains(normalizedQuery)) ||
                    aliasMatches.any { it.contains(lowerQuery) } ||
                    knownSynonyms.any { it.contains(lowerQuery) } ||
                    (normalizedQuery.isNotEmpty() && knownSynonyms.any { it.contains(normalizedQuery) }) -> 1
                else -> 0
            }
            if (matchTier == 0) null else matchTier to tag
        }

        return scored
            .sortedWith(
                compareByDescending<Pair<Int, CanonicalTag>> { it.first }
                    .thenByDescending { it.second.supportedSourceCount }
                    .thenByDescending { it.second.libraryFrequency }
                    .thenBy { it.second.displayName.lowercase() },
            )
            .map { it.second }
            .take(limit)
    }

    private fun applySingleInclude(
        filterList: FilterList,
        candidates: List<SourceFilterBinding>,
        usedSelectTopIndices: MutableSet<Int>,
    ): Boolean {
        // Prefer TriState > CheckBox > Select so multi-tag sources keep full multi-select fidelity.
        val ordered = candidates.sortedBy {
            when (it.kind) {
                FilterBindingKind.TRI_STATE -> 0
                FilterBindingKind.CHECK_BOX -> 1
                FilterBindingKind.SELECT -> 2
            }
        }
        for (binding in ordered) {
            val top = filterList.getOrNull(binding.topLevelIndex) ?: continue
            when (binding.kind) {
                FilterBindingKind.TRI_STATE -> {
                    val group = top as? Filter.Group<*> ?: continue
                    val item = binding.childIndex?.let { group.state.getOrNull(it) } as? Filter.TriState ?: continue
                    item.state = Filter.TriState.STATE_INCLUDE
                    return true
                }
                FilterBindingKind.CHECK_BOX -> {
                    val group = top as? Filter.Group<*> ?: continue
                    val item = binding.childIndex?.let { group.state.getOrNull(it) } as? Filter.CheckBox ?: continue
                    item.state = true
                    return true
                }
                FilterBindingKind.SELECT -> {
                    if (binding.topLevelIndex in usedSelectTopIndices) continue
                    val select = top as? Filter.Select<*> ?: continue
                    val optionIdx = binding.selectOptionIndex ?: continue
                    if (optionIdx in select.values.indices) {
                        select.state = optionIdx
                        usedSelectTopIndices += binding.topLevelIndex
                        return true
                    }
                }
            }
        }
        return false
    }

    private fun applySingleExclude(
        filterList: FilterList,
        candidates: List<SourceFilterBinding>,
    ): Boolean {
        for (binding in candidates) {
            if (!binding.supportsExclude) continue
            val group = filterList.getOrNull(binding.topLevelIndex) as? Filter.Group<*> ?: continue
            val item = binding.childIndex?.let { group.state.getOrNull(it) } as? Filter.TriState ?: continue
            item.state = Filter.TriState.STATE_EXCLUDE
            return true
        }
        return false
    }

    private fun isTagGroup(group: Filter.Group<*>): Boolean {
        val lowerName = group.name.lowercase()
        val tagItemCount = group.state.count { it is Filter.TriState || it is Filter.CheckBox }
        if (tagItemCount == 0) return false
        if (STRONG_IGNORED_GROUP_KEYWORDS.any { it in lowerName }) return false
        if (TAG_GROUP_KEYWORDS.any { it in lowerName }) return true
        if (WEAK_IGNORED_GROUP_KEYWORDS.any { it in lowerName }) return false
        return tagItemCount >= 4
    }

    private fun isTagSelect(select: Filter.Select<*>): Boolean {
        val lowerName = select.name.lowercase()
        if (STRONG_IGNORED_GROUP_KEYWORDS.any { it in lowerName }) return false
        return TAG_GROUP_KEYWORDS.any { it in lowerName }
    }
}

/**
 * App-scoped service that indexes active extension filters + library genres into normalized
 * [CanonicalTag] recommendations and maps selected tags per source during Global Search.
 */
@Inject
@SingleIn(AppScope::class)
class TagCatalogService(
    private val getFavorites: GetFavorites,
) {
    private val pendingHandoffs = ConcurrentHashMap<Long, SourceTagHandoff>()

    suspend fun buildCatalogForSources(sources: List<Source>): Map<String, CanonicalTag> =
        withContext(Dispatchers.Default) {
            val sourceBindings = linkedMapOf<Long, List<SourceFilterBinding>>()
            for (source in sources) {
                val filterList = runCatching { source.getFilterList() }.getOrNull() ?: continue
                val bindings = SourceTagIndexer.extractBindings(filterList)
                if (bindings.isNotEmpty()) {
                    sourceBindings[source.id] = bindings
                }
            }

            val libraryGenreCounts = hashMapOf<String, Int>()
            val favorites = runCatching { getFavorites.await() }.getOrDefault(emptyList())
            for (manga in favorites) {
                for (genre in manga.genre.orEmpty()) {
                    val trimmed = genre.trim()
                    if (trimmed.isNotEmpty()) {
                        libraryGenreCounts[trimmed] = (libraryGenreCounts[trimmed] ?: 0) + 1
                    }
                }
            }

            SourceTagIndexer.buildCatalog(sourceBindings, libraryGenreCounts)
        }

    fun mapTagsToSource(
        source: Source,
        includeTagIds: Collection<String>,
        excludeTagIds: Collection<String>,
    ): FilterMappingResult {
        val freshFilters = runCatching { source.getFilterList() }.getOrDefault(FilterList())
        return SourceTagIndexer.applyTagsToFilterList(
            filterList = freshFilters,
            includeTagIds = includeTagIds,
            excludeTagIds = excludeTagIds,
        )
    }

    fun stashHandoff(sourceId: Long, handoff: SourceTagHandoff) {
        if (handoff.includeTagIds.isEmpty() && handoff.excludeTagIds.isEmpty()) {
            pendingHandoffs.remove(sourceId)
        } else {
            pendingHandoffs[sourceId] = handoff
        }
    }

    fun consumeHandoff(sourceId: Long): SourceTagHandoff? = pendingHandoffs.remove(sourceId)
}
