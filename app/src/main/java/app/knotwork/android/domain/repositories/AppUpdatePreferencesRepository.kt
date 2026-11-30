package app.knotwork.android.domain.repositories

import app.knotwork.android.domain.models.AppUpdateChannel
import kotlinx.coroutines.flow.Flow

/**
 * Snapshot of the persisted user preferences for automatic app-update checks.
 *
 * @property autoCheckEnabled Whether to silently check for updates once every
 *   check interval after app startup.
 * @property channel Update channel to query (`STABLE` or `NIGHTLY`).
 * @property lastCheckedAtEpochMs Epoch timestamp (ms) of the last completed check,
 *   or `0L` if never checked.
 * @property dismissedVersionKey Revision key the user explicitly skipped/dismissed
 *   in the prompt dialog.
 */
data class AppUpdatePreferences(
    val autoCheckEnabled: Boolean = true,
    val channel: AppUpdateChannel = AppUpdateChannel.STABLE,
    val lastCheckedAtEpochMs: Long = 0L,
    val dismissedVersionKey: String? = null,
)

/**
 * Persistent settings contract for the in-app update feature.
 */
interface AppUpdatePreferencesRepository {
    /** Observes the live update preferences. */
    val preferences: Flow<AppUpdatePreferences>

    /** Enables or disables periodic background-on-launch update checks. */
    suspend fun setAutoCheckEnabled(enabled: Boolean)

    /** Sets the update track ([AppUpdateChannel.STABLE] or [AppUpdateChannel.NIGHTLY]). */
    suspend fun setChannel(channel: AppUpdateChannel)

    /** Records the completion timestamp of the latest update check. */
    suspend fun setLastCheckedAtEpochMs(epochMs: Long)

    /** Records (or clears with `null`) the dismissed release revision key. */
    suspend fun setDismissedVersionKey(versionKey: String?)
}
