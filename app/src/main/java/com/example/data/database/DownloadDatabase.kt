package com.example.data.database

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "download_tasks")
data class DownloadTaskEntity(
    @PrimaryKey val id: String,
    val sourceUrl: String,
    val resolvedDownloadUrl: String,
    val audioDownloadUrl: String? = null,
    val title: String,
    val sourceWebsite: String,
    val adapterName: String,
    val thumbnailUrl: String,
    val requestedQuality: String,
    val formatId: String,
    val resolutionLabel: String,
    val videoHeight: Int,
    val containerFormat: String,
    val videoCodec: String,
    val audioCodec: String,
    val protocolName: String,
    val status: String, // DownloadStatus.name
    val priorityLevel: Int, // QueuePriority.level
    val queueOrder: Int,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val progressPercent: Int,
    val speedBytesPerSec: Long,
    val etaSeconds: Long,
    val expectedDurationSeconds: Long?, // nullable so unknown duration is preserved
    val verifiedDurationSeconds: Long?,
    val hasVideoTrack: Boolean,
    val hasAudioTrack: Boolean,
    val verificationStatus: String, // VerificationStatus.name
    val sha256Checksum: String?,
    val destinationFolderLabel: String,
    val destinationUriOrPath: String,
    val tempFilePath: String?,
    val supportsResume: Boolean,
    val retryCount: Int,
    val diagnosticCode: String?,
    val errorMessage: String?,
    val createdAtMs: Long,
    val completedAtMs: Long?,
    val lastPlaybackPositionMs: Long = 0L
)

@Dao
interface DownloadTaskDao {
    @Query("SELECT * FROM download_tasks ORDER BY priorityLevel DESC, queueOrder ASC, createdAtMs DESC")
    fun observeAllTasks(): Flow<List<DownloadTaskEntity>>

    @Query("SELECT * FROM download_tasks ORDER BY createdAtMs DESC")
    suspend fun getAllTasksSnapshot(): List<DownloadTaskEntity>

    @Query("SELECT * FROM download_tasks WHERE id = :taskId LIMIT 1")
    suspend fun getTaskById(taskId: String): DownloadTaskEntity?

    @Query("SELECT * FROM download_tasks WHERE sourceUrl = :url AND videoHeight = :height AND status IN ('QUEUED', 'ANALYZING', 'DOWNLOADING', 'MERGING', 'VERIFYING', 'PAUSED') LIMIT 1")
    suspend fun findActiveDuplicate(url: String, height: Int): DownloadTaskEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTask(task: DownloadTaskEntity)

    @Update
    suspend fun updateTask(task: DownloadTaskEntity)

    @Query(
        """
        UPDATE download_tasks 
        SET status = :status,
            downloadedBytes = :downloadedBytes,
            totalBytes = :totalBytes,
            progressPercent = :progressPercent,
            speedBytesPerSec = :speedBytesPerSec,
            etaSeconds = :etaSeconds
        WHERE id = :taskId
        """
    )
    suspend fun updateProgress(
        taskId: String,
        status: String,
        downloadedBytes: Long,
        totalBytes: Long,
        progressPercent: Int,
        speedBytesPerSec: Long,
        etaSeconds: Long
    )

    @Query("UPDATE download_tasks SET status = :status, speedBytesPerSec = 0, etaSeconds = 0 WHERE id = :taskId")
    suspend fun updateStatus(taskId: String, status: String)

    @Query("UPDATE download_tasks SET priorityLevel = :priorityLevel, queueOrder = :queueOrder WHERE id = :taskId")
    suspend fun updatePriorityAndOrder(taskId: String, priorityLevel: Int, queueOrder: Int)

    @Query("UPDATE download_tasks SET lastPlaybackPositionMs = :positionMs WHERE id = :taskId")
    suspend fun updatePlaybackPosition(taskId: String, positionMs: Long)

    @Query("DELETE FROM download_tasks WHERE id = :taskId")
    suspend fun deleteTaskById(taskId: String)

    @Query("DELETE FROM download_tasks WHERE status IN ('COMPLETED', 'FAILED', 'CANCELLED')")
    suspend fun clearFinishedHistory()
}

@Database(
    entities = [DownloadTaskEntity::class],
    version = 1,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun downloadTaskDao(): DownloadTaskDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "universal_hd_video_downloader.db"
                )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
