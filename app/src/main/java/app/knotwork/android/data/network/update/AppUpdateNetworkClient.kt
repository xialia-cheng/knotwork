package app.knotwork.android.data.network.update

import app.knotwork.android.BuildConfig
import app.knotwork.android.domain.models.AppUpdateFailure
import app.knotwork.android.domain.repositories.NetworkActivityTracker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Dedicated OkHttp client wrapper for in-app update metadata fetches and verified
 * APK downloads. Isolated in `data/network/update/` so all HTTP egress sits in one
 * audited class (`NetworkEgressInventoryKonsistTest`).
 */
@Singleton
class AppUpdateNetworkClient internal constructor(
    private val client: OkHttpClient,
    private val networkActivityTracker: NetworkActivityTracker,
    private val allowLoopbackHttp: Boolean,
) {

    @Inject
    constructor(
        client: OkHttpClient,
        networkActivityTracker: NetworkActivityTracker,
    ) : this(
        client = client,
        networkActivityTracker = networkActivityTracker,
        allowLoopbackHttp = false,
    )

    /** Result of fetching a bounded UTF-8 text document (manifest JSON / checksums). */
    sealed interface TextResponse {
        /** Server returned 2xx with body text. */
        data class Success(val body: String) : TextResponse

        /** Server returned HTTP 404 (asset/tag absent). */
        data object NotFound : TextResponse

        /** Transport or protocol failure. */
        data class Error(val reason: AppUpdateFailure, val detail: String? = null) : TextResponse
    }

    /** Result of downloading a binary APK while computing and verifying SHA-256. */
    sealed interface BinaryDownloadResponse {
        /** Stream completed and matched the expected SHA-256 digest. */
        data object Verified : BinaryDownloadResponse

        /** Download, write, or digest check failed cleanly. */
        data class Error(val reason: AppUpdateFailure, val detail: String? = null) : BinaryDownloadResponse
    }

    /**
     * Executes a GET request to [url] and reads up to [maxBytes] UTF-8 bytes.
     */
    suspend fun fetchText(url: String, maxBytes: Long = MAX_METADATA_BYTES): TextResponse =
        withContext(Dispatchers.IO) {
            if (!UpdateManifestParser.isSafeDownloadUrl(url, allowLoopbackHttp = allowLoopbackHttp)) {
                return@withContext TextResponse.Error(
                    reason = AppUpdateFailure.INVALID_MANIFEST,
                    detail = "Unsafe update URL rejected",
                )
            }
            val request = Request.Builder()
                .url(url)
                .header("Accept", ACCEPT_HEADER)
                .header("User-Agent", userAgent())
                .build()

            networkActivityTracker.recordOutbound()
            try {
                client.newCall(request).execute().use { response ->
                    if (!UpdateManifestParser.isSafeDownloadUrl(
                            response.request.url.toString(),
                            allowLoopbackHttp = allowLoopbackHttp,
                        )
                    ) {
                        return@withContext TextResponse.Error(
                            reason = AppUpdateFailure.INVALID_MANIFEST,
                            detail = "Unsafe redirect target rejected",
                        )
                    }
                    when {
                        response.code == HTTP_NOT_FOUND -> TextResponse.NotFound
                        !response.isSuccessful -> {
                            Timber.w("Update metadata request failed with HTTP %d", response.code)
                            TextResponse.Error(
                                reason = AppUpdateFailure.NETWORK_ERROR,
                                detail = "HTTP ${response.code}",
                            )
                        }
                        else -> readBoundedBody(response, maxBytes)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                Timber.w(e, "Update metadata request failed with network IO error")
                TextResponse.Error(reason = AppUpdateFailure.NETWORK_ERROR, detail = e.message)
            }
        }

    /**
     * Streams [url] into [partFile] and verifies its lowercase hex digest matches
     * [expectedSha256]. Deletes [partFile] on mismatch, IO failure, or cancellation.
     */
    suspend fun downloadAndVerify(
        url: String,
        partFile: File,
        expectedSha256: String,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): BinaryDownloadResponse = withContext(Dispatchers.IO) {
        val normalizedExpected = UpdateManifestParser.normalizeSha256(expectedSha256)
            ?: return@withContext BinaryDownloadResponse.Error(
                reason = AppUpdateFailure.INVALID_MANIFEST,
                detail = "Missing SHA-256 digest for APK verification",
            )
        if (!UpdateManifestParser.isSafeDownloadUrl(url, allowLoopbackHttp = allowLoopbackHttp)) {
            return@withContext BinaryDownloadResponse.Error(
                reason = AppUpdateFailure.INVALID_MANIFEST,
                detail = "Unsafe APK download URL rejected",
            )
        }

        val request = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent())
            .build()

        networkActivityTracker.recordOutbound()
        var verified = false
        try {
            client.newCall(request).execute().use { response ->
                val result = handleBinaryDownloadResponse(
                    response = response,
                    partFile = partFile,
                    expectedSha256 = normalizedExpected,
                    onProgress = onProgress,
                )
                verified = result is BinaryDownloadResponse.Verified
                result
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Timber.w(e, "Update APK download failed during transfer")
            BinaryDownloadResponse.Error(reason = AppUpdateFailure.NETWORK_ERROR, detail = e.message)
        } finally {
            if (!verified) {
                partFile.delete()
            }
        }
    }

    private suspend fun handleBinaryDownloadResponse(
        response: Response,
        partFile: File,
        expectedSha256: String,
        onProgress: (Long, Long) -> Unit,
    ): BinaryDownloadResponse {
        if (!UpdateManifestParser.isSafeDownloadUrl(
                response.request.url.toString(),
                allowLoopbackHttp = allowLoopbackHttp,
            )
        ) {
            return BinaryDownloadResponse.Error(
                reason = AppUpdateFailure.INVALID_MANIFEST,
                detail = "Unsafe APK redirect rejected",
            )
        }
        if (!response.isSuccessful) {
            Timber.w("Update APK download failed with HTTP %d", response.code)
            return BinaryDownloadResponse.Error(
                reason = AppUpdateFailure.NETWORK_ERROR,
                detail = "HTTP ${response.code}",
            )
        }
        val body = response.body
        val totalBytes = body.contentLength().coerceAtLeast(0L)
        return streamAndVerifyDigest(
            body = body,
            partFile = partFile,
            expectedSha256 = expectedSha256,
            totalBytes = totalBytes,
            onProgress = onProgress,
        )
    }

    private fun readBoundedBody(response: Response, maxBytes: Long): TextResponse {
        val body = response.body
        val declared = body.contentLength()
        if (declared > maxBytes) {
            return TextResponse.Error(reason = AppUpdateFailure.INVALID_MANIFEST, detail = "Payload too large")
        }
        val source = body.source()
        val buffer = okio.Buffer()
        var total = 0L
        while (total <= maxBytes) {
            val read = source.read(buffer, minOf(CHUNK_BYTES.toLong(), maxBytes - total + 1))
            if (read == -1L) break
            total += read
        }
        if (total > maxBytes) {
            return TextResponse.Error(reason = AppUpdateFailure.INVALID_MANIFEST, detail = "Payload limit exceeded")
        }
        return TextResponse.Success(buffer.readUtf8())
    }

    private suspend fun streamAndVerifyDigest(
        body: okhttp3.ResponseBody,
        partFile: File,
        expectedSha256: String,
        totalBytes: Long,
        onProgress: (Long, Long) -> Unit,
    ): BinaryDownloadResponse {
        val digest = MessageDigest.getInstance("SHA-256")
        partFile.parentFile?.mkdirs()
        var verified = false
        return try {
            copyAndHashStream(
                body = body,
                partFile = partFile,
                digest = digest,
                totalBytes = totalBytes,
                onProgress = onProgress,
            )
            val actualSha256 = digest.digest().joinToString(separator = "") { byte -> "%02x".format(byte) }
            if (!actualSha256.equals(expectedSha256, ignoreCase = true)) {
                Timber.e("Update APK SHA-256 verification failed: expected %s", expectedSha256)
                BinaryDownloadResponse.Error(
                    reason = AppUpdateFailure.CHECKSUM_MISMATCH,
                    detail = "SHA-256 mismatch",
                )
            } else {
                verified = true
                BinaryDownloadResponse.Verified
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Timber.w(e, "Failed writing update APK to cache file")
            BinaryDownloadResponse.Error(reason = AppUpdateFailure.STORAGE_ERROR, detail = e.message)
        } finally {
            if (!verified) {
                partFile.delete()
            }
        }
    }

    private suspend fun copyAndHashStream(
        body: okhttp3.ResponseBody,
        partFile: File,
        digest: MessageDigest,
        totalBytes: Long,
        onProgress: (Long, Long) -> Unit,
    ) {
        var downloaded = 0L
        var lastActivityMark = 0L
        val buffer = ByteArray(STREAM_BUFFER_BYTES)
        partFile.outputStream().use { out ->
            body.byteStream().use { input ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read == -1) break
                    digest.update(buffer, 0, read)
                    out.write(buffer, 0, read)
                    downloaded += read
                    if (downloaded - lastActivityMark >= ACTIVITY_HEARTBEAT_BYTES) {
                        lastActivityMark = downloaded
                        networkActivityTracker.recordOutbound()
                    }
                    onProgress(downloaded, totalBytes)
                }
                out.flush()
            }
        }
    }

    private fun userAgent(): String = "Knotwork/${BuildConfig.VERSION_NAME} (Android)"

    private companion object {
        const val HTTP_NOT_FOUND = 404
        const val MAX_METADATA_BYTES = 1024L * 1024L
        const val CHUNK_BYTES = 16 * 1024
        const val STREAM_BUFFER_BYTES = 32 * 1024
        const val ACTIVITY_HEARTBEAT_BYTES = 512L * 1024L
        const val ACCEPT_HEADER = "application/vnd.github+json, application/json"
    }
}
