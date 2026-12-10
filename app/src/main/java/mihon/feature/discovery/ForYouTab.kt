package mihon.feature.discovery

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.TabContent
import kotlinx.coroutines.launch
import mihon.core.navigation.GlobalSearchRoute
import mihon.core.navigation.LocalNavigator
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Refresh
import mihon.icons.materialsymbols.rounded.TravelExplore
import tachiyomi.i18n.MR
import mihon.i18n.fork.R as ForkR
import tachiyomi.presentation.core.i18n.stringResource as mokoStringResource

@Composable
fun forYouTab(viewModel: ForYouViewModel): TabContent {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by viewModel.state.collectAsStateWithLifecycle()

    return TabContent(
        titleRes = MR.strings.browse,
        title = stringResource(ForkR.string.for_you_tab_title),
        actions = listOf(
            AppBar.Action(
                title = stringResource(ForkR.string.for_you_refresh),
                icon = MaterialSymbols.Rounded.Refresh,
                onClick = viewModel::refresh,
            ),
            AppBar.Action(
                title = mokoStringResource(MR.strings.action_global_search),
                icon = MaterialSymbols.Rounded.TravelExplore,
                onClick = { navigator.push(GlobalSearchRoute()) },
            ),
        ),
        content = { contentPadding, snackbarHostState ->
            ForYouScreen(
                state = state,
                contentPadding = contentPadding,
                onSelectGenre = viewModel::selectGenre,
                onClickRecommendation = { rec ->
                    navigator.push(GlobalSearchRoute(searchQuery = rec.title, searchAllSources = true))
                },
                onDismissRecommendation = { rec ->
                    viewModel.dismiss(rec.id)
                    scope.launch {
                        val result = snackbarHostState.showSnackbar(
                            message = context.getString(ForkR.string.for_you_dismissed_snackbar, rec.title),
                            actionLabel = context.getString(ForkR.string.for_you_undo),
                            duration = SnackbarDuration.Short,
                        )
                        if (result == SnackbarResult.ActionPerformed) {
                            viewModel.undoDismiss(rec.id)
                        }
                    }
                },
                onResetDismissed = viewModel::resetDismissed,
                onRefresh = viewModel::refresh,
            )
        },
    )
}
