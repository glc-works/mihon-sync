package eu.kanade.tachiyomi.ui.browse.migration.manga

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.SmallExtendedFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.material3.animateFloatingActionButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.assistedMetroViewModel
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarActions
import eu.kanade.presentation.manga.components.BaseMangaListItem
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.flow.collectLatest
import mihon.core.navigation.LocalNavigator
import mihon.core.navigation.MangaRoute
import mihon.core.navigation.MigrationConfigRoute
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.ArrowForward
import mihon.icons.materialsymbols.rounded.Deselect
import mihon.icons.materialsymbols.rounded.FlipToBack
import mihon.icons.materialsymbols.rounded.SelectAll
import tachiyomi.domain.manga.model.Manga
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.FastScrollLazyColumn
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.LoadingScreen
import tachiyomi.presentation.core.util.selectedBackground
import tachiyomi.presentation.core.util.shouldExpandFAB
import mihon.i18n.fork.R as ForkR

@Composable
fun MigrateMangaScreen(sourceId: Long) {
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val viewModel =
        assistedMetroViewModel<MigrateMangaViewModel, MigrateMangaViewModel.Factory> { create(sourceId = sourceId) }

    val state by viewModel.state.collectAsStateWithLifecycle()

    if (state.isLoading) {
        LoadingScreen()
        return
    }

    BackHandler(enabled = state.selectionMode) {
        viewModel.clearSelection()
    }

    val lazyListState = rememberLazyListState()

    Scaffold(
        topBar = { scrollBehavior ->
            AppBar(
                title = state.source!!.name,
                subtitle = if (state.selectionMode) {
                    androidx.compose.ui.res.stringResource(
                        ForkR.string.migration_selected_count,
                        state.selection.size,
                        state.titles.size,
                    )
                } else {
                    null
                },
                navigateUp = {
                    if (state.selectionMode) {
                        viewModel.clearSelection()
                    } else {
                        navigator.pop()
                    }
                },
                actions = {
                    if (state.titles.isNotEmpty()) {
                        val actions = buildList {
                            add(
                                AppBar.Action(
                                    title = androidx.compose.ui.res.stringResource(ForkR.string.migration_select_all),
                                    icon = MaterialSymbols.Rounded.SelectAll,
                                    onClick = viewModel::selectAll,
                                ),
                            )
                            if (state.selectionMode) {
                                add(
                                    AppBar.Action(
                                        title = androidx.compose.ui.res.stringResource(
                                            ForkR.string.migration_invert_selection,
                                        ),
                                        icon = MaterialSymbols.Rounded.FlipToBack,
                                        onClick = viewModel::invertSelection,
                                    ),
                                )
                                add(
                                    AppBar.Action(
                                        title = androidx.compose.ui.res.stringResource(
                                            ForkR.string.migration_clear_selection,
                                        ),
                                        icon = MaterialSymbols.Rounded.Deselect,
                                        onClick = viewModel::clearSelection,
                                    ),
                                )
                            }
                        }
                        AppBarActions(actions)
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        floatingActionButton = {
            SmallExtendedFloatingActionButton(
                text = {
                    Text(
                        text = androidx.compose.ui.res.stringResource(
                            ForkR.string.migration_continue_count,
                            state.selection.size,
                        ),
                    )
                },
                icon = {
                    Icon(imageVector = MaterialSymbols.AutoMirroredRounded.ArrowForward, contentDescription = null)
                },
                onClick = {
                    val selection = state.selection
                    viewModel.clearSelection()
                    navigator.push(MigrationConfigRoute(selection.toList()))
                },
                expanded = lazyListState.shouldExpandFAB(),
                modifier = Modifier.animateFloatingActionButton(
                    visible = state.selectionMode,
                    alignment = Alignment.BottomEnd,
                ),
            )
        },
    ) { contentPadding ->
        if (state.isEmpty) {
            EmptyScreen(
                stringRes = MR.strings.empty_screen,
                modifier = Modifier.padding(contentPadding),
            )
            return@Scaffold
        }

        MigrateMangaContent(
            lazyListState = lazyListState,
            contentPadding = contentPadding,
            state = state,
            onClickItem = viewModel::toggleSelection,
            onClickCover = { navigator.push(MangaRoute(it.id)) },
        )
    }

    LaunchedEffect(Unit) {
        viewModel.events.collectLatest { event ->
            when (event) {
                MigrationMangaEvent.FailedFetchingFavorites -> {
                    context.toast(MR.strings.internal_error)
                }
            }
        }
    }
}

@Composable
private fun MigrateMangaContent(
    lazyListState: LazyListState,
    contentPadding: PaddingValues,
    state: MigrateMangaViewModel.State,
    onClickItem: (Manga) -> Unit,
    onClickCover: (Manga) -> Unit,
) {
    FastScrollLazyColumn(
        state = lazyListState,
        contentPadding = contentPadding,
    ) {
        items(state.titles, key = { it.id }) { manga ->
            MigrateMangaItem(
                manga = manga,
                isSelected = manga.id in state.selection,
                onClickItem = onClickItem,
                onClickCover = onClickCover,
            )
        }
    }
}

@Composable
private fun MigrateMangaItem(
    manga: Manga,
    isSelected: Boolean,
    onClickItem: (Manga) -> Unit,
    onClickCover: (Manga) -> Unit,
    modifier: Modifier = Modifier,
) {
    BaseMangaListItem(
        modifier = modifier.selectedBackground(isSelected),
        manga = manga,
        onClickItem = { onClickItem(manga) },
        onClickCover = { onClickCover(manga) },
        actions = {
            Checkbox(
                checked = isSelected,
                onCheckedChange = { onClickItem(manga) },
            )
        },
    )
}
