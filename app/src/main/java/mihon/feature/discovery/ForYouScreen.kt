package mihon.feature.discovery

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import mihon.feature.common.ForYouFeedSkeleton
import mihon.feature.manga.MangaRecommendation
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.Explore
import mihon.icons.materialsymbols.rounded.Refresh
import mihon.icons.materialsymbols.rounded.Security
import mihon.i18n.fork.R as ForkR

@Composable
fun ForYouScreen(
    state: ForYouUiState,
    contentPadding: PaddingValues,
    onSelectGenre: (String?) -> Unit,
    onClickRecommendation: (MangaRecommendation) -> Unit,
    onDismissRecommendation: (MangaRecommendation) -> Unit,
    onResetDismissed: () -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when {
        state.isVaultBlocked -> {
            VaultBlockedNotice(
                contentPadding = contentPadding,
                modifier = modifier,
            )
        }
        state.isLoading && !state.hasAnyContent -> {
            ForYouFeedSkeleton(
                contentPadding = contentPadding,
                modifier = modifier,
            )
        }
        state.hasError && !state.hasAnyContent -> {
            ErrorRetryNotice(
                contentPadding = contentPadding,
                onRetry = onRefresh,
                modifier = modifier,
            )
        }
        else -> {
            LazyColumn(
                modifier = modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    top = contentPadding.calculateTopPadding() + 8.dp,
                    bottom = contentPadding.calculateBottomPadding() + 24.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (state.isRefreshing) {
                    item(key = "refresh_progress") {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                        )
                    }
                }

                item(key = "taste_header") {
                    TasteFeedHeader(
                        personaTags = state.personaTags,
                        availableGenres = state.availableGenres,
                        selectedGenre = state.selectedGenre,
                        dismissedCount = state.dismissedCount,
                        onSelectGenre = onSelectGenre,
                        onResetDismissed = onResetDismissed,
                    )
                }

                if (!state.hasAnyContent) {
                    item(key = "empty_filtered") {
                        EmptyFilteredCard(
                            dismissedCount = state.dismissedCount,
                            hasActiveGenre = state.selectedGenre != null,
                            onClearGenre = { onSelectGenre(null) },
                            onResetDismissed = onResetDismissed,
                        )
                    }
                }

                if (state.topGenrePicks.isNotEmpty()) {
                    item(key = "shelf_top_picks") {
                        val shelfTitle = if (state.selectedGenre != null) {
                            stringResource(ForkR.string.for_you_section_genre_picks, state.selectedGenre)
                        } else {
                            stringResource(ForkR.string.for_you_section_top_picks)
                        }
                        RecommendationShelfRow(
                            title = shelfTitle,
                            items = state.topGenrePicks,
                            onClickItem = onClickRecommendation,
                            onDismissItem = onDismissRecommendation,
                        )
                    }
                }

                state.seedShelves.forEach { shelf ->
                    item(key = "shelf_seed_${shelf.seedTitle}") {
                        RecommendationShelfRow(
                            title = stringResource(ForkR.string.for_you_section_because_you_read, shelf.seedTitle),
                            items = shelf.items,
                            onClickItem = onClickRecommendation,
                            onDismissItem = onDismissRecommendation,
                        )
                    }
                }

                if (state.trendingPicks.isNotEmpty()) {
                    item(key = "shelf_trending") {
                        RecommendationShelfRow(
                            title = stringResource(ForkR.string.for_you_section_trending),
                            items = state.trendingPicks,
                            onClickItem = onClickRecommendation,
                            onDismissItem = onDismissRecommendation,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TasteFeedHeader(
    personaTags: List<String>,
    availableGenres: List<String>,
    selectedGenre: String?,
    dismissedCount: Int,
    onSelectGenre: (String?) -> Unit,
    onResetDismissed: () -> Unit,
) {
    val haptics = mihon.feature.common.rememberMihonHaptics()
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        mihon.feature.common.MsyncCard(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = mihon.feature.common.MsyncDesignTokens.ScreenHorizontalPadding),
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
            tonalElevation = 0.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = MaterialSymbols.Rounded.Explore,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = if (personaTags.isNotEmpty()) {
                            stringResource(ForkR.string.for_you_header_based_on, personaTags.joinToString(" · "))
                        } else {
                            stringResource(ForkR.string.for_you_header_cold_start)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Text(
                    text = stringResource(ForkR.string.for_you_tap_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (availableGenres.isNotEmpty() || dismissedCount > 0) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (availableGenres.isNotEmpty()) {
                    item(key = "chip_all") {
                        FilterChip(
                            selected = selectedGenre == null,
                            onClick = {
                                haptics(mihon.feature.common.MihonHapticKind.CHIP_TOGGLE)
                                onSelectGenre(null)
                            },
                            label = { Text(stringResource(ForkR.string.for_you_chip_all)) },
                        )
                    }
                    items(
                        items = availableGenres,
                        key = { "chip_$it" },
                    ) { genre ->
                        FilterChip(
                            selected = selectedGenre.equals(genre, ignoreCase = true),
                            onClick = {
                                haptics(mihon.feature.common.MihonHapticKind.CHIP_TOGGLE)
                                if (selectedGenre.equals(genre, ignoreCase = true)) {
                                    onSelectGenre(null)
                                } else {
                                    onSelectGenre(genre)
                                }
                            },
                            label = { Text(genre) },
                        )
                    }
                }
                if (dismissedCount > 0) {
                    item(key = "chip_reset_hidden") {
                        TextButton(onClick = onResetDismissed) {
                            Text(text = stringResource(ForkR.string.for_you_reset_hidden, dismissedCount))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RecommendationShelfRow(
    title: String,
    items: List<MangaRecommendation>,
    onClickItem: (MangaRecommendation) -> Unit,
    onDismissItem: (MangaRecommendation) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(
                items = items,
                key = { it.id },
            ) { rec ->
                ForYouRecommendationCard(
                    rec = rec,
                    onClick = { onClickItem(rec) },
                    onDismiss = { onDismissItem(rec) },
                )
            }
        }
    }
}

@Composable
private fun ForYouRecommendationCard(
    rec: MangaRecommendation,
    onClick: () -> Unit,
    onDismiss: () -> Unit,
) {
    var coverLoading by androidx.compose.runtime.remember(rec.coverUrl) {
        androidx.compose.runtime.mutableStateOf(!rec.coverUrl.isNullOrBlank())
    }
    Column(
        modifier = Modifier
            .width(120.dp)
            .clip(mihon.feature.common.MsyncDesignTokens.SubCardShape)
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .clip(mihon.feature.common.MsyncDesignTokens.SubCardShape),
        ) {
            if (coverLoading) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(mihon.feature.common.rememberShimmerBrush()),
                )
            }
            AsyncImage(
                model = rec.coverUrl,
                contentDescription = rec.title,
                contentScale = ContentScale.Crop,
                onSuccess = { coverLoading = false },
                onError = { coverLoading = false },
                modifier = Modifier.fillMaxSize(),
            )

            if (rec.meanScore != null && rec.meanScore > 0) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = Color.Black.copy(alpha = 0.72f),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp),
                ) {
                    Text(
                        text = "★ ${rec.meanScore}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                    )
                }
            }

            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f))
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = MaterialSymbols.Rounded.Close,
                    contentDescription = stringResource(ForkR.string.for_you_dismiss_cd),
                    tint = Color.White,
                    modifier = Modifier.size(14.dp),
                )
            }
        }

        Text(
            text = rec.title,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurface,
        )

        if (rec.genres.isNotEmpty()) {
            Text(
                text = rec.genres.take(2).joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun VaultBlockedNotice(
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(contentPadding)
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        mihon.feature.common.MsyncCard {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = MaterialSymbols.Rounded.Security,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(40.dp),
                )
                Text(
                    text = stringResource(ForkR.string.for_you_vault_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = stringResource(ForkR.string.for_you_vault_message),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun ErrorRetryNotice(
    contentPadding: PaddingValues,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(contentPadding)
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(ForkR.string.for_you_error_message),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Button(onClick = onRetry) {
                Icon(
                    imageVector = MaterialSymbols.Rounded.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(text = stringResource(ForkR.string.for_you_retry))
            }
        }
    }
}

@Composable
private fun EmptyFilteredCard(
    dismissedCount: Int,
    hasActiveGenre: Boolean,
    onClearGenre: () -> Unit,
    onResetDismissed: () -> Unit,
) {
    mihon.feature.common.MsyncCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = mihon.feature.common.MsyncDesignTokens.ScreenHorizontalPadding),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(ForkR.string.for_you_empty_filtered),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (hasActiveGenre) {
                    OutlinedButton(onClick = onClearGenre) {
                        Text(text = stringResource(ForkR.string.for_you_chip_all))
                    }
                }
                if (dismissedCount > 0) {
                    OutlinedButton(onClick = onResetDismissed) {
                        Text(text = stringResource(ForkR.string.for_you_reset_hidden, dismissedCount))
                    }
                }
            }
        }
    }
}
