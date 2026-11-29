package tachiyomi.domain.release.interactor

import dev.zacsweers.metro.Inject
import tachiyomi.domain.release.model.Release
import tachiyomi.domain.release.service.ReleaseService

@Inject
class GetApplicationRelease(
    private val service: ReleaseService,
) {
    suspend fun await(arguments: Arguments): Result {
        val release = service.latest(arguments) ?: return Result.NoNewUpdate

        // Check if latest version is different from current version
        val isNewVersion = isNewVersion(
            arguments.isNightly,
            arguments.commitCount,
            arguments.versionName,
            release.version,
        )
        return when {
            isNewVersion -> Result.NewUpdate(release)
            else -> Result.NoNewUpdate
        }
    }

    private fun isNewVersion(
        isNightly: Boolean,
        commitCount: Int,
        versionName: String,
        versionTag: String,
    ): Boolean {
        // Removes prefixes like "r" or "v"
        val newVersion = versionTag.replace("[^\\d.]".toRegex(), "")
        return if (isNightly) {
            // Nightly builds: pre-releases tagged as something like "r1234"
            newVersion.toInt() > commitCount
        } else {
            // Release builds: the latest non-pre-release, tagged as something like "v0.1.2-sync.3"
            compareStable(versionTag, versionName) > 0
        }
    }

    /** Orders upstream components first, then the sync revision, which is 0 when absent. */
    private fun compareStable(a: String, b: String): Int {
        val partsA = stableParts(a)
        val partsB = stableParts(b)
        val upstreamSize = maxOf(partsA.first.size, partsB.first.size)
        val listA = partsA.first + List(upstreamSize - partsA.first.size) { 0 } + partsA.second
        val listB = partsB.first + List(upstreamSize - partsB.first.size) { 0 } + partsB.second
        return listA.zip(listB).firstOrNull { (x, y) -> x != y }?.let { (x, y) -> x.compareTo(y) } ?: 0
    }

    private fun stableParts(version: String): Pair<List<Int>, Int> {
        val upstream = version.substringBefore("-").replace("[^\\d.]".toRegex(), "").split(".").map { it.toInt() }
        val sync = syncRevisionRegex.find(version)?.groupValues?.get(1)?.toInt() ?: 0
        return upstream to sync
    }

    data class Arguments(
        val isFoss: Boolean,
        val isNightly: Boolean,
        val commitCount: Int,
        val versionName: String,
        val repository: String,
        val forceCheck: Boolean = false,
    )

    sealed interface Result {
        data class NewUpdate(val release: Release) : Result
        data object NoNewUpdate : Result
        data object OsTooOld : Result
    }

    private companion object {
        val syncRevisionRegex = "-sync\\.(\\d+)".toRegex()
    }
}
