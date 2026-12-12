package eu.kanade.tachiyomi.ui.browse.source.globalsearch

import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.SManga
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.maps.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.Preference
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `parseSourceIds parses valid numeric IDs and skips malformed entries`() {
        val parsed = SearchViewModel.parseSourceIds(setOf("101", "202", "not-a-number", ""))
        parsed shouldBe setOf(101L, 202L)
    }

    @Test
    fun `disabled sources are excluded and same-name sources with different IDs are both preserved`() =
        runBlocking<Unit> {
            val apkSource = fakeSource(id = 10L, name = "Asura Scans", lang = "en")
            val portableSource = fakeSource(id = 20L, name = "Asura Scans", lang = "en")
            val disabledSource = fakeSource(id = 30L, name = "Disabled", lang = "en")

            val vm = testViewModel(
                sources = listOf(portableSource, disabledSource, apkSource),
                pinnedIds = setOf("20"),
                disabledIds = setOf("30", "invalid-id"),
            )

            vm.getEnabledSources().map { it.id } shouldContainExactly listOf(20L, 10L)

            vm.updateSearchQuery("solo")
            vm.search()

            val finished = withTimeout(10.seconds) {
                vm.state.first { it.total == 2 && it.progress == 2 }
            }
            finished.items shouldHaveSize 2
            finished.items.keys.map { it.id } shouldContainExactly listOf(20L, 10L)
        }

    @Test
    fun `an Error thrown by a broken extension becomes an inline Error result instead of crashing`() =
        runBlocking<Unit> {
            val broken = fakeSource(id = 1L, name = "Broken Source", lang = "en") {
                throw NotImplementedError("broken extension")
            }
            val healthy = fakeSource(id = 2L, name = "Healthy Source", lang = "en")

            val vm = testViewModel(sources = listOf(broken, healthy))
            vm.updateSearchQuery("one piece")
            vm.search()

            val finished = withTimeout(10.seconds) {
                vm.state.first { it.total == 2 && it.progress == 2 }
            }
            val brokenResult = finished.items[broken].shouldBeInstanceOf<SearchItemResult.Error>()
            brokenResult.throwable.shouldBeInstanceOf<NotImplementedError>()
            finished.items[healthy].shouldBeInstanceOf<SearchItemResult.Success>()
        }

    @Test
    fun `results from a cancelled search never overwrite the newer search`() = runBlocking<Unit> {
        val firstGate = CompletableDeferred<Unit>()
        val firstStarted = CompletableDeferred<Unit>()
        val source = fakeSource(id = 99L, name = "Slow Source", lang = "en") { query ->
            if (query == "first") {
                firstStarted.complete(Unit)
                firstGate.await()
            }
            MangasPage(
                mangas = listOf(
                    SManga.create().apply {
                        url = "/$query"
                        title = "Result for $query"
                    },
                ),
                hasNextPage = false,
            )
        }

        val vm = testViewModel(sources = listOf(source))
        vm.updateSearchQuery("first")
        vm.search()
        withTimeout(5.seconds) { firstStarted.await() }

        vm.updateSearchQuery("second")
        vm.search()
        firstGate.complete(Unit)

        val finished = withTimeout(10.seconds) {
            vm.state.first {
                val res = it.items[source] as? SearchItemResult.Success
                res?.result?.firstOrNull()?.title == "Result for second"
            }
        }
        val titles = (finished.items[source] as SearchItemResult.Success).result.map { it.title }
        titles shouldContainExactly listOf("Result for second")
    }

    private fun testViewModel(
        sources: List<Source>,
        pinnedIds: Set<String> = emptySet(),
        disabledIds: Set<String> = emptySet(),
    ): SearchViewModel {
        val prefs = mockk<SourcePreferences> {
            every { enabledLanguages } returns fakePref(setOf("all", "en"))
            every { disabledSources } returns fakePref(disabledIds)
            every { pinnedSources } returns fakePref(pinnedIds)
            every { globalSearchFilterState } returns fakePref(false)
        }
        val sourceManager = mockk<SourceManager> {
            coEvery { getAll() } returns sources
        }
        val extensionManager = mockk<ExtensionManager>(relaxed = true)
        val networkToLocalManga = mockk<NetworkToLocalManga>()
        coEvery { networkToLocalManga(any<List<Manga>>()) } coAnswers { firstArg<List<Manga>>() }
        val getManga = mockk<GetManga>(relaxed = true)

        return object : SearchViewModel(
            initialState = State(sourceFilter = SourceFilter.All),
            sourcePreferences = prefs,
            sourceManager = sourceManager,
            extensionManager = extensionManager,
            networkToLocalManga = networkToLocalManga,
            getManga = getManga,
            preferences = prefs,
        ) {}
    }

    private fun <T> fakePref(value: T): Preference<T> = mockk {
        every { get() } returns value
        every { changes() } returns emptyFlow()
    }

    private fun fakeSource(
        id: Long,
        name: String,
        lang: String,
        onSearch: suspend (String) -> MangasPage = { query ->
            MangasPage(
                mangas = listOf(
                    SManga.create().apply {
                        url = "/$id/$query"
                        title = "$name $query"
                    },
                ),
                hasNextPage = false,
            )
        },
    ): Source = mockk {
        every { this@mockk.id } returns id
        every { this@mockk.name } returns name
        every { this@mockk.lang } returns lang
        every { getFilterList() } returns FilterList()
        coEvery { getSearchManga(any(), any(), any()) } coAnswers { onSearch(secondArg()) }
    }
}
