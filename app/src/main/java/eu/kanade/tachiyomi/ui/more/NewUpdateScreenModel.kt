package eu.kanade.tachiyomi.ui.more

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mikepenz.markdown.model.parseMarkdownFlow
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metrox.viewmodel.ManualViewModelAssistedFactory
import dev.zacsweers.metrox.viewmodel.ManualViewModelAssistedFactoryKey
import eu.kanade.domain.base.BasePreferences
import eu.kanade.tachiyomi.data.updater.AppUpdateDownloader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import com.mikepenz.markdown.model.State as MarkdownState

@AssistedInject
class NewUpdateScreenModel(
    @Assisted private val versionName: String,
    @Assisted changelogInfo: String,
    @Assisted private val downloadLink: String,
    private val downloader: AppUpdateDownloader,
    private val preferences: BasePreferences,
) : ViewModel() {

    /**
     * Parses cumulative release notes off the main thread and caches the parsed AST across
     * configuration changes so scroll position restores cleanly without re-parsing on the UI thread.
     */
    val releaseNotes: StateFlow<MarkdownState> = flow {
        emitAll(
            parseMarkdownFlow(
                content = changelogInfo.trimIndent(),
                flavour = GFMFlavourDescriptor(),
            ),
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = MarkdownState.Loading(),
        )

    val state: StateFlow<State> = downloader.state
        .map { dl -> dl.toUiState(changelogInfo) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = downloader.state.value.toUiState(changelogInfo),
        )

    @AssistedFactory
    @ManualViewModelAssistedFactoryKey
    @ContributesIntoMap(AppScope::class)
    interface Factory : ManualViewModelAssistedFactory {
        fun create(versionName: String, changelogInfo: String, downloadLink: String): NewUpdateScreenModel
    }

    fun startDownload() {
        downloader.startDownload(versionName = versionName, downloadLink = downloadLink)
    }

    fun skipUpdate(versionName: String) {
        downloader.cancel(downloadLink)
        preferences.skippedAppUpdate.set(versionName)
    }

    fun installUpdate() {
        downloader.launchInstaller()
    }

    private fun AppUpdateDownloader.DownloadState.toUiState(changelogInfo: String): State {
        if (this.downloadLink != this@NewUpdateScreenModel.downloadLink) {
            return State(changelogInfo = changelogInfo)
        }
        val mappedStage = when (stage) {
            AppUpdateDownloader.Stage.Idle -> Stage.Available
            AppUpdateDownloader.Stage.Downloading -> Stage.Downloading
            AppUpdateDownloader.Stage.Downloaded ->
                if (downloader.apkFile.exists()) Stage.Downloaded else Stage.Available
            AppUpdateDownloader.Stage.Failed -> Stage.Failed
        }
        return State(
            changelogInfo = changelogInfo,
            downloadProgress = progress,
            stage = mappedStage,
            errorMessage = errorMessage,
        )
    }

    @Immutable
    data class State(
        val changelogInfo: String,
        val downloadProgress: Int = 0,
        val stage: Stage = Stage.Available,
        val errorMessage: String? = null,
    )

    enum class Stage {
        Available,
        Downloading,
        Downloaded,
        Failed,
    }
}
