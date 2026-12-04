package eu.kanade.tachiyomi.data.updater

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.extension.util.ExtensionInstaller
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.ProgressListener
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.network.newCachelessCallWithProgress
import eu.kanade.tachiyomi.util.storage.getUriCompat
import eu.kanade.tachiyomi.util.storage.saveTo
import eu.kanade.tachiyomi.util.system.cancelNotification
import eu.kanade.tachiyomi.util.system.notify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import logcat.LogPriority
import mihon.core.metro.AppCoroutineScope
import mihon.telemetry.TelemetryConfig
import tachiyomi.core.common.util.system.logcat
import java.io.File
import java.util.concurrent.TimeUnit
import mihon.i18n.fork.R as ForkR

/**
 * Downloads app update APKs in [AppCoroutineScope] so leaving the update screen does not cancel
 * the download, while posting progress and tap-to-install notifications.
 */
@Inject
@SingleIn(AppScope::class)
class AppUpdateDownloader(
    private val context: Context,
    private val network: NetworkHelper,
    @AppCoroutineScope private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(DownloadState())
    val state: StateFlow<DownloadState> = _state.asStateFlow()

    private var downloadJob: Job? = null

    val apkFile: File
        get() = File(context.externalCacheDir ?: context.cacheDir, "update.apk")

    private val partFile: File
        get() = File(context.externalCacheDir ?: context.cacheDir, "update.apk.part")

    fun startDownload(versionName: String, downloadLink: String) {
        val current = _state.value
        if (downloadJob?.isActive == true && current.downloadLink == downloadLink) return
        if (current.stage == Stage.Downloaded && current.downloadLink == downloadLink && apkFile.exists()) return

        downloadJob?.cancel()
        downloadJob = scope.launch {
            _state.value = DownloadState(
                downloadLink = downloadLink,
                versionName = versionName,
                progress = 0,
                stage = Stage.Downloading,
                errorMessage = null,
            )
            postProgressNotification(versionName, progress = 0, indeterminate = true)

            try {
                withContext(Dispatchers.IO) { downloadApk(versionName, downloadLink) }
                _state.update {
                    it.copy(
                        progress = 100,
                        stage = Stage.Downloaded,
                        errorMessage = null,
                    )
                }
                postReadyNotification(versionName)
            } catch (e: CancellationException) {
                partFile.delete()
                context.cancelNotification(Notifications.ID_APP_UPDATER)
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e) { "App update download failed" }
                TelemetryConfig.recordException(e)
                partFile.delete()
                val detail = e.message?.takeIf { it.isNotBlank() } ?: e::class.simpleName ?: "Download failed"
                _state.update {
                    it.copy(
                        stage = Stage.Failed,
                        errorMessage = detail,
                    )
                }
                postFailedNotification(detail)
            }
        }
    }

    fun cancel(downloadLink: String? = null) {
        if (downloadLink != null && _state.value.downloadLink != downloadLink) return
        downloadJob?.cancel()
        downloadJob = null
        partFile.delete()
        context.cancelNotification(Notifications.ID_APP_UPDATER)
        _state.value = DownloadState()
    }

    fun buildInstallIntent(): Intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(apkFile.getUriCompat(context), ExtensionInstaller.APK_MIME)
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION
    }

    fun launchInstaller(): Result<Unit> = runCatching {
        context.cancelNotification(Notifications.ID_APP_UPDATER)
        context.startActivity(buildInstallIntent())
    }.onFailure { e ->
        logcat(LogPriority.ERROR, e) { "Failed to launch APK installer" }
        TelemetryConfig.recordException(e)
        val detail = e.message?.takeIf { it.isNotBlank() } ?: e::class.simpleName ?: "Install failed"
        _state.update { it.copy(stage = Stage.Failed, errorMessage = detail) }
    }

    private suspend fun downloadApk(versionName: String, downloadLink: String) {
        val progressListener = object : ProgressListener {
            var savedProgress = -1
            var lastUiTick = 0L
            var lastNotifTick = 0L

            override fun update(bytesRead: Long, contentLength: Long, done: Boolean) {
                if (contentLength <= 0L) return
                val progress = (100 * (bytesRead.toFloat() / contentLength)).toInt().coerceIn(0, 100)
                val now = System.currentTimeMillis()
                if (progress > savedProgress && now - 200 > lastUiTick) {
                    savedProgress = progress
                    lastUiTick = now
                    _state.update { it.copy(progress = progress) }
                    if (now - 600 > lastNotifTick || progress == 100) {
                        lastNotifTick = now
                        postProgressNotification(versionName, progress = progress, indeterminate = false)
                    }
                }
            }
        }

        // NetworkHelper sets a 2-minute callTimeout which aborts ~36 MB APK downloads on slower mobile networks.
        val downloadClient = network.client.newBuilder()
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()

        val temp = partFile
        temp.delete()
        val response = downloadClient.newCachelessCallWithProgress(GET(downloadLink), progressListener).awaitSuccess()
        response.body.source().saveTo(temp)

        val target = apkFile
        target.delete()
        if (!temp.renameTo(target)) {
            temp.copyTo(target, overwrite = true)
            temp.delete()
        }
    }

    private fun postProgressNotification(versionName: String, progress: Int, indeterminate: Boolean) {
        context.notify(Notifications.ID_APP_UPDATER, Notifications.CHANNEL_COMMON) {
            setSmallIcon(android.R.drawable.stat_sys_download)
            setContentTitle(context.getString(ForkR.string.update_notif_downloading_title, versionName))
            setContentText(context.getString(ForkR.string.update_notif_downloading_text))
            setProgress(100, progress, indeterminate)
            setOngoing(true)
            setOnlyAlertOnce(true)
            setSilent(true)
        }
    }

    private fun postReadyNotification(versionName: String) {
        val installPendingIntent = runCatching {
            PendingIntent.getActivity(
                context,
                Notifications.ID_APP_UPDATER,
                buildInstallIntent(),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }.getOrNull()

        context.notify(Notifications.ID_APP_UPDATER, Notifications.CHANNEL_COMMON) {
            setSmallIcon(R.drawable.ic_mihon)
            setContentTitle(context.getString(ForkR.string.update_notif_ready_title, versionName))
            setContentText(context.getString(ForkR.string.update_notif_ready_text))
            setOngoing(false)
            setAutoCancel(true)
            if (installPendingIntent != null) {
                setContentIntent(installPendingIntent)
            }
        }
    }

    private fun postFailedNotification(reason: String) {
        context.notify(Notifications.ID_APP_UPDATER, Notifications.CHANNEL_COMMON) {
            setSmallIcon(R.drawable.ic_mihon)
            setContentTitle(context.getString(ForkR.string.update_notif_failed_title))
            setContentText(reason)
            setOngoing(false)
            setAutoCancel(true)
        }
    }

    data class DownloadState(
        val downloadLink: String? = null,
        val versionName: String? = null,
        val progress: Int = 0,
        val stage: Stage = Stage.Idle,
        val errorMessage: String? = null,
    )

    enum class Stage {
        Idle,
        Downloading,
        Downloaded,
        Failed,
    }
}
