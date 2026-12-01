package app.knotwork.android.data.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import app.knotwork.android.R
import app.knotwork.android.domain.constants.NotificationIds
import timber.log.Timber
import java.io.File

/** Posts native Android system download progress notifications for in-app APK updates. */
internal interface AppUpdateDownloadNotifier {
    /** Displays or updates the native notification progress bar for an active APK download. */
    fun showProgress(versionLabel: String, downloadedBytes: Long, totalBytes: Long)

    /** Replaces the progress notification with a tap-to-install completion notification. */
    fun showCompleted(versionLabel: String, apkPath: String)

    /** Dismisses any active update download notification. */
    fun cancel()
}

/** No-op implementation used in pure JVM unit tests. */
internal object NoOpAppUpdateDownloadNotifier : AppUpdateDownloadNotifier {
    override fun showProgress(versionLabel: String, downloadedBytes: Long, totalBytes: Long) = Unit

    override fun showCompleted(versionLabel: String, apkPath: String) = Unit

    override fun cancel() = Unit
}

/**
 * Android notification-backed implementation using [NotificationCompat.Builder.setProgress]
 * so users see the system native download progress bar while an update downloads.
 */
internal class AndroidAppUpdateDownloadNotifier(private val context: Context) : AppUpdateDownloadNotifier {

    private var channelCreated = false
    private var lastUpdateAtMs = 0L
    private var lastReportedPercent = -1

    override fun showProgress(versionLabel: String, downloadedBytes: Long, totalBytes: Long) {
        if (!canPostNotifications()) return
        val indeterminate = totalBytes <= 0L
        val percent = if (indeterminate) {
            0
        } else {
            ((downloadedBytes * PROGRESS_MAX) / totalBytes).toInt().coerceIn(0, PROGRESS_MAX)
        }
        val now = System.currentTimeMillis()
        val isInitialOrFinal = lastReportedPercent < 0 || percent >= PROGRESS_MAX
        val withinThrottle = now - lastUpdateAtMs < UPDATE_THROTTLE_MS && percent == lastReportedPercent
        if (!isInitialOrFinal && withinThrottle) return
        lastUpdateAtMs = now
        lastReportedPercent = percent

        ensureChannel()
        val detail = if (indeterminate) {
            context.getString(R.string.app_update_notification_downloading)
        } else {
            context.getString(
                R.string.app_update_notification_progress,
                percent,
                formatMb(downloadedBytes),
                formatMb(totalBytes),
            )
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_agent)
            .setContentTitle(context.getString(R.string.app_update_notification_title, versionLabel))
            .setContentText(detail)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setProgress(PROGRESS_MAX, percent, indeterminate)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .build()
        postSafely(notification)
    }

    override fun showCompleted(versionLabel: String, apkPath: String) {
        if (!canPostNotifications()) return
        lastReportedPercent = -1
        ensureChannel()
        val installIntent = buildInstallIntent(apkPath)
        val pendingIntent = installIntent?.let { intent ->
            PendingIntent.getActivity(
                context,
                NotificationIds.APP_UPDATE_DOWNLOAD,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_agent)
            .setContentTitle(context.getString(R.string.app_update_notification_title, versionLabel))
            .setContentText(context.getString(R.string.app_update_notification_ready))
            .setAutoCancel(true)
            .setOngoing(false)
            .setProgress(0, 0, false)
            .setContentIntent(pendingIntent)
            .build()
        postSafely(notification)
    }

    override fun cancel() {
        lastReportedPercent = -1
        lastUpdateAtMs = 0L
        runCatching { NotificationManagerCompat.from(context).cancel(NotificationIds.APP_UPDATE_DOWNLOAD) }
    }

    private fun buildInstallIntent(apkPath: String): Intent? {
        val apkFile = File(apkPath)
        if (!apkFile.isFile || apkFile.length() <= 0L) return null
        val contentUri = try {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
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

    private fun canPostNotifications(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private fun ensureChannel() {
        if (channelCreated) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.app_update_notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = context.getString(R.string.app_update_notification_channel_description)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
        channelCreated = true
    }

    private fun postSafely(notification: android.app.Notification) {
        try {
            NotificationManagerCompat.from(context).notify(NotificationIds.APP_UPDATE_DOWNLOAD, notification)
        } catch (e: SecurityException) {
            Timber.w(e, "Notification permission revoked while posting update progress")
        }
    }

    private fun formatMb(bytes: Long): String = "%.1f".format(bytes / BYTES_PER_MIB)

    private companion object {
        const val CHANNEL_ID = "app_update_downloads"
        const val APK_MIME_TYPE = "application/vnd.android.package-archive"
        const val PROGRESS_MAX = 100
        const val UPDATE_THROTTLE_MS = 250L
        const val BYTES_PER_MIB = 1024.0 * 1024.0
    }
}
