package app.knotwork.android.data.repositories

import android.content.Context
import app.knotwork.android.data.network.update.AppUpdateNetworkClient
import app.knotwork.android.domain.constants.TransientCacheDirectory
import app.knotwork.android.domain.models.AppUpdateChannel
import app.knotwork.android.domain.models.AppUpdateFailure
import app.knotwork.android.domain.models.AppUpdateRelease
import app.knotwork.android.domain.models.InstalledAppBuild
import app.knotwork.android.domain.repositories.AppUpdateDownloadResult
import app.knotwork.android.domain.repositories.AppUpdateFetchResult
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

/**
 * End-to-end JVM tests for [AppUpdateRepositoryImpl] and [AppUpdateNetworkClient]
 * backed by a local [MockWebServer].
 */
class AppUpdateRepositoryImplTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var context: Context
    private lateinit var activityTracker: NetworkActivityTrackerImpl
    private lateinit var repository: AppUpdateRepositoryImpl

    private val installed = InstalledAppBuild(
        versionName = "0.14.0",
        versionCode = 21,
        gitSha = "1111aaa",
        packageId = "me.lcfuns.zhiwen",
        isDebugBuild = false,
    )

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        context = mockk {
            every { cacheDir } returns tempFolder.root
            every { packageName } returns "me.lcfuns.zhiwen"
        }
        activityTracker = NetworkActivityTrackerImpl()
        val baseUrl = server.url("/").toString().trimEnd('/')
        val networkClient = AppUpdateNetworkClient(
            client = OkHttpClient(),
            networkActivityTracker = activityTracker,
            allowLoopbackHttp = true,
        )
        repository = AppUpdateRepositoryImpl(
            context = context,
            networkClient = networkClient,
            installedBuild = installed,
            endpoints = AppUpdateRepositoryImpl.UpdateEndpoints(
                stableManifestUrl = "$baseUrl/releases/latest/download/update-manifest.json",
                nightlyManifestUrl = "$baseUrl/releases/download/nightly/update-manifest.json",
                stableApiReleaseUrl = "$baseUrl/api/releases/latest",
                nightlyApiReleaseUrl = "$baseUrl/api/releases/tags/nightly",
            ),
            allowLoopbackHttp = true,
            nowMillis = { 123_456L },
        )
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun manifestJson(): String = """
        {
          "schemaVersion": 1,
          "channel": "stable",
          "tag": "v0.15.0",
          "versionName": "0.15.0",
          "versionCode": 22,
          "gitSha": "2222bbb",
          "shortSha": "2222bbb",
          "builtAt": "2026-12-01T00:00:00Z",
          "packageId": "me.lcfuns.zhiwen",
          "signing": "release",
          "assetName": "knotwork-0.15.0-foss-release.apk",
          "assetUrl": "${server.url("/apk/v0.15.0.apk")}",
          "assetSha256": "${"a".repeat(64)}",
          "assetSizeBytes": 128,
          "releaseNotes": "Highlights"
        }
    """.trimIndent()

    @Test
    fun `checkForUpdate parses update-manifest json and records network activity`() = runTest {
        server.enqueue(MockResponse.Builder().code(200).body(manifestJson()).build())

        val result = repository.checkForUpdate(AppUpdateChannel.STABLE)
        assertTrue(result is AppUpdateFetchResult.UpdateAvailable)
        val available = result as AppUpdateFetchResult.UpdateAvailable
        assertEquals("0.15.0", available.release.versionName)
        assertEquals(123_456L, available.checkedAtEpochMs)
        assertNotNull(activityTracker.lastOutboundAt.value)
    }

    @Test
    fun `a manifest cannot provide an update for a different channel`() = runTest {
        server.enqueue(MockResponse.Builder().code(200).body(manifestJson()).build())

        val result = repository.checkForUpdate(AppUpdateChannel.NIGHTLY)

        val failure = result as AppUpdateFetchResult.Failure
        assertEquals(AppUpdateFailure.INVALID_MANIFEST, failure.error)
    }

    @Test
    fun `checkForUpdate falls back to GitHub API and SHA256SUMS when manifest is 404`() = runTest {
        val digest = "f".repeat(64)
        val apiJson = """
            {
              "tag_name": "v0.15.0",
              "draft": false,
              "html_url": "https://github.com/xialia-cheng/zhiwen/releases/tag/v0.15.0",
              "body": "API notes",
              "assets": [
                {
                  "name": "knotwork-0.15.0-foss-release.apk",
                  "size": 64,
                  "browser_download_url": "${server.url("/apk/v0.15.0.apk")}"
                },
                {
                  "name": "SHA256SUMS.txt",
                  "size": 100,
                  "browser_download_url": "${server.url("/apk/SHA256SUMS.txt")}"
                }
              ]
            }
        """.trimIndent()
        server.enqueue(MockResponse.Builder().code(404).build())
        server.enqueue(MockResponse.Builder().code(200).body(apiJson).build())
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body("$digest  knotwork-0.15.0-foss-release.apk\n")
                .build(),
        )

        val result = repository.checkForUpdate(AppUpdateChannel.STABLE)
        assertTrue(result is AppUpdateFetchResult.UpdateAvailable)
        val release = (result as AppUpdateFetchResult.UpdateAvailable).release
        assertEquals(digest, release.assetSha256)
        assertEquals("API notes", release.releaseNotes)
    }

    @Test
    fun `downloadAndVerifyApk verifies sha256 writes cache file and reuses verified cache`() = runTest {
        val apkBytes = "synthetic-apk-binary-payload-v0.15.0".encodeToByteArray()
        val expectedSha = MessageDigest.getInstance("SHA-256")
            .digest(apkBytes)
            .joinToString(separator = "") { "%02x".format(it) }

        val release = sampleRelease(
            assetUrl = server.url("/download/app.apk").toString(),
            sha256 = expectedSha,
            size = apkBytes.size.toLong(),
        )

        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body(Buffer().write(apkBytes))
                .build(),
        )

        var lastProgress = 0L
        val first = repository.downloadAndVerifyApk(release) { downloaded, _ ->
            lastProgress = downloaded
        }
        assertTrue(first is AppUpdateDownloadResult.VerifiedApk)
        val verifiedPath = (first as AppUpdateDownloadResult.VerifiedApk).filePath
        assertTrue(File(verifiedPath).isFile)
        assertEquals(apkBytes.size.toLong(), lastProgress)
        assertEquals(verifiedPath, repository.findCachedApk(release))

        // Second call verifies local cached APK directly without touching MockWebServer.
        val second = repository.downloadAndVerifyApk(release) { _, _ -> }
        assertTrue(second is AppUpdateDownloadResult.VerifiedApk)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `downloadAndVerifyApk rejects corrupted digest and deletes part file`() = runTest {
        val apkBytes = "corrupted-apk-bytes".encodeToByteArray()
        val wrongSha = "0".repeat(64)
        val release = sampleRelease(
            assetUrl = server.url("/download/bad.apk").toString(),
            sha256 = wrongSha,
            size = apkBytes.size.toLong(),
        )

        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body(Buffer().write(apkBytes))
                .build(),
        )

        val result = repository.downloadAndVerifyApk(release) { _, _ -> }
        assertTrue(result is AppUpdateDownloadResult.Failure)
        assertEquals(AppUpdateFailure.CHECKSUM_MISMATCH, (result as AppUpdateDownloadResult.Failure).error)
        assertNull(repository.findCachedApk(release))
        val updatesDir = File(tempFolder.root, TransientCacheDirectory.APP_UPDATE.dirName)
        assertTrue(updatesDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `downloadAndVerifyApk resumes via HTTP Range when part file already exists`() = runTest {
        val part1 = "first-half-of-apk-".encodeToByteArray()
        val part2 = "second-half-of-apk-payload".encodeToByteArray()
        val fullApk = part1 + part2
        val expectedSha = MessageDigest.getInstance("SHA-256")
            .digest(fullApk)
            .joinToString(separator = "") { "%02x".format(it) }

        val release = sampleRelease(
            assetUrl = server.url("/download/resumable.apk").toString(),
            sha256 = expectedSha,
            size = fullApk.size.toLong(),
        )
        val updatesDir = File(tempFolder.root, TransientCacheDirectory.APP_UPDATE.dirName).apply { mkdirs() }
        val partFile = File(updatesDir, "knotwork-update-stable-${expectedSha.take(16)}.apk.part")
        partFile.writeBytes(part1)

        server.enqueue(
            MockResponse.Builder()
                .code(206)
                .body(Buffer().write(part2))
                .build(),
        )

        val progress = mutableListOf<Long>()
        val result = repository.downloadAndVerifyApk(release) { downloaded, _ ->
            progress.add(downloaded)
        }

        assertTrue(result is AppUpdateDownloadResult.VerifiedApk)
        val recorded = server.takeRequest()
        assertEquals("bytes=${part1.size}-", recorded.headers["Range"])
        assertEquals(fullApk.size.toLong(), progress.last())
        assertTrue(File((result as AppUpdateDownloadResult.VerifiedApk).filePath).readBytes().contentEquals(fullApk))
    }

    private fun sampleRelease(assetUrl: String, sha256: String, size: Long): AppUpdateRelease = AppUpdateRelease(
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
        assetUrl = assetUrl,
        assetSha256 = sha256,
        assetSizeBytes = size,
        releaseNotes = "",
        releasePageUrl = "https://github.com/xialia-cheng/zhiwen/releases/tag/v0.15.0",
    )
}
