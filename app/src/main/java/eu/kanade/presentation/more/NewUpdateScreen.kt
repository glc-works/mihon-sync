package eu.kanade.presentation.more

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.PreviewLightDark
import com.mikepenz.markdown.model.parseMarkdown
import eu.kanade.presentation.manga.components.markdownItems
import eu.kanade.presentation.theme.TachiyomiPreviewTheme
import eu.kanade.tachiyomi.ui.more.NewUpdateScreenModel
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.OpenInNew
import mihon.icons.materialsymbols.rounded.UpdateDisabled
import mihon.icons.materialsymbols.rounded.Verified
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.LazyInfoScreen
import com.mikepenz.markdown.model.State as MarkdownState

@Composable
fun NewUpdateScreen(
    versionName: String,
    releaseNotes: MarkdownState,
    stage: NewUpdateScreenModel.Stage,
    downloadProgress: () -> Int,
    onOpenInBrowser: () -> Unit,
    onAcceptUpdate: () -> Unit,
    onRejectUpdate: () -> Unit,
    onSkipUpdate: () -> Unit,
    errorMessage: String? = null,
    currentVersionName: String? = null,
) {
    var showSkipDialog by remember { mutableStateOf(false) }
    if (showSkipDialog) {
        val dismiss = { showSkipDialog = false }
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(text = stringResource(MR.strings.update_check_skip_title, versionName)) },
            text = { Text(text = stringResource(MR.strings.update_check_skip_message)) },
            dismissButton = {
                TextButton(onClick = dismiss) {
                    Text(text = stringResource(MR.strings.action_cancel))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        dismiss()
                        onSkipUpdate()
                    },
                ) {
                    Text(text = stringResource(MR.strings.action_ok))
                }
            },
        )
    }

    val subtitleText = remember(currentVersionName, versionName) {
        val installed = currentVersionName?.trim().orEmpty()
        if (installed.isNotEmpty() && !installed.equals(versionName.trim(), ignoreCase = true)) {
            "$installed → $versionName"
        } else {
            versionName
        }
    }

    // Keep the saved listState detached while markdown is still loading so a restored scroll offset
    // is not clamped to the placeholder loading item before the parsed blocks arrive.
    val listState = rememberLazyListState()
    val activeListState = if (releaseNotes is MarkdownState.Loading) {
        remember { LazyListState() }
    } else {
        listState
    }

    LazyInfoScreen(
        icon = MaterialSymbols.Rounded.Verified,
        headingText = stringResource(MR.strings.update_check_notification_update_available),
        subtitleText = subtitleText,
        acceptText = when (stage) {
            NewUpdateScreenModel.Stage.Available -> stringResource(MR.strings.update_check_confirm)
            NewUpdateScreenModel.Stage.Downloading -> stringResource(
                MR.strings.downloading_with_progress,
                downloadProgress(),
            )
            NewUpdateScreenModel.Stage.Downloaded -> stringResource(MR.strings.action_install)
            NewUpdateScreenModel.Stage.Failed -> stringResource(MR.strings.action_retry)
        },
        onAcceptClick = onAcceptUpdate,
        canAccept = stage != NewUpdateScreenModel.Stage.Downloading,
        rejectText = stringResource(MR.strings.action_not_now),
        onRejectClick = onRejectUpdate,
        rejectAction = {
            OutlinedButton(onClick = { showSkipDialog = true }) {
                Icon(
                    imageVector = MaterialSymbols.Rounded.UpdateDisabled,
                    contentDescription = stringResource(MR.strings.update_check_skip),
                )
            }
        },
        listState = activeListState,
    ) {
        releaseNotesItems(
            state = releaseNotes,
            errorMessage = errorMessage,
            onOpenInBrowser = onOpenInBrowser,
        )
    }
}

private fun LazyListScope.releaseNotesItems(
    state: MarkdownState,
    errorMessage: String?,
    onOpenInBrowser: () -> Unit,
) {
    item(key = "release_notes_top") {
        Spacer(modifier = Modifier.height(MaterialTheme.padding.large))
    }

    if (state is MarkdownState.Loading) {
        item(key = "release_notes_loading") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = MaterialTheme.padding.large),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
        }
        return
    }

    markdownItems(state = state)

    if (!errorMessage.isNullOrBlank()) {
        item(key = "release_notes_error") {
            Text(
                text = errorMessage,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = MaterialTheme.padding.medium),
            )
        }
    }

    item(key = "release_notes_open_in_browser") {
        TextButton(
            onClick = onOpenInBrowser,
            modifier = Modifier.padding(
                top = MaterialTheme.padding.small,
                bottom = MaterialTheme.padding.large,
            ),
        ) {
            Text(text = stringResource(MR.strings.update_check_open))
            Spacer(modifier = Modifier.width(MaterialTheme.padding.extraSmall))
            Icon(imageVector = MaterialSymbols.AutoMirroredRounded.OpenInNew, contentDescription = null)
        }
    }
}

@PreviewLightDark
@Composable
private fun NewUpdateScreenPreview() {
    TachiyomiPreviewTheme {
        val previewMarkdown = remember {
            parseMarkdown(
                content = """
                    ## Yay
                    Foobar

                    ### More info
                    - Hello
                    - World
                """.trimIndent(),
                flavour = GFMFlavourDescriptor(),
            )
        }
        NewUpdateScreen(
            versionName = "v0.99.9",
            releaseNotes = previewMarkdown,
            stage = NewUpdateScreenModel.Stage.Available,
            downloadProgress = { 0 },
            onOpenInBrowser = {},
            onAcceptUpdate = {},
            onRejectUpdate = {},
            onSkipUpdate = {},
        )
    }
}
