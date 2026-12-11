package eu.kanade.presentation.manga.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import mihon.app.di.appGraph
import mihon.feature.migration.FallbackSourceResolver
import mihon.feature.social.CloudComment
import mihon.feature.social.CloudReview
import mihon.feature.social.CloudWorkSummary
import mihon.sync.model.CanonicalMetadataMapper
import tachiyomi.domain.manga.model.Manga
import tachiyomi.presentation.core.util.collectAsState
import androidx.compose.runtime.collectAsState as collectFlowAsState
import mihon.i18n.fork.R as ForkR

/**
 * Compact 1-tap banner shown on Manga Detail when the user has linked a fallback source binding.
 */
@Composable
fun MangaFallbackSourceBanner(
    mangaId: Long,
    onOpenFallback: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val profileState by context.appGraph.profileManager.state.collectFlowAsState()
    val activeProfileId = profileState.activeProfile.profileId
    val primaryFallback = remember(activeProfileId, mangaId) {
        val bindings = context.appGraph.fallbackSourceBindingStore.getBindings(activeProfileId, mangaId)
        FallbackSourceResolver.selectPrimaryFallback(bindings)
    } ?: return

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(ForkR.string.manga_fallback_sources_title, primaryFallback.sourceName),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { onOpenFallback(primaryFallback.title) }) {
                Text(text = stringResource(ForkR.string.manga_fallback_sources_action))
            }
        }
    }
}

/**
 * Opt-in Steam-style community section backed by `glc-works/msync-cloud`.
 * Renders nothing and makes zero network requests unless enabled in Cloud Sync settings,
 * and strictly blocks Private Vault (NSFW) profiles from resolving or publishing titles.
 */
@Composable
fun MangaCommunitySection(
    manga: Manga,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val enabled by context.appGraph.syncPreferences.communityCatalogEnabled.collectAsState()
    val profileState by context.appGraph.profileManager.state.collectFlowAsState()
    val isVaultProfile = profileState.activeProfile.isNsfwVault
    if (!enabled || isVaultProfile) return

    val client = remember { context.appGraph.msyncCloudClient }
    val scope = rememberCoroutineScope()
    var summary by remember(manga.id) { mutableStateOf<CloudWorkSummary?>(null) }
    var reviews by remember(manga.id) { mutableStateOf<List<CloudReview>>(emptyList()) }
    var comments by remember(manga.id) { mutableStateOf<List<CloudComment>>(emptyList()) }
    var revealedSpoilers by remember(manga.id) { mutableStateOf(emptySet<String>()) }
    var commentDraft by remember(manga.id) { mutableStateOf("") }
    var chapterInput by remember(manga.id) { mutableStateOf("") }
    var chapterFilter by remember(manga.id) { mutableStateOf("") }
    var markSpoiler by remember(manga.id) { mutableStateOf(false) }
    var selectedStars by remember(manga.id) { mutableIntStateOf(0) }
    var isSubmitting by remember { mutableStateOf(false) }

    LaunchedEffect(manga.id, manga.title, enabled) {
        val fingerprint = CanonicalMetadataMapper.buildFingerprint(manga) ?: return@LaunchedEffect
        val resolved = client.resolveWork(
            title = manga.title,
            author = manga.author,
            fingerprint = fingerprint,
        )
        summary = resolved
        selectedStars = resolved?.userRating ?: 0
        if (resolved != null) {
            reviews = client.fetchReviews(resolved.workId)
            comments = client.fetchComments(resolved.workId)
        }
    }

    LaunchedEffect(summary?.workId, chapterFilter) {
        val workId = summary?.workId ?: return@LaunchedEffect
        val filterCh = chapterFilter.trim().toDoubleOrNull()
        comments = client.fetchComments(workId, chapterNumber = filterCh)
    }

    val currentSummary = summary ?: return

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        HorizontalDivider()
        Text(
            text = stringResource(ForkR.string.community_section_title),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = if (currentSummary.ratingCount > 0) {
                    stringResource(
                        ForkR.string.community_ratings_summary,
                        currentSummary.averageRating,
                        currentSummary.ratingCount,
                    )
                } else {
                    stringResource(ForkR.string.community_no_ratings)
                },
                style = MaterialTheme.typography.bodyMedium,
            )

            if (client.hasAuthToken()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    for (star in 1..5) {
                        IconButton(
                            enabled = !isSubmitting,
                            modifier = Modifier.size(32.dp),
                            onClick = {
                                selectedStars = star
                                scope.launch {
                                    isSubmitting = true
                                    try {
                                        client.submitRating(currentSummary.workId, star)?.let { summary = it }
                                    } finally {
                                        isSubmitting = false
                                    }
                                }
                            },
                        ) {
                            Text(
                                text = if (star <= selectedStars) "★" else "☆",
                                style = MaterialTheme.typography.titleMedium,
                                color = if (star <= selectedStars) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                }
            }
        }

        if (reviews.isNotEmpty()) {
            Text(
                text = stringResource(ForkR.string.community_reviews_title),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            reviews.take(3).forEach { review ->
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "${review.authorHandle} · ${"★".repeat(review.stars.coerceIn(1, 5))}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = review.review,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }

        if (client.hasAuthToken()) {
            OutlinedTextField(
                value = commentDraft,
                onValueChange = { commentDraft = it },
                placeholder = { Text(stringResource(ForkR.string.community_comment_hint)) },
                maxLines = 3,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = chapterInput,
                    onValueChange = { next ->
                        if (next.length <= 8 && next.all { it.isDigit() || it == '.' }) {
                            chapterInput = next
                        }
                    },
                    placeholder = { Text(stringResource(ForkR.string.community_chapter_hint)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f),
                )
                FilterChip(
                    selected = markSpoiler,
                    onClick = { markSpoiler = !markSpoiler },
                    label = { Text(stringResource(ForkR.string.community_mark_spoiler)) },
                )
                TextButton(
                    enabled = !isSubmitting && commentDraft.isNotBlank(),
                    onClick = {
                        val draft = commentDraft
                        val spoiler = markSpoiler
                        val chapterNum = chapterInput.trim().toDoubleOrNull()
                        scope.launch {
                            isSubmitting = true
                            try {
                                val posted = client.postComment(
                                    workId = currentSummary.workId,
                                    body = draft,
                                    chapterNumber = chapterNum,
                                    isSpoiler = spoiler,
                                )
                                if (posted != null) {
                                    comments = listOf(posted) + comments
                                    commentDraft = ""
                                    chapterInput = ""
                                    markSpoiler = false
                                }
                            } finally {
                                isSubmitting = false
                            }
                        }
                    },
                ) {
                    Text(stringResource(ForkR.string.community_post_action))
                }
            }
        } else {
            Text(
                text = stringResource(ForkR.string.community_signin_required),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        OutlinedTextField(
            value = chapterFilter,
            onValueChange = { next ->
                if (next.length <= 8 && next.all { it.isDigit() || it == '.' }) {
                    chapterFilter = next
                }
            },
            placeholder = { Text(stringResource(ForkR.string.community_chapter_filter_hint)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth(),
        )

        comments.take(8).forEach { comment ->
            val hidden = comment.isSpoiler && comment.id !in revealedSpoilers
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = hidden) {
                        revealedSpoilers = revealedSpoilers + comment.id
                    },
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = buildString {
                            append(comment.authorHandle)
                            if (comment.chapterNumber != null) {
                                append(" · Ch. ")
                                append(comment.chapterNumber)
                            }
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = if (hidden) {
                            stringResource(ForkR.string.community_spoiler_reveal)
                        } else {
                            comment.body
                        },
                        style = MaterialTheme.typography.bodySmall,
                        fontStyle = if (hidden) FontStyle.Italic else FontStyle.Normal,
                    )
                }
            }
        }
    }
}
