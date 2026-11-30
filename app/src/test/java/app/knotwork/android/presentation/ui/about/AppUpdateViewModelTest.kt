package app.knotwork.android.presentation.ui.about

import app.knotwork.android.domain.models.AppUpdateChannel
import app.knotwork.android.domain.models.AppUpdateFailure
import app.knotwork.android.domain.models.AppUpdateRelease
import app.knotwork.android.domain.models.InstalledAppBuild
import app.knotwork.android.domain.services.AppUpdateCoordinator
import app.knotwork.android.domain.services.AppUpdateCoordinatorState
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test

/**
 * Unit tests for [AppUpdateViewModel] delegation to [AppUpdateCoordinator].
 */
class AppUpdateViewModelTest {

    private lateinit var coordinator: AppUpdateCoordinator
    private lateinit var viewModel: AppUpdateViewModel
    private lateinit var stateFlow: MutableStateFlow<AppUpdateCoordinatorState>

    private val release = AppUpdateRelease(
        channel = AppUpdateChannel.STABLE,
        tag = "v0.15.0",
        versionName = "0.15.0",
        versionCode = 22,
        gitSha = "2222bbb",
        shortSha = "2222bbb",
        builtAt = "2026-12-01T00:00:00Z",
        packageId = "me.lcfuns.zhiwen",
        signing = "release",
        assetName = "knotwork-0.15.0-foss-release.apk",
        assetUrl = "https://github.com/xialia-cheng/knotwork/releases/download/v0.15.0/app.apk",
        assetSha256 = "a".repeat(64),
        assetSizeBytes = 1000L,
        releaseNotes = "",
        releasePageUrl = "https://github.com/xialia-cheng/knotwork/releases/tag/v0.15.0",
    )

    @Before
    fun setUp() {
        stateFlow = MutableStateFlow(
            AppUpdateCoordinatorState(
                installedBuild = InstalledAppBuild(
                    versionName = "0.14.0",
                    versionCode = 21,
                    gitSha = "1111aaa",
                    packageId = "me.lcfuns.zhiwen",
                    isDebugBuild = false,
                ),
            ),
        )
        coordinator = mockk(relaxed = true)
        every { coordinator.state } returns stateFlow
        viewModel = AppUpdateViewModel(coordinator)
    }

    @Test
    fun `exposes coordinator state and forwards actions cleanly`() {
        assertSame(stateFlow, viewModel.state)

        viewModel.checkForUpdatesNow()
        viewModel.selectChannel(AppUpdateChannel.NIGHTLY)
        viewModel.setAutoCheckEnabled(false)
        viewModel.downloadUpdate(release)
        viewModel.reportInstallFailure(AppUpdateFailure.INSTALL_LAUNCH_FAILED)

        verify {
            coordinator.checkForUpdatesNow()
            coordinator.setChannel(AppUpdateChannel.NIGHTLY)
            coordinator.setAutoCheckEnabled(false)
            coordinator.downloadUpdate(release)
            coordinator.reportInstallFailure(AppUpdateFailure.INSTALL_LAUNCH_FAILED)
        }
    }
}
