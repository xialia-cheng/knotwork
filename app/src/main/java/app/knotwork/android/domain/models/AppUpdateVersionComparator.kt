package app.knotwork.android.domain.models

/**
 * Pure version, commit, and package compatibility comparisons for [AppUpdateRelease].
 */
object AppUpdateVersionComparator {

    private data class SemVer(val major: Int, val minor: Int, val patch: Int, val isPreRelease: Boolean) :
        Comparable<SemVer> {
        override fun compareTo(other: SemVer): Int {
            val majorCmp = major.compareTo(other.major)
            if (majorCmp != 0) return majorCmp
            val minorCmp = minor.compareTo(other.minor)
            if (minorCmp != 0) return minorCmp
            val patchCmp = patch.compareTo(other.patch)
            if (patchCmp != 0) return patchCmp
            // A non-prerelease version is strictly newer than a pre-release with same M.m.p.
            return when {
                isPreRelease == other.isPreRelease -> 0
                isPreRelease -> -1
                else -> 1
            }
        }
    }

    private val SEMVER_REGEX = Regex("""^\s*v?(\d+)\.(\d+)\.(\d+)(-.+)?\s*$""")

    /**
     * Returns `true` when [candidate] targets the same Android `applicationId` as [installed]
     * (or the fallback metadata carried no `packageId` restriction).
     */
    fun isPackageCompatible(installed: InstalledAppBuild, candidate: AppUpdateRelease): Boolean =
        candidate.packageId.isBlank() || candidate.packageId == installed.packageId

    /**
     * Returns `true` if [candidate] represents a newer build than [installed].
     */
    fun isNewerUpdate(installed: InstalledAppBuild, candidate: AppUpdateRelease): Boolean {
        val candidateSemVer = parseSemVer(candidate.versionName)
        val installedSemVer = parseSemVer(installed.versionName)

        val semVerComparison = if (candidateSemVer != null && installedSemVer != null) {
            candidateSemVer.compareTo(installedSemVer)
        } else {
            0
        }
        return when {
            semVerComparison > 0 -> true
            semVerComparison < 0 && candidate.versionCode <= installed.versionCode -> false
            candidate.versionCode > installed.versionCode && candidate.versionCode > 0 -> true
            candidate.channel == AppUpdateChannel.NIGHTLY ->
                isDifferentNightlyCommit(
                    installed = installed,
                    candidate = candidate,
                    semVerComparison = semVerComparison,
                )
            else -> false
        }
    }

    private fun isDifferentNightlyCommit(
        installed: InstalledAppBuild,
        candidate: AppUpdateRelease,
        semVerComparison: Int,
    ): Boolean {
        val versionNotOlder = semVerComparison >= 0 && candidate.versionCode !in 1 until installed.versionCode
        val candidateSha = normalizeSha(candidate.shortSha.ifBlank { candidate.gitSha })
        val installedSha = normalizeSha(installed.gitSha)
        return when {
            !versionNotOlder || candidateSha.isEmpty() -> false
            installedSha.isEmpty() || installedSha.equals("unknown", ignoreCase = true) -> true
            else -> {
                val prefixLen = minOf(candidateSha.length, installedSha.length, MIN_SHA_PREFIX_LEN)
                prefixLen >= MIN_SHA_PREFIX_LEN &&
                    !candidateSha.take(prefixLen).equals(installedSha.take(prefixLen), ignoreCase = true)
            }
        }
    }

    private fun normalizeSha(raw: String): String = raw.trim().takeWhile { it.isLetterOrDigit() }.lowercase()

    private fun parseSemVer(versionName: String): SemVer? {
        val match = SEMVER_REGEX.matchEntire(versionName) ?: return null
        val major = match.groupValues[GROUP_MAJOR].toIntOrNull() ?: return null
        val minor = match.groupValues[GROUP_MINOR].toIntOrNull() ?: return null
        val patch = match.groupValues[GROUP_PATCH].toIntOrNull() ?: return null
        val isPreRelease = match.groupValues[GROUP_PRERELEASE].isNotEmpty()
        return SemVer(major = major, minor = minor, patch = patch, isPreRelease = isPreRelease)
    }

    private const val GROUP_MAJOR = 1
    private const val GROUP_MINOR = 2
    private const val GROUP_PATCH = 3
    private const val GROUP_PRERELEASE = 4
    private const val MIN_SHA_PREFIX_LEN = 7
}
