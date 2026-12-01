package app.knotwork.android.presentation.common

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import timber.log.Timber
import java.io.File

/** Result of requesting Android package installation for a verified APK file. */
internal enum class InstallLaunchResult {
    /** System package installer activity opened cleanly. */
    LAUNCHED,

    /** App lacks `canRequestPackageInstalls()`; opened system unknown-sources screen instead. */
    PERMISSION_SETTINGS_OPENED,

    /** Failed to locate the file, build a FileProvider URI, or start an installer activity. */
    FAILED,
}

/**
 * Launches Android's system package installer for a SHA-256 verified APK inside the
 * app cache directory, gating on `canRequestPackageInstalls()` first.
 */
internal object AppUpdateInstaller {

    private const val APK_MIME_TYPE = "application/vnd.android.package-archive"

    /**
     * Builds an `ACTION_VIEW` intent targeting Android's package installer for [apkPath],
     * or `null` when the file is missing or cannot be shared through `FileProvider`.
     */
    fun buildInstallIntent(context: Context, apkPath: String): Intent? {
        val apkFile = File(apkPath)
        if (!apkFile.isFile || apkFile.length() <= 0L) {
            Timber.w("Requested install for missing update APK at %s", apkPath)
            return null
        }

        val authority = "${context.packageName}.fileprovider"
        val contentUri = try {
            FileProvider.getUriForFile(context, authority, apkFile)
        } catch (e: IllegalArgumentException) {
            Timber.w(e, "Failed to share update APK via FileProvider for %s", apkPath)
            return null
        }

        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, APK_MIME_TYPE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    /**
     * Requests installation of [apkPath], or navigates to system unknown-app-sources
     * settings when install permission is not yet granted.
     */
    fun launchInstall(context: Context, apkPath: String): InstallLaunchResult {
        val installIntent = buildInstallIntent(context, apkPath) ?: return InstallLaunchResult.FAILED

        if (!context.packageManager.canRequestPackageInstalls()) {
            val permissionIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = "package:${context.packageName}".toUri()
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return try {
                context.startActivity(permissionIntent)
                InstallLaunchResult.PERMISSION_SETTINGS_OPENED
            } catch (e: ActivityNotFoundException) {
                Timber.w(e, "Failed to open unknown app sources settings for %s", context.packageName)
                InstallLaunchResult.FAILED
            }
        }

        return try {
            context.startActivity(installIntent)
            InstallLaunchResult.LAUNCHED
        } catch (e: Exception) {
            Timber.w(e, "Failed launching system installer for %s", apkPath)
            InstallLaunchResult.FAILED
        }
    }
}
