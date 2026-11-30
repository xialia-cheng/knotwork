package app.knotwork.android.presentation.ui.about

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.knotwork.android.R
import app.knotwork.android.domain.models.AppUpdateChannel
import app.knotwork.android.domain.models.AppUpdateFailure
import app.knotwork.android.domain.models.AppUpdateStatus
import app.knotwork.android.domain.services.AppUpdateCoordinator
import app.knotwork.android.presentation.common.AppUpdateInstaller
import app.knotwork.android.presentation.common.InstallLaunchResult
import app.knotwork.design.components.buttons.KnotworkButtonSize
import app.knotwork.design.components.buttons.KnotworkTextButton
import app.knotwork.design.components.dialogs.ConfirmDialog
import app.knotwork.design.components.dialogs.ConfirmDialogUi
import app.knotwork.design.components.text.Text
import app.knotwork.design.theme.KnotworkTheme
import app.knotwork.design.tokens.KnotworkTextStyles

/**
 * Activity-level startup prompt displayed via the design-system [ConfirmDialog]
 * whenever a silent launch check detects an eligible, non-dismissed release.
 */
@Composable
fun AppUpdatePromptDialog(coordinator: AppUpdateCoordinator) {
    val state by coordinator.state.collectAsStateWithLifecycle()
    if (!state.showStartupPrompt) return

    val status = state.status
    val release = when (status) {
        is AppUpdateStatus.UpdateAvailable -> status.release
        is AppUpdateStatus.ReadyToInstall -> status.release
        else -> null
    } ?: return

    val context = LocalContext.current
    val channelName = when (state.preferences.channel) {
        AppUpdateChannel.STABLE -> stringResource(R.string.app_update_channel_stable)
        AppUpdateChannel.NIGHTLY -> stringResource(R.string.app_update_channel_nightly)
    }
    val readyFilePath = (status as? AppUpdateStatus.ReadyToInstall)?.filePath
    val confirmLabel = if (readyFilePath != null) {
        stringResource(R.string.app_update_dialog_confirm_install)
    } else {
        stringResource(R.string.app_update_dialog_confirm_download)
    }

    ConfirmDialog(
        ui = ConfirmDialogUi(
            title = stringResource(R.string.app_update_dialog_title, release.displayVersionLabel()),
            body = stringResource(R.string.app_update_dialog_body, channelName),
            confirmLabel = confirmLabel,
            cancelLabel = stringResource(R.string.app_update_dialog_later),
        ),
        onConfirm = {
            coordinator.dismissStartupPrompt(skipVersion = false)
            if (readyFilePath != null) {
                when (AppUpdateInstaller.launchInstall(context, readyFilePath)) {
                    InstallLaunchResult.LAUNCHED -> Unit
                    InstallLaunchResult.PERMISSION_SETTINGS_OPENED -> Toast.makeText(
                        context,
                        R.string.app_update_toast_permission_needed,
                        Toast.LENGTH_LONG,
                    ).show()
                    InstallLaunchResult.FAILED ->
                        coordinator.reportInstallFailure(AppUpdateFailure.INSTALL_LAUNCH_FAILED)
                }
            } else {
                coordinator.downloadUpdate(release)
            }
        },
        onDismiss = { coordinator.dismissStartupPrompt(skipVersion = false) },
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(KnotworkTheme.spacing.sp2)) {
                Text(
                    text = stringResource(R.string.app_update_dialog_body, channelName),
                    style = KnotworkTextStyles.BodyBase,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (release.releaseNotes.isNotBlank()) {
                    Text(
                        text = release.releaseNotes,
                        style = KnotworkTextStyles.BodySm,
                        color = KnotworkTheme.extended.onSurfaceMuted,
                        maxLines = MAX_PROMPT_NOTES_LINES,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                KnotworkTextButton(
                    text = stringResource(R.string.app_update_dialog_skip_version),
                    size = KnotworkButtonSize.Sm,
                    onClick = { coordinator.dismissStartupPrompt(skipVersion = true) },
                )
            }
        },
    )
}

private const val MAX_PROMPT_NOTES_LINES = 6
