package app.knotwork.android.data.update

import android.content.Context
import app.knotwork.android.di.ApplicationScope
import app.knotwork.android.domain.models.AppUpdateChannel
import app.knotwork.android.domain.models.AppUpdateFailure
import app.knotwork.android.domain.models.AppUpdateRelease
import app.knotwork.android.domain.models.AppUpdateStatus
import app.knotwork.android.domain.repositories.AppUpdateDownloadResult
import app.knotwork.android.domain.repositories.AppUpdateFetchResult
import app.knotwork.android.domain.repositories.AppUpdatePreferences
import app.knotwork.android.domain.repositories.AppUpdatePreferencesRepository
import app.knotwork.android.domain.repositories.AppUpdateRepository
import app.knotwork.android.domain.services.AppUpdateCoordinator
import app.knotwork.android.domain.services.AppUpdateCoordinatorState
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Application-lifetime coordinator managing throttled startup checks, manual
 * update checks, background APK verification, and dialog dismissal state.
 */
@Singleton
class AppUpdateCoordinatorImpl internal constructor(
    private val updateRepository: AppUpdateRepository,
    private val preferencesRepository: AppUpdatePreferencesRepository,
    private val scope: CoroutineScope,
    private val nowMillis: () -> Long,
    private val downloadNotifier: AppUpdateDownloadNotifier = NoOpAppUpdateDownloadNotifier,
) : AppUpdateCoordinator {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        updateRepository: AppUpdateRepository,
        preferencesRepository: AppUpdatePreferencesRepository,
        @ApplicationScope scope: CoroutineScope,
    ) : this(
        updateRepository = updateRepository,
        preferencesRepository = preferencesRepository,
        scope = scope,
        nowMillis = System::currentTimeMillis,
        downloadNotifier = AndroidAppUpdateDownloadNotifier(context),
    )

    private val checkMutex = Mutex()
    private val channelMutex = Mutex()
    private var channelRevision = 0L
    private val downloadMutex = Mutex()
    private val statusFlow = MutableStateFlow<AppUpdateStatus>(AppUpdateStatus.Idle)
    private val showStartupPromptFlow = MutableStateFlow(false)
    private var launchCheckTriggered = false
    private var activeDownloadJob: Job? = null
    private var mirrorProxyUpdateJob: Job? = null

    override val state: StateFlow<AppUpdateCoordinatorState> = combine(
        preferencesRepository.preferences,
        statusFlow,
        showStartupPromptFlow,
    ) { prefs, status, showPrompt ->
        AppUpdateCoordinatorState(
            installedBuild = updateRepository.installedBuild,
            preferences = prefs,
            status = status,
            showStartupPrompt = showPrompt,
        )
    }.stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = AppUpdateCoordinatorState(
            installedBuild = updateRepository.installedBuild,
            preferences = AppUpdatePreferences(
                channel = AppUpdateChannel.defaultForBuild(updateRepository.installedBuild.isDebugBuild),
            ),
        ),
    )

    override fun checkOnAppLaunchIfDue() {
        if (launchCheckTriggered) return
        launchCheckTriggered = true
        scope.launch {
            val prefs = preferencesRepository.preferences.first()
            if (!prefs.autoCheckEnabled) return@launch
            val elapsed = (nowMillis() - prefs.lastCheckedAtEpochMs).coerceAtLeast(0L)
            if (prefs.lastCheckedAtEpochMs > 0L && elapsed < AUTO_CHECK_INTERVAL_MS) return@launch
            runCheck(channel = prefs.channel, dismissedVersionKey = prefs.dismissedVersionKey, isManual = false)
        }
    }

    override fun checkForUpdatesNow() {
        scope.launch {
            val prefs = preferencesRepository.preferences.first()
            runCheck(channel = prefs.channel, dismissedVersionKey = null, isManual = true)
        }
    }

    override fun setAutoCheckEnabled(enabled: Boolean) {
        scope.launch {
            preferencesRepository.setAutoCheckEnabled(enabled)
        }
    }

    override fun setUseMirrorProxy(enabled: Boolean) {
        mirrorProxyUpdateJob = scope.launch {
            preferencesRepository.setUseMirrorProxy(enabled)
        }
    }

    override fun setMirrorProxyPrefix(prefix: String) {
        scope.launch {
            preferencesRepository.setMirrorProxyPrefix(prefix)
        }
    }

    override fun setChannel(channel: AppUpdateChannel) {
        scope.launch {
            channelMutex.withLock {
                channelRevision++
                activeDownloadJob?.cancel()
                activeDownloadJob = null
                downloadNotifier.cancel()
                preferencesRepository.setChannel(channel)
                preferencesRepository.setDismissedVersionKey(null)
                showStartupPromptFlow.value = false
                statusFlow.value = AppUpdateStatus.Idle
            }
        }
    }

    override fun downloadUpdate(release: AppUpdateRelease) {
        if (activeDownloadJob?.isActive == true) return
        activeDownloadJob = scope.launch {
            if (!downloadMutex.tryLock()) return@launch
            var completedWithApk = false
            try {
                mirrorProxyUpdateJob?.join()
                statusFlow.value = AppUpdateStatus.Downloading(
                    release = release,
                    downloadedBytes = 0L,
                    totalBytes = release.assetSizeBytes,
                )
                downloadNotifier.showProgress(release.displayVersionLabel(), 0L, release.assetSizeBytes)
                val result = updateRepository.downloadAndVerifyApk(release) { downloaded, total ->
                    val effectiveTotal = if (total > 0L) total else release.assetSizeBytes
                    statusFlow.value = AppUpdateStatus.Downloading(
                        release = release,
                        downloadedBytes = downloaded,
                        totalBytes = effectiveTotal,
                    )
                    downloadNotifier.showProgress(release.displayVersionLabel(), downloaded, effectiveTotal)
                }
                statusFlow.value = when (result) {
                    is AppUpdateDownloadResult.VerifiedApk -> {
                        completedWithApk = true
                        downloadNotifier.showCompleted(result.release.displayVersionLabel(), result.filePath)
                        AppUpdateStatus.ReadyToInstall(release = result.release, filePath = result.filePath)
                    }
                    is AppUpdateDownloadResult.Failure -> AppUpdateStatus.Failed(
                        reason = result.error,
                        detail = result.message,
                        release = release,
                    )
                }
            } finally {
                if (!completedWithApk) downloadNotifier.cancel()
                downloadMutex.unlock()
            }
        }
    }

    override fun dismissStartupPrompt(skipVersion: Boolean) {
        val currentRelease = when (val current = statusFlow.value) {
            is AppUpdateStatus.UpdateAvailable -> current.release
            is AppUpdateStatus.ReadyToInstall -> current.release
            is AppUpdateStatus.Failed -> current.release
            else -> null
        }
        showStartupPromptFlow.value = false
        if (skipVersion && currentRelease != null) {
            scope.launch {
                preferencesRepository.setDismissedVersionKey(currentRelease.revisionKey)
            }
        }
    }

    override fun reportInstallFailure(failure: AppUpdateFailure) {
        if (failure == AppUpdateFailure.INSTALL_PERMISSION_REQUIRED) return
        statusFlow.value = AppUpdateStatus.Failed(reason = failure)
    }

    private suspend fun runCheck(channel: AppUpdateChannel, dismissedVersionKey: String?, isManual: Boolean) {
        if (!checkMutex.tryLock()) return
        try {
            val revision = channelMutex.withLock {
                if (preferencesRepository.preferences.first().channel != channel) return
                if (isManual) statusFlow.value = AppUpdateStatus.Checking
                channelRevision
            }
            val result = updateRepository.checkForUpdate(channel)
            // A response belongs to the selection that initiated it, even if the user
            // switched away and then returned to the same channel while the request ran.
            channelMutex.withLock {
                if (revision == channelRevision) publishCheckResult(result, dismissedVersionKey, isManual)
            }
        } finally {
            checkMutex.unlock()
        }
    }

    private suspend fun publishCheckResult(
        result: AppUpdateFetchResult,
        dismissedVersionKey: String?,
        isManual: Boolean,
    ) {
        when (result) {
            is AppUpdateFetchResult.UpToDate -> {
                preferencesRepository.setLastCheckedAtEpochMs(result.checkedAtEpochMs)
                statusFlow.value = AppUpdateStatus.UpToDate(result.checkedAtEpochMs)
            }
            is AppUpdateFetchResult.UpdateAvailable -> {
                preferencesRepository.setLastCheckedAtEpochMs(result.checkedAtEpochMs)
                val cachedPath = updateRepository.findCachedApk(result.release)
                statusFlow.value = if (cachedPath != null) {
                    AppUpdateStatus.ReadyToInstall(release = result.release, filePath = cachedPath)
                } else {
                    AppUpdateStatus.UpdateAvailable(release = result.release)
                }
                if (!isManual && result.release.revisionKey != dismissedVersionKey) {
                    showStartupPromptFlow.value = true
                }
            }
            is AppUpdateFetchResult.Failure -> {
                if (isManual) {
                    statusFlow.value = AppUpdateStatus.Failed(reason = result.error, detail = result.message)
                }
            }
        }
    }

    internal companion object {
        const val AUTO_CHECK_INTERVAL_MS: Long = 6L * 60L * 60L * 1_000L
    }
}
