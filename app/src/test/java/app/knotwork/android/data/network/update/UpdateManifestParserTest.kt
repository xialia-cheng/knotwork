package app.knotwork.android.data.network.update

import app.knotwork.android.domain.models.AppUpdateChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Unit tests for [UpdateManifestParser].
 */
class UpdateManifestParserTest {

    private val sampleSha = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

    @Test
    fun `parses valid v1 update manifest json`() {
        val json = """
            {
              "schemaVersion": 1,
              "channel": "nightly",
              "tag": "nightly",
              "versionName": "0.14.0",
              "versionCode": 21,
              "gitSha": "abcdef1234567890",
              "shortSha": "abcdef1",
              "builtAt": "2026-11-30T06:00:00Z",
              "packageId": "me.lcfuns.zhiwen",
              "signing": "release",
              "assetName": "knotwork-0.14.0-nightly-abcdef1-foss-release.apk",
              "assetUrl": "https://github.com/xialia-cheng/zhiwen/releases/download/nightly/knotwork-0.14.0-nightly-abcdef1-foss-release.apk",
              "assetSha256": "$sampleSha",
              "assetSizeBytes": 424242,
              "releaseNotes": "Rolling commit notes"
            }
        """.trimIndent()

        val release = UpdateManifestParser.parseManifestJson(json)
        assertNotNull(release)
        assertEquals(AppUpdateChannel.NIGHTLY, release?.channel)
        assertEquals("0.14.0", release?.versionName)
        assertEquals(21, release?.versionCode)
        assertEquals("abcdef1", release?.shortSha)
        assertEquals(sampleSha, release?.assetSha256)
        assertEquals(424242L, release?.assetSizeBytes)
        assertEquals("https://github.com/xialia-cheng/zhiwen/releases/tag/nightly", release?.releasePageUrl)
    }

    @Test
    fun `rejects non-https download url and invalid sha256 or schema version`() {
        val insecureUrlJson = """
            {
              "schemaVersion": 1,
              "channel": "stable",
              "tag": "v0.15.0",
              "versionName": "0.15.0",
              "versionCode": 22,
              "assetName": "knotwork-0.15.0-foss-release.apk",
              "assetUrl": "http://evil.example.com/knotwork.apk",
              "assetSha256": "$sampleSha"
            }
        """.trimIndent()
        assertNull(UpdateManifestParser.parseManifestJson(insecureUrlJson, allowLoopbackHttp = false))

        val badDigestJson = insecureUrlJson
            .replace("http://evil.example.com", "https://github.com/xialia-cheng/zhiwen/releases/download/v0.15.0")
            .replace(sampleSha, "not-hex")
        assertNull(UpdateManifestParser.parseManifestJson(badDigestJson))

        val wrongSchemaJson = insecureUrlJson
            .replace("http://evil.example.com", "https://github.com/xialia-cheng/zhiwen/releases/download/v0.15.0")
            .replace("\"schemaVersion\": 1", "\"schemaVersion\": 99")
        assertNull(UpdateManifestParser.parseManifestJson(wrongSchemaJson))
    }

    @Test
    fun `parses github releases api fallback selecting foss release apk and checksums url`() {
        val apiJson = """
            {
              "tag_name": "v0.15.0",
              "draft": false,
              "html_url": "https://github.com/xialia-cheng/zhiwen/releases/tag/v0.15.0",
              "published_at": "2026-12-01T10:00:00Z",
              "body": "Release changelog",
              "assets": [
                {
                  "name": "knotwork-0.15.0-androidTest.apk",
                  "size": 900,
                  "browser_download_url": "https://github.com/xialia-cheng/zhiwen/releases/download/v0.15.0/knotwork-0.15.0-androidTest.apk"
                },
                {
                  "name": "knotwork-0.15.0-foss-release.apk",
                  "size": 123456,
                  "browser_download_url": "https://github.com/xialia-cheng/zhiwen/releases/download/v0.15.0/knotwork-0.15.0-foss-release.apk"
                },
                {
                  "name": "SHA256SUMS.txt",
                  "size": 128,
                  "browser_download_url": "https://github.com/xialia-cheng/zhiwen/releases/download/v0.15.0/SHA256SUMS.txt"
                }
              ]
            }
        """.trimIndent()

        val fallback = UpdateManifestParser.parseGitHubReleaseFallbackJson(apiJson, AppUpdateChannel.STABLE)
        assertNotNull(fallback)
        assertEquals("knotwork-0.15.0-foss-release.apk", fallback?.release?.assetName)
        assertEquals("me.lcfuns.zhiwen", fallback?.release?.packageId)
        assertEquals("0.15.0", fallback?.release?.versionName)
        assertEquals(
            "https://github.com/xialia-cheng/zhiwen/releases/download/v0.15.0/SHA256SUMS.txt",
            fallback?.checksumsAssetUrl,
        )
    }

    @Test
    fun `infers the version from current and historical nightly filenames`() {
        for (prefix in listOf("zhiwen", "knotwork")) {
            val name = "$prefix-0.14.0-nightly-abcdef1-foss-debug.apk"
            val url = "https://github.com/xialia-cheng/zhiwen/releases/download/nightly/$name"
            val apiJson = """
                {
                  "tag_name": "nightly",
                  "assets": [{"name": "$name", "browser_download_url": "$url"}]
                }
            """.trimIndent()

            val fallback = UpdateManifestParser.parseGitHubReleaseFallbackJson(apiJson, AppUpdateChannel.NIGHTLY)
            assertEquals("0.14.0", fallback?.release?.versionName)
            assertEquals("abcdef1", fallback?.release?.shortSha)
            assertEquals("me.lcfuns.zhiwen.debug", fallback?.release?.packageId)
        }
    }

    @Test
    fun `parses sha256sum output for target asset filename`() {
        val sums = """
            deadbeefdeadbeefdeadbeefdeadbeefdeadbeefdeadbeefdeadbeefdeadbeef  other-file.apk
            $sampleSha *knotwork-0.15.0-foss-release.apk
        """.trimIndent()

        assertEquals(sampleSha, UpdateManifestParser.parseSha256ForAsset(sums, "knotwork-0.15.0-foss-release.apk"))
        assertNull(UpdateManifestParser.parseSha256ForAsset(sums, "missing.apk"))
    }

    @Test
    fun `applies normalized https mirror prefix only to github web urls`() {
        assertEquals(
            "https://ghfast.top/",
            UpdateManifestParser.normalizeMirrorPrefix("https://ghfast.top"),
        )
        assertNull(UpdateManifestParser.normalizeMirrorPrefix("http://insecure.example.com/"))

        val releaseUrl = "https://github.com/xialia-cheng/zhiwen/releases/download/v1.1.2/zhiwen.apk"
        assertEquals(
            "https://ghfast.top/$releaseUrl",
            UpdateManifestParser.applyMirrorProxy(releaseUrl, "https://ghfast.top"),
        )
        assertEquals(
            releaseUrl,
            UpdateManifestParser.applyMirrorProxy(releaseUrl, null),
        )
        val nonGitHubUrl = "https://example.com/app.apk"
        assertEquals(
            nonGitHubUrl,
            UpdateManifestParser.applyMirrorProxy(nonGitHubUrl, "https://ghfast.top/"),
        )
    }
}
