package eu.kanade.tachiyomi.data.updater

import android.os.Build
import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.await
import eu.kanade.tachiyomi.util.system.isFossBuildType
import eu.kanade.tachiyomi.util.system.isNightlyBuildType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import okhttp3.Request
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.release.interactor.GetApplicationRelease
import tachiyomi.domain.release.model.Release
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

@Inject
class AppUpdateChecker(
    private val getApplicationRelease: GetApplicationRelease,
    private val network: NetworkHelper,
) {

    suspend fun checkForUpdate(forceCheck: Boolean = false): GetApplicationRelease.Result {
        val args = GetApplicationRelease.Arguments(
            isFossBuildType,
            isNightlyBuildType,
            BuildConfig.COMMIT_COUNT.toInt(),
            BuildConfig.VERSION_NAME,
            GITHUB_REPO,
            forceCheck,
        )
        val isNoGmsStable = !args.isNightly && !args.isFoss && !BuildConfig.TELEMETRY_INCLUDED
        return withContext(Dispatchers.IO) {
            val result = checkWithFallback(
                primaryCheck = {
                    withTimeoutOrNull(UPDATE_CHECK_TIMEOUT_MS) {
                        getApplicationRelease.await(args)
                    } ?: throw SocketTimeoutException("GitHub API update check timed out")
                },
                fallbackCheck = if (!args.isNightly && !args.isFoss) {
                    {
                        withTimeout(UPDATE_CHECK_TIMEOUT_MS) {
                            checkLatestViaWebRedirect(
                                repository = args.repository,
                                currentVersionName = args.versionName,
                                supportedAbis = Build.SUPPORTED_ABIS.toList(),
                                noGms = isNoGmsStable,
                            )
                        }
                    }
                } else {
                    null
                },
            )
            if (isNoGmsStable && result is GetApplicationRelease.Result.NewUpdate) {
                val noGmsUrl = AppUpdateFallbackResolver.buildAssetDownloadUrl(
                    repository = args.repository,
                    tag = result.release.version,
                    supportedAbis = Build.SUPPORTED_ABIS.toList(),
                    noGms = true,
                )
                GetApplicationRelease.Result.NewUpdate(result.release.copy(downloadLink = noGmsUrl))
            } else {
                result
            }
        }
    }

    private suspend fun checkLatestViaWebRedirect(
        repository: String,
        currentVersionName: String,
        supportedAbis: List<String>,
        noGms: Boolean = false,
    ): GetApplicationRelease.Result {
        val latestUrl = "https://github.com/$repository/releases/latest"
        // Use a dedicated short-timeout client with redirects disabled so GitHub's 302 Location header
        // resolves the latest tag directly without consuming the 60 req/hr unauthenticated API quota.
        val client = network.client.newBuilder()
            .cache(null)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(UPDATE_CHECK_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .build()

        val request = Request.Builder()
            .url(latestUrl)
            .head()
            .build()

        val location = client.newCall(request).await().use { response ->
            if (response.code !in 300..399) {
                throw IllegalStateException("Unexpected HTTP ${response.code} from GitHub Releases")
            }
            response.header("Location")
        }

        val tag = AppUpdateFallbackResolver.extractTagFromRedirectLocation(location)
            ?: throw IllegalStateException("Could not parse release tag from redirect")

        if (!AppUpdateFallbackResolver.isNewerStableVersion(tag, currentVersionName)) {
            return GetApplicationRelease.Result.NoNewUpdate
        }

        val downloadLink = AppUpdateFallbackResolver.buildAssetDownloadUrl(
            repository = repository,
            tag = tag,
            supportedAbis = supportedAbis,
            noGms = noGms,
        )
        return GetApplicationRelease.Result.NewUpdate(
            Release(
                version = tag,
                info = "",
                releaseLink = "https://github.com/$repository/releases/tag/$tag",
                downloadLink = downloadLink,
            ),
        )
    }

    companion object {
        internal const val UPDATE_CHECK_TIMEOUT_MS = 15_000L

        internal suspend fun checkWithFallback(
            primaryCheck: suspend () -> GetApplicationRelease.Result,
            fallbackCheck: (suspend () -> GetApplicationRelease.Result)?,
        ): GetApplicationRelease.Result {
            val primaryError = try {
                return primaryCheck()
            } catch (e: TimeoutCancellationException) {
                e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e
            }

            if (fallbackCheck == null) throw primaryError

            logcat(LogPriority.WARN, primaryError) {
                "Primary GitHub API update check failed; trying web redirect fallback"
            }

            return try {
                fallbackCheck()
            } catch (e: TimeoutCancellationException) {
                throw primaryError
            } catch (e: CancellationException) {
                throw e
            } catch (fallbackError: Exception) {
                logcat(LogPriority.ERROR, fallbackError) { "Fallback web redirect update check also failed" }
                throw primaryError
            }
        }
    }
}

/**
 * Pure JVM helper for resolving the latest Stable Mihon Sync release from GitHub's non-API
 * `/releases/latest` 302 redirect when `api.github.com` is rate-limited or unreachable.
 */
object AppUpdateFallbackResolver {

    private val SYNC_REVISION_REGEX = "-sync\\.(\\d+)".toRegex()
    private val KNOWN_ABIS = setOf("arm64-v8a", "armeabi-v7a")

    fun extractTagFromRedirectLocation(location: String?): String? {
        val raw = location?.trim() ?: return null
        val marker = "/releases/tag/"
        val idx = raw.indexOf(marker)
        if (idx < 0) return null
        val tag = raw.substring(idx + marker.length)
            .substringBefore('?')
            .substringBefore('#')
            .trim()
            .trimEnd('/')
        return tag.takeIf { it.isNotEmpty() && '/' !in it }
    }

    fun isNewerStableVersion(remoteTag: String, currentVersionName: String): Boolean {
        val (remoteUpstream, remoteSync) = stableParts(remoteTag) ?: return false
        val (currentUpstream, currentSync) = stableParts(currentVersionName) ?: return false
        val upstreamSize = maxOf(remoteUpstream.size, currentUpstream.size)
        val remoteList = remoteUpstream + List(upstreamSize - remoteUpstream.size) { 0 } + remoteSync
        val currentList = currentUpstream + List(upstreamSize - currentUpstream.size) { 0 } + currentSync
        val cmp = remoteList.zip(currentList)
            .firstOrNull { (a, b) -> a != b }
            ?.let { (a, b) -> a.compareTo(b) }
            ?: 0
        return cmp > 0
    }

    fun buildAssetDownloadUrl(
        repository: String,
        tag: String,
        supportedAbis: List<String>,
        noGms: Boolean = false,
    ): String {
        if (noGms) {
            val preferred = if ("arm64-v8a" in supportedAbis) "nogms_arm64-v8a" else "nogms_universal"
            return "https://github.com/$repository/releases/download/$tag/mihon-sync-$tag-$preferred.apk"
        }
        val preferredAbi = supportedAbis.firstOrNull { it in KNOWN_ABIS } ?: "universal"
        return "https://github.com/$repository/releases/download/$tag/mihon-sync-$tag-$preferredAbi.apk"
    }

    private fun stableParts(version: String): Pair<List<Int>, Int>? {
        val upstreamTokens = version.substringBefore("-")
            .replace("[^\\d.]".toRegex(), "")
            .split(".")
            .filter { it.isNotEmpty() }
        if (upstreamTokens.isEmpty()) return null
        val upstream = upstreamTokens.mapNotNull { it.toIntOrNull() }
        if (upstream.size != upstreamTokens.size) return null
        val sync = SYNC_REVISION_REGEX.find(version)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        return upstream to sync
    }
}

// FORK -->
val GITHUB_REPO: String by lazy {
    "glc-works/mihon-sync"
}

val RELEASE_TAG: String by lazy {
    if (isNightlyBuildType) {
        "r${BuildConfig.COMMIT_COUNT}"
    } else {
        "v${BuildConfig.VERSION_NAME}"
    }
}

val RELEASE_URL = "https://github.com/$GITHUB_REPO/releases"
// <-- FORK
