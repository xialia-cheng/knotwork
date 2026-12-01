package app.knotwork.android.domain.services

import app.knotwork.android.domain.models.AppUpdateChannel
import app.knotwork.android.domain.models.AppUpdateFailure
import app.knotwork.android.domain.models.AppUpdateRelease
import app.knotwork.android.domain.models.AppUpdateStatus
import app.knotwork.android.domain.models.InstalledAppBuild
import app.knotwork.android.domain.repositories.AppUpdatePreferences
import kotlinx.coroutines.flow.StateFlow

/**
 * Combined state exposed by [AppUpdateCoordinator] for UI screens and badges.
 *
 * @property installedBuild Metadata of the currently installed APK.
 * @property preferences Persisted updater preferences and timestamps.
 * @property status Current live check/download/install status.
 * @property showStartupPrompt Whether the launch update prompt dialog should be visible.
 */
data class AppUpdateCoordinatorState(
    val installedBuild: InstalledAppBuild,
    val preferences: AppUpdatePreferences = AppUpdatePreferences(),
    val status: AppUpdateStatus = AppUpdateStatus.Idle,
    val showStartupPrompt: Boolean = false,
) {
    /** Whether a newer release is available, downloading, or ready to install. */
    val hasPendingUpdate: Boolean
        get() = status is AppUpdateStatus.UpdateAvailable ||
            status is AppUpdateStatus.Downloading ||
            status is AppUpdateStatus.ReadyToInstall
}

/**
 * Application-scoped coordinator governing scheduled launch checks, manual checks,
 * downloads, and update prompt state.
 */
interface AppUpdateCoordinator {
    /** Live update state observed by UI view models and main activity. */
    val state: StateFlow<AppUpdateCoordinatorState>

    /** Runs a silent background check if auto-check is enabled and the throttle elapsed. */
    fun checkOnAppLaunchIfDue()

    /** Immediately triggers an explicit update check on the currently selected channel. */
    fun checkForUpdatesNow()

    /** Persists whether automatic update checks run on app launch. */
    fun setAutoCheckEnabled(enabled: Boolean)

    /** Switches update track and clears transient status from the previous channel. */
    fun setChannel(channel: AppUpdateChannel)

    /** Downloads and SHA-256-verifies [release] (or reuses verified cached APK). */
    fun downloadUpdate(release: AppUpdateRelease)

    /** Hides the startup update prompt dialog, optionally skipping this version permanently. */
    fun dismissStartupPrompt(skipVersion: Boolean)

    /** Surfaces an install launch failure or permission requirement to the UI state. */
    fun reportInstallFailure(failure: AppUpdateFailure)

    /** Enables or disables China mirror acceleration for update downloads. */
    fun setUseMirrorProxy(enabled: Boolean) = Unit

    /** Saves a custom HTTPS mirror acceleration prefix (blank resets to default). */
    fun setMirrorProxyPrefix(prefix: String) = Unit
}
