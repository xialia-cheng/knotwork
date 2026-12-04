@file:Suppress("MatchingDeclarationName") // Hosts AppUpdateDialog, AppUpdateDialogContent, and its UI state types.

package app.knotwork.design.screens.about

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.knotwork.design.components.buttons.KnotworkButtonSize
import app.knotwork.design.components.buttons.KnotworkPrimaryButton
import app.knotwork.design.components.buttons.KnotworkSecondaryButton
import app.knotwork.design.components.buttons.KnotworkTextButton
import app.knotwork.design.components.controls.KnotworkSegmentedControl
import app.knotwork.design.components.text.Text
import app.knotwork.design.icons.AppIcons
import app.knotwork.design.theme.KnotworkTheme
import app.knotwork.design.tokens.KnotworkTextStyles

/** Download route offered inside [AppUpdateDialog]. */
enum class AppUpdateDownloadSource {
    /** Download directly from GitHub Releases. */
    GITHUB_DIRECT,

    /** Route download through the configured China mirror acceleration proxy. */
    CHINA_MIRROR,
}

/** Live phase rendered by [AppUpdateDialog]. */
sealed interface AppUpdateDialogPhase {
    /** A newer release is available and awaiting user confirmation. */
    data object Available : AppUpdateDialogPhase

    /**
     * Downloading and verifying the APK inside the dialog.
     *
     * @property progressFraction Determinate `0f..1f` progress, or `null` when total size is unknown.
     * @property progressLabel Resolved progress text (percentage and/or transferred size).
     */
    data class Downloading(val progressFraction: Float?, val progressLabel: String) : AppUpdateDialogPhase

    /**
     * APK downloaded and SHA-256 verified, ready for the system package installer.
     *
     * @property statusLabel Resolved confirmation copy shown above the action bar.
     */
    data class ReadyToInstall(val statusLabel: String) : AppUpdateDialogPhase

    /**
     * Download or installation failed and can be retried (optionally after switching source).
     *
     * @property errorMessage Resolved localised failure description.
     */
    data class Failed(val errorMessage: String) : AppUpdateDialogPhase
}

/**
 * Everything [AppUpdateDialog] renders.
 *
 * @property title Dialog title naming the update prompt.
 * @property versionTransition Compact version line such as `v1.1.6 → v1.2.0`.
 * @property releaseNotes Optional formatted changelog text shown in a scrollable inset.
 * @property sourceLabel Section label above the download-source selector.
 * @property githubDirectLabel Label for the GitHub direct download option.
 * @property chinaMirrorLabel Label for the China mirror acceleration option.
 * @property selectedSource Currently selected download source.
 * @property skipLabel Dismiss CTA that skips this release version.
 * @property updateLabel Primary CTA that starts the in-dialog APK download.
 * @property backgroundUpdateLabel CTA shown while downloading to dismiss the dialog and continue in background.
 * @property installLabel Primary CTA shown once the APK is verified and ready to install.
 * @property retryLabel Primary CTA shown after a failure.
 * @property phase Current dialog lifecycle phase.
 */
data class AppUpdateDialogUi(
    val title: String,
    val versionTransition: String,
    val releaseNotes: String? = null,
    val sourceLabel: String,
    val githubDirectLabel: String,
    val chinaMirrorLabel: String,
    val selectedSource: AppUpdateDownloadSource = AppUpdateDownloadSource.GITHUB_DIRECT,
    val skipLabel: String,
    val updateLabel: String,
    val backgroundUpdateLabel: String,
    val installLabel: String,
    val retryLabel: String,
    val phase: AppUpdateDialogPhase = AppUpdateDialogPhase.Available,
)

/**
 * Callbacks wired by the `:app` host for [AppUpdateDialog].
 *
 * @property onSelectSource User picked GitHub direct or China mirror acceleration.
 * @property onSkip User tapped Skip to suppress future startup prompts for this release.
 * @property onUpdate User tapped Update or Retry to start downloading the APK.
 * @property onBackgroundUpdate User tapped Background update while a download is active.
 * @property onInstall User tapped Install update once verification completed.
 * @property onDismiss User tapped outside the dialog or pressed Back.
 */
data class AppUpdateDialogCallbacks(
    val onSelectSource: (AppUpdateDownloadSource) -> Unit = {},
    val onSkip: () -> Unit = {},
    val onUpdate: () -> Unit = {},
    val onBackgroundUpdate: () -> Unit = {},
    val onInstall: () -> Unit = {},
    val onDismiss: () -> Unit = {},
)

/**
 * Modal startup update prompt matching the Knotwork design system.
 *
 * Wraps [AppUpdateDialogContent] inside a Compose [Dialog] so `:app` hosts only
 * observe coordinator state and supply callbacks.
 *
 * @param ui Resolved copy, download source selection, and live phase.
 * @param callbacks User action handlers.
 * @param modifier Optional layout modifier applied to the dialog card.
 */
@Composable
fun AppUpdateDialog(ui: AppUpdateDialogUi, callbacks: AppUpdateDialogCallbacks, modifier: Modifier = Modifier) {
    Dialog(onDismissRequest = callbacks.onDismiss) {
        AppUpdateDialogContent(
            ui = ui,
            callbacks = callbacks,
            modifier = modifier,
        )
    }
}

/**
 * Stateless card body of [AppUpdateDialog], exposed directly for previews and
 * snapshot tests without a modal window wrapper.
 *
 * @param ui Resolved copy, download source selection, and live phase.
 * @param callbacks User action handlers.
 * @param modifier Optional layout modifier applied to the card surface.
 */
@Composable
fun AppUpdateDialogContent(ui: AppUpdateDialogUi, callbacks: AppUpdateDialogCallbacks, modifier: Modifier = Modifier) {
    val isDownloading = ui.phase is AppUpdateDialogPhase.Downloading
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = KnotworkTheme.shapes.lg,
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(modifier = Modifier.padding(KnotworkTheme.spacing.sp5)) {
            UpdateDialogHeader(title = ui.title, versionTransition = ui.versionTransition)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = UpdateDialogBodyMaxHeight)
                    .verticalScroll(rememberScrollState())
                    .padding(top = KnotworkTheme.spacing.sp4),
                verticalArrangement = Arrangement.spacedBy(KnotworkTheme.spacing.sp3),
            ) {
                ui.releaseNotes?.takeIf { it.isNotBlank() }?.let { notes ->
                    UpdateNotesInset(notes = notes)
                }
                UpdateDownloadSourceSection(
                    label = ui.sourceLabel,
                    githubLabel = ui.githubDirectLabel,
                    mirrorLabel = ui.chinaMirrorLabel,
                    selectedSource = ui.selectedSource,
                    enabled = !isDownloading,
                    onSelectSource = callbacks.onSelectSource,
                )
                UpdateDialogPhaseSection(phase = ui.phase)
            }
            HorizontalDivider(
                modifier = Modifier.padding(top = KnotworkTheme.spacing.sp3),
                color = KnotworkTheme.extended.divider,
            )
            UpdateDialogActions(ui = ui, callbacks = callbacks)
        }
    }
}

@Composable
private fun UpdateDialogHeader(title: String, versionTransition: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(KnotworkTheme.spacing.sp3),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            modifier = Modifier.size(UpdateDialogIconSize),
            shape = KnotworkTheme.shapes.md,
            color = KnotworkTheme.extended.surface2,
        ) {
            Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = AppIcons.Download,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(UpdateDialogIconGlyphSize),
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(KnotworkTheme.spacing.sp1),
        ) {
            Text(
                text = title,
                style = KnotworkTextStyles.TitleMd.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = versionTransition,
                style = KnotworkTextStyles.Caption,
                color = KnotworkTheme.extended.onSurfaceMuted,
            )
        }
    }
}

@Composable
private fun UpdateNotesInset(notes: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = KnotworkTheme.shapes.md,
        color = KnotworkTheme.extended.surface2,
    ) {
        Text(
            text = notes,
            style = KnotworkTextStyles.BodySm,
            color = KnotworkTheme.extended.onSurface2,
            modifier = Modifier.padding(KnotworkTheme.spacing.sp3),
        )
    }
}

@Composable
private fun UpdateDownloadSourceSection(
    label: String,
    githubLabel: String,
    mirrorLabel: String,
    selectedSource: AppUpdateDownloadSource,
    enabled: Boolean,
    onSelectSource: (AppUpdateDownloadSource) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(KnotworkTheme.spacing.sp2),
    ) {
        Text(
            text = label,
            style = KnotworkTextStyles.LabelSm,
            color = KnotworkTheme.extended.onSurfaceMuted,
        )
        val selectedIndex = if (selectedSource == AppUpdateDownloadSource.CHINA_MIRROR) 1 else 0
        KnotworkSegmentedControl(
            options = listOf(githubLabel, mirrorLabel),
            selectedIndex = selectedIndex,
            onSelect = { index ->
                val chosen = if (index == 1) {
                    AppUpdateDownloadSource.CHINA_MIRROR
                } else {
                    AppUpdateDownloadSource.GITHUB_DIRECT
                }
                onSelectSource(chosen)
            },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun UpdateDialogPhaseSection(phase: AppUpdateDialogPhase) {
    when (phase) {
        AppUpdateDialogPhase.Available -> Unit
        is AppUpdateDialogPhase.Downloading -> {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(KnotworkTheme.spacing.sp2),
            ) {
                Text(
                    text = phase.progressLabel,
                    style = KnotworkTextStyles.Caption,
                    color = KnotworkTheme.extended.onSurface2,
                )
                val barModifier = Modifier
                    .fillMaxWidth()
                    .height(UpdateProgressHeight)
                    .clip(KnotworkTheme.shapes.full)
                val fraction = phase.progressFraction
                if (fraction != null) {
                    LinearProgressIndicator(
                        progress = { fraction.coerceIn(0f, 1f) },
                        modifier = barModifier,
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = KnotworkTheme.extended.surface2,
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = barModifier,
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = KnotworkTheme.extended.surface2,
                    )
                }
            }
        }
        is AppUpdateDialogPhase.ReadyToInstall -> {
            Text(
                text = phase.statusLabel,
                style = KnotworkTextStyles.BodySm,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        is AppUpdateDialogPhase.Failed -> {
            Text(
                text = phase.errorMessage,
                style = KnotworkTextStyles.BodySm,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun UpdateDialogActions(ui: AppUpdateDialogUi, callbacks: AppUpdateDialogCallbacks) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = KnotworkTheme.spacing.sp3),
        horizontalArrangement = Arrangement.spacedBy(
            space = KnotworkTheme.spacing.sp2,
            alignment = Alignment.End,
        ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (ui.phase) {
            AppUpdateDialogPhase.Available -> {
                KnotworkTextButton(text = ui.skipLabel, onClick = callbacks.onSkip)
                KnotworkPrimaryButton(
                    text = ui.updateLabel,
                    onClick = callbacks.onUpdate,
                    size = KnotworkButtonSize.Sm,
                )
            }
            is AppUpdateDialogPhase.Downloading -> {
                KnotworkSecondaryButton(
                    text = ui.backgroundUpdateLabel,
                    onClick = callbacks.onBackgroundUpdate,
                    size = KnotworkButtonSize.Sm,
                )
            }
            is AppUpdateDialogPhase.ReadyToInstall -> {
                KnotworkTextButton(text = ui.skipLabel, onClick = callbacks.onSkip)
                KnotworkPrimaryButton(
                    text = ui.installLabel,
                    onClick = callbacks.onInstall,
                    size = KnotworkButtonSize.Sm,
                )
            }
            is AppUpdateDialogPhase.Failed -> {
                KnotworkTextButton(text = ui.skipLabel, onClick = callbacks.onSkip)
                KnotworkPrimaryButton(
                    text = ui.retryLabel,
                    onClick = callbacks.onUpdate,
                    size = KnotworkButtonSize.Sm,
                )
            }
        }
    }
}

/** Side length of the leading download icon tile. */
private val UpdateDialogIconSize = 40.dp

/** Inner glyph size of the leading download icon tile. */
private val UpdateDialogIconGlyphSize = 22.dp

/** Height ceiling for the scrolling body so the action bar stays reachable at large font scales. */
private val UpdateDialogBodyMaxHeight = 360.dp

/** Height of the inline download progress track. */
private val UpdateProgressHeight = 8.dp
