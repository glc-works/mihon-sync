package eu.kanade.presentation.library.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.manga.components.MangaCover
import mihon.feature.common.MihonHapticKind
import mihon.feature.common.rememberMihonHaptics
import mihon.feature.library.ActiveLibraryFilterChip
import mihon.feature.library.LibraryFilterKey
import mihon.feature.library.LibraryFlowInsights
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.roundedfilled.PlayArrow
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import androidx.compose.ui.res.stringResource as androidStringResource
import mihon.i18n.fork.R as ForkR
import tachiyomi.domain.manga.model.MangaCover as MangaCoverModel

@Composable
internal fun LibraryActiveFilterBar(
    chips: List<ActiveLibraryFilterChip>,
    onRemoveFilter: (ActiveLibraryFilterChip) -> Unit,
    onClearAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberMihonHaptics()
    AnimatedVisibility(visible = chips.isNotEmpty()) {
        LazyRow(
            modifier = modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items(
                items = chips,
                key = { "${it.key.name}_${it.trackerId ?: 0}" },
            ) { chip ->
                val baseLabel = filterChipLabel(chip)
                val label = if (chip.isExcluded) {
                    androidStringResource(ForkR.string.library_filter_chip_exclude, baseLabel)
                } else {
                    baseLabel
                }
                InputChip(
                    selected = true,
                    onClick = {
                        haptics(MihonHapticKind.CHIP_TOGGLE)
                        onRemoveFilter(chip)
                    },
                    label = {
                        Text(
                            text = label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    trailingIcon = {
                        Icon(
                            imageVector = MaterialSymbols.Rounded.Close,
                            contentDescription = androidStringResource(ForkR.string.library_filter_remove_cd, label),
                            modifier = Modifier.size(16.dp),
                        )
                    },
                )
            }
            if (chips.size >= 2) {
                item(key = "library_filter_clear_all") {
                    AssistChip(
                        onClick = {
                            haptics(MihonHapticKind.CHIP_TOGGLE)
                            onClearAll()
                        },
                        label = {
                            Text(text = androidStringResource(ForkR.string.library_filter_clear_all))
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun filterChipLabel(chip: ActiveLibraryFilterChip): String {
    return when (chip.key) {
        LibraryFilterKey.DOWNLOADED -> stringResource(MR.strings.label_downloaded)
        LibraryFilterKey.UNREAD -> stringResource(MR.strings.action_filter_unread)
        LibraryFilterKey.STARTED -> stringResource(MR.strings.label_started)
        LibraryFilterKey.BOOKMARKED -> stringResource(MR.strings.action_filter_bookmarked)
        LibraryFilterKey.COMPLETED -> stringResource(MR.strings.completed)
        LibraryFilterKey.INTERVAL_CUSTOM -> stringResource(MR.strings.action_filter_interval_custom)
        LibraryFilterKey.CLOUD_SYNC -> androidStringResource(ForkR.string.action_filter_cloud_sync)
        LibraryFilterKey.NSFW -> androidStringResource(ForkR.string.action_filter_nsfw)
        LibraryFilterKey.TRACKER -> chip.trackerName ?: stringResource(MR.strings.action_filter_tracked)
    }
}

@Composable
internal fun LibraryContinueReadingStrip(
    items: List<LibraryManga>,
    onClickManga: (Long) -> Unit,
    onContinueReading: (LibraryManga) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberMihonHaptics()
    if (items.isEmpty()) return

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = androidStringResource(ForkR.string.library_continue_reading_title),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(
                items = items,
                key = { "continue_${it.id}" },
            ) { item ->
                val progress = LibraryFlowInsights.computeCoverProgressFraction(item) ?: 0f
                Surface(
                    shape = mihon.feature.common.MsyncDesignTokens.CardShape,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    tonalElevation = mihon.feature.common.MsyncDesignTokens.CardTonalElevation,
                    modifier = Modifier
                        .width(236.dp)
                        .clip(mihon.feature.common.MsyncDesignTokens.CardShape)
                        .clickable { onClickManga(item.id) },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        MangaCover.Book(
                            data = MangaCoverModel(
                                mangaId = item.manga.id,
                                sourceId = item.manga.source,
                                isMangaFavorite = item.manga.favorite,
                                url = item.manga.thumbnailUrl,
                                lastModified = item.manga.coverLastModified,
                            ),
                            modifier = Modifier
                                .height(60.dp)
                                .clip(mihon.feature.common.MsyncDesignTokens.ThumbShape),
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = item.manga.title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = androidStringResource(
                                    ForkR.string.library_continue_reading_meta,
                                    item.readCount.toInt(),
                                    item.totalChapters.toInt(),
                                    item.unreadCount.toInt(),
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            LinearProgressIndicator(
                                progress = { progress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(3.dp)
                                    .clip(mihon.feature.common.MsyncDesignTokens.PillShape),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            IconButton(
                                onClick = {
                                    haptics(MihonHapticKind.ACTION_CONFIRM)
                                    onContinueReading(item)
                                },
                                modifier = Modifier.size(40.dp),
                            ) {
                                Icon(
                                    imageVector = MaterialSymbols.RoundedFilled.PlayArrow,
                                    contentDescription = stringResource(MR.strings.action_resume),
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
