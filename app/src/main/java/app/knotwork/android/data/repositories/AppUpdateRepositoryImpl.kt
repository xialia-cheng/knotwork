package app.knotwork.android.data.repositories

import android.content.Context
import app.knotwork.android.BuildConfig
import app.knotwork.android.data.local.PathContainment
import app.knotwork.android.data.network.update.AppUpdateNetworkClient
import app.knotwork.android.data.network.update.UpdateManifestParser
import app.knotwork.android.domain.constants.RepositoryLinks
import app.knotwork.android.domain.constants.TransientCacheDirectory
import app.knotwork.android.domain.models.AppUpdateChannel
import app.knotwork.android.domain.models.AppUpdateFailure
import app.knotwork.android.domain.models.AppUpdateRelease
import app.knotwork.android.domain.models.AppUpdateVersionComparator
import app.knotwork.android.domain.models.InstalledAppBuild
import app.knotwork.android.domain.repositories.AppUpdateDownloadResult
import app.knotwork.android.domain.repositories.AppUpdateFetchResult
import app.knotwork.android.domain.repositories.AppUpdatePreferencesRepository
import app.knotwork.android.domain.repositories.AppUpdateRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Fetches GitHub Release update manifests (with REST API + `SHA256SUMS.txt` fallback),
 * compares remote builds to [installedBuild], and stores SHA-256 verified APKs inside
 * [TransientCacheDirectory.APP_UPDATE].
 */
@Singleton
class AppUpdateRepositoryImpl internal constructor(
    private val context: Context,
    private val networkClient: AppUpdateNetworkClient,
    override val installedBuild: InstalledAppBuild,
    private val endpoints: UpdateEndpoints,
    private val allowLoopbackHttp: Boolean,
    private val nowMillis: () -> Long,
    private val preferencesRepository: AppUpdatePreferencesRepository? = null,
) : AppUpdateRepository {

    /** Production Hilt constructor reading build identity from [BuildConfig] and [RepositoryLinks]. */
    @Inject
    constructor(
        @ApplicationContext context: Context,
        networkClient: AppUpdateNetworkClient,
        preferencesRepository: AppUpdatePreferencesRepository,
    ) : this(
        context = context,
        networkClient = networkClient,
        installedBuild = InstalledAppBuild(
            versionName = BuildConfig.VERSION_NAME,
            versionCode = BuildConfig.VERSION_CODE,
            gitSha = BuildConfig.GIT_SHA,
            packageId = context.packageName,
            isDebugBuild = BuildConfig.DEBUG,
        ),
        endpoints = UpdateEndpoints(
            stableManifestUrl = RepositoryLinks.latestReleaseManifestUrl(),
            nightlyManifestUrl = RepositoryLinks.tagReleaseManifestUrl(RepositoryLinks.NIGHTLY_RELEASE_TAG),
            stableApiReleaseUrl = "${RepositoryLinks.GITHUB_API_REPOSITORY_URL}/releases/latest",
            nightlyApiReleaseUrl =
            "${RepositoryLinks.GITHUB_API_REPOSITORY_URL}/releases/tags/${RepositoryLinks.NIGHTLY_RELEASE_TAG}",
        ),
        allowLoopbackHttp = false,
        nowMillis = System::currentTimeMillis,
        preferencesRepository = preferencesRepository,
    )

    internal data class UpdateEndpoints(
        val stableManifestUrl: String,
        val nightlyManifestUrl: String,
        val stableApiReleaseUrl: String,
        val nightlyApiReleaseUrl: String,
    )

    override suspend fun checkForUpdate(channel: AppUpdateChannel): AppUpdateFetchResult {
        val checkedAt = nowMillis()
        val rawManifestUrl = when (channel) {
            AppUpdateChannel.STABLE -> endpoints.stableManifestUrl
            AppUpdateChannel.NIGHTLY -> endpoints.nightlyManifestUrl
        }
        val manifestUrl = UpdateManifestParser.applyMirrorProxy(
            url = rawManifestUrl,
            mirrorPrefix = activeMirrorPrefix(),
            allowLoopbackHttp = allowLoopbackHttp,
        )
        return when (val manifestResult = networkClient.fetchText(manifestUrl)) {
            is AppUpdateNetworkClient.TextResponse.Success -> {
                val parsed = UpdateManifestParser.parseManifestJson(
                    rawJson = manifestResult.body,
                    allowLoopbackHttp = allowLoopbackHttp,
                )
                if (parsed == null || parsed.channel != channel) {
                    AppUpdateFetchResult.Failure(
                        error = AppUpdateFailure.INVALID_MANIFEST,
                        message = "Manifest format check failed",
                    )
                } else {
                    evaluateCandidate(parsed, checkedAt)
                }
            }
            AppUpdateNetworkClient.TextResponse.NotFound -> checkGitHubApiFallback(channel, checkedAt)
            is AppUpdateNetworkClient.TextResponse.Error -> {
                AppUpdateFetchResult.Failure(error = manifestResult.reason, message = manifestResult.detail)
            }
        }
    }

    override suspend fun downloadAndVerifyApk(
        release: AppUpdateRelease,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): AppUpdateDownloadResult {
        val preflightFailure = validateDownloadRequest(release)
        if (preflightFailure != null) return preflightFailure

        val expectedSha = UpdateManifestParser.normalizeSha256(release.assetSha256)!!
        val updatesDir = updatesDirectory()
        val finalFile = apkTargetFile(updatesDir = updatesDir, release = release)
        val partFile = finalFile?.let {
            PathContainment.childOrNull(candidate = File(updatesDir, "${it.name}.part"), root = updatesDir)
        }
        return if (finalFile == null || partFile == null) {
            AppUpdateDownloadResult.Failure(error = AppUpdateFailure.STORAGE_ERROR)
        } else {
            executeVerifiedDownload(
                release = release,
                updatesDir = updatesDir,
                finalFile = finalFile,
                partFile = partFile,
                expectedSha = expectedSha,
                onProgress = onProgress,
            )
        }
    }

    private fun validateDownloadRequest(release: AppUpdateRelease): AppUpdateDownloadResult.Failure? = when {
        !AppUpdateVersionComparator.isPackageCompatible(installedBuild, release) ->
            AppUpdateDownloadResult.Failure(
                error = AppUpdateFailure.INCOMPATIBLE_PACKAGE,
                message = "Package ID mismatch (${release.packageId} != ${installedBuild.packageId})",
            )
        UpdateManifestParser.normalizeSha256(release.assetSha256) == null ->
            AppUpdateDownloadResult.Failure(
                error = AppUpdateFailure.INVALID_MANIFEST,
                message = "Release manifest missing SHA-256 digest",
            )
        else -> null
    }

    private suspend fun executeVerifiedDownload(
        release: AppUpdateRelease,
        updatesDir: File,
        finalFile: File,
        partFile: File,
        expectedSha: String,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): AppUpdateDownloadResult {
        if (verifyExistingApk(finalFile = finalFile, expectedSha = expectedSha)) {
            val len = finalFile.length()
            onProgress(len, len)
            return AppUpdateDownloadResult.VerifiedApk(release = release, filePath = finalFile.absolutePath)
        }

        cleanupPreviousApks(updatesDir = updatesDir, keepFiles = setOf(finalFile, partFile))

        val downloadUrl = UpdateManifestParser.applyMirrorProxy(
            url = release.assetUrl,
            mirrorPrefix = activeMirrorPrefix(),
            allowLoopbackHttp = allowLoopbackHttp,
        )
        return when (
            val download = networkClient.downloadAndVerify(
                url = downloadUrl,
                partFile = partFile,
                expectedSha256 = expectedSha,
                onProgress = onProgress,
            )
        ) {
            AppUpdateNetworkClient.BinaryDownloadResponse.Verified -> {
                if (finalFile.exists()) finalFile.delete()
                if (!partFile.renameTo(finalFile)) {
                    partFile.delete()
                    AppUpdateDownloadResult.Failure(error = AppUpdateFailure.STORAGE_ERROR)
                } else {
                    AppUpdateDownloadResult.VerifiedApk(release = release, filePath = finalFile.absolutePath)
                }
            }
            is AppUpdateNetworkClient.BinaryDownloadResponse.Error -> {
                if (download.reason == AppUpdateFailure.CHECKSUM_MISMATCH ||
                    download.reason == AppUpdateFailure.INVALID_MANIFEST
                ) {
                    partFile.delete()
                }
                AppUpdateDownloadResult.Failure(error = download.reason, message = download.detail)
            }
        }
    }

    private suspend fun activeMirrorPrefix(): String? {
        val prefs = preferencesRepository?.preferences?.first() ?: return null
        if (!prefs.useMirrorProxy) return null
        return UpdateManifestParser.normalizeMirrorPrefix(
            rawPrefix = prefs.mirrorProxyPrefix,
            allowLoopbackHttp = allowLoopbackHttp,
        )
    }

    override fun findCachedApk(release: AppUpdateRelease): String? {
        val updatesDir = File(context.cacheDir, TransientCacheDirectory.APP_UPDATE.dirName)
        val target = apkTargetFile(updatesDir = updatesDir, release = release) ?: return null
        if (!target.isFile || target.length() <= 0L) return null
        if (release.assetSizeBytes > 0L && target.length() != release.assetSizeBytes) return null
        return target.absolutePath
    }

    override fun clearCachedApks() {
        val dir = File(context.cacheDir, TransientCacheDirectory.APP_UPDATE.dirName)
        dir.listFiles()?.forEach { it.deleteRecursively() }
    }

    private suspend fun checkGitHubApiFallback(channel: AppUpdateChannel, checkedAt: Long): AppUpdateFetchResult {
        val apiUrl = when (channel) {
            AppUpdateChannel.STABLE -> endpoints.stableApiReleaseUrl
            AppUpdateChannel.NIGHTLY -> endpoints.nightlyApiReleaseUrl
        }
        val apiResponse = networkClient.fetchText(apiUrl)
        return when (apiResponse) {
            is AppUpdateNetworkClient.TextResponse.Success -> {
                val fallback = UpdateManifestParser.parseGitHubReleaseFallbackJson(
                    rawJson = apiResponse.body,
                    channel = channel,
                    allowLoopbackHttp = allowLoopbackHttp,
                ) ?: return AppUpdateFetchResult.UpToDate(checkedAt)

                val resolved = resolveFallbackSha256(fallback)
                if (resolved.assetSha256.isEmpty()) {
                    return AppUpdateFetchResult.Failure(
                        error = AppUpdateFailure.INVALID_MANIFEST,
                        message = "Release asset has no SHA-256 verification digest",
                    )
                }
                evaluateCandidate(resolved, checkedAt)
            }
            AppUpdateNetworkClient.TextResponse.NotFound -> AppUpdateFetchResult.UpToDate(checkedAt)
            is AppUpdateNetworkClient.TextResponse.Error -> {
                AppUpdateFetchResult.Failure(error = apiResponse.reason, message = apiResponse.detail)
            }
        }
    }

    private suspend fun resolveFallbackSha256(fallback: UpdateManifestParser.GitHubReleaseFallback): AppUpdateRelease {
        if (fallback.release.assetSha256.isNotEmpty() || fallback.checksumsAssetUrl.isNullOrBlank()) {
            return fallback.release
        }
        return when (val sums = networkClient.fetchText(fallback.checksumsAssetUrl)) {
            is AppUpdateNetworkClient.TextResponse.Success -> {
                val digest = UpdateManifestParser.parseSha256ForAsset(
                    rawChecksums = sums.body,
                    assetName = fallback.release.assetName,
                ).orEmpty()
                fallback.release.copy(assetSha256 = digest)
            }
            else -> fallback.release
        }
    }

    private fun evaluateCandidate(release: AppUpdateRelease, checkedAt: Long): AppUpdateFetchResult {
        if (!AppUpdateVersionComparator.isNewerUpdate(installed = installedBuild, candidate = release)) {
            return AppUpdateFetchResult.UpToDate(checkedAtEpochMs = checkedAt)
        }
        if (!AppUpdateVersionComparator.isPackageCompatible(installed = installedBuild, candidate = release)) {
            return AppUpdateFetchResult.Failure(
                error = AppUpdateFailure.INCOMPATIBLE_PACKAGE,
                message = "Remote build targets ${release.packageId}; installed is ${installedBuild.packageId}",
            )
        }
        return AppUpdateFetchResult.UpdateAvailable(release = release, checkedAtEpochMs = checkedAt)
    }

    private fun updatesDirectory(): File =
        File(context.cacheDir, TransientCacheDirectory.APP_UPDATE.dirName).apply { mkdirs() }

    private fun apkTargetFile(updatesDir: File, release: AppUpdateRelease): File? {
        val shaPrefix = UpdateManifestParser.normalizeSha256(release.assetSha256)
            ?.take(CACHE_KEY_SHA_LEN)
            ?: release.revisionKey.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val fileName = "knotwork-update-${release.channel.wireName}-$shaPrefix.apk"
        return PathContainment.childOrNull(candidate = File(updatesDir, fileName), root = updatesDir)
    }

    private suspend fun verifyExistingApk(finalFile: File, expectedSha: String): Boolean = withContext(Dispatchers.IO) {
        if (!finalFile.isFile || finalFile.length() <= 0L) return@withContext false
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(VERIFY_BUFFER_BYTES)
            finalFile.inputStream().use { input ->
                while (true) {
                    val read = input.read(buf)
                    if (read == -1) break
                    digest.update(buf, 0, read)
                }
            }
            val actual = digest.digest().joinToString(separator = "") { "%02x".format(it) }
            val matches = actual.equals(expectedSha, ignoreCase = true)
            if (!matches) {
                Timber.w("Cached update APK checksum mismatch; removing stale cache")
                finalFile.delete()
            }
            matches
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            finalFile.delete()
            false
        }
    }

    private fun cleanupPreviousApks(updatesDir: File, keepFiles: Set<File>) {
        val keepPaths = keepFiles.mapTo(HashSet()) { it.absolutePath }
        updatesDir.listFiles()?.forEach { child ->
            if (child.absolutePath !in keepPaths) {
                child.deleteRecursively()
            }
        }
    }

    private companion object {
        const val CACHE_KEY_SHA_LEN = 16
        const val VERIFY_BUFFER_BYTES = 32 * 1024
    }
}
