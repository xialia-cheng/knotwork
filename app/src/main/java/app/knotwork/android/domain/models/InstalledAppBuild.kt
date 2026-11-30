package app.knotwork.android.domain.models

/**
 * Identity of the currently running Knotwork APK.
 *
 * @property versionName Declared semantic version string (e.g. `"0.14.0"`).
 * @property versionCode Monotonic Android version code.
 * @property gitSha Short or full git commit SHA embedded at build time, or `"unknown"`.
 * @property packageId Runtime `applicationId` (`"me.lcfuns.zhiwen"` or `"me.lcfuns.zhiwen.debug"`).
 * @property isDebugBuild Whether this process is running a debug build.
 */
data class InstalledAppBuild(
    val versionName: String,
    val versionCode: Int,
    val gitSha: String,
    val packageId: String,
    val isDebugBuild: Boolean,
)
