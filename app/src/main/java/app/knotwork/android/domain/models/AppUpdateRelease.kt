package app.knotwork.android.domain.models

/**
 * Metadata describing one installable release fetched from GitHub Releases.
 *
 * @property channel Update track this build belongs to.
 * @property tag Git tag associated with the release (e.g. `"v0.14.0"` or `"nightly"`).
 * @property versionName Declared app `versionName`.
 * @property versionCode Monotonic Android `versionCode`.
 * @property gitSha Commit SHA that produced the APK (empty if unknown from fallback metadata).
 * @property shortSha Short 7-character git SHA (empty if unknown).
 * @property builtAt UTC RFC3339 timestamp recorded when packaging the APK.
 * @property packageId Expected Android applicationId of the APK (`""` if unknown from API fallback).
 * @property signing Signing identity (`"release"`, `"debug"`, or `""` when unknown).
 * @property assetName Filename of the APK asset.
 * @property assetUrl Direct HTTPS download URL for the APK asset.
 * @property assetSha256 Expected lowercase SHA-256 hex digest, or `""` only when legacy fallback had none.
 * @property assetSizeBytes Expected byte size of the APK asset, or `0L` if unknown.
 * @property releaseNotes Changelog / commit summary markdown text.
 * @property releasePageUrl Browser URL of the GitHub release page.
 */
data class AppUpdateRelease(
    val channel: AppUpdateChannel,
    val tag: String,
    val versionName: String,
    val versionCode: Int,
    val gitSha: String,
    val shortSha: String,
    val builtAt: String,
    val packageId: String,
    val signing: String,
    val assetName: String,
    val assetUrl: String,
    val assetSha256: String,
    val assetSizeBytes: Long,
    val releaseNotes: String,
    val releasePageUrl: String,
) {
    /** Unique key identifying this build revision for prompt-dismissal tracking. */
    val revisionKey: String
        get() = listOfNotNull(
            channel.wireName,
            versionName.takeIf { it.isNotBlank() },
            versionCode.takeIf { it > 0 }?.toString(),
            shortSha.takeIf { it.isNotBlank() } ?: tag.takeIf { it.isNotBlank() },
        ).joinToString(":")

    /** Compact human-readable version label suitable for dialogs and summary cards. */
    fun displayVersionLabel(): String = buildString {
        if (versionName.isNotBlank()) {
            append('v')
            append(versionName)
        } else {
            append(tag)
        }
        if (channel == AppUpdateChannel.NIGHTLY && shortSha.isNotBlank()) {
            append(" (")
            append(shortSha)
            append(')')
        }
    }
}
