package com.example.platform.background

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.data.database.AppDatabase
import com.example.data.preferences.AppPreferencesRepository
import com.example.domain.licensing.KeystoreLicenseManager
import com.example.domain.verification.VideoIntegrityVerifier
import com.example.downloader.adapters.SourceAdapterRegistry
import com.example.downloader.core.AndroidMediaProcessor
import com.example.downloader.core.VideoDownloadEngine
import com.example.platform.notifications.DownloadNotificationHelper
import com.example.platform.storage.StorageDestinationManager

/**
 * Android-compliant background download worker using WorkManager with expedited / foreground
 * dataSync execution for long-running transfers and restart recovery after process death.
 */
class BackgroundDownloadWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val taskId = inputData.getString(KEY_TASK_ID)
        val container = AppContainer.getInstance(applicationContext)

        // Promote to ForegroundInfo where permitted by Android OS quota
        runCatching {
            val notification = container.notificationHelper.buildForegroundNotification(
                title = "Universal HD Video Transfer",
                progressPercent = 0
            )
            val foregroundInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ForegroundInfo(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                ForegroundInfo(NOTIFICATION_ID, notification)
            }
            setForeground(foregroundInfo)
        }

        return try {
            if (!taskId.isNullOrBlank()) {
                container.downloadEngine.executeDownloadTask(taskId)
            } else {
                container.downloadEngine.processQueue()
            }
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }

    companion object {
        const val KEY_TASK_ID = "key_task_id"
        private const val NOTIFICATION_ID = 9401

        fun scheduleBackgroundTransfer(
            context: Context,
            taskId: String,
            wifiOnly: Boolean
        ) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                .setRequiresStorageNotLow(true)
                .build()

            val request = OneTimeWorkRequestBuilder<BackgroundDownloadWorker>()
                .setInputData(workDataOf(KEY_TASK_ID to taskId))
                .setConstraints(constraints)
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()

            runCatching {
                WorkManager.getInstance(context).enqueueUniqueWork(
                    "uhdvd_transfer_$taskId",
                    ExistingWorkPolicy.KEEP,
                    request
                )
            }
        }
    }
}

/**
 * Central dependency container providing singletons for Database, Preferences,
 * Keystore Licensing, Source Adapters, Integrity Verifier, Storage Manager, and Download Engine.
 */
class AppContainer private constructor(context: Context) {
    private val appContext = context.applicationContext

    val database: AppDatabase = AppDatabase.getInstance(appContext)
    val licenseManager: KeystoreLicenseManager = KeystoreLicenseManager()
    val preferencesRepository: AppPreferencesRepository = AppPreferencesRepository(appContext, licenseManager)
    val adapterRegistry: SourceAdapterRegistry = SourceAdapterRegistry()
    val integrityVerifier: VideoIntegrityVerifier = VideoIntegrityVerifier()
    val mediaProcessor: AndroidMediaProcessor = AndroidMediaProcessor()
    val storageManager: StorageDestinationManager = StorageDestinationManager(appContext)
    val notificationHelper: DownloadNotificationHelper = DownloadNotificationHelper(appContext)

    val downloadEngine: VideoDownloadEngine = VideoDownloadEngine(
        context = appContext,
        taskDao = database.downloadTaskDao(),
        preferencesRepository = preferencesRepository,
        licenseManager = licenseManager,
        adapterRegistry = adapterRegistry,
        integrityVerifier = integrityVerifier,
        mediaProcessor = mediaProcessor,
        storageManager = storageManager,
        notificationHelper = notificationHelper
    )

    companion object {
        @Volatile
        private var INSTANCE: AppContainer? = null

        fun getInstance(context: Context): AppContainer {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: AppContainer(context).also { INSTANCE = it }
            }
        }
    }
}
