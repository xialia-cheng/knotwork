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
import java.io.FileOutputStream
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
     * Streams [url] into [partFile] (resuming via HTTP `Range` when a partial file
     * already exists) and verifies the full file's lowercase SHA-256 hex digest
     * against [expectedSha256].
     *
     * Deletes [partFile] on checksum mismatch or invalid manifest, while preserving
     * partial bytes across transient network errors or cancellation so retries resume.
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

        executeResumableDownload(
            url = url,
            partFile = partFile,
            expectedSha256 = normalizedExpected,
            allowRangeRetry = true,
            onProgress = onProgress,
        )
    }

    private suspend fun executeResumableDownload(
        url: String,
        partFile: File,
        expectedSha256: String,
        allowRangeRetry: Boolean,
        onProgress: (Long, Long) -> Unit,
    ): BinaryDownloadResponse {
        val resumeOffset = if (partFile.isFile) partFile.length().coerceAtLeast(0L) else 0L
        val requestBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent())
        if (resumeOffset > 0L) {
            requestBuilder.header("Range", "bytes=$resumeOffset-")
        }

        networkActivityTracker.recordOutbound()
        return try {
            client.newCall(requestBuilder.build()).execute().use { response ->
                handleBinaryDownloadResponse(
                    url = url,
                    response = response,
                    partFile = partFile,
                    resumeOffset = resumeOffset,
                    expectedSha256 = expectedSha256,
                    allowRangeRetry = allowRangeRetry,
                    onProgress = onProgress,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Timber.w(e, "Update APK download failed during transfer")
            BinaryDownloadResponse.Error(reason = AppUpdateFailure.NETWORK_ERROR, detail = e.message)
        }
    }

    private suspend fun handleBinaryDownloadResponse(
        url: String,
        response: Response,
        partFile: File,
        resumeOffset: Long,
        expectedSha256: String,
        allowRangeRetry: Boolean,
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
        if (response.code == HTTP_RANGE_NOT_SATISFIABLE && resumeOffset > 0L) {
            if (verifyFullFileDigest(partFile, expectedSha256)) {
                val len = partFile.length()
                onProgress(len, len)
                return BinaryDownloadResponse.Verified
            }
            partFile.delete()
            return if (allowRangeRetry) {
                executeResumableDownload(
                    url = url,
                    partFile = partFile,
                    expectedSha256 = expectedSha256,
                    allowRangeRetry = false,
                    onProgress = onProgress,
                )
            } else {
                BinaryDownloadResponse.Error(reason = AppUpdateFailure.NETWORK_ERROR, detail = "HTTP 416")
            }
        }
        if (!response.isSuccessful) {
            Timber.w("Update APK download failed with HTTP %d", response.code)
            return BinaryDownloadResponse.Error(
                reason = AppUpdateFailure.NETWORK_ERROR,
                detail = "HTTP ${response.code}",
            )
        }
        val body = response.body
        val append = response.code == HTTP_PARTIAL_CONTENT && resumeOffset > 0L
        val baseOffset = if (append) resumeOffset else 0L
        val remainingBytes = body.contentLength().coerceAtLeast(0L)
        val totalBytes = if (remainingBytes > 0L) baseOffset + remainingBytes else 0L
        return streamAndVerifyDigest(
            body = body,
            partFile = partFile,
            append = append,
            baseOffset = baseOffset,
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
        append: Boolean,
        baseOffset: Long,
        expectedSha256: String,
        totalBytes: Long,
        onProgress: (Long, Long) -> Unit,
    ): BinaryDownloadResponse {
        partFile.parentFile?.mkdirs()
        return try {
            copyStreamToFile(
                body = body,
                partFile = partFile,
                append = append,
                baseOffset = baseOffset,
                totalBytes = totalBytes,
                onProgress = onProgress,
            )
            if (!verifyFullFileDigest(partFile, expectedSha256)) {
                Timber.e("Update APK SHA-256 verification failed: expected %s", expectedSha256)
                partFile.delete()
                BinaryDownloadResponse.Error(
                    reason = AppUpdateFailure.CHECKSUM_MISMATCH,
                    detail = "SHA-256 mismatch",
                )
            } else {
                BinaryDownloadResponse.Verified
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Timber.w(e, "Failed writing update APK to cache file")
            BinaryDownloadResponse.Error(reason = AppUpdateFailure.NETWORK_ERROR, detail = e.message)
        }
    }

    private suspend fun copyStreamToFile(
        body: okhttp3.ResponseBody,
        partFile: File,
        append: Boolean,
        baseOffset: Long,
        totalBytes: Long,
        onProgress: (Long, Long) -> Unit,
    ) {
        var downloaded = baseOffset
        var lastActivityMark = baseOffset
        val buffer = ByteArray(STREAM_BUFFER_BYTES)
        if (baseOffset > 0L) {
            onProgress(baseOffset, totalBytes)
        }
        FileOutputStream(partFile, append).use { out ->
            body.byteStream().use { input ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read == -1) break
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

    private suspend fun verifyFullFileDigest(file: File, expectedSha256: String): Boolean {
        if (!file.isFile || file.length() <= 0L) return false
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(STREAM_BUFFER_BYTES)
        file.inputStream().use { input ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = input.read(buffer)
                if (read == -1) break
                digest.update(buffer, 0, read)
            }
        }
        val actualSha256 = digest.digest().joinToString(separator = "") { byte -> "%02x".format(byte) }
        return actualSha256.equals(expectedSha256, ignoreCase = true)
    }

    private fun userAgent(): String = "Knotwork/${BuildConfig.VERSION_NAME} (Android)"

    private companion object {
        const val HTTP_PARTIAL_CONTENT = 206
        const val HTTP_NOT_FOUND = 404
        const val HTTP_RANGE_NOT_SATISFIABLE = 416
        const val MAX_METADATA_BYTES = 1024L * 1024L
        const val CHUNK_BYTES = 16 * 1024
        const val STREAM_BUFFER_BYTES = 32 * 1024
        const val ACTIVITY_HEARTBEAT_BYTES = 512L * 1024L
        const val ACCEPT_HEADER = "application/vnd.github+json, application/json"
    }
}
