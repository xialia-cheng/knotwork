package app.knotwork.android.data.update

import app.knotwork.android.domain.models.AppUpdateChannel
import app.knotwork.android.domain.models.AppUpdateFailure
import app.knotwork.android.domain.models.AppUpdateRelease
import app.knotwork.android.domain.models.AppUpdateStatus
import app.knotwork.android.domain.models.InstalledAppBuild
import app.knotwork.android.domain.repositories.AppUpdateDownloadResult
import app.knotwork.android.domain.repositories.AppUpdateFetchResult
import app.knotwork.android.domain.repositories.AppUpdatePreferences
import app.knotwork.android.domain.repositories.AppUpdatePreferencesRepository
import app.knotwork.android.domain.repositories.AppUpdateRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Unit tests for [AppUpdateCoordinatorImpl] covering launch check throttling,
 * prompt dismissal persistence, channel switching, and download transitions.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AppUpdateCoordinatorImplTest {

    private lateinit var updateRepository: AppUpdateRepository
    private lateinit var preferencesRepository: AppUpdatePreferencesRepository
    private lateinit var prefsFlow: MutableStateFlow<AppUpdatePreferences>

    private var clockMs = 100_000_000L

    private val installed = InstalledAppBuild(
        versionName = "0.14.0",
        versionCode = 21,
        gitSha = "1111aaa",
        packageId = "me.lcfuns.zhiwen",
        isDebugBuild = false,
    )

    private val sampleRelease = AppUpdateRelease(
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
        assetUrl = "https://github.com/xialia-cheng/zhiwen/releases/download/v0.15.0/app.apk",
        assetSha256 = "a".repeat(64),
        assetSizeBytes = 1000L,
        releaseNotes = "New features",
        releasePageUrl = "https://github.com/xialia-cheng/zhiwen/releases/tag/v0.15.0",
    )

    @Before
    fun setUp() {
        updateRepository = mockk()
        preferencesRepository = mockk(relaxed = true)
        prefsFlow = MutableStateFlow(AppUpdatePreferences())
        every { updateRepository.installedBuild } returns installed
        every { updateRepository.findCachedApk(any()) } returns null
        every { preferencesRepository.preferences } returns prefsFlow
    }

    private fun buildCoordinator(scope: CoroutineScope): AppUpdateCoordinatorImpl = AppUpdateCoordinatorImpl(
        updateRepository = updateRepository,
        preferencesRepository = preferencesRepository,
        scope = scope,
        nowMillis = { clockMs },
    )

    @Test
    fun `checkOnAppLaunchIfDue skips when disabled or recently checked`() = runTest(UnconfinedTestDispatcher()) {
        prefsFlow.value = AppUpdatePreferences(autoCheckEnabled = false, lastCheckedAtEpochMs = 0L)
        val disabledCoord = buildCoordinator(backgroundScope)
        disabledCoord.checkOnAppLaunchIfDue()
        advanceUntilIdle()
        coVerify(exactly = 0) { updateRepository.checkForUpdate(any()) }

        prefsFlow.value = AppUpdatePreferences(autoCheckEnabled = true, lastCheckedAtEpochMs = clockMs - 60_000L)
        val recentCoord = buildCoordinator(backgroundScope)
        recentCoord.checkOnAppLaunchIfDue()
        advanceUntilIdle()
        coVerify(exactly = 0) { updateRepository.checkForUpdate(any()) }
    }

    @Test
    fun `checkOnAppLaunchIfDue shows prompt once when non-dismissed update exists`() =
        runTest(UnconfinedTestDispatcher()) {
            coEvery { updateRepository.checkForUpdate(AppUpdateChannel.STABLE) } returns
                AppUpdateFetchResult.UpdateAvailable(sampleRelease, clockMs)

            val coordinator = buildCoordinator(backgroundScope)
            coordinator.checkOnAppLaunchIfDue()
            advanceUntilIdle()

            assertTrue(coordinator.state.value.showStartupPrompt)
            assertEquals(AppUpdateStatus.UpdateAvailable(sampleRelease), coordinator.state.value.status)

            coordinator.dismissStartupPrompt(skipVersion = true)
            advanceUntilIdle()
            assertFalse(coordinator.state.value.showStartupPrompt)
            coVerify { preferencesRepository.setDismissedVersionKey(sampleRelease.revisionKey) }
        }

    @Test
    fun `downloadUpdate transitions through Downloading to ReadyToInstall`() = runTest(UnconfinedTestDispatcher()) {
        coEvery { updateRepository.downloadAndVerifyApk(sampleRelease, any()) } coAnswers {
            val onProgress = secondArg<(Long, Long) -> Unit>()
            onProgress(500L, 1000L)
            onProgress(1000L, 1000L)
            AppUpdateDownloadResult.VerifiedApk(sampleRelease, "/cache/updates/app.apk")
        }

        val coordinator = buildCoordinator(backgroundScope)
        coordinator.downloadUpdate(sampleRelease)
        advanceUntilIdle()

        val status = coordinator.state.value.status
        assertTrue(status is AppUpdateStatus.ReadyToInstall)
        assertEquals("/cache/updates/app.apk", (status as AppUpdateStatus.ReadyToInstall).filePath)
    }

    @Test
    fun `channel switch discards a pending update result`() = runTest(UnconfinedTestDispatcher()) {
        val pending = CompletableDeferred<AppUpdateFetchResult>()
        coEvery { updateRepository.checkForUpdate(AppUpdateChannel.STABLE) } coAnswers { pending.await() }
        coEvery { preferencesRepository.setChannel(any()) } coAnswers {
            prefsFlow.value = prefsFlow.value.copy(channel = firstArg())
        }

        val coordinator = buildCoordinator(backgroundScope)
        coordinator.checkOnAppLaunchIfDue()
        coVerify(exactly = 1) { updateRepository.checkForUpdate(AppUpdateChannel.STABLE) }

        coordinator.setChannel(AppUpdateChannel.NIGHTLY)
        coordinator.setChannel(AppUpdateChannel.STABLE)
        pending.complete(AppUpdateFetchResult.UpdateAvailable(sampleRelease, clockMs))
        advanceUntilIdle()

        assertEquals(AppUpdateStatus.Idle, coordinator.state.value.status)
        assertFalse(coordinator.state.value.showStartupPrompt)
        coVerify(exactly = 0) { preferencesRepository.setLastCheckedAtEpochMs(any()) }
    }

    @Test
    fun `setChannel updates preferences and resets status to Idle`() = runTest(UnconfinedTestDispatcher()) {
        coEvery { updateRepository.checkForUpdate(AppUpdateChannel.STABLE) } returns
            AppUpdateFetchResult.UpToDate(clockMs)

        val coordinator = buildCoordinator(backgroundScope)
        coordinator.checkForUpdatesNow()
        advanceUntilIdle()
        assertTrue(coordinator.state.value.status is AppUpdateStatus.UpToDate)

        coordinator.setChannel(AppUpdateChannel.NIGHTLY)
        advanceUntilIdle()
        assertEquals(AppUpdateStatus.Idle, coordinator.state.value.status)
        coVerify { preferencesRepository.setChannel(AppUpdateChannel.NIGHTLY) }
    }

    @Test
    fun `downloadUpdate awaits pending setUseMirrorProxy write before starting download`() =
        runTest(UnconfinedTestDispatcher()) {
            val mirrorWriteGate = CompletableDeferred<Unit>()
            var mirrorSavedBeforeDownload = false
            coEvery { preferencesRepository.setUseMirrorProxy(true) } coAnswers {
                mirrorWriteGate.await()
                prefsFlow.value = prefsFlow.value.copy(useMirrorProxy = true)
            }
            coEvery { updateRepository.downloadAndVerifyApk(sampleRelease, any()) } coAnswers {
                mirrorSavedBeforeDownload = prefsFlow.value.useMirrorProxy
                AppUpdateDownloadResult.VerifiedApk(sampleRelease, "/cache/updates/app.apk")
            }

            val coordinator = buildCoordinator(backgroundScope)
            coordinator.setUseMirrorProxy(true)
            coordinator.downloadUpdate(sampleRelease)
            mirrorWriteGate.complete(Unit)
            advanceUntilIdle()

            assertTrue(mirrorSavedBeforeDownload)
            assertTrue(coordinator.state.value.status is AppUpdateStatus.ReadyToInstall)
        }

    @Test
    fun `dismissStartupPrompt without skipping keeps active download running in background`() =
        runTest(UnconfinedTestDispatcher()) {
            val downloadGate = CompletableDeferred<AppUpdateDownloadResult>()
            coEvery { updateRepository.checkForUpdate(AppUpdateChannel.STABLE) } returns
                AppUpdateFetchResult.UpdateAvailable(sampleRelease, clockMs)
            coEvery { updateRepository.downloadAndVerifyApk(sampleRelease, any()) } coAnswers {
                downloadGate.await()
            }

            val coordinator = buildCoordinator(backgroundScope)
            coordinator.checkOnAppLaunchIfDue()
            advanceUntilIdle()
            assertTrue(coordinator.state.value.showStartupPrompt)

            coordinator.downloadUpdate(sampleRelease)
            assertTrue(coordinator.state.value.status is AppUpdateStatus.Downloading)

            coordinator.dismissStartupPrompt(skipVersion = false)
            assertFalse(coordinator.state.value.showStartupPrompt)
            assertTrue(coordinator.state.value.status is AppUpdateStatus.Downloading)

            downloadGate.complete(AppUpdateDownloadResult.VerifiedApk(sampleRelease, "/cache/updates/app.apk"))
            advanceUntilIdle()

            assertTrue(coordinator.state.value.status is AppUpdateStatus.ReadyToInstall)
            coVerify(exactly = 0) { preferencesRepository.setDismissedVersionKey(any()) }
        }

    @Test
    fun `dismissStartupPrompt with skipVersion persists revision key after download failure`() =
        runTest(UnconfinedTestDispatcher()) {
            coEvery { updateRepository.checkForUpdate(AppUpdateChannel.STABLE) } returns
                AppUpdateFetchResult.UpdateAvailable(sampleRelease, clockMs)
            coEvery { updateRepository.downloadAndVerifyApk(sampleRelease, any()) } returns
                AppUpdateDownloadResult.Failure(
                    error = AppUpdateFailure.NETWORK_ERROR,
                    message = "timeout",
                )

            val coordinator = buildCoordinator(backgroundScope)
            coordinator.checkOnAppLaunchIfDue()
            advanceUntilIdle()

            coordinator.downloadUpdate(sampleRelease)
            advanceUntilIdle()
            assertTrue(coordinator.state.value.status is AppUpdateStatus.Failed)
            assertTrue(coordinator.state.value.showStartupPrompt)

            coordinator.dismissStartupPrompt(skipVersion = true)
            advanceUntilIdle()

            assertFalse(coordinator.state.value.showStartupPrompt)
            coVerify { preferencesRepository.setDismissedVersionKey(sampleRelease.revisionKey) }
        }
}
