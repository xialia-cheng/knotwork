package app.knotwork.android.data.network.update

import app.knotwork.android.domain.constants.RepositoryLinks
import app.knotwork.android.domain.models.AppUpdateChannel
import app.knotwork.android.domain.models.AppUpdateRelease
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.Locale

/**
 * Pure parser for CI-generated `update-manifest.json` payloads and fallback
 * GitHub Releases API responses + `SHA256SUMS.txt` checksum files.
 */
internal object UpdateManifestParser {

    /** Metadata extracted from a GitHub Release API response before checksum resolution. */
    data class GitHubReleaseFallback(val release: AppUpdateRelease, val checksumsAssetUrl: String?)

    private val SHA256_REGEX = Regex("^[0-9a-f]{64}$")
    private val SHA256SUM_LINE_REGEX = Regex("""^\s*([0-9a-fA-F]{64})\s+\*?(.+?)\s*$""")
    private val HTTPS_URL_REGEX = Regex("""^https://([A-Za-z0-9.-]+|\[[0-9a-fA-F:]+])(:\d+)?(/.*)?$""")
    private val LOOPBACK_HTTP_URL_REGEX = Regex("""^http://(127\.0\.0\.1|localhost)(:\d+)?(/.*)?$""")

    /**
     * Parses a v1 `update-manifest.json` payload produced by CI.
     *
     * Returns `null` when required fields are missing or malformed, or when URLs
     * violate the HTTPS policy (with optional loopback exception for local tests).
     */
    fun parseManifestJson(rawJson: String, allowLoopbackHttp: Boolean = false): AppUpdateRelease? {
        val json = parseObjectOrNull(rawJson) ?: return null
        val channel = resolveChannel(json.optString("channel", "")) ?: return null
        val tag = json.optString("tag", "").trim()
        val versionName = json.optString("versionName", "").trim()
        val versionCode = json.optInt("versionCode", 0)
        val gitSha = json.optString("gitSha", "").trim()
        val assetName = json.optString("assetName", "").trim()
        val assetUrl = json.optString("assetUrl", "").trim()
        val assetSha256 = normalizeSha256(json.optString("assetSha256", ""))

        val valid = json.optInt("schemaVersion", -1) == EXPECTED_SCHEMA_VERSION &&
            tag.isNotEmpty() &&
            versionName.isNotEmpty() &&
            versionCode > 0 &&
            assetName.isNotEmpty() &&
            isSafeDownloadUrl(assetUrl, allowLoopbackHttp = allowLoopbackHttp) &&
            assetSha256 != null
        return if (!valid) {
            null
        } else {
            AppUpdateRelease(
                channel = channel,
                tag = tag,
                versionName = versionName,
                versionCode = versionCode,
                gitSha = gitSha,
                shortSha = json.optString("shortSha", "").trim().ifBlank { gitSha.take(SHORT_SHA_LENGTH) },
                builtAt = json.optString("builtAt", "").trim(),
                packageId = json.optString("packageId", "").trim(),
                signing = json.optString("signing", "").trim(),
                assetName = assetName,
                assetUrl = assetUrl,
                assetSha256 = assetSha256!!,
                assetSizeBytes = json.optLong("assetSizeBytes", 0L).coerceAtLeast(0L),
                releaseNotes = json.optString("releaseNotes", "").trim(),
                releasePageUrl = RepositoryLinks.releaseTagPageUrl(tag),
            )
        }
    }

    private fun parseObjectOrNull(rawJson: String): JSONObject? = try {
        JSONObject(rawJson)
    } catch (_: JSONException) {
        null
    }

    private fun resolveChannel(channelRaw: String): AppUpdateChannel? =
        when (channelRaw.trim().lowercase(Locale.ROOT)) {
            AppUpdateChannel.STABLE.wireName -> AppUpdateChannel.STABLE
            AppUpdateChannel.NIGHTLY.wireName -> AppUpdateChannel.NIGHTLY
            else -> null
        }

    /**
     * Parses a GitHub REST API `/releases/latest` or `/releases/tags/<tag>` object
     * when `update-manifest.json` is not present on that release.
     */
    fun parseGitHubReleaseFallbackJson(
        rawJson: String,
        channel: AppUpdateChannel,
        allowLoopbackHttp: Boolean = false,
    ): GitHubReleaseFallback? {
        val json = try {
            JSONObject(rawJson)
        } catch (_: JSONException) {
            return null
        }
        if (json.optBoolean("draft", false)) return null

        val tag = json.optString("tag_name", "").trim()
        if (tag.isEmpty()) return null

        val releasePageUrl = json.optString("html_url", "").trim()
            .takeIf { isSafeDownloadUrl(it, allowLoopbackHttp = allowLoopbackHttp) }
            ?: RepositoryLinks.releaseTagPageUrl(tag)
        val assets = json.optJSONArray("assets") ?: JSONArray()
        val apkAsset = pickBestApkAsset(assets, allowLoopbackHttp = allowLoopbackHttp) ?: return null
        val checksumsUrl = findChecksumsAssetUrl(assets, allowLoopbackHttp = allowLoopbackHttp)

        val assetName = apkAsset.optString("name", "").trim()
        val assetUrl = apkAsset.optString("browser_download_url", "").trim()
        val assetSize = apkAsset.optLong("size", 0L).coerceAtLeast(0L)
        val digestField = apkAsset.optString("digest", "").removePrefix("sha256:")
        val inlineSha = normalizeSha256(digestField).orEmpty()

        val inferredVersionName = inferVersionName(tag = tag, assetName = assetName)
        val inferredShortSha = inferShortSha(assetName = assetName)

        val release = AppUpdateRelease(
            channel = channel,
            tag = tag,
            versionName = inferredVersionName,
            versionCode = 0,
            gitSha = inferredShortSha,
            shortSha = inferredShortSha,
            builtAt = json.optString("published_at", "").trim(),
            packageId = inferPackageId(assetName),
            signing = inferSigning(assetName),
            assetName = assetName,
            assetUrl = assetUrl,
            assetSha256 = inlineSha,
            assetSizeBytes = assetSize,
            releaseNotes = json.optString("body", "").trim(),
            releasePageUrl = releasePageUrl,
        )
        return GitHubReleaseFallback(release = release, checksumsAssetUrl = checksumsUrl)
    }

    /**
     * Parses GNU `sha256sum` output to locate the lowercase digest matching [assetName].
     */
    fun parseSha256ForAsset(rawChecksums: String, assetName: String): String? {
        for (line in rawChecksums.lineSequence()) {
            val match = SHA256SUM_LINE_REGEX.matchEntire(line) ?: continue
            val digest = match.groupValues[1].lowercase(Locale.ROOT)
            val filename = match.groupValues[2].substringAfterLast('/').trim()
            if (filename == assetName) {
                return digest
            }
        }
        return null
    }

    /** Returns normalized 64-char lowercase hex SHA-256 or `null` if invalid. */
    fun normalizeSha256(raw: String): String? {
        val candidate = raw.trim().lowercase(Locale.ROOT)
        return candidate.takeIf { SHA256_REGEX.matches(it) }
    }

    /** Checks that [url] uses `https://`, or loopback HTTP only when [allowLoopbackHttp] is true. */
    fun isSafeDownloadUrl(url: String, allowLoopbackHttp: Boolean = false): Boolean {
        val trimmed = url.trim()
        if (trimmed.any { it.isWhitespace() }) return false
        if (HTTPS_URL_REGEX.matches(trimmed)) return true
        return allowLoopbackHttp && LOOPBACK_HTTP_URL_REGEX.matches(trimmed)
    }

    /**
     * Normalizes a user-configured mirror acceleration prefix to a safe HTTPS URL
     * ending with `/` (unless it uses a query parameter), or `null` if invalid.
     */
    fun normalizeMirrorPrefix(rawPrefix: String, allowLoopbackHttp: Boolean = false): String? {
        val trimmed = rawPrefix.trim()
        if (trimmed.isEmpty() || !isSafeDownloadUrl(trimmed, allowLoopbackHttp = allowLoopbackHttp)) {
            return null
        }
        return if (trimmed.endsWith("/") || trimmed.endsWith("=")) trimmed else "$trimmed/"
    }

    /**
     * Prepends [mirrorPrefix] to GitHub release asset URLs when acceleration is enabled,
     * leaving non-GitHub or already-proxied URLs untouched.
     */
    fun applyMirrorProxy(
        url: String,
        mirrorPrefix: String?,
        allowLoopbackHttp: Boolean = false,
    ): String {
        val normalizedPrefix = mirrorPrefix?.let { normalizeMirrorPrefix(it, allowLoopbackHttp) } ?: return url
        val trimmedUrl = url.trim()
        val isGitHubWebUrl = trimmedUrl.startsWith("https://github.com/") ||
            trimmedUrl.startsWith("https://raw.githubusercontent.com/")
        return if (isGitHubWebUrl && !trimmedUrl.startsWith(normalizedPrefix)) {
            "$normalizedPrefix$trimmedUrl"
        } else {
            trimmedUrl
        }
    }

    private fun pickBestApkAsset(assets: JSONArray, allowLoopbackHttp: Boolean): JSONObject? {
        var fallback: JSONObject? = null
        for (index in 0 until assets.length()) {
            val item = assets.optJSONObject(index) ?: continue
            val name = item.optString("name", "").trim()
            val url = item.optString("browser_download_url", "").trim()
            if (!name.endsWith(".apk", ignoreCase = true) || name.contains("androidTest", ignoreCase = true)) {
                continue
            }
            if (!isSafeDownloadUrl(url, allowLoopbackHttp = allowLoopbackHttp)) {
                continue
            }
            if (name.contains("-foss-release.apk", ignoreCase = true)) {
                return item
            }
            if (fallback == null || name.contains("-foss-", ignoreCase = true)) {
                fallback = item
            }
        }
        return fallback
    }

    private fun findChecksumsAssetUrl(assets: JSONArray, allowLoopbackHttp: Boolean): String? {
        for (index in 0 until assets.length()) {
            val item = assets.optJSONObject(index) ?: continue
            val name = item.optString("name", "").trim()
            val url = item.optString("browser_download_url", "").trim()
            if (name == CHECKSUMS_ASSET_NAME && isSafeDownloadUrl(url, allowLoopbackHttp = allowLoopbackHttp)) {
                return url
            }
        }
        return null
    }

    private fun inferVersionName(tag: String, assetName: String): String {
        val tagVersion = tag.removePrefix("v")
        if (Regex("""^\d+\.\d+\.\d+.*""").matches(tagVersion)) {
            return tagVersion
        }
        val match = Regex("""^(?:zhiwen|knotwork)-(\d+\.\d+\.\d+(?:-[0-9A-Za-z.]+)?)-(?=nightly-|foss-)""")
            .find(assetName)
        return match?.groupValues?.get(1) ?: tagVersion
    }

    private fun inferShortSha(assetName: String): String {
        val match = Regex("""-nightly-([0-9a-fA-F]{7,12})-""").find(assetName)
        return match?.groupValues?.get(1)?.lowercase(Locale.ROOT).orEmpty()
    }

    private fun inferPackageId(assetName: String): String = when {
        assetName.endsWith("-foss-release.apk", ignoreCase = true) -> RELEASE_PACKAGE_ID
        assetName.endsWith("-foss-debug.apk", ignoreCase = true) -> DEBUG_PACKAGE_ID
        else -> ""
    }

    private fun inferSigning(assetName: String): String = when {
        assetName.endsWith("-release.apk", ignoreCase = true) -> "release"
        assetName.endsWith("-debug.apk", ignoreCase = true) -> "debug"
        else -> ""
    }

    private const val EXPECTED_SCHEMA_VERSION = 1
    private const val SHORT_SHA_LENGTH = 7
    private const val CHECKSUMS_ASSET_NAME = "SHA256SUMS.txt"
    private const val RELEASE_PACKAGE_ID = "me.lcfuns.zhiwen"
    private const val DEBUG_PACKAGE_ID = "me.lcfuns.zhiwen.debug"
}
