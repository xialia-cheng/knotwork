package app.knotwork.android.presentation.ui.about

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.knotwork.android.BuildConfig
import app.knotwork.android.R
import app.knotwork.android.domain.constants.DocumentationLinks
import app.knotwork.android.domain.constants.RepositoryLinks
import app.knotwork.android.domain.models.AppUpdateChannel
import app.knotwork.android.domain.models.AppUpdateFailure
import app.knotwork.android.domain.models.AppUpdateStatus
import app.knotwork.android.domain.services.AppUpdateCoordinatorState
import app.knotwork.android.presentation.common.AppUpdateInstaller
import app.knotwork.android.presentation.common.InstallLaunchResult
import app.knotwork.design.screens.about.AboutCallbacks
import app.knotwork.design.screens.about.AboutContent
import app.knotwork.design.screens.about.AboutStrings
import app.knotwork.design.screens.about.AboutUpdateCardState
import app.knotwork.design.screens.about.AboutUpdateChannelOption
import app.knotwork.design.screens.about.AboutViewState
import app.knotwork.design.screens.about.AcknowledgmentEntry
import java.text.DateFormat
import java.util.Date
import app.knotwork.design.R as DesignR

/**
 * App-side About surface. Renders the Knotwork [AboutContent] with brand
 * metadata pulled from [BuildConfig], live in-app updater controls, and a
 * hand-maintained acknowledgments list (the auto-discovery alternative would
 * pull in a heavy dependency and is deferred to a follow-up).
 */
@Composable
fun AboutScreen(
    onBack: () -> Unit,
    onNavigateToHelp: () -> Unit,
    modifier: Modifier = Modifier,
    updateViewModel: AppUpdateViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val updateState by updateViewModel.state.collectAsStateWithLifecycle()
    var launchInstallOnReady by remember { mutableStateOf(false) }

    val launchVerifiedInstall: (String) -> Unit = { filePath ->
        when (AppUpdateInstaller.launchInstall(context, filePath)) {
            InstallLaunchResult.LAUNCHED -> Unit
            InstallLaunchResult.PERMISSION_SETTINGS_OPENED -> Toast.makeText(
                context,
                R.string.app_update_toast_permission_needed,
                Toast.LENGTH_LONG,
            ).show()
            InstallLaunchResult.FAILED ->
                updateViewModel.reportInstallFailure(AppUpdateFailure.INSTALL_LAUNCH_FAILED)
        }
    }

    LaunchedEffect(updateState.status, launchInstallOnReady) {
        val ready = updateState.status as? AppUpdateStatus.ReadyToInstall ?: return@LaunchedEffect
        if (launchInstallOnReady) {
            launchInstallOnReady = false
            launchVerifiedInstall(ready.filePath)
        }
    }

    val updateCard = buildAboutUpdateCardState(updateState = updateState)
    val state = AboutViewState(
        appName = stringResource(R.string.app_name),
        tagline = stringResource(R.string.about_tagline),
        versionLine = stringResource(R.string.about_version, BuildConfig.VERSION_NAME),
        buildLine = stringResource(R.string.about_build_format, BuildConfig.VERSION_CODE, BuildConfig.BUILD_TYPE),
        commitSha = BuildConfig.GIT_SHA,
        licenseName = stringResource(R.string.license_name),
        acknowledgments = AboutAcknowledgments.withUpstreamCredit(stringResource(R.string.about_upstream_credit)),
        privacyBody = stringResource(R.string.about_privacy_policy_body),
        documentationSummary = pluralStringResource(
            R.plurals.help_subtitle,
            DocumentationLinks.DOCUMENTS.size,
            DocumentationLinks.DOCUMENTS.size,
            DocumentationLinks.DOCUMENTS.count { it.delivery == DocumentationLinks.Delivery.BUNDLED },
        ),
        updateCard = updateCard,
    )
    val strings = AboutStrings(
        title = stringResource(R.string.about_title),
        backCd = stringResource(R.string.common_back),
        sectionVersion = stringResource(R.string.about_section_app),
        sectionLicense = stringResource(R.string.about_section_license),
        sectionAcknowledgments = stringResource(R.string.about_section_acknowledgments),
        sectionPrivacy = stringResource(R.string.about_section_privacy_policy),
        licenseCta = stringResource(R.string.about_open_license_cta),
        privacyCta = stringResource(R.string.about_open_privacy_cta),
        sectionDocumentation = stringResource(R.string.about_section_documentation),
        documentationBody = stringResource(R.string.about_documentation_body),
        documentationCta = stringResource(R.string.help_title),
    )
    AboutContent(
        state = state,
        modifier = modifier,
        strings = strings,
        brandIcon = { ZhiwenAboutAppIconTile() },
        callbacks = AboutCallbacks(
            onBack = onBack,
            onOpenLicense = {
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, AboutLinks.LICENSE_URL.toUri()))
                }
            },
            onOpenPrivacyPolicy = {
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, AboutLinks.PRIVACY_URL.toUri()))
                }
            },
            onOpenDocumentation = onNavigateToHelp,
            onSelectUpdateChannel = { chosen ->
                val channel = if (chosen == AboutUpdateChannelOption.NIGHTLY) {
                    AppUpdateChannel.NIGHTLY
                } else {
                    AppUpdateChannel.STABLE
                }
                updateViewModel.selectChannel(channel)
            },
            onToggleAutoCheckUpdates = updateViewModel::setAutoCheckEnabled,
            onToggleMirrorProxy = updateViewModel::setUseMirrorProxy,
            onTriggerUpdateAction = {
                when (val current = updateState.status) {
                    is AppUpdateStatus.UpdateAvailable -> {
                        launchInstallOnReady = true
                        updateViewModel.downloadUpdate(current.release)
                    }
                    is AppUpdateStatus.ReadyToInstall -> launchVerifiedInstall(current.filePath)
                    is AppUpdateStatus.Checking, is AppUpdateStatus.Downloading -> Unit
                    is AppUpdateStatus.Failed -> {
                        val failedRelease = current.release
                        if (failedRelease != null) {
                            launchInstallOnReady = true
                            updateViewModel.downloadUpdate(failedRelease)
                        } else {
                            updateViewModel.checkForUpdatesNow()
                        }
                    }
                    is AppUpdateStatus.Idle, is AppUpdateStatus.UpToDate ->
                        updateViewModel.checkForUpdatesNow()
                }
            },
            onOpenUpdateReleasePage = {
                val releasePageUrl = when (val current = updateState.status) {
                    is AppUpdateStatus.UpdateAvailable -> current.release.releasePageUrl
                    is AppUpdateStatus.ReadyToInstall -> current.release.releasePageUrl
                    is AppUpdateStatus.Downloading -> current.release.releasePageUrl
                    is AppUpdateStatus.Failed -> current.release?.releasePageUrl ?: AboutLinks.DOWNLOAD_URL
                    else -> AboutLinks.DOWNLOAD_URL
                }
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, releasePageUrl.toUri()))
                }
            },
        ),
    )
}

@Composable
private fun ZhiwenAboutAppIconTile() {
    val dark = isSystemInDarkTheme()
    val tint = if (dark) ColorFilter.tint(colorResource(DesignR.color.brand_startup_ink)) else null
    Box(
        modifier = Modifier
            .size(ABOUT_ICON_SIZE)
            .clip(RoundedCornerShape(ABOUT_ICON_CORNER_RADIUS))
            .background(colorResource(DesignR.color.brand_startup_background)),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(R.drawable.launcher_mark),
            contentDescription = null,
            colorFilter = tint,
            modifier = Modifier.size(ABOUT_ICON_GLYPH_SIZE),
        )
    }
}

@Composable
private fun buildAboutUpdateCardState(updateState: AppUpdateCoordinatorState): AboutUpdateCardState {
    val status = updateState.status
    val selectedOption = if (updateState.preferences.channel == AppUpdateChannel.NIGHTLY) {
        AboutUpdateChannelOption.NIGHTLY
    } else {
        AboutUpdateChannelOption.STABLE
    }
    val statusText = resolveUpdateStatusText(updateState)
    val detailText = when (status) {
        is AppUpdateStatus.UpdateAvailable -> compactReleaseNotes(status.release.releaseNotes)
        is AppUpdateStatus.ReadyToInstall -> compactReleaseNotes(status.release.releaseNotes)
        is AppUpdateStatus.Failed -> resolveUpdateErrorText(status.reason)
        else -> null
    }
    val primaryActionLabel = when (status) {
        is AppUpdateStatus.UpdateAvailable -> stringResource(R.string.app_update_cta_download)
        is AppUpdateStatus.ReadyToInstall -> stringResource(R.string.app_update_cta_install)
        is AppUpdateStatus.Failed -> stringResource(R.string.app_update_cta_retry)
        is AppUpdateStatus.Checking,
        is AppUpdateStatus.Downloading,
        is AppUpdateStatus.Idle,
        is AppUpdateStatus.UpToDate,
        -> stringResource(R.string.app_update_cta_check)
    }
    val inProgress = status is AppUpdateStatus.Checking || status is AppUpdateStatus.Downloading
    val progressFraction = (status as? AppUpdateStatus.Downloading)?.let { dl ->
        if (dl.totalBytes > 0L) (dl.downloadedBytes.toFloat() / dl.totalBytes.toFloat()).coerceIn(0f, 1f) else null
    }
    val hasReleasePage = status is AppUpdateStatus.UpdateAvailable ||
        status is AppUpdateStatus.Downloading ||
        status is AppUpdateStatus.ReadyToInstall

    return AboutUpdateCardState(
        sectionTitle = stringResource(R.string.app_update_section_title),
        statusText = statusText,
        detailText = detailText,
        channelLabel = stringResource(R.string.app_update_channel_label),
        stableChannelLabel = stringResource(R.string.app_update_channel_stable),
        nightlyChannelLabel = stringResource(R.string.app_update_channel_nightly),
        selectedChannel = selectedOption,
        autoCheckLabel = stringResource(R.string.app_update_auto_check_label),
        autoCheckDescription = stringResource(R.string.app_update_auto_check_description),
        autoCheckEnabled = updateState.preferences.autoCheckEnabled,
        primaryActionLabel = primaryActionLabel,
        primaryActionEnabled = !inProgress,
        isActionInProgress = inProgress,
        progressFraction = progressFraction,
        releasePageActionLabel = if (hasReleasePage) stringResource(R.string.app_update_cta_release_page) else null,
        mirrorProxyLabel = stringResource(R.string.app_update_mirror_proxy_label),
        mirrorProxyDescription = stringResource(R.string.app_update_mirror_proxy_description),
        mirrorProxyEnabled = updateState.preferences.useMirrorProxy,
    )
}

@Composable
private fun resolveUpdateStatusText(updateState: AppUpdateCoordinatorState): String =
    when (val s = updateState.status) {
        AppUpdateStatus.Idle -> {
            val lastChecked = updateState.preferences.lastCheckedAtEpochMs
            if (lastChecked > 0L) {
                val formatted = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                    .format(Date(lastChecked))
                stringResource(R.string.app_update_status_idle_last_checked, formatted)
            } else {
                stringResource(R.string.app_update_status_idle)
            }
        }
        AppUpdateStatus.Checking -> stringResource(R.string.app_update_status_checking)
        is AppUpdateStatus.UpToDate -> stringResource(R.string.app_update_status_up_to_date)
        is AppUpdateStatus.UpdateAvailable ->
            stringResource(R.string.app_update_status_available, s.release.displayVersionLabel())
        is AppUpdateStatus.Downloading -> {
            val label = s.release.displayVersionLabel()
            if (s.totalBytes > 0L) {
                val percent = ((s.downloadedBytes * PERCENT_SCALE) / s.totalBytes).toInt().coerceIn(0, PERCENT_SCALE)
                stringResource(R.string.app_update_status_downloading, label, percent)
            } else {
                stringResource(R.string.app_update_status_downloading_indeterminate, label)
            }
        }
        is AppUpdateStatus.ReadyToInstall ->
            stringResource(R.string.app_update_status_ready_to_install, s.release.displayVersionLabel())
        is AppUpdateStatus.Failed -> resolveUpdateErrorText(s.reason)
    }

@Composable
private fun resolveUpdateErrorText(reason: AppUpdateFailure): String = when (reason) {
    AppUpdateFailure.NETWORK_ERROR -> stringResource(R.string.app_update_error_network)
    AppUpdateFailure.INVALID_MANIFEST -> stringResource(R.string.app_update_error_manifest)
    AppUpdateFailure.CHECKSUM_MISMATCH -> stringResource(R.string.app_update_error_checksum)
    AppUpdateFailure.INCOMPATIBLE_PACKAGE -> stringResource(R.string.app_update_error_incompatible)
    AppUpdateFailure.STORAGE_ERROR -> stringResource(R.string.app_update_error_storage)
    AppUpdateFailure.INSTALL_PERMISSION_REQUIRED -> stringResource(R.string.app_update_error_permission)
    AppUpdateFailure.INSTALL_LAUNCH_FAILED -> stringResource(R.string.app_update_error_install_launch)
}

private fun compactReleaseNotes(raw: String): String? = raw
    .lineSequence()
    .map { it.trim() }
    .filter { it.isNotEmpty() }
    .joinToString(separator = "\n")
    .ifBlank { null }

private val ABOUT_ICON_SIZE = 64.dp
private val ABOUT_ICON_CORNER_RADIUS = 16.dp
private val ABOUT_ICON_GLYPH_SIZE = 44.dp
private const val PERCENT_SCALE = 100

/**
 * Outbound web links opened from the About screen.
 *
 * `internal` rather than file-private so `AboutLinksTest` can assert they still
 * resolve: both are hand-written strings that no compiler check covers, and the
 * privacy link additionally depends on a file living outside this module (the
 * repository `PRIVACY.md`). A rename on either side silently turns the
 * user-facing button into a link to nowhere, which is exactly what the guard
 * exists to catch.
 */
internal object AboutLinks {

    /** Public GitHub page for manually downloading the latest stable APK. */
    const val DOWNLOAD_URL = "${RepositoryLinks.REPOSITORY_URL}/releases/latest"

    /** Public Apache 2.0 license URL — same the manifest already declares via `license_url`. */
    const val LICENSE_URL = "https://www.apache.org/licenses/LICENSE-2.0"

    /**
     * Privacy policy URL — the standalone `PRIVACY.md` at the repository root.
     *
     * This is the same URL submitted to the app stores as the privacy-policy
     * link, so the three surfaces (store listing, README, About screen) resolve
     * to one document rather than three drifting descriptions. It deliberately
     * no longer points at a README heading anchor: an anchor silently survives
     * the heading being renamed, landing the user at the top of an unrelated
     * page, and a store review will not accept a fragment link into a README.
     *
     * It stays pinned to the default branch while the documentation links of
     * `DocumentationLinks` are pinned to the installed version's tag, and the
     * difference is deliberate. What binds a user is the *current* privacy
     * policy, not the edition that happened to be current when they installed;
     * and this same URL is filed with the app stores, where a link that moved
     * with every release would be a link that breaks.
     */
    val PRIVACY_URL: String = RepositoryLinks.legalDocumentUrl("PRIVACY.md")
}

/**
 * Hand-maintained acknowledgments for the third-party components bundled in the
 * released APK/AAB, the original Knotwork project, and the bundled fonts.
 *
 * This list is the user-facing companion of the repository `NOTICE` file and is
 * reconciled against the actual `gradle/libs.versions.toml` runtime dependency
 * set. It intentionally excludes test-only artifacts
 * (MockK, Roborazzi, Robolectric, JUnit, org.json) since they are not
 * distributed with the application. `internal` so the
 * `AboutAcknowledgmentsTest` drift guard can read it.
 */
internal object AboutAcknowledgments {
    /** SPDX-style label for components under the Apache License 2.0. */
    private const val APACHE_2_0 = "Apache 2.0"

    /** Puts the original project ahead of the dependency notices. */
    fun withUpstreamCredit(name: String): List<AcknowledgmentEntry> =
        listOf(AcknowledgmentEntry(name = name, license = APACHE_2_0)) + ENTRIES

    val ENTRIES: List<AcknowledgmentEntry> = listOf(
        AcknowledgmentEntry(name = "Jetpack Compose", license = APACHE_2_0),
        AcknowledgmentEntry(name = "AndroidX Jetpack", license = APACHE_2_0),
        AcknowledgmentEntry(name = "Kotlin Coroutines", license = APACHE_2_0),
        AcknowledgmentEntry(name = "Hilt", license = APACHE_2_0),
        AcknowledgmentEntry(name = "Room", license = APACHE_2_0),
        AcknowledgmentEntry(name = "AppFunctions", license = APACHE_2_0),
        AcknowledgmentEntry(name = "LiteRT-LM", license = APACHE_2_0),
        AcknowledgmentEntry(name = "MediaPipe", license = APACHE_2_0),
        AcknowledgmentEntry(name = "Universal Sentence Encoder", license = APACHE_2_0),
        AcknowledgmentEntry(name = "Koog", license = APACHE_2_0),
        AcknowledgmentEntry(name = "Ktor", license = APACHE_2_0),
        AcknowledgmentEntry(name = "OkHttp", license = APACHE_2_0),
        AcknowledgmentEntry(name = "Gson", license = APACHE_2_0),
        AcknowledgmentEntry(name = "Multiplatform Markdown Renderer", license = APACHE_2_0),
        AcknowledgmentEntry(name = "Timber", license = APACHE_2_0),
        AcknowledgmentEntry(name = "ProcessPhoenix", license = APACHE_2_0),
        AcknowledgmentEntry(name = "Firebase Crashlytics", license = APACHE_2_0),
        AcknowledgmentEntry(name = "SQLCipher", license = "BSD-3-Clause"),
        AcknowledgmentEntry(name = "Inter", license = "SIL OFL 1.1"),
        AcknowledgmentEntry(name = "JetBrains Mono", license = "SIL OFL 1.1"),
    )
}
