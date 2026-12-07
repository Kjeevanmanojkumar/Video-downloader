package com.example.platform.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.domain.download.VerificationStatus
import com.example.platform.background.AppContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class DownloadNotificationHelper(private val context: Context) {

    companion object {
        const val CHANNEL_ID = "uhdvd_transfers_channel"
        const val ACTION_PAUSE = "com.example.action.PAUSE_DOWNLOAD"
        const val ACTION_RESUME = "com.example.action.RESUME_DOWNLOAD"
        const val ACTION_CANCEL = "com.example.action.CANCEL_DOWNLOAD"
        const val EXTRA_TASK_ID = "extra_task_id"
    }

    init {
        ensureChannelCreated()
    }

    private fun ensureChannelCreated() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.notification_channel_desc)
            }
            manager?.createNotificationChannel(channel)
        }
    }

    private fun canPostNotifications(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun buildForegroundNotification(title: String, progressPercent: Int): android.app.Notification {
        ensureChannelCreated()
        val openIntent = Intent(context, MainActivity::class.java)
        val pendingOpen = PendingIntent.getActivity(
            context,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText("Transferring HD Video ($progressPercent%)")
            .setProgress(100, progressPercent.coerceIn(0, 100), false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pendingOpen)
            .build()
    }

    fun notifyProgress(
        taskId: String,
        title: String,
        progressPercent: Int,
        speedBytesPerSec: Long
    ) {
        if (!canPostNotifications()) return
        val speedKb = speedBytesPerSec / 1024L
        val speedLabel = if (speedKb >= 1024L) {
            String.format(java.util.Locale.US, "%.1f MB/s", speedKb / 1024f)
        } else {
            "$speedKb KB/s"
        }

        val pauseIntent = Intent(context, DownloadActionReceiver::class.java).apply {
            action = ACTION_PAUSE
            putExtra(EXTRA_TASK_ID, taskId)
        }
        val pausePending = PendingIntent.getBroadcast(
            context,
            taskId.hashCode(),
            pauseIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val cancelIntent = Intent(context, DownloadActionReceiver::class.java).apply {
            action = ACTION_CANCEL
            putExtra(EXTRA_TASK_ID, taskId)
        }
        val cancelPending = PendingIntent.getBroadcast(
            context,
            taskId.hashCode() + 1,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText("$progressPercent% • $speedLabel")
            .setProgress(100, progressPercent.coerceIn(0, 100), false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(android.R.drawable.ic_media_pause, "Pause", pausePending)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", cancelPending)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(taskId.hashCode(), notification)
        }
    }

    fun notifyCompletion(
        taskId: String,
        title: String,
        verificationStatus: VerificationStatus
    ) {
        if (!canPostNotifications()) return
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Download Complete: $title")
            .setContentText("Integrity Status: ${verificationStatus.displayTitle}")
            .setAutoCancel(true)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(taskId.hashCode(), notification)
        }
    }

    fun notifyFailure(taskId: String, title: String, reason: String) {
        if (!canPostNotifications()) return
        val resumeIntent = Intent(context, DownloadActionReceiver::class.java).apply {
            action = ACTION_RESUME
            putExtra(EXTRA_TASK_ID, taskId)
        }
        val resumePending = PendingIntent.getBroadcast(
            context,
            taskId.hashCode() + 2,
            resumeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("Transfer Interrupted: $title")
            .setContentText(reason)
            .setAutoCancel(true)
            .addAction(android.R.drawable.ic_media_play, "Retry", resumePending)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(taskId.hashCode(), notification)
        }
    }

    fun cancelNotification(taskId: String) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(taskId.hashCode())
        }
    }
}

class DownloadActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val taskId = intent?.getStringExtra(DownloadNotificationHelper.EXTRA_TASK_ID) ?: return
        val container = AppContainer.getInstance(context)
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (intent.action) {
                    DownloadNotificationHelper.ACTION_PAUSE -> container.downloadEngine.pauseTask(taskId)
                    DownloadNotificationHelper.ACTION_RESUME -> container.downloadEngine.resumeTask(taskId)
                    DownloadNotificationHelper.ACTION_CANCEL -> container.downloadEngine.cancelTask(taskId)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
