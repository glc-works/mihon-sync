package eu.kanade.tachiyomi.ui.browse

import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.result.ResultEffect
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.presentation.components.TabbedScreen
import eu.kanade.tachiyomi.ui.browse.extension.ExtensionsViewModel
import eu.kanade.tachiyomi.ui.browse.migration.sources.migrateSourceTab
import eu.kanade.tachiyomi.ui.browse.source.SourcesTabSegment
import eu.kanade.tachiyomi.ui.browse.source.unifiedSourcesTab
import eu.kanade.tachiyomi.ui.home.TopLevelRoute
import eu.kanade.tachiyomi.ui.main.MainActivity
import mihon.core.navigation.GlobalSearchRoute
import mihon.core.navigation.LocalNavigator
import mihon.feature.discovery.ForYouViewModel
import mihon.feature.discovery.forYouTab
import tachiyomi.i18n.MR

@Composable
fun BrowseTab() {
    val context = LocalContext.current
    val navigator = LocalNavigator.current

    // Hoisted for unified Sources -> Install & Updates segment's search bar
    val extensionsViewModel = metroViewModel<ExtensionsViewModel>()
    val extensionsSearchQuery by extensionsViewModel.searchQuery.collectAsStateWithLifecycle()
    val forYouViewModel = metroViewModel<ForYouViewModel>()
    var sourcesSegment by rememberSaveable { mutableStateOf(SourcesTabSegment.ACTIVE) }

    val tabs = listOf(
        unifiedSourcesTab(
            extensionsViewModel = extensionsViewModel,
            activeSegment = sourcesSegment,
            onSelectSegment = { next ->
                if (next != SourcesTabSegment.EXTENSIONS && extensionsSearchQuery != null) {
                    extensionsViewModel.search(null)
                }
                sourcesSegment = next
            },
        ),
        forYouTab(forYouViewModel),
        migrateSourceTab(),
    )

    val state = rememberPagerState { tabs.size }

    TabbedScreen(
        titleRes = MR.strings.browse,
        tabs = tabs,
        state = state,
        searchQuery = extensionsSearchQuery,
        onChangeSearchQuery = extensionsViewModel::search,
    )

    LaunchedEffect(Unit) {
        (context as? MainActivity)?.ready = true
    }

    ResultEffect<BrowseShowExtensionsEvent> {
        sourcesSegment = SourcesTabSegment.EXTENSIONS
        state.scrollToPage(0)
    }

    ResultEffect<BrowseShowForYouEvent> { event ->
        if (event.genreFilter != null) {
            forYouViewModel.selectGenre(event.genreFilter)
        }
        state.scrollToPage(1)
    }

    ResultEffect<Unit>(resultKey = TopLevelRoute.Browse.reselectEventKey) {
        navigator.push(GlobalSearchRoute())
    }
}

data object BrowseShowExtensionsEvent

data class BrowseShowForYouEvent(val genreFilter: String? = null)
