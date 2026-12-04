package app.knotwork.android.presentation.ui.about

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.knotwork.android.R
import app.knotwork.android.domain.models.AppUpdateFailure
import app.knotwork.android.domain.models.AppUpdateRelease
import app.knotwork.android.domain.models.AppUpdateStatus
import app.knotwork.android.domain.services.AppUpdateCoordinator
import app.knotwork.android.domain.services.AppUpdateCoordinatorState
import app.knotwork.android.presentation.common.AppUpdateInstaller
import app.knotwork.android.presentation.common.InstallLaunchResult
import app.knotwork.android.presentation.ui.navigation.NavRoutes
import app.knotwork.design.screens.about.AppUpdateDialog
import app.knotwork.design.screens.about.AppUpdateDialogCallbacks
import app.knotwork.design.screens.about.AppUpdateDialogPhase
import app.knotwork.design.screens.about.AppUpdateDialogUi
import app.knotwork.design.screens.about.AppUpdateDownloadSource
import java.util.Locale

/**
 * Activity-scoped host for the startup [AppUpdateDialog].
 *
 * Observes [AppUpdateCoordinator.state] and displays the catalog update dialog once the
 * app has settled past Splash and Onboarding. Keeps the dialog open during in-place APK
 * download with a live progress bar, and supports dismissing to background download while
 * the coordinator and system notification continue uninterrupted.
 *
 * @param coordinator Application-scoped update coordinator.
 * @param currentRoute Current top navigation route used to gate display past Splash/Onboarding.
 */
@Composable
fun AppUpdateDialogHost(coordinator: AppUpdateCoordinator, currentRoute: String?) {
    val context = LocalContext.current
    val updateState by coordinator.state.collectAsStateWithLifecycle()
    var launchInstallOnReady by remember { mutableStateOf(false) }

    val canDisplayOnRoute = currentRoute != null &&
        currentRoute != NavRoutes.SPLASH &&
        currentRoute != NavRoutes.ONBOARDING

    val launchVerifiedInstall: (String) -> Unit = { filePath ->
        when (AppUpdateInstaller.launchInstall(context, filePath)) {
            InstallLaunchResult.LAUNCHED -> Unit
            InstallLaunchResult.PERMISSION_SETTINGS_OPENED -> Toast.makeText(
                context,
                R.string.app_update_toast_permission_needed,
                Toast.LENGTH_LONG,
            ).show()
            InstallLaunchResult.FAILED ->
                coordinator.reportInstallFailure(AppUpdateFailure.INSTALL_LAUNCH_FAILED)
        }
    }

    LaunchedEffect(updateState.showStartupPrompt) {
        if (!updateState.showStartupPrompt) {
            launchInstallOnReady = false
        }
    }

    LaunchedEffect(updateState.status, updateState.showStartupPrompt, launchInstallOnReady) {
        val ready = updateState.status as? AppUpdateStatus.ReadyToInstall ?: return@LaunchedEffect
        if (updateState.showStartupPrompt && launchInstallOnReady) {
            launchInstallOnReady = false
            launchVerifiedInstall(ready.filePath)
        }
    }

    if (!updateState.showStartupPrompt || !canDisplayOnRoute) return
    val release = extractPromptRelease(updateState.status) ?: return

    val dialogUi = buildAppUpdateDialogUi(updateState = updateState, release = release)
    val callbacks = AppUpdateDialogCallbacks(
        onSelectSource = { source ->
            coordinator.setUseMirrorProxy(source == AppUpdateDownloadSource.CHINA_MIRROR)
        },
        onSkip = {
            launchInstallOnReady = false
            coordinator.dismissStartupPrompt(skipVersion = true)
        },
        onUpdate = {
            launchInstallOnReady = true
            coordinator.downloadUpdate(release)
        },
        onBackgroundUpdate = {
            launchInstallOnReady = false
            coordinator.dismissStartupPrompt(skipVersion = false)
        },
        onInstall = {
            val ready = updateState.status as? AppUpdateStatus.ReadyToInstall
            if (ready != null) {
                launchVerifiedInstall(ready.filePath)
            }
        },
        onDismiss = {
            launchInstallOnReady = false
            coordinator.dismissStartupPrompt(skipVersion = false)
        },
    )

    AppUpdateDialog(ui = dialogUi, callbacks = callbacks)
}

private fun extractPromptRelease(status: AppUpdateStatus): AppUpdateRelease? = when (status) {
    is AppUpdateStatus.UpdateAvailable -> status.release
    is AppUpdateStatus.Downloading -> status.release
    is AppUpdateStatus.ReadyToInstall -> status.release
    is AppUpdateStatus.Failed -> status.release
    AppUpdateStatus.Idle,
    AppUpdateStatus.Checking,
    is AppUpdateStatus.UpToDate,
    -> null
}

@Composable
private fun buildAppUpdateDialogUi(
    updateState: AppUpdateCoordinatorState,
    release: AppUpdateRelease,
): AppUpdateDialogUi {
    val selectedSource = if (updateState.preferences.useMirrorProxy) {
        AppUpdateDownloadSource.CHINA_MIRROR
    } else {
        AppUpdateDownloadSource.GITHUB_DIRECT
    }
    val phase = when (val status = updateState.status) {
        is AppUpdateStatus.Downloading -> {
            val label = status.release.displayVersionLabel()
            if (status.totalBytes > 0L) {
                val fraction = (status.downloadedBytes.toFloat() / status.totalBytes.toFloat()).coerceIn(0f, 1f)
                val percent = ((status.downloadedBytes * PERCENT_SCALE) / status.totalBytes)
                    .toInt()
                    .coerceIn(0, PERCENT_SCALE)
                val progressText = stringResource(
                    R.string.app_update_dialog_downloading_detail,
                    label,
                    percent,
                    formatMegabytes(status.downloadedBytes),
                    formatMegabytes(status.totalBytes),
                )
                AppUpdateDialogPhase.Downloading(progressFraction = fraction, progressLabel = progressText)
            } else {
                AppUpdateDialogPhase.Downloading(
                    progressFraction = null,
                    progressLabel = stringResource(R.string.app_update_status_downloading_indeterminate, label),
                )
            }
        }
        is AppUpdateStatus.ReadyToInstall -> AppUpdateDialogPhase.ReadyToInstall(
            statusLabel = stringResource(
                R.string.app_update_status_ready_to_install,
                status.release.displayVersionLabel(),
            ),
        )
        is AppUpdateStatus.Failed -> AppUpdateDialogPhase.Failed(
            errorMessage = resolveDialogErrorText(status.reason),
        )
        else -> AppUpdateDialogPhase.Available
    }

    return AppUpdateDialogUi(
        title = stringResource(R.string.app_update_dialog_title),
        versionTransition = stringResource(
            R.string.app_update_dialog_version_transition,
            updateState.installedBuild.versionName,
            release.displayVersionLabel(),
        ),
        releaseNotes = formatReleaseNotes(release.releaseNotes),
        sourceLabel = stringResource(R.string.app_update_dialog_source_label),
        githubDirectLabel = stringResource(R.string.app_update_dialog_source_github),
        chinaMirrorLabel = stringResource(R.string.app_update_dialog_source_mirror),
        selectedSource = selectedSource,
        skipLabel = stringResource(R.string.app_update_dialog_cta_skip),
        updateLabel = stringResource(R.string.app_update_dialog_cta_update),
        backgroundUpdateLabel = stringResource(R.string.app_update_dialog_cta_background),
        installLabel = stringResource(R.string.app_update_cta_install),
        retryLabel = stringResource(R.string.app_update_dialog_cta_retry),
        phase = phase,
    )
}

@Composable
private fun resolveDialogErrorText(reason: AppUpdateFailure): String = when (reason) {
    AppUpdateFailure.NETWORK_ERROR -> stringResource(R.string.app_update_error_network)
    AppUpdateFailure.INVALID_MANIFEST -> stringResource(R.string.app_update_error_manifest)
    AppUpdateFailure.CHECKSUM_MISMATCH -> stringResource(R.string.app_update_error_checksum)
    AppUpdateFailure.INCOMPATIBLE_PACKAGE -> stringResource(R.string.app_update_error_incompatible)
    AppUpdateFailure.STORAGE_ERROR -> stringResource(R.string.app_update_error_storage)
    AppUpdateFailure.INSTALL_PERMISSION_REQUIRED -> stringResource(R.string.app_update_error_permission)
    AppUpdateFailure.INSTALL_LAUNCH_FAILED -> stringResource(R.string.app_update_error_install_launch)
}

private fun formatReleaseNotes(raw: String): String? = raw
    .lineSequence()
    .map { it.trim() }
    .filter { it.isNotEmpty() }
    .joinToString(separator = "\n")
    .ifBlank { null }

private fun formatMegabytes(bytes: Long): String = String.format(Locale.US, "%.1f", bytes / BYTES_PER_MIB)

private const val PERCENT_SCALE = 100
private const val BYTES_PER_MIB = 1024.0 * 1024.0
