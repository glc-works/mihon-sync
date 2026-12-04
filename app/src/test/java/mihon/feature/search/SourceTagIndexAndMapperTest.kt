package mihon.feature.search

import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore

class SourceTagIndexAndMapperTest {

    private class TestTriState(name: String) : Filter.TriState(name)
    private class TestCheckBox(name: String) : Filter.CheckBox(name)
    private class TestGroup(name: String, state: List<Filter<*>>) : Filter.Group<Filter<*>>(name, state)
    private class TestSelect(name: String, values: Array<String>) : Filter.Select<String>(name, values)

    private fun buildEnglishSourceFilters(): FilterList = FilterList(
        TestSelect("Sort by", arrayOf("Latest", "Popular", "Rating")),
        TestGroup(
            "Status",
            listOf(TestCheckBox("Ongoing"), TestCheckBox("Completed")),
        ),
        TestGroup(
            "Genres",
            listOf(
                TestTriState("Action"),
                TestTriState("Science Fiction"),
                TestTriState("Isekai"),
                TestTriState("Harem"),
            ),
        ),
    )

    private fun buildIndonesianSourceFilters(): FilterList = FilterList(
        TestGroup(
            "Genre",
            listOf(
                TestCheckBox("Aksi"),
                TestCheckBox("Fiksi Ilmiah"),
                TestCheckBox("Petualangan"),
                TestCheckBox("Komedi"),
            ),
        ),
    )

    private fun buildSelectOnlySourceFilters(): FilterList = FilterList(
        TestSelect("Genre", arrayOf("All", "Action", "Romance", "Horror")),
    )

    @Test
    fun `extractBindings ignores Sort and Status filters and indexes EN and ID genre groups`() {
        val enBindings = SourceTagIndexer.extractBindings(buildEnglishSourceFilters())
        val enIds = enBindings.map { it.canonicalId }
        enIds shouldContain "action"
        enIds shouldContain "sci-fi"
        enIds shouldContain "isekai"
        enIds shouldNotContain "ongoing"
        enIds shouldNotContain "completed"
        enIds shouldNotContain "latest"

        val idBindings = SourceTagIndexer.extractBindings(buildIndonesianSourceFilters())
        idBindings.map { it.canonicalId } shouldContainExactly listOf("action", "sci-fi", "adventure", "comedy")
    }

    @Test
    fun `maps normalized include and exclude tags accurately across heterogeneous sources`() {
        // English TriState source supports both include and exclude
        val enMapped = SourceTagIndexer.applyTagsToFilterList(
            filterList = buildEnglishSourceFilters(),
            includeTagIds = listOf("action", "sci-fi"),
            excludeTagIds = listOf("harem"),
        )
        enMapped.compatibility shouldBe TagMatchCompatibility.FULL
        enMapped.matchedIncludeIds shouldBe setOf("action", "sci-fi")
        enMapped.matchedExcludeIds shouldBe setOf("harem")
        val enGenreGroup = enMapped.filterList[2] as Filter.Group<*>
        (enGenreGroup.state[0] as Filter.TriState).state shouldBe Filter.TriState.STATE_INCLUDE
        (enGenreGroup.state[1] as Filter.TriState).state shouldBe Filter.TriState.STATE_INCLUDE
        (enGenreGroup.state[3] as Filter.TriState).state shouldBe Filter.TriState.STATE_EXCLUDE

        // Indonesian CheckBox source matches Aksi + Fiksi Ilmiah, but cannot exclude Harem -> PARTIAL
        val idMapped = SourceTagIndexer.applyTagsToFilterList(
            filterList = buildIndonesianSourceFilters(),
            includeTagIds = listOf("action", "sci-fi"),
            excludeTagIds = listOf("harem"),
        )
        idMapped.compatibility shouldBe TagMatchCompatibility.PARTIAL
        idMapped.matchedIncludeIds shouldBe setOf("action", "sci-fi")
        idMapped.unmatchedExcludeIds shouldBe setOf("harem")
        val idGenreGroup = idMapped.filterList[0] as Filter.Group<*>
        (idGenreGroup.state[0] as Filter.CheckBox).state shouldBe true
        (idGenreGroup.state[1] as Filter.CheckBox).state shouldBe true

        // Select-only source without Isekai -> UNSUPPORTED
        val selectUnsupported = SourceTagIndexer.applyTagsToFilterList(
            filterList = buildSelectOnlySourceFilters(),
            includeTagIds = listOf("isekai"),
            excludeTagIds = emptyList(),
        )
        selectUnsupported.compatibility shouldBe TagMatchCompatibility.UNSUPPORTED

        // Select-only source with 2 includes only binds first matching select option -> PARTIAL
        val selectPartial = SourceTagIndexer.applyTagsToFilterList(
            filterList = buildSelectOnlySourceFilters(),
            includeTagIds = listOf("action", "romance"),
            excludeTagIds = emptyList(),
        )
        selectPartial.compatibility shouldBe TagMatchCompatibility.PARTIAL
        selectPartial.matchedIncludeIds shouldBe setOf("action")
        selectPartial.unmatchedIncludeIds shouldBe setOf("romance")
        (selectPartial.filterList[0] as Filter.Select<*>).state shouldBe 1
    }

    @Test
    fun `buildCatalog merges aliases across sources and ranks recommendations by library frequency and support`() {
        val catalog = SourceTagIndexer.buildCatalog(
            sourceBindings = mapOf(
                1L to SourceTagIndexer.extractBindings(buildEnglishSourceFilters()),
                2L to SourceTagIndexer.extractBindings(buildIndonesianSourceFilters()),
            ),
            libraryGenreCounts = mapOf(
                "Fiksi Ilmiah" to 12,
                "Action" to 5,
            ),
        )

        val sciFi = catalog["sci-fi"]!!
        sciFi.displayName shouldBe "Sci-Fi"
        sciFi.supportedSourceIds shouldBe setOf(1L, 2L)
        sciFi.libraryFrequency shouldBe 12
        sciFi.aliases shouldContain "Science Fiction"
        sciFi.aliases shouldContain "Fiksi Ilmiah"

        // Empty query recommends library-weighted multi-source tags first
        val recs = SourceTagIndexer.recommendTags(catalog, query = "", selectedTagIds = emptySet())
        recs.first().id shouldBe "sci-fi"

        // Autocomplete matches Indonesian alias "fiksi" to canonical Sci-Fi
        val auto = SourceTagIndexer.recommendTags(catalog, query = "fiksi", selectedTagIds = emptySet())
        auto.first().id shouldBe "sci-fi"
    }

    @Test
    fun `SearchHistoryStore deduplicates, caps entries, and persists across instances`() {
        val delegate = InMemoryPreferenceStore()
        val stringPrefs = mutableMapOf<String, Preference<String>>()
        val prefStore = object : PreferenceStore by delegate {
            override fun getString(key: String, defaultValue: String): Preference<String> =
                stringPrefs.getOrPut(key) { delegate.getString(key, defaultValue) }
        }
        val json = Json { ignoreUnknownKeys = true }
        val store = SearchHistoryStore(prefStore, json)

        store.record("solo leveling", listOf("action"), emptyList(), nowMs = 1L)
        store.record("", listOf("sci-fi", "isekai"), listOf("harem"), nowMs = 2L)
        store.record("SOLO LEVELING", listOf("action"), emptyList(), nowMs = 3L)

        store.entries.value.size shouldBe 2
        store.entries.value.first().query shouldBe "SOLO LEVELING"

        // Reload from preference store
        val reloaded = SearchHistoryStore(prefStore, json)
        reloaded.entries.value.size shouldBe 2
        reloaded.entries.value.first().query shouldBe "SOLO LEVELING"

        // Verify MAX_ENTRIES cap
        for (i in 1..20) {
            reloaded.record("query-$i", emptyList(), emptyList(), nowMs = 100L + i)
        }
        reloaded.entries.value.size shouldBe SearchHistoryStore.MAX_ENTRIES
        reloaded.entries.value.first().query shouldBe "query-20"

        reloaded.remove(reloaded.entries.value.first())
        reloaded.entries.value.size shouldBe SearchHistoryStore.MAX_ENTRIES - 1
        reloaded.clear()
        reloaded.entries.value.size shouldBe 0
    }

    @Test
    fun `cross-language partial synonym queries recommend matching canonical tags`() {
        val enOnlyBindings = SourceTagIndexer.extractBindings(
            FilterList(
                TestGroup(
                    "Genres",
                    listOf(TestTriState("Action"), TestTriState("Sci-Fi"), TestTriState("Adventure")),
                ),
            ),
        )
        val catalog = SourceTagIndexer.buildCatalog(
            sourceBindings = mapOf(1L to enOnlyBindings),
            libraryGenreCounts = emptyMap(),
        )

        val fiksiMatches = SourceTagIndexer.recommendTags(catalog, query = "fiksi", selectedTagIds = emptySet())
        fiksiMatches.map { it.id } shouldContainExactly listOf("sci-fi")

        val aksiMatches = SourceTagIndexer.recommendTags(catalog, query = "aksi", selectedTagIds = emptySet())
        aksiMatches.map { it.id } shouldContainExactly listOf("action")
    }

    @Test
    fun `excludes Content Rating group while indexing Search Genres group`() {
        val filters = FilterList(
            TestGroup("Content Rating", listOf(TestCheckBox("Safe"), TestCheckBox("Suggestive"))),
            TestGroup("Search Genres", listOf(TestCheckBox("Isekai"), TestCheckBox("Murim"))),
        )
        val bindings = SourceTagIndexer.extractBindings(filters)
        bindings.map { it.canonicalId } shouldContainExactly listOf("isekai", "murim")
    }
}
