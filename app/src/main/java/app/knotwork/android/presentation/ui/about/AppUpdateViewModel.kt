package app.knotwork.android.presentation.ui.about

import androidx.lifecycle.ViewModel
import app.knotwork.android.domain.models.AppUpdateChannel
import app.knotwork.android.domain.models.AppUpdateFailure
import app.knotwork.android.domain.models.AppUpdateRelease
import app.knotwork.android.domain.services.AppUpdateCoordinator
import app.knotwork.android.domain.services.AppUpdateCoordinatorState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

/**
 * ViewModel exposing in-app update status and controls to [AboutScreen].
 */
@HiltViewModel
class AppUpdateViewModel @Inject constructor(private val coordinator: AppUpdateCoordinator) : ViewModel() {

    /** Live update status, preferences, and build metadata. */
    val state: StateFlow<AppUpdateCoordinatorState> = coordinator.state

    /** Runs an immediate remote check on the active channel. */
    fun checkForUpdatesNow() {
        coordinator.checkForUpdatesNow()
    }

    /** Switches between Stable and Nightly update channels. */
    fun selectChannel(channel: AppUpdateChannel) {
        coordinator.setChannel(channel)
    }

    /** Enables or disables periodic launch-time update checks. */
    fun setAutoCheckEnabled(enabled: Boolean) {
        coordinator.setAutoCheckEnabled(enabled)
    }

    /** Downloads and SHA-256 verifies [release]. */
    fun downloadUpdate(release: AppUpdateRelease) {
        coordinator.downloadUpdate(release)
    }

    /** Records an installer-handoff failure in the live status. */
    fun reportInstallFailure(failure: AppUpdateFailure) {
        coordinator.reportInstallFailure(failure)
    }

    /** Enables or disables China mirror acceleration for update downloads. */
    fun setUseMirrorProxy(enabled: Boolean) {
        coordinator.setUseMirrorProxy(enabled)
    }

    /** Updates the custom HTTPS mirror acceleration prefix. */
    fun setMirrorProxyPrefix(prefix: String) {
        coordinator.setMirrorProxyPrefix(prefix)
    }
}
