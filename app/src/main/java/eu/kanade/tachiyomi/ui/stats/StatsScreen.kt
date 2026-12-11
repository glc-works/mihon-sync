package eu.kanade.tachiyomi.ui.stats

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.navigation3.runtime.result.LocalResultEventBus
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.more.stats.StatsScreenContent
import eu.kanade.presentation.more.stats.StatsScreenState
import eu.kanade.tachiyomi.ui.home.TabEvent
import mihon.core.navigation.GlobalSearchRoute
import mihon.core.navigation.LocalNavigator
import mihon.feature.common.StatsOverviewSkeleton
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource

@Composable
fun StatsScreen() {
    val navigator = LocalNavigator.current
    val resultEventBus = LocalResultEventBus.current

    val viewModel = metroViewModel<StatsViewModel>()
    val state by viewModel.state.collectAsState()

    Scaffold(
        topBar = { scrollBehavior ->
            AppBar(
                title = stringResource(MR.strings.label_stats),
                navigateUp = navigator::pop,
                scrollBehavior = scrollBehavior,
            )
        },
    ) { paddingValues ->
        if (state is StatsScreenState.Loading) {
            StatsOverviewSkeleton(contentPadding = paddingValues)
            return@Scaffold
        }

        val successState = state as StatsScreenState.Success
        StatsScreenContent(
            state = successState,
            paddingValues = paddingValues,
            onOpenForYou = { genreFilter ->
                resultEventBus.sendResult<TabEvent>(
                    TabEvent.Browse(toForYou = true, forYouGenreFilter = genreFilter),
                )
                navigator.pop()
            },
            onGenreClick = { genre ->
                if (!successState.isNsfwVault && genre.aniListGenre != null) {
                    resultEventBus.sendResult<TabEvent>(
                        TabEvent.Browse(toForYou = true, forYouGenreFilter = genre.aniListGenre),
                    )
                    navigator.pop()
                } else {
                    navigator.push(GlobalSearchRoute(searchQuery = genre.displayName, searchAllSources = true))
                }
            },
        )
    }
}
