package eu.kanade.tachiyomi.ui.browse.source.globalsearch

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class GlobalSearchSourceFilterTest {

    @Test
    fun `uses All sources when searchAllSources is true even if pinned sources exist`() {
        GlobalSearchViewModel.resolveInitialSourceFilter(
            extensionFilter = null,
            searchAllSources = true,
            hasPinnedSources = true,
        ) shouldBe SourceFilter.All
    }

    @Test
    fun `falls back to All sources when user has no pinned sources`() {
        GlobalSearchViewModel.resolveInitialSourceFilter(
            extensionFilter = null,
            searchAllSources = false,
            hasPinnedSources = false,
        ) shouldBe SourceFilter.All
    }

    @Test
    fun `uses All sources when extensionFilter is specified`() {
        GlobalSearchViewModel.resolveInitialSourceFilter(
            extensionFilter = "eu.kanade.tachiyomi.extension.en.asurascans",
            searchAllSources = false,
            hasPinnedSources = true,
        ) shouldBe SourceFilter.All
    }

    @Test
    fun `keeps PinnedOnly when opening default global search with pinned sources configured`() {
        GlobalSearchViewModel.resolveInitialSourceFilter(
            extensionFilter = null,
            searchAllSources = false,
            hasPinnedSources = true,
        ) shouldBe SourceFilter.PinnedOnly
    }
}
