package mihon.sync.engine

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import logcat.LogPriority
import mihon.core.metro.AppCoroutineScope
import mihon.sync.auth.GlcMailboxOption
import mihon.sync.auth.GlcOidcAuthClient
import mihon.sync.auth.GlcPairingResult
import mihon.sync.config.SyncCredentialStore
import mihon.sync.config.SyncPreferences
import mihon.sync.db.SyncStateDatabase
import mihon.sync.model.SyncBackendType
import mihon.sync.model.SyncStatus
import mihon.sync.remote.SyncStorageFactory
import tachiyomi.core.common.util.system.logcat
import java.util.concurrent.TimeUnit

data class PendingMailboxSelection(
    val accessToken: String,
    val refreshToken: String?,
    val mailboxes: List<GlcMailboxOption>,
)

/**
 * Coordinates automatic debounced pushes after local edits, foreground pulls, periodic WorkManager sync,
 * OIDC pairing callbacks, and live [SyncStatus] updates for the UI.
 */
@Inject
@SingleIn(AppScope::class)
class SyncCoordinator(
    private val context: Context,
    private val preferences: SyncPreferences,
    private val credentialStore: SyncCredentialStore,
    private val syncDb: SyncStateDatabase,
    private val engine: SyncEngine,
    private val eventRecorder: SyncEventRecorder,
    private val storageFactory: SyncStorageFactory,
    private val glcAuthClient: GlcOidcAuthClient,
    @AppCoroutineScope private val scope: CoroutineScope,
) {
    private val _status = MutableStateFlow(readBaseStatus())
    val status: StateFlow<SyncStatus> = _status.asStateFlow()

    private val _pendingMailboxSelection = MutableStateFlow<PendingMailboxSelection?>(null)
    val pendingMailboxSelection: StateFlow<PendingMailboxSelection?> = _pendingMailboxSelection.asStateFlow()

    private var started = false
    private var scheduledPushJob: Job? = null
    private var lastForegroundPullMs = 0L
    private val syncInProgress = java.util.concurrent.atomic.AtomicBoolean(false)

    fun start() {
        if (started) return
        started = true
        scope.launch {
            refreshStatus()
            updatePeriodicSchedule()
            eventRecorder.outboxChanged.collect {
                refreshStatus()
                if (preferences.backendType.get() != SyncBackendType.NONE && preferences.autoSyncEnabled.get()) {
                    scheduleDebouncedSync()
                }
            }
        }
    }

    fun onAppForeground() {
        if (preferences.backendType.get() == SyncBackendType.NONE || !preferences.autoSyncEnabled.get()) return
        val now = System.currentTimeMillis()
        if (now - lastForegroundPullMs < FOREGROUND_PULL_THROTTLE_MS) return
        lastForegroundPullMs = now
        scope.launch { syncNow() }
    }

    fun onAppBackground() {
        if (preferences.backendType.get() == SyncBackendType.NONE) return
        scope.launch {
            runCatching {
                eventRecorder.flushPending()
                if (preferences.autoSyncEnabled.get() && syncDb.getPendingOutboxCount() > 0) {
                    syncNow()
                }
            }.onFailure { e ->
                logcat(LogPriority.WARN, e) { "Background sync flush failed" }
            }
        }
    }

    fun onBackupRestored() {
        if (preferences.backendType.get() == SyncBackendType.NONE) return
        scope.launch {
            runCatching { engine.reseedLocalState() }
                .onFailure { e -> logcat(LogPriority.WARN, e) { "Failed to reseed sync state after backup restore" } }
            refreshStatus()
            syncNow()
        }
    }

    fun scheduleDebouncedSync() {
        scheduledPushJob?.cancel()
        scheduledPushJob = scope.launch {
            delay(PUSH_DEBOUNCE_MS)
            syncNow()
        }
    }

    suspend fun syncNow(): Result<SyncCycleResult> = withContext(Dispatchers.IO) {
        if (preferences.backendType.get() == SyncBackendType.NONE) {
            return@withContext Result.failure(IllegalStateException("Sync is not configured"))
        }
        if (!syncInProgress.compareAndSet(false, true)) {
            return@withContext Result.success(SyncCycleResult(pushedOps = 0, pulledOps = 0, compacted = false))
        }
        try {
            _status.update {
                it.copy(
                    isSyncing = true,
                    progressMessage = "Starting sync…",
                    lastError = null,
                )
            }
            val result = runCatching {
                engine.syncNow(
                    onProgress = { msg ->
                        _status.update { current ->
                            if (current.isSyncing) current.copy(progressMessage = msg) else current
                        }
                    },
                )
            }
            result.onFailure { e ->
                logcat(LogPriority.WARN, e) { "Sync cycle failed" }
            }
            val pendingCount = runCatching { syncDb.getPendingOutboxCount() }.getOrDefault(0)
            val errorText = result.exceptionOrNull()?.let { e ->
                e.message?.takeIf { it.isNotBlank() }
                    ?: e::class.simpleName?.let { "$it (no details)" }
                    ?: "Sync failed"
            }
            val resultSummary = result.getOrNull()?.let { cycle ->
                if (cycle.pushedOps == 0 && cycle.pulledOps == 0) {
                    "Up to date (0 uploaded, 0 downloaded)"
                } else {
                    "Synced: uploaded ${cycle.pushedOps}, downloaded ${cycle.pulledOps}"
                }
            }
            _status.update {
                readBaseStatus().copy(
                    isSyncing = false,
                    progressMessage = null,
                    lastResultSummary = resultSummary,
                    pendingOutboxCount = pendingCount,
                    lastError = errorText,
                )
            }
            result
        } finally {
            syncInProgress.set(false)
        }
    }

    fun beginGlcOidcSignIn(): Result<String> = glcAuthClient.beginAuthorization()

    suspend fun completeGlcOidcCallback(
        code: String?,
        state: String?,
        error: String?,
        appVersion: String,
    ): GlcPairingResult = withContext(Dispatchers.IO) {
        val result = runCatching {
            glcAuthClient.handleCallback(code, state, error, appVersion)
        }.getOrElse { e ->
            logcat(LogPriority.ERROR, e) { "Unexpected failure completing GLC OIDC callback" }
            GlcPairingResult.Error(e.message ?: "Unexpected login error")
        }
        when (result) {
            is GlcPairingResult.Connected -> {
                _pendingMailboxSelection.value = null
                refreshStatus()
                updatePeriodicSchedule()
                scope.launch { syncNow() }
            }
            is GlcPairingResult.SelectMailbox -> {
                _pendingMailboxSelection.value = PendingMailboxSelection(
                    accessToken = result.accessToken,
                    refreshToken = result.refreshToken,
                    mailboxes = result.mailboxes,
                )
            }
            is GlcPairingResult.Error -> {
                _status.update { it.copy(lastError = result.message) }
            }
        }
        result
    }

    suspend fun completeMailboxSelection(mailboxAddress: String, appVersion: String): GlcPairingResult =
        withContext(Dispatchers.IO) {
            val pending = _pendingMailboxSelection.value
                ?: return@withContext GlcPairingResult.Error("No pending mailbox selection")
            val result = runCatching {
                glcAuthClient.pairDriveDevice(
                    accessToken = pending.accessToken,
                    refreshToken = pending.refreshToken,
                    mailbox = mailboxAddress,
                    appVersion = appVersion,
                )
            }.getOrElse { e ->
                logcat(LogPriority.ERROR, e) { "Unexpected failure pairing GLC Drive mailbox" }
                GlcPairingResult.Error(e.message ?: "Unexpected pairing error")
            }
            if (result is GlcPairingResult.Connected) {
                _pendingMailboxSelection.value = null
                refreshStatus()
                updatePeriodicSchedule()
                scope.launch { syncNow() }
            } else if (result is GlcPairingResult.Error) {
                _status.update { it.copy(lastError = result.message) }
            }
            result
        }

    fun dismissMailboxSelection() {
        _pendingMailboxSelection.value = null
    }

    suspend fun configureCustomWebDav(
        url: String,
        username: String,
        password: String,
        prefix: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            preferences.webdavUrl.set(url.trim())
            preferences.webdavUsername.set(username.trim())
            preferences.remotePrefix.set(prefix.trim().ifEmpty { SyncPreferences.DEFAULT_PREFIX })
            preferences.accountLabel.set(username.trim())
            preferences.backendType.set(SyncBackendType.CUSTOM_WEBDAV)
            credentialStore.putSecret(SyncCredentialStore.KEY_WEBDAV_PASSWORD, password)

            val storage = storageFactory.currentStorage()
                ?: throw IllegalArgumentException("WebDAV configuration is incomplete")
            storage.testConnection().getOrThrow()
            refreshStatus()
            updatePeriodicSchedule()
            scope.launch { syncNow() }
            Unit
        }.onFailure { e ->
            preferences.backendType.set(SyncBackendType.NONE)
            credentialStore.remove(SyncCredentialStore.KEY_WEBDAV_PASSWORD)
            _status.update { readBaseStatus().copy(lastError = e.message) }
        }
    }

    suspend fun configureCustomS3(
        endpoint: String,
        bucket: String,
        region: String,
        accessKeyId: String,
        secretAccessKey: String,
        prefix: String,
        pathStyle: Boolean,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            preferences.s3Endpoint.set(endpoint.trim())
            preferences.s3Bucket.set(bucket.trim())
            preferences.s3Region.set(region.trim().ifEmpty { "auto" })
            preferences.s3AccessKeyId.set(accessKeyId.trim())
            preferences.s3PathStyle.set(pathStyle)
            preferences.remotePrefix.set(prefix.trim().ifEmpty { SyncPreferences.DEFAULT_PREFIX })
            preferences.accountLabel.set("$bucket (${region.trim().ifEmpty { "auto" }})")
            preferences.backendType.set(SyncBackendType.CUSTOM_S3)
            credentialStore.putSecret(SyncCredentialStore.KEY_S3_SECRET_KEY, secretAccessKey)

            val storage = storageFactory.currentStorage()
                ?: throw IllegalArgumentException("S3 configuration is incomplete")
            storage.testConnection().getOrThrow()
            refreshStatus()
            updatePeriodicSchedule()
            scope.launch { syncNow() }
            Unit
        }.onFailure { e ->
            preferences.backendType.set(SyncBackendType.NONE)
            credentialStore.remove(SyncCredentialStore.KEY_S3_SECRET_KEY)
            _status.update { readBaseStatus().copy(lastError = e.message) }
        }
    }

    suspend fun disconnect() = withContext(Dispatchers.IO) {
        scheduledPushJob?.cancel()
        if (preferences.backendType.get() == SyncBackendType.GLC_DRIVE) {
            glcAuthClient.revokeCurrentDevice()
        }
        preferences.backendType.set(SyncBackendType.NONE)
        preferences.accountLabel.set("")
        preferences.lastSyncAtMs.set(0L)
        preferences.glcSub.set("")
        credentialStore.clearAll()
        runCatching { syncDb.clearAllState() }
            .onFailure { e -> logcat(LogPriority.WARN, e) { "Failed to clear sync state DB on disconnect" } }
        updatePeriodicSchedule()
        _status.value = readBaseStatus()
    }

    fun updatePeriodicSchedule() {
        runCatching {
            val workManager = WorkManager.getInstance(context)
            if (preferences.backendType.get() != SyncBackendType.NONE && preferences.autoSyncEnabled.get()) {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
                val request = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
                    .setConstraints(constraints)
                    .build()
                workManager.enqueueUniquePeriodicWork(
                    SyncWorker.WORK_NAME,
                    ExistingPeriodicWorkPolicy.UPDATE,
                    request,
                )
            } else {
                workManager.cancelUniqueWork(SyncWorker.WORK_NAME)
            }
        }.onFailure { e ->
            logcat(LogPriority.WARN, e) { "Failed to update periodic sync WorkManager schedule" }
        }
    }

    suspend fun refreshStatus() = withContext(Dispatchers.IO) {
        val pending = runCatching { syncDb.getPendingOutboxCount() }.getOrDefault(0)
        _status.update { current ->
            readBaseStatus().copy(
                isSyncing = current.isSyncing,
                progressMessage = current.progressMessage,
                lastResultSummary = current.lastResultSummary,
                pendingOutboxCount = pending,
                lastError = current.lastError,
            )
        }
    }

    private fun readBaseStatus(): SyncStatus = SyncStatus(
        backend = preferences.backendType.get(),
        accountLabel = preferences.accountLabel.get(),
        lastSyncAtMs = preferences.lastSyncAtMs.get(),
    )

    companion object {
        private const val PUSH_DEBOUNCE_MS = 3_000L
        private const val FOREGROUND_PULL_THROTTLE_MS = 30_000L
    }
}
