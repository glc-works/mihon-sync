package mihon.sync.config

import android.os.Build
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import mihon.sync.model.SyncBackendType
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getEnum
import java.util.UUID

@Inject
@SingleIn(AppScope::class)
class SyncPreferences(
    private val preferenceStore: PreferenceStore,
) {
    private val deviceIdPref = preferenceStore.getString("sync_device_id", "")

    fun deviceId(): String {
        val existing = deviceIdPref.get()
        if (existing.isNotBlank()) return existing
        val generated = UUID.randomUUID().toString()
        deviceIdPref.set(generated)
        return generated
    }

    val deviceName = preferenceStore.getString(
        "sync_device_name",
        "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "Android Device" },
    )

    val backendType = preferenceStore.getEnum("sync_backend_type", SyncBackendType.NONE)

    val autoSyncEnabled = preferenceStore.getBoolean("sync_auto_enabled", true)

    val autoSyncTrackersAfterCloudSync = preferenceStore.getBoolean("sync_auto_trackers_after_cloud", true)

    val remotePrefix = preferenceStore.getString("sync_remote_prefix", DEFAULT_PREFIX)

    val accountLabel = preferenceStore.getString("sync_account_label", "")

    val lastSyncAtMs = preferenceStore.getLong("sync_last_sync_at_ms", 0L)

    // GLC Account OIDC + Drive Bridge defaults
    val glcIssuerUrl = preferenceStore.getString("sync_glc_issuer_url", DEFAULT_GLC_ISSUER)
    val glcPanelUrl = preferenceStore.getString("sync_glc_panel_url", DEFAULT_GLC_PANEL_URL)
    val glcClientId = preferenceStore.getString("sync_glc_client_id", DEFAULT_GLC_CLIENT_ID)
    val glcSub = preferenceStore.getString("sync_glc_sub", "")

    // WebDAV settings (shared by GLC Drive and Custom WebDAV)
    val webdavUrl = preferenceStore.getString("sync_webdav_url", "")
    val webdavUsername = preferenceStore.getString("sync_webdav_username", "")

    // Custom S3-compatible settings
    val s3Endpoint = preferenceStore.getString("sync_s3_endpoint", "")
    val s3Bucket = preferenceStore.getString("sync_s3_bucket", "")
    val s3Region = preferenceStore.getString("sync_s3_region", "auto")
    val s3AccessKeyId = preferenceStore.getString("sync_s3_access_key_id", "")
    val s3PathStyle = preferenceStore.getBoolean("sync_s3_path_style", true)

    // Ephemeral OIDC PKCE state (cleared immediately on callback)
    val pendingOidcState = preferenceStore.getString("sync_oidc_pending_state", "")
    val pendingOidcVerifier = preferenceStore.getString("sync_oidc_pending_verifier", "")

    companion object {
        const val DEFAULT_PREFIX = "MihonSync"
        const val DEFAULT_GLC_ISSUER = "https://account.glcode.id"
        const val DEFAULT_GLC_PANEL_URL = "https://panel.glcode.id"
        const val DEFAULT_GLC_CLIENT_ID = "efd3f074-59f4-438c-baa0-c29c6ef71fcf"
    }
}
