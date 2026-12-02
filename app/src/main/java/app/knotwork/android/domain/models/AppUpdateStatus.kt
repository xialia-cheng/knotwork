package app.knotwork.android.domain.models

/** High-level status observed by UI surfaces for in-app updates. */
sealed interface AppUpdateStatus {
    /** No check has run yet or state has just initialised. */
    data object Idle : AppUpdateStatus

    /** Actively querying the remote update endpoint. */
    data object Checking : AppUpdateStatus

    /**
     * Currently installed APK matches or supersedes the latest remote build.
     *
     * @property checkedAtEpochMs Completion timestamp of the check in epoch milliseconds.
     */
    data class UpToDate(val checkedAtEpochMs: Long) : AppUpdateStatus

    /**
     * A newer compatible release is available to download.
     *
     * @property release Remote build metadata offered for download.
     */
    data class UpdateAvailable(val release: AppUpdateRelease) : AppUpdateStatus

    /**
     * Streaming the APK to private cache storage and verifying its digest.
     *
     * @property release Release being downloaded.
     * @property downloadedBytes Bytes transferred so far.
     * @property totalBytes Declared asset byte size, or `0L` if indeterminate.
     */
    data class Downloading(val release: AppUpdateRelease, val downloadedBytes: Long, val totalBytes: Long) :
        AppUpdateStatus

    /**
     * APK downloaded and SHA-256 verified on disk, ready to launch system installer.
     *
     * @property release Verified release metadata.
     * @property filePath Absolute path to the verified APK inside the updates cache directory.
     */
    data class ReadyToInstall(val release: AppUpdateRelease, val filePath: String) : AppUpdateStatus

    /**
     * Last check, download, or install launch failed.
     *
     * @property reason Structured failure classification.
     * @property detail Optional diagnostic detail (not shown directly as untranslated UI).
     * @property release Optional release that failed to download, enabling direct resume on retry.
     */
    data class Failed(
        val reason: AppUpdateFailure,
        val detail: String? = null,
        val release: AppUpdateRelease? = null,
    ) : AppUpdateStatus
}
