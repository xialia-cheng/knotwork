package app.knotwork.android.domain.repositories

import app.knotwork.android.domain.models.AppUpdateChannel
import app.knotwork.android.domain.models.AppUpdateFailure
import app.knotwork.android.domain.models.AppUpdateRelease
import app.knotwork.android.domain.models.InstalledAppBuild

/** Result of querying remote update metadata for a given channel. */
sealed interface AppUpdateFetchResult {
    /**
     * No newer compatible update exists.
     *
     * @property checkedAtEpochMs Completion timestamp of the check in epoch milliseconds.
     */
    data class UpToDate(val checkedAtEpochMs: Long) : AppUpdateFetchResult

    /**
     * A newer release was discovered remotely.
     *
     * @property release Remote build metadata matching the selected update channel.
     * @property checkedAtEpochMs Completion timestamp of the check in epoch milliseconds.
     */
    data class UpdateAvailable(val release: AppUpdateRelease, val checkedAtEpochMs: Long) : AppUpdateFetchResult

    /**
     * Query failed due to network error or malformed manifest.
     *
     * @property error Categorised cause of failure.
     * @property message Optional diagnostic message for logs or tests.
     */
    data class Failure(val error: AppUpdateFailure, val message: String? = null) : AppUpdateFetchResult
}

/** Result of streaming and verifying an update APK to cache storage. */
sealed interface AppUpdateDownloadResult {
    /**
     * APK file was downloaded and passed integrity checks at [filePath].
     *
     * @property release Release metadata corresponding to the downloaded file.
     * @property filePath Absolute path to the verified APK in cache storage.
     */
    data class VerifiedApk(val release: AppUpdateRelease, val filePath: String) : AppUpdateDownloadResult

    /**
     * Download or verification failed cleanly with any partial file discarded.
     *
     * @property error Categorised failure reason.
     * @property message Optional diagnostic message for logs or tests.
     */
    data class Failure(val error: AppUpdateFailure, val message: String? = null) : AppUpdateDownloadResult
}

/**
 * Checks GitHub Releases for app updates and downloads verified APK assets.
 */
interface AppUpdateRepository {
    /** Build identity of the currently installed APK. */
    val installedBuild: InstalledAppBuild

    /** Fetches update metadata for [channel] and compares it to [installedBuild]. */
    suspend fun checkForUpdate(channel: AppUpdateChannel): AppUpdateFetchResult

    /** Downloads [release] to cache, verifies SHA-256, and reports progress. */
    suspend fun downloadAndVerifyApk(
        release: AppUpdateRelease,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): AppUpdateDownloadResult

    /** Returns an already verified cached APK path matching [release], or `null`. */
    fun findCachedApk(release: AppUpdateRelease): String?

    /** Removes staged and completed APKs from the app update cache directory. */
    fun clearCachedApks()
}
