package app.knotwork.android.domain.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for [AppUpdateVersionComparator] and [AppUpdateRelease] formatting.
 */
class AppUpdateVersionComparatorTest {

    private val installedStable = InstalledAppBuild(
        versionName = "0.14.0",
        versionCode = 21,
        gitSha = "1111aaa",
        packageId = "me.lcfuns.zhiwen",
        isDebugBuild = false,
    )

    @Test
    fun `stable channel treats higher semver as newer`() {
        val candidate = release(channel = AppUpdateChannel.STABLE, versionName = "0.15.0", versionCode = 21)
        assertTrue(AppUpdateVersionComparator.isNewerUpdate(installedStable, candidate))
    }

    @Test
    fun `stable channel treats same version and higher versionCode as newer`() {
        val candidate = release(channel = AppUpdateChannel.STABLE, versionName = "0.14.0", versionCode = 22)
        assertTrue(AppUpdateVersionComparator.isNewerUpdate(installedStable, candidate))
    }

    @Test
    fun `stable channel treats full release as newer than same prerelease`() {
        val preInstalled = installedStable.copy(versionName = "0.15.0-rc1", versionCode = 22)
        val finalRelease = release(channel = AppUpdateChannel.STABLE, versionName = "0.15.0", versionCode = 22)
        assertTrue(AppUpdateVersionComparator.isNewerUpdate(preInstalled, finalRelease))
    }

    @Test
    fun `stable channel rejects same version and same code or downgrade`() {
        val identical = release(channel = AppUpdateChannel.STABLE, versionName = "0.14.0", versionCode = 21)
        val downgrade = release(channel = AppUpdateChannel.STABLE, versionName = "0.13.9", versionCode = 20)
        assertFalse(AppUpdateVersionComparator.isNewerUpdate(installedStable, identical))
        assertFalse(AppUpdateVersionComparator.isNewerUpdate(installedStable, downgrade))
    }

    @Test
    fun `nightly channel detects new git commit on same versionName and versionCode`() {
        val sameSha = release(
            channel = AppUpdateChannel.NIGHTLY,
            versionName = "0.14.0",
            versionCode = 21,
            shortSha = "1111aaa",
        )
        val newSha = release(
            channel = AppUpdateChannel.NIGHTLY,
            versionName = "0.14.0",
            versionCode = 21,
            shortSha = "2222bbb",
        )
        assertFalse(AppUpdateVersionComparator.isNewerUpdate(installedStable, sameSha))
        assertTrue(AppUpdateVersionComparator.isNewerUpdate(installedStable, newSha))
    }

    @Test
    fun `nightly channel flags build when installed sha is unknown`() {
        val unknownShaInstall = installedStable.copy(gitSha = "unknown")
        val nightly = release(
            channel = AppUpdateChannel.NIGHTLY,
            versionName = "0.14.0",
            versionCode = 21,
            shortSha = "abcdef1",
        )
        assertTrue(AppUpdateVersionComparator.isNewerUpdate(unknownShaInstall, nightly))
    }

    @Test
    fun `package compatibility blocks cross-applicationId install while allowing blank metadata`() {
        val debugCandidate = release(packageId = "me.lcfuns.zhiwen.debug")
        val releaseCandidate = release(packageId = "me.lcfuns.zhiwen")
        val unknownPackageCandidate = release(packageId = "")

        assertFalse(AppUpdateVersionComparator.isPackageCompatible(installedStable, debugCandidate))
        assertTrue(AppUpdateVersionComparator.isPackageCompatible(installedStable, releaseCandidate))
        assertTrue(AppUpdateVersionComparator.isPackageCompatible(installedStable, unknownPackageCandidate))
    }

    @Test
    fun `displayVersionLabel includes short commit hash on nightly builds only`() {
        val stable = release(channel = AppUpdateChannel.STABLE, versionName = "0.15.0", shortSha = "deadbee")
        val nightly = release(channel = AppUpdateChannel.NIGHTLY, versionName = "0.15.0", shortSha = "deadbee")
        assertEquals("v0.15.0", stable.displayVersionLabel())
        assertEquals("v0.15.0 (deadbee)", nightly.displayVersionLabel())
    }

    private fun release(
        channel: AppUpdateChannel = AppUpdateChannel.STABLE,
        versionName: String = "0.15.0",
        versionCode: Int = 22,
        shortSha: String = "2222bbb",
        packageId: String = "me.lcfuns.zhiwen",
    ): AppUpdateRelease = AppUpdateRelease(
        channel = channel,
        tag = if (channel == AppUpdateChannel.NIGHTLY) "nightly" else "v$versionName",
        versionName = versionName,
        versionCode = versionCode,
        gitSha = shortSha,
        shortSha = shortSha,
        builtAt = "2026-11-30T00:00:00Z",
        packageId = packageId,
        signing = "release",
        assetName = "knotwork-$versionName-foss-release.apk",
        assetUrl = "https://github.com/xialia-cheng/knotwork/releases/download/v$versionName/app.apk",
        assetSha256 = "a".repeat(64),
        assetSizeBytes = 1024L,
        releaseNotes = "",
        releasePageUrl = "https://github.com/xialia-cheng/knotwork/releases/tag/v$versionName",
    )
}
