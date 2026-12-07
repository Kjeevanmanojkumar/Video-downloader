package com.example.downloader.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.example.data.database.DownloadTaskDao
import com.example.data.database.DownloadTaskEntity
import com.example.data.preferences.AppPreferencesRepository
import com.example.diagnostics.DiagnosticCode
import com.example.diagnostics.DiagnosticLogger
import com.example.domain.download.DownloadStatus
import com.example.domain.download.MediaAnalysisResult
import com.example.domain.download.QueuePriority
import com.example.domain.download.StreamProtocol
import com.example.domain.download.VerificationStatus
import com.example.domain.download.VideoFormatOption
import com.example.domain.download.VideoQuality
import com.example.domain.licensing.AccountTier
import com.example.domain.licensing.KeystoreLicenseManager
import com.example.domain.licensing.QualityEnforcementDecision
import com.example.domain.verification.FileVerificationReport
import com.example.domain.verification.VideoIntegrityVerifier
import com.example.downloader.adapters.AdaptiveManifestParser
import com.example.downloader.adapters.AdapterAnalysisOutcome
import com.example.downloader.adapters.AuthorizedRequestContext
import com.example.downloader.adapters.Http403Classifier
import com.example.downloader.adapters.SafeExtractorHttp
import com.example.downloader.adapters.SourceAdapterRegistry
import com.example.data.preferences.UserPreferencesState
import java.net.URI
import com.example.platform.notifications.DownloadNotificationHelper
import com.example.platform.storage.StorageCommitResult
import com.example.platform.storage.StorageDestinationManager
import com.example.security.NetworkSecurityValidator
import com.example.security.UrlValidationResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.Calendar
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class SpeedTelemetrySnapshot(
    val currentSpeedBytesPerSec: Long = 0L,
    val peakSpeedBytesPerSec: Long = 0L,
    val averageSpeedBytesPerSec: Long = 0L,
    val historyPointsMbps: List<Float> = List(24) { 0f }
)

sealed class EnqueueOutcome {
    data class Enqueued(val taskId: String, val appliedQuality: VideoQuality, val wasCappedTo1080p: Boolean) : EnqueueOutcome()
    data class DuplicateDetected(val existingTaskId: String, val title: String) : EnqueueOutcome()
    data class ConversionConfirmationNeeded(val sourceHeight: Int, val message: String) : EnqueueOutcome()
    data class Rejected(val code: DiagnosticCode, val message: String) : EnqueueOutcome()
}

private class HttpTransferException(
    val code: DiagnosticCode,
    message: String,
    val isPermanent: Boolean = false
) : IllegalStateException(message)

/**
 * Core modular download engine with:
 * - Concurrent queue scheduler respecting priority (HIGH -> NORMAL -> LOW) & configurable concurrency limit
 * - Strict 1080p Standard vs Developer Pro enforcement on every entrypoint (enqueue, batch, retry, resume)
 * - HTTP Byte-Range resume support
 * - Bandwidth limiter (KB/s)
 * - Wi-Fi-only / cellular network constraint validation
 * - Split audio/video track muxing via AndroidMediaProcessor
 * - Multi-stage complete-video integrity verification via VideoIntegrityVerifier
 * - Real-time speed telemetry for the dashboard performance line chart
 */
class VideoDownloadEngine(
    private val context: Context,
    private val taskDao: DownloadTaskDao,
    private val preferencesRepository: AppPreferencesRepository,
    private val licenseManager: KeystoreLicenseManager,
    private val adapterRegistry: SourceAdapterRegistry,
    private val integrityVerifier: VideoIntegrityVerifier,
    private val mediaProcessor: AndroidMediaProcessor,
    private val storageManager: StorageDestinationManager,
    private val notificationHelper: DownloadNotificationHelper,
    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build(),
    private val engineScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val executingTaskIds = ConcurrentHashMap.newKeySet<String>()
    private val schedulerMutex = Mutex()

    private val _telemetry = MutableStateFlow(SpeedTelemetrySnapshot())
    val telemetry: StateFlow<SpeedTelemetrySnapshot> = _telemetry.asStateFlow()

    private val speedHistoryMbps = ArrayDeque<Float>(24).apply {
        repeat(24) { addLast(0f) }
    }
    private var peakSpeedBytes = 0L
    private var speedSamplesSum = 0L
    private var speedSamplesCount = 0L

    /**
     * Enqueues a verified media download after enforcing account tier resolution policy,
     * duplicate detection, preview/DRM protection checks, and disk space checks.
     */
    suspend fun enqueueDownload(
        analysis: MediaAnalysisResult,
        requestedQuality: VideoQuality,
        requestedFormatId: String? = null,
        priority: QueuePriority = QueuePriority.NORMAL,
        userConfirmed1080pConversion: Boolean = false
    ): EnqueueOutcome {
        // 1. Block DRM-protected content
        if (analysis.isDrmProtected || analysis.statusClassification == VerificationStatus.DRM_PROTECTED) {
            DiagnosticLogger.record(DiagnosticCode.DRM_PROTECTION, analysis.originalUrl)
            return EnqueueOutcome.Rejected(
                DiagnosticCode.DRM_PROTECTION,
                DiagnosticCode.DRM_PROTECTION.userMessage
            )
        }

        // 2. Block preview-only content from being silently downloaded as a full video
        if (analysis.isPreviewClip || analysis.statusClassification == VerificationStatus.PREVIEW_ONLY) {
            DiagnosticLogger.record(DiagnosticCode.PREVIEW_ONLY, analysis.originalUrl, analysis.statusMessage)
            return EnqueueOutcome.Rejected(
                DiagnosticCode.PREVIEW_ONLY,
                analysis.statusMessage
            )
        }

        // 3. Block unauthorized, password-locked, expired, or server-restricted media
        if (analysis.requiresEntitlement ||
            analysis.statusClassification == VerificationStatus.ACCESS_REQUIRED ||
            !analysis.isDownloadable
        ) {
            val rejectCode = analysis.diagnosticCode
                ?: if (analysis.requiresEntitlement || analysis.requiresPassword) {
                    DiagnosticCode.HTTP_AUTH_FAILURE
                } else {
                    DiagnosticCode.ACCESS_RESTRICTED
                }
            DiagnosticLogger.record(rejectCode, analysis.originalUrl, analysis.statusMessage)
            return EnqueueOutcome.Rejected(
                rejectCode,
                analysis.statusMessage
            )
        }

        // 4. Verify cryptographic account entitlement via KeystoreLicenseManager
        val prefs = preferencesRepository.preferencesFlow.first()
        val licenseCheck = licenseManager.verifyEntitlementToken(
            prefs.accountTier.name,
            prefs.signedEntitlementToken
        )

        val enforcement = licenseManager.enforceQualityPolicy(
            effectiveTier = licenseCheck.effectiveTier,
            requestedQuality = requestedQuality,
            requestedFormatId = requestedFormatId,
            availableFormats = analysis.availableFormats,
            userConfirmed1080pConversion = userConfirmed1080pConversion
        )

        val chosenFormat: VideoFormatOption
        val appliedQuality: VideoQuality
        val wasCapped: Boolean

        when (enforcement) {
            is QualityEnforcementDecision.Denied -> {
                DiagnosticLogger.record(enforcement.code, analysis.originalUrl, enforcement.reason)
                return EnqueueOutcome.Rejected(enforcement.code, enforcement.reason)
            }
            is QualityEnforcementDecision.ConversionRequiredConfirmation -> {
                return EnqueueOutcome.ConversionConfirmationNeeded(
                    sourceHeight = enforcement.sourceHeight,
                    message = enforcement.message
                )
            }
            is QualityEnforcementDecision.Permitted -> {
                chosenFormat = enforcement.selectedFormat
                appliedQuality = enforcement.appliedQuality
                wasCapped = enforcement.wasCappedFromBestAvailable
            }
        }

        // 5. Duplicate active task detection
        val existingDuplicate = taskDao.findActiveDuplicate(analysis.originalUrl, chosenFormat.height)
        if (existingDuplicate != null) {
            return EnqueueOutcome.DuplicateDetected(existingDuplicate.id, existingDuplicate.title)
        }

        // 6. Check disk space availability
        if (!storageManager.hasEnoughSpaceForBytes(chosenFormat.estimatedSizeBytes)) {
            DiagnosticLogger.record(DiagnosticCode.INSUFFICIENT_STORAGE, analysis.originalUrl)
            return EnqueueOutcome.Rejected(
                DiagnosticCode.INSUFFICIENT_STORAGE,
                DiagnosticCode.INSUFFICIENT_STORAGE.userMessage
            )
        }

        val taskId = UUID.randomUUID().toString()
        val tempFile = File(storageManager.getTempStagingDirectory(), "${taskId}.part")
        val allTasks = taskDao.getAllTasksSnapshot()
        val nextOrder = (allTasks.maxOfOrNull { it.queueOrder } ?: 0) + 1

        val entity = DownloadTaskEntity(
            id = taskId,
            sourceUrl = analysis.originalUrl,
            resolvedDownloadUrl = chosenFormat.videoStreamUrl,
            audioDownloadUrl = chosenFormat.audioStreamUrl,
            title = analysis.title,
            sourceWebsite = analysis.sourceWebsite,
            adapterName = analysis.adapterName,
            thumbnailUrl = analysis.thumbnailUrl,
            requestedQuality = appliedQuality.name,
            formatId = chosenFormat.formatId,
            resolutionLabel = "${chosenFormat.height}p (${chosenFormat.quality.shortBadge})",
            videoHeight = chosenFormat.height,
            containerFormat = chosenFormat.container,
            videoCodec = chosenFormat.videoCodec,
            audioCodec = chosenFormat.audioCodec,
            protocolName = chosenFormat.protocol.badge,
            status = DownloadStatus.QUEUED.name,
            priorityLevel = priority.level,
            queueOrder = nextOrder,
            downloadedBytes = 0L,
            totalBytes = chosenFormat.estimatedSizeBytes,
            progressPercent = 0,
            speedBytesPerSec = 0L,
            etaSeconds = 0L,
            expectedDurationSeconds = analysis.expectedDurationSeconds,
            verifiedDurationSeconds = null,
            hasVideoTrack = false,
            hasAudioTrack = false,
            verificationStatus = analysis.statusClassification.name,
            sha256Checksum = null,
            destinationFolderLabel = prefs.customFolderDisplayName,
            destinationUriOrPath = "",
            tempFilePath = tempFile.absolutePath,
            supportsResume = chosenFormat.supportsRangeResume,
            retryCount = 0,
            diagnosticCode = null,
            errorMessage = null,
            createdAtMs = System.currentTimeMillis(),
            completedAtMs = null
        )

        taskDao.upsertTask(entity)
        processQueue()

        return EnqueueOutcome.Enqueued(
            taskId = taskId,
            appliedQuality = appliedQuality,
            wasCappedTo1080p = wasCapped
        )
    }

    /**
     * Batch import multiple URLs (e.g., from TXT file or multi-line share intent).
     * Enforces Developer entitlement for batch mode OR caps every imported item to <= 1080p for Standard mode.
     */
    suspend fun enqueueBatchUrls(
        urls: List<String>,
        requestedQuality: VideoQuality
    ): List<Pair<String, EnqueueOutcome>> {
        val results = mutableListOf<Pair<String, EnqueueOutcome>>()
        val prefs = preferencesRepository.preferencesFlow.first()

        for (rawUrl in urls.map { it.trim() }.filter { it.isNotBlank() && !it.startsWith("#") }) {
            when (val analysisOutcome = adapterRegistry.analyzeUrl(
                rawUrl = rawUrl,
                authorizedAccountToken = prefs.authorizedCloudAccountName
            )) {
                is AdapterAnalysisOutcome.Error -> {
                    results.add(rawUrl to EnqueueOutcome.Rejected(analysisOutcome.code, analysisOutcome.message))
                }
                is AdapterAnalysisOutcome.Success -> {
                    val outcome = enqueueDownload(
                        analysis = analysisOutcome.result,
                        requestedQuality = requestedQuality
                    )
                    results.add(rawUrl to outcome)
                }
            }
        }
        return results
    }

    fun processQueue() {
        engineScope.launch {
            schedulerMutex.withLock {
                val prefs = preferencesRepository.preferencesFlow.first()

                // Check download scheduling window if enabled
                if (prefs.scheduledDownloadsEnabled && !isWithinScheduleWindow(prefs.scheduleStartHour, prefs.scheduleEndHour)) {
                    return@withLock
                }

                val maxConcurrent = prefs.concurrentDownloadLimit.coerceIn(1, 6)
                val allTasks = taskDao.getAllTasksSnapshot()
                val currentlyRunningCount = activeJobs.count { it.value.isActive }
                val availableSlots = (maxConcurrent - currentlyRunningCount).coerceAtLeast(0)
                if (availableSlots == 0) return@withLock

                val queuedTasks = allTasks
                    .filter { it.status == DownloadStatus.QUEUED.name && !activeJobs.containsKey(it.id) }
                    .sortedWith(
                        compareByDescending<DownloadTaskEntity> { it.priorityLevel }
                            .thenBy { it.queueOrder }
                            .thenBy { it.createdAtMs }
                    )
                    .take(availableSlots)

                for (task in queuedTasks) {
                    startTaskExecution(task.id)
                }
            }
        }
    }

    private fun startTaskExecution(taskId: String) {
        if (activeJobs[taskId]?.isActive == true) return
        val job = engineScope.launch {
            executeDownloadTask(taskId)
        }
        activeJobs[taskId] = job
        job.invokeOnCompletion {
            activeJobs.remove(taskId)
            updateTelemetrySample(0L)
            processQueue()
        }
    }

    /**
     * Executes a single download task with retry backoff, resume, bandwidth throttling,
     * optional A/V muxing, complete-video verification, and final storage commit.
     */
    suspend fun executeDownloadTask(taskId: String) {
        if (!executingTaskIds.add(taskId)) return
        try {
            val initialTask = taskDao.getTaskById(taskId) ?: return
            val prefs = preferencesRepository.preferencesFlow.first()

            // Re-verify 1080p restriction on Resume / Retry / Recovered tasks!
            val licenseCheck = licenseManager.verifyEntitlementToken(
                prefs.accountTier.name,
                prefs.signedEntitlementToken
            )
            if (licenseCheck.effectiveTier == AccountTier.STANDARD && initialTask.videoHeight > 1080) {
                failTask(
                    taskId = taskId,
                    code = DiagnosticCode.PREMIUM_ENTITLEMENT_UNAVAILABLE,
                    message = "Standard mode enforces a 1080p maximum resolution on resumed/recovered tasks (task was ${initialTask.videoHeight}p)."
                )
                return
            }

            // Check Wi-Fi-only / cellular restrictions
            if (!isNetworkPermitted(prefs.wifiOnlyDownloads, prefs.allowCellularDownloads)) {
                taskDao.updateStatus(taskId, DownloadStatus.PAUSED.name)
                DiagnosticLogger.record(
                    DiagnosticCode.BACKGROUND_EXECUTION_RESTRICTED,
                    initialTask.sourceUrl,
                    "Paused due to Wi-Fi-only / cellular data restriction in Settings."
                )
                return
            }

            // Re-validate URL security before opening connection
            val secCheck = NetworkSecurityValidator.validateUrl(
                initialTask.resolvedDownloadUrl,
                allowCleartextForLocalTestServer = initialTask.resolvedDownloadUrl.startsWith("http://127.0.0.1") ||
                    initialTask.resolvedDownloadUrl.startsWith("http://localhost")
            )
            if (secCheck is UrlValidationResult.Blocked) {
                failTask(taskId, secCheck.code, secCheck.reason)
                return
            }

            val maxRetries = prefs.maxRetryAttempts.coerceIn(0, 5)
            var attempt = 0

            while (attempt <= maxRetries) {
                val currentTask = taskDao.getTaskById(taskId) ?: return
                if (currentTask.status == DownloadStatus.PAUSED.name || currentTask.status == DownloadStatus.CANCELLED.name) {
                    return
                }

                try {
                    performStreamTransferAndVerify(currentTask)
                    return
                } catch (ce: CancellationException) {
                    throw ce
                } catch (hte: HttpTransferException) {
                    if (hte.isPermanent) {
                        failTask(taskId, hte.code, hte.message ?: hte.code.userMessage)
                        return
                    }
                    attempt++
                    if (attempt > maxRetries) {
                        failTask(taskId, hte.code, hte.message ?: hte.code.userMessage)
                        return
                    }
                    val updated = currentTask.copy(
                        retryCount = attempt,
                        status = DownloadStatus.DOWNLOADING.name,
                        errorMessage = "Retrying ($attempt/$maxRetries) after interruption..."
                    )
                    taskDao.updateTask(updated)
                    delay(800L * (1L shl (attempt - 1)))
                } catch (e: Exception) {
                    attempt++
                    if (attempt > maxRetries) {
                        val code = classifyException(e)
                        failTask(taskId, code, "${code.userMessage} (${e.message ?: "Transfer error"})")
                        return
                    }
                    val updated = currentTask.copy(
                        retryCount = attempt,
                        status = DownloadStatus.DOWNLOADING.name,
                        errorMessage = "Retrying ($attempt/$maxRetries) after interruption..."
                    )
                    taskDao.updateTask(updated)
                    // Exponential backoff: 800ms, 1600ms, 3200ms...
                    delay(800L * (1L shl (attempt - 1)))
                }
            }
        } finally {
            executingTaskIds.remove(taskId)
        }
    }

    private suspend fun performStreamTransferAndVerify(task: DownloadTaskEntity) {
        val lowerUrl = task.resolvedDownloadUrl.substringBefore("?").lowercase(Locale.ROOT)
        val isAdaptiveManifest = task.protocolName == StreamProtocol.HLS_STREAM.badge ||
            task.protocolName == StreamProtocol.DASH_STREAM.badge ||
            lowerUrl.endsWith(".m3u8") ||
            lowerUrl.endsWith(".mpd")

        if (isAdaptiveManifest) {
            performAdaptiveManifestTransferAndVerify(task)
            return
        }

        val tempFile = task.tempFilePath?.let { File(it) }
            ?: File(storageManager.getTempStagingDirectory(), "${task.id}.part")
        tempFile.parentFile?.mkdirs()

        val existingBytes = if (tempFile.exists() && task.supportsResume) tempFile.length() else 0L
        if (!task.supportsResume && tempFile.exists()) {
            tempFile.delete()
        }

        taskDao.updateProgress(
            taskId = task.id,
            status = DownloadStatus.DOWNLOADING.name,
            downloadedBytes = existingBytes,
            totalBytes = task.totalBytes,
            progressPercent = if (task.totalBytes > 0) ((existingBytes * 100L) / task.totalBytes).toInt().coerceIn(0, 99) else 0,
            speedBytesPerSec = 0L,
            etaSeconds = 0L
        )

        val prefs = preferencesRepository.preferencesFlow.first()
        var effectiveExistingBytes = existingBytes
        var useOriginRefererFallback = false
        var attemptNo = 0

        while (true) {
            val authContext = buildAuthContextForTask(
                task = task,
                prefs = prefs,
                targetUrl = task.resolvedDownloadUrl,
                forceOriginReferer = useOriginRefererFallback
            )
            val requestBuilder = Request.Builder()
                .url(task.resolvedDownloadUrl)
            val (sentReferer, sentAuth) = SafeExtractorHttp.applyStandardHeaders(
                builder = requestBuilder,
                targetUrl = task.resolvedDownloadUrl,
                acceptHeader = "video/*,application/octet-stream,*/*;q=0.8",
                authContext = authContext
            )
            if (effectiveExistingBytes > 0L && task.supportsResume) {
                requestBuilder.header("Range", "bytes=$effectiveExistingBytes-")
            }

            okHttpClient.newCall(requestBuilder.build()).execute().use { response ->
                // Recover cleanly if server rejected a partial byte-range request
                if ((response.code == 416 || response.code == 403) && effectiveExistingBytes > 0L && attemptNo < 2) {
                    effectiveExistingBytes = 0L
                    if (tempFile.exists()) tempFile.delete()
                    attemptNo++
                    return@use
                }
                // Recover cleanly once if CDN requires a same-origin Referer header
                if (response.code == 403 && !sentReferer && !useOriginRefererFallback && attemptNo < 2) {
                    useOriginRefererFallback = true
                    attemptNo++
                    return@use
                }

                if (response.code == 401 || response.code == 403 || response.code == 451) {
                    val snippet = readErrorSnippet(response)
                    val diag = Http403Classifier.classify(
                        statusCode = response.code,
                        requestUrl = response.request.url.toString(),
                        requestMethod = "GET",
                        wwwAuthenticateHeader = response.header("WWW-Authenticate"),
                        serverHeader = response.header("Server"),
                        cfMitigatedHeader = response.header("cf-mitigated"),
                        cfRayHeader = response.header("cf-ray"),
                        errorBodySnippet = snippet,
                        hadRefererHeader = sentReferer,
                        hadAuthorizationHeader = sentAuth
                    )
                    throw HttpTransferException(
                        code = diag.diagnosticCode,
                        message = "${diag.title}: ${diag.message} ${diag.recoveryHint}",
                        isPermanent = true
                    )
                }
                if (response.code == 404 || response.code == 410) {
                    throw HttpTransferException(
                        code = DiagnosticCode.SOURCE_UNAVAILABLE,
                        message = "Media stream returned HTTP ${response.code} (not found or removed).",
                        isPermanent = true
                    )
                }
                if (!response.isSuccessful && response.code != 206) {
                    throw IllegalStateException("HTTP_ERROR:${response.code}")
                }

                // Validate redirect destination against SSRF
                val finalUrl = response.request.url.toString()
                val allowLocalTest = finalUrl.startsWith("http://127.0.0.1") || finalUrl.startsWith("http://localhost")
                val redirectValidation = NetworkSecurityValidator.validateUrl(finalUrl, allowLocalTest)
                if (redirectValidation is UrlValidationResult.Blocked) {
                    throw SecurityException(redirectValidation.reason)
                }

                val isPartialContent = response.code == 206
                val startOffset = if (isPartialContent) effectiveExistingBytes else 0L
                val contentLength = response.body?.contentLength() ?: -1L
                val totalExpectedBytes = when {
                    contentLength > 0L -> startOffset + contentLength
                    task.totalBytes > 0L -> task.totalBytes
                    else -> -1L
                }

                val bodyStream = response.body?.byteStream()
                    ?: throw IllegalStateException("Empty HTTP response body")

                RandomAccessFile(tempFile, "rw").use { raf ->
                    raf.seek(startOffset)
                    val buffer = ByteArray(32 * 1024)
                    var totalRead = startOffset
                    var windowBytes = 0L
                    var windowStartMs = System.currentTimeMillis()
                    var lastDbUpdateMs = windowStartMs

                    while (true) {
                        val latestState = taskDao.getTaskById(task.id)
                        if (latestState == null || latestState.status == DownloadStatus.CANCELLED.name) {
                            raf.close()
                            tempFile.delete()
                            return
                        }
                        if (latestState.status == DownloadStatus.PAUSED.name) {
                            return
                        }

                        val read = bodyStream.read(buffer)
                        if (read == -1) break

                        raf.write(buffer, 0, read)
                        totalRead += read
                        windowBytes += read

                        // Apply bandwidth limit if configured in Settings
                        val livePrefs = preferencesRepository.preferencesFlow.first()
                        if (livePrefs.bandwidthLimitKbps > 0) {
                            val maxBytesPerSec = livePrefs.bandwidthLimitKbps * 1024L
                            val elapsedMs = (System.currentTimeMillis() - windowStartMs).coerceAtLeast(1L)
                            val expectedMs = (windowBytes * 1000L) / maxBytesPerSec
                            if (expectedMs > elapsedMs) {
                                delay((expectedMs - elapsedMs).coerceAtMost(250L))
                            }
                        }

                        val now = System.currentTimeMillis()
                        if (now - lastDbUpdateMs >= 220L) {
                            val elapsedSec = ((now - windowStartMs) / 1000.0).coerceAtLeast(0.1)
                            val speedBps = (windowBytes / elapsedSec).toLong()
                            val remainingBytes = if (totalExpectedBytes > totalRead) totalExpectedBytes - totalRead else 0L
                            val etaSec = if (speedBps > 0L) remainingBytes / speedBps else 0L
                            val pct = if (totalExpectedBytes > 0L) {
                                ((totalRead * 100L) / totalExpectedBytes).toInt().coerceIn(1, 95)
                            } else {
                                50
                            }

                            updateTelemetrySample(speedBps)
                            taskDao.updateProgress(
                                taskId = task.id,
                                status = DownloadStatus.DOWNLOADING.name,
                                downloadedBytes = totalRead,
                                totalBytes = if (totalExpectedBytes > 0L) totalExpectedBytes else totalRead,
                                progressPercent = pct,
                                speedBytesPerSec = speedBps,
                                etaSeconds = etaSec
                            )
                            if (livePrefs.notificationsEnabled) {
                                notificationHelper.notifyProgress(
                                    taskId = task.id,
                                    title = task.title,
                                    progressPercent = pct,
                                    speedBytesPerSec = speedBps
                                )
                            }
                            lastDbUpdateMs = now
                        }
                    }
                }

                finalizeAndCommitDownload(
                    task = task,
                    tempFile = tempFile,
                    expectedSizeBytes = if (contentLength > 0L) startOffset + contentLength else 0L
                )
                return
            }
        }
    }

    private suspend fun performAdaptiveManifestTransferAndVerify(task: DownloadTaskEntity) {
        val allowLocalTest = task.resolvedDownloadUrl.startsWith("http://127.0.0.1") ||
            task.resolvedDownloadUrl.startsWith("http://localhost")
        val prefs = preferencesRepository.preferencesFlow.first()
        val licenseCheck = licenseManager.verifyEntitlementToken(
            prefs.accountTier.name,
            prefs.signedEntitlementToken
        )

        if (licenseCheck.effectiveTier == AccountTier.STANDARD && task.videoHeight > 1080) {
            failTask(
                taskId = task.id,
                code = DiagnosticCode.PREMIUM_ENTITLEMENT_UNAVAILABLE,
                message = "Standard mode enforces a 1080p maximum resolution on adaptive streams (requested ${task.videoHeight}p)."
            )
            return
        }

        taskDao.updateProgress(
            taskId = task.id,
            status = DownloadStatus.DOWNLOADING.name,
            downloadedBytes = 0L,
            totalBytes = task.totalBytes,
            progressPercent = 2,
            speedBytesPerSec = 0L,
            etaSeconds = 0L
        )

        val manifestAuthContext = buildAuthContextForTask(
            task = task,
            prefs = prefs,
            targetUrl = task.resolvedDownloadUrl
        )
        var manifestResp = SafeExtractorHttp.fetchText(
            okHttpClient = okHttpClient,
            url = task.resolvedDownloadUrl,
            allowCleartextForTests = allowLocalTest,
            acceptHeader = "application/vnd.apple.mpegurl, application/dash+xml, */*",
            authContext = manifestAuthContext
        ).getOrElse { err ->
            if (err is SecurityException) throw err
            throw IllegalStateException("Failed fetching adaptive manifest: ${err.message}")
        }

        if (manifestResp.statusCode == 403 && !manifestResp.hadRefererHeader) {
            val originCtx = buildAuthContextForTask(
                task = task,
                prefs = prefs,
                targetUrl = task.resolvedDownloadUrl,
                forceOriginReferer = true
            )
            manifestResp = SafeExtractorHttp.fetchText(
                okHttpClient = okHttpClient,
                url = task.resolvedDownloadUrl,
                allowCleartextForTests = allowLocalTest,
                acceptHeader = "application/vnd.apple.mpegurl, application/dash+xml, */*",
                authContext = originCtx
            ).getOrDefault(manifestResp)
        }

        if (manifestResp.statusCode == 401 || manifestResp.statusCode == 403 || manifestResp.statusCode == 451) {
            val diag = Http403Classifier.classify(
                statusCode = manifestResp.statusCode,
                requestUrl = manifestResp.finalUrl,
                requestMethod = "GET",
                wwwAuthenticateHeader = manifestResp.wwwAuthenticate,
                serverHeader = manifestResp.serverHeader,
                cfMitigatedHeader = manifestResp.cfMitigated,
                cfRayHeader = manifestResp.cfRay,
                errorBodySnippet = manifestResp.errorBodySnippet,
                hadRefererHeader = manifestResp.hadRefererHeader,
                hadAuthorizationHeader = manifestResp.hadAuthHeader
            )
            throw HttpTransferException(
                code = diag.diagnosticCode,
                message = "${diag.title}: ${diag.message} ${diag.recoveryHint}",
                isPermanent = true
            )
        }
        if (manifestResp.statusCode == 404 || manifestResp.statusCode == 410) {
            throw HttpTransferException(
                code = DiagnosticCode.SOURCE_UNAVAILABLE,
                message = "Adaptive manifest returned HTTP ${manifestResp.statusCode} (not found or expired).",
                isPermanent = true
            )
        }
        val manifestBody = manifestResp.bodyText
        if (manifestBody.isNullOrBlank()) {
            throw IllegalStateException("Empty adaptive manifest response")
        }
        val segmentAuthContext = buildAuthContextForTask(
            task = task,
            prefs = prefs,
            targetUrl = manifestResp.finalUrl,
            forceOriginReferer = manifestResp.hadRefererHeader
        )

        val lowerUrl = manifestResp.finalUrl.substringBefore("?").lowercase(Locale.ROOT)
        val isDash = task.protocolName == StreamProtocol.DASH_STREAM.badge ||
            lowerUrl.endsWith(".mpd") ||
            manifestBody.trimStart().startsWith("<")

        val parsed = if (isDash) {
            AdaptiveManifestParser.parseDashManifest(manifestResp.finalUrl, manifestBody, allowLocalTest)
        } else {
            AdaptiveManifestParser.parseHlsManifest(manifestResp.finalUrl, manifestBody, allowLocalTest)
        }

        if (parsed.isDrmEncrypted) {
            failTask(
                taskId = task.id,
                code = DiagnosticCode.DRM_PROTECTION,
                message = "DRM_PROTECTED: Adaptive stream uses ${parsed.drmSystemHint ?: "DRM encryption"} and cannot be downloaded.",
                verificationStatus = VerificationStatus.DRM_PROTECTED
            )
            return
        }

        var segmentUrls = parsed.mediaSegmentUrls
        var initSegmentUrl = parsed.initSegmentUrl
        var audioStreamUrl = task.audioDownloadUrl
        var resolvedDurationSec = parsed.durationSeconds ?: task.expectedDurationSeconds

        // Resolve HLS master playlist -> chosen variant media playlist (respecting Standard <= 1080p)
        if (!isDash && segmentUrls.isEmpty() && parsed.variants.isNotEmpty()) {
            val allowedVariants = if (licenseCheck.effectiveTier == AccountTier.STANDARD) {
                parsed.variants.filter { it.height <= 1080 }
            } else {
                parsed.variants
            }
            if (allowedVariants.isEmpty()) {
                failTask(
                    taskId = task.id,
                    code = DiagnosticCode.PREMIUM_ENTITLEMENT_UNAVAILABLE,
                    message = "All HLS variants exceed the 1080p Standard resolution limit."
                )
                return
            }
            val chosenVariant = allowedVariants.firstOrNull { it.height == task.videoHeight }
                ?: allowedVariants.filter { it.height <= task.videoHeight }.maxByOrNull { it.height }
                ?: allowedVariants.minByOrNull { it.height }!!

            audioStreamUrl = chosenVariant.audioStreamUrl ?: audioStreamUrl

            val variantResp = SafeExtractorHttp.fetchText(
                okHttpClient = okHttpClient,
                url = chosenVariant.videoStreamUrl,
                allowCleartextForTests = allowLocalTest,
                acceptHeader = "application/vnd.apple.mpegurl, */*",
                authContext = segmentAuthContext
            ).getOrElse { err ->
                throw IllegalStateException("Failed fetching HLS variant playlist: ${err.message}")
            }
            if (variantResp.statusCode == 401 || variantResp.statusCode == 403 || variantResp.statusCode == 451) {
                val diag = Http403Classifier.classify(
                    statusCode = variantResp.statusCode,
                    requestUrl = variantResp.finalUrl,
                    requestMethod = "GET",
                    wwwAuthenticateHeader = variantResp.wwwAuthenticate,
                    serverHeader = variantResp.serverHeader,
                    cfMitigatedHeader = variantResp.cfMitigated,
                    cfRayHeader = variantResp.cfRay,
                    errorBodySnippet = variantResp.errorBodySnippet,
                    hadRefererHeader = variantResp.hadRefererHeader,
                    hadAuthorizationHeader = variantResp.hadAuthHeader
                )
                throw HttpTransferException(
                    code = diag.diagnosticCode,
                    message = "${diag.title}: ${diag.message} ${diag.recoveryHint}",
                    isPermanent = true
                )
            }
            val variantBody = variantResp.bodyText
                ?: throw IllegalStateException("Empty HLS variant media playlist")
            val variantParsed = AdaptiveManifestParser.parseHlsManifest(
                manifestUrl = variantResp.finalUrl,
                manifestText = variantBody,
                allowCleartextForTests = allowLocalTest
            )
            if (variantParsed.isDrmEncrypted) {
                failTask(
                    taskId = task.id,
                    code = DiagnosticCode.DRM_PROTECTION,
                    message = "DRM_PROTECTED: Selected HLS variant is DRM-encrypted (${variantParsed.drmSystemHint ?: "SAMPLE-AES"}).",
                    verificationStatus = VerificationStatus.DRM_PROTECTED
                )
                return
            }
            segmentUrls = variantParsed.mediaSegmentUrls
            initSegmentUrl = variantParsed.initSegmentUrl
            resolvedDurationSec = variantParsed.durationSeconds ?: resolvedDurationSec
        } else if (isDash && parsed.variants.isNotEmpty()) {
            val allowedVariants = if (licenseCheck.effectiveTier == AccountTier.STANDARD) {
                parsed.variants.filter { it.height <= 1080 }
            } else {
                parsed.variants
            }
            if (allowedVariants.isEmpty()) {
                failTask(
                    taskId = task.id,
                    code = DiagnosticCode.PREMIUM_ENTITLEMENT_UNAVAILABLE,
                    message = "All DASH representations exceed the 1080p Standard resolution limit."
                )
                return
            }
            val chosenVariant = allowedVariants.firstOrNull { it.height == task.videoHeight }
                ?: allowedVariants.filter { it.height <= task.videoHeight }.maxByOrNull { it.height }
                ?: allowedVariants.minByOrNull { it.height }!!

            segmentUrls = chosenVariant.segmentUrls.ifEmpty { listOf(chosenVariant.videoStreamUrl) }
            initSegmentUrl = chosenVariant.initSegmentUrl ?: initSegmentUrl
            audioStreamUrl = chosenVariant.audioStreamUrl ?: audioStreamUrl
        }

        if (segmentUrls.isEmpty()) {
            throw IllegalStateException("Adaptive manifest contained zero downloadable media segments.")
        }

        val segmentStagingDir = File(storageManager.getTempStagingDirectory(), "${task.id}_segments").apply {
            mkdirs()
        }
        val outputTempMp4 = File(storageManager.getTempStagingDirectory(), "${task.id}_muxed.mp4")

        try {
            var downloadedBytes = 0L
            val transferStartMs = System.currentTimeMillis()

            // 1. Optional initialization segment (fMP4)
            var initFile: File? = null
            if (!initSegmentUrl.isNullOrBlank()) {
                val targetInit = File(segmentStagingDir, "init.mp4")
                val initLen = downloadSingleSegmentToFile(
                    taskId = task.id,
                    segmentUrl = initSegmentUrl,
                    targetFile = targetInit,
                    allowLocalTest = allowLocalTest,
                    authContext = segmentAuthContext
                )
                if (initLen < 0L) return // paused or cancelled
                downloadedBytes += initLen
                initFile = targetInit
            }

            // 2. Download video media segments sequentially
            val videoSegmentFiles = mutableListOf<File>()
            val totalSteps = segmentUrls.size + if (!audioStreamUrl.isNullOrBlank()) 1 else 0

            for ((index, segUrl) in segmentUrls.withIndex()) {
                val latestState = taskDao.getTaskById(task.id)
                if (latestState == null || latestState.status == DownloadStatus.CANCELLED.name) {
                    return
                }
                if (latestState.status == DownloadStatus.PAUSED.name) {
                    return
                }

                val segFile = File(segmentStagingDir, "seg_%05d.bin".format(index))
                val segLen = downloadSingleSegmentToFile(
                    taskId = task.id,
                    segmentUrl = segUrl,
                    targetFile = segFile,
                    allowLocalTest = allowLocalTest,
                    authContext = segmentAuthContext
                )
                if (segLen < 0L) return // paused or cancelled

                videoSegmentFiles.add(segFile)
                downloadedBytes += segLen

                val elapsedSec = ((System.currentTimeMillis() - transferStartMs) / 1000.0).coerceAtLeast(0.1)
                val speedBps = (downloadedBytes / elapsedSec).toLong()
                val pct = (((index + 1) * 85) / totalSteps.coerceAtLeast(1)).coerceIn(3, 88)
                val estTotal = if (index + 1 > 0) (downloadedBytes * segmentUrls.size) / (index + 1) else downloadedBytes
                val remainingBytes = (estTotal - downloadedBytes).coerceAtLeast(0L)
                val etaSec = if (speedBps > 0L) remainingBytes / speedBps else 0L

                updateTelemetrySample(speedBps)
                taskDao.updateProgress(
                    taskId = task.id,
                    status = DownloadStatus.DOWNLOADING.name,
                    downloadedBytes = downloadedBytes,
                    totalBytes = maxOf(estTotal, downloadedBytes),
                    progressPercent = pct,
                    speedBytesPerSec = speedBps,
                    etaSeconds = etaSec
                )
                val latestPrefs = preferencesRepository.preferencesFlow.first()
                if (latestPrefs.notificationsEnabled) {
                    notificationHelper.notifyProgress(
                        taskId = task.id,
                        title = task.title,
                        progressPercent = pct,
                        speedBytesPerSec = speedBps
                    )
                }
            }

            // 3. Optional companion audio playlist or audio file (HLS AUDIO group / DASH audio track)
            val audioSegmentFiles = mutableListOf<File>()
            if (!audioStreamUrl.isNullOrBlank() && audioStreamUrl != task.resolvedDownloadUrl) {
                val lowerAudio = audioStreamUrl.substringBefore("?").lowercase(Locale.ROOT)
                if (lowerAudio.endsWith(".m3u8")) {
                    val aResp = SafeExtractorHttp.fetchText(
                        okHttpClient = okHttpClient,
                        url = audioStreamUrl,
                        allowCleartextForTests = allowLocalTest,
                        authContext = segmentAuthContext
                    ).getOrNull()
                    val aParsed = aResp?.bodyText?.let {
                        AdaptiveManifestParser.parseHlsManifest(aResp.finalUrl, it, allowLocalTest)
                    }
                    if (aParsed != null && !aParsed.isDrmEncrypted) {
                        aParsed.initSegmentUrl?.let { aInitUrl ->
                            val aInitFile = File(segmentStagingDir, "audio_init.mp4")
                            if (downloadSingleSegmentToFile(task.id, aInitUrl, aInitFile, allowLocalTest, segmentAuthContext) > 0L) {
                                audioSegmentFiles.add(aInitFile)
                            }
                        }
                        for ((aIdx, aSegUrl) in aParsed.mediaSegmentUrls.withIndex()) {
                            val aFile = File(segmentStagingDir, "audio_%05d.bin".format(aIdx))
                            val len = downloadSingleSegmentToFile(task.id, aSegUrl, aFile, allowLocalTest, segmentAuthContext)
                            if (len > 0L) {
                                audioSegmentFiles.add(aFile)
                                downloadedBytes += len
                            }
                        }
                    }
                } else {
                    val aFile = File(segmentStagingDir, "audio_track.mp4")
                    runCatching {
                        val len = downloadSingleSegmentToFile(task.id, audioStreamUrl, aFile, allowLocalTest, segmentAuthContext)
                        if (len > 0L) {
                            audioSegmentFiles.add(aFile)
                            downloadedBytes += len
                        }
                    }
                }
            }

            // 4. Mux segments into a verified MP4 container
            taskDao.updateProgress(
                taskId = task.id,
                status = DownloadStatus.MERGING.name,
                downloadedBytes = downloadedBytes,
                totalBytes = downloadedBytes,
                progressPercent = 92,
                speedBytesPerSec = 0L,
                etaSeconds = 0L
            )

            val muxResult = mediaProcessor.muxSegmentsToMp4(
                segmentFiles = videoSegmentFiles,
                initSegmentFile = initFile,
                audioSegmentFiles = audioSegmentFiles,
                outputMp4File = outputTempMp4
            )

            if (muxResult is MergeResult.Failure) {
                failTask(task.id, muxResult.code, muxResult.message)
                return
            }

            val updatedTask = task.copy(
                expectedDurationSeconds = resolvedDurationSec ?: task.expectedDurationSeconds
            )
            if (resolvedDurationSec != null && task.expectedDurationSeconds == null) {
                taskDao.updateTask(updatedTask)
            }

            finalizeAndCommitDownload(
                task = updatedTask,
                tempFile = outputTempMp4,
                expectedSizeBytes = outputTempMp4.length()
            )
        } finally {
            runCatching { segmentStagingDir.deleteRecursively() }
        }
    }

    private suspend fun downloadSingleSegmentToFile(
        taskId: String,
        segmentUrl: String,
        targetFile: File,
        allowLocalTest: Boolean,
        authContext: AuthorizedRequestContext? = null
    ): Long {
        val sec = NetworkSecurityValidator.validateUrl(segmentUrl, allowLocalTest)
        if (sec is UrlValidationResult.Blocked) {
            throw SecurityException(sec.reason)
        }

        var useOriginReferer = false
        while (true) {
            val effectiveCtx = if (useOriginReferer) {
                (authContext ?: AuthorizedRequestContext()).copy(
                    refererUrl = SafeExtractorHttp.originFromUrl(segmentUrl)?.plus("/")
                )
            } else {
                authContext
            }
            val builder = Request.Builder().url(segmentUrl)
            val (sentReferer, sentAuth) = SafeExtractorHttp.applyStandardHeaders(
                builder = builder,
                targetUrl = segmentUrl,
                acceptHeader = "*/*",
                authContext = effectiveCtx
            )

            okHttpClient.newCall(builder.build()).execute().use { resp ->
                val finalUrl = resp.request.url.toString()
                val redirectCheck = NetworkSecurityValidator.validateUrl(finalUrl, allowLocalTest)
                if (redirectCheck is UrlValidationResult.Blocked) {
                    throw SecurityException(redirectCheck.reason)
                }
                if (resp.code == 403 && !sentReferer && !useOriginReferer) {
                    useOriginReferer = true
                    return@use
                }
                if (resp.code == 401 || resp.code == 403 || resp.code == 451) {
                    val snippet = readErrorSnippet(resp)
                    val diag = Http403Classifier.classify(
                        statusCode = resp.code,
                        requestUrl = finalUrl,
                        requestMethod = "GET",
                        wwwAuthenticateHeader = resp.header("WWW-Authenticate"),
                        serverHeader = resp.header("Server"),
                        cfMitigatedHeader = resp.header("cf-mitigated"),
                        cfRayHeader = resp.header("cf-ray"),
                        errorBodySnippet = snippet,
                        hadRefererHeader = sentReferer,
                        hadAuthorizationHeader = sentAuth
                    )
                    throw HttpTransferException(
                        code = diag.diagnosticCode,
                        message = "${diag.title}: ${diag.message} ${diag.recoveryHint}",
                        isPermanent = true
                    )
                }
                if (resp.code == 404 || resp.code == 410) {
                    throw HttpTransferException(
                        code = DiagnosticCode.SOURCE_UNAVAILABLE,
                        message = "Media segment returned HTTP ${resp.code} (not found or expired).",
                        isPermanent = true
                    )
                }
                if (!resp.isSuccessful) {
                    throw IllegalStateException("HTTP_ERROR:${resp.code}")
                }

                val bodyStream = resp.body?.byteStream() ?: throw IllegalStateException("Empty segment body")
                var written = 0L
                val windowStartMs = System.currentTimeMillis()
                val buf = ByteArray(16 * 1024)

                FileOutputStream(targetFile).use { fos ->
                    while (true) {
                        val latestState = taskDao.getTaskById(taskId)
                        if (latestState == null ||
                            latestState.status == DownloadStatus.CANCELLED.name ||
                            latestState.status == DownloadStatus.PAUSED.name
                        ) {
                            return -1L
                        }
                        val read = bodyStream.read(buf)
                        if (read == -1) break
                        fos.write(buf, 0, read)
                        written += read

                        val prefs = preferencesRepository.preferencesFlow.first()
                        if (prefs.bandwidthLimitKbps > 0) {
                            val maxBps = prefs.bandwidthLimitKbps * 1024L
                            val elapsedMs = (System.currentTimeMillis() - windowStartMs).coerceAtLeast(1L)
                            val expectedMs = (written * 1000L) / maxBps
                            if (expectedMs > elapsedMs) {
                                delay((expectedMs - elapsedMs).coerceAtMost(250L))
                            }
                        }
                    }
                }
                return written
            }
        }
    }

    private fun buildAuthContextForTask(
        task: DownloadTaskEntity,
        prefs: UserPreferencesState,
        targetUrl: String,
        forceOriginReferer: Boolean = false
    ): AuthorizedRequestContext {
        val referer = when {
            task.sourceUrl.startsWith("http", ignoreCase = true) && task.sourceUrl != targetUrl -> task.sourceUrl
            forceOriginReferer -> SafeExtractorHttp.originFromUrl(targetUrl)?.plus("/")
            else -> null
        }
        val targetHost = runCatching { URI(task.sourceUrl).host }.getOrNull()
            ?: runCatching { URI(targetUrl).host }.getOrNull()
        return AuthorizedRequestContext(
            refererUrl = referer,
            authorizedCredential = prefs.authorizedCloudAccountName.takeIf { it.isNotBlank() },
            credentialTargetHost = targetHost
        )
    }

    private fun readErrorSnippet(response: okhttp3.Response): String? {
        return runCatching {
            val stream = response.body?.byteStream() ?: return null
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(4096)
            var total = 0
            while (total < 32 * 1024) {
                val n = stream.read(buf, 0, minOf(buf.size, 32 * 1024 - total))
                if (n <= 0) break
                out.write(buf, 0, n)
                total += n
            }
            out.toString(Charsets.UTF_8.name())
        }.getOrNull()
    }

    private suspend fun finalizeAndCommitDownload(
        task: DownloadTaskEntity,
        tempFile: File,
        expectedSizeBytes: Long
    ) {
        // Optional Stage: Audio/Video Merging if Split A/V companion audio URL is provided
        var fileToVerify = tempFile
        var companionAudioFile: File? = null
        val audioUrl = task.audioDownloadUrl
        val shouldFetchSplitAudio = !audioUrl.isNullOrBlank() &&
            audioUrl != task.resolvedDownloadUrl &&
            task.protocolName != StreamProtocol.HLS_STREAM.badge &&
            task.protocolName != StreamProtocol.DASH_STREAM.badge

        if (shouldFetchSplitAudio && audioUrl != null) {
            val allowLocalTest = audioUrl.startsWith("http://127.0.0.1") || audioUrl.startsWith("http://localhost")
            val splitPrefs = preferencesRepository.preferencesFlow.first()
            val audioAuthCtx = buildAuthContextForTask(task, splitPrefs, audioUrl)
            val audioTemp = File(storageManager.getTempStagingDirectory(), "${task.id}_audio.part")
            val audioBytes = runCatching {
                downloadSingleSegmentToFile(task.id, audioUrl, audioTemp, allowLocalTest, audioAuthCtx)
            }.getOrDefault(0L)

            if (audioBytes > 0L && audioTemp.exists()) {
                companionAudioFile = audioTemp
                taskDao.updateStatus(task.id, DownloadStatus.MERGING.name)
                val mergedTemp = File(storageManager.getTempStagingDirectory(), "${task.id}_merged.mp4")
                val mergeRes = mediaProcessor.mergeAudioAndVideoStreams(
                    videoFile = tempFile,
                    audioFile = audioTemp,
                    outputMp4File = mergedTemp
                )
                if (mergeRes is MergeResult.Success) {
                    fileToVerify = mergeRes.outputFile
                }
            }
        }

        // Stage: Complete-Video Integrity Verification
        taskDao.updateStatus(task.id, DownloadStatus.VERIFYING.name)
        val verificationReport: FileVerificationReport = integrityVerifier.verifyDownloadedFile(
            file = fileToVerify,
            expectedSizeBytes = if (fileToVerify != tempFile) fileToVerify.length() else expectedSizeBytes,
            expectedDurationSeconds = task.expectedDurationSeconds
        )

        if (verificationReport.status == VerificationStatus.FAILED ||
            verificationReport.status == VerificationStatus.PREVIEW_ONLY ||
            verificationReport.status == VerificationStatus.DRM_PROTECTED
        ) {
            val diagCode = verificationReport.diagnosticCode ?: DiagnosticCode.FILE_CORRUPTION
            fileToVerify.delete()
            tempFile.delete()
            companionAudioFile?.delete()
            failTask(task.id, diagCode, verificationReport.summaryMessage, verificationReport.status)
            return
        }

        // Stage: Commit verified file to selected storage location (App / MediaStore / SAF / SD Card)
        val prefs = preferencesRepository.preferencesFlow.first()
        val commitResult = storageManager.commitVerifiedFile(
            verifiedTempFile = fileToVerify,
            rawTitle = task.title,
            resolutionBadge = "${task.videoHeight}p",
            storageMode = prefs.selectedStorageMode,
            customSafTreeUri = prefs.customSafTreeUri
        )

        // Clean up staging temp files
        runCatching { tempFile.delete() }
        runCatching { companionAudioFile?.delete() }
        if (fileToVerify != tempFile) {
            runCatching { fileToVerify.delete() }
        }

        when (commitResult) {
            is StorageCommitResult.Error -> {
                failTask(task.id, commitResult.code, commitResult.message)
            }
            is StorageCommitResult.Saved -> {
                val completedEntity = (taskDao.getTaskById(task.id) ?: task).copy(
                    status = DownloadStatus.COMPLETED.name,
                    downloadedBytes = commitResult.bytesWritten,
                    totalBytes = commitResult.bytesWritten,
                    progressPercent = 100,
                    speedBytesPerSec = 0L,
                    etaSeconds = 0L,
                    verifiedDurationSeconds = verificationReport.actualDurationSeconds,
                    hasVideoTrack = verificationReport.hasVideoStream,
                    hasAudioTrack = verificationReport.hasAudioStream,
                    verificationStatus = verificationReport.status.name,
                    sha256Checksum = verificationReport.sha256Checksum,
                    destinationFolderLabel = commitResult.displayLocation,
                    destinationUriOrPath = commitResult.finalUriOrPath,
                    diagnosticCode = verificationReport.diagnosticCode?.name,
                    errorMessage = verificationReport.summaryMessage,
                    completedAtMs = System.currentTimeMillis()
                )
                taskDao.updateTask(completedEntity)
                updateTelemetrySample(0L)

                if (prefs.notificationsEnabled && prefs.completionAlertsEnabled) {
                    notificationHelper.notifyCompletion(
                        taskId = task.id,
                        title = task.title,
                        verificationStatus = verificationReport.status
                    )
                }
            }
        }
    }

    suspend fun pauseTask(taskId: String) {
        taskDao.updateStatus(taskId, DownloadStatus.PAUSED.name)
        activeJobs[taskId]?.cancel()
        activeJobs.remove(taskId)
        notificationHelper.cancelNotification(taskId)
        processQueue()
    }

    suspend fun resumeTask(taskId: String) {
        val task = taskDao.getTaskById(taskId) ?: return
        val prefs = preferencesRepository.preferencesFlow.first()
        val licenseCheck = licenseManager.verifyEntitlementToken(
            prefs.accountTier.name,
            prefs.signedEntitlementToken
        )
        if (licenseCheck.effectiveTier == AccountTier.STANDARD && task.videoHeight > 1080) {
            failTask(
                taskId = taskId,
                code = DiagnosticCode.PREMIUM_ENTITLEMENT_UNAVAILABLE,
                message = "Cannot resume ${task.videoHeight}p download in Standard mode (1080p maximum enforced)."
            )
            return
        }
        taskDao.updateStatus(taskId, DownloadStatus.QUEUED.name)
        processQueue()
    }

    suspend fun cancelTask(taskId: String) {
        val task = taskDao.getTaskById(taskId)
        taskDao.updateStatus(taskId, DownloadStatus.CANCELLED.name)
        activeJobs[taskId]?.cancel()
        activeJobs.remove(taskId)
        task?.tempFilePath?.let { runCatching { File(it).delete() } }
        notificationHelper.cancelNotification(taskId)
        processQueue()
    }

    suspend fun retryTask(taskId: String) {
        val task = taskDao.getTaskById(taskId) ?: return
        val prefs = preferencesRepository.preferencesFlow.first()
        val licenseCheck = licenseManager.verifyEntitlementToken(
            prefs.accountTier.name,
            prefs.signedEntitlementToken
        )
        if (licenseCheck.effectiveTier == AccountTier.STANDARD && task.videoHeight > 1080) {
            failTask(
                taskId = taskId,
                code = DiagnosticCode.PREMIUM_ENTITLEMENT_UNAVAILABLE,
                message = "Cannot retry ${task.videoHeight}p download in Standard mode (1080p maximum enforced)."
            )
            return
        }

        val resetTask = task.copy(
            status = DownloadStatus.QUEUED.name,
            retryCount = 0,
            errorMessage = null,
            diagnosticCode = null
        )
        taskDao.updateTask(resetTask)
        processQueue()
    }

    suspend fun pauseAllActive() {
        val all = taskDao.getAllTasksSnapshot()
        all.filter {
            it.status in setOf(
                DownloadStatus.QUEUED.name,
                DownloadStatus.DOWNLOADING.name,
                DownloadStatus.ANALYZING.name
            )
        }.forEach { task ->
            pauseTask(task.id)
        }
    }

    suspend fun resumeAllPaused() {
        val all = taskDao.getAllTasksSnapshot()
        all.filter { it.status == DownloadStatus.PAUSED.name }.forEach { task ->
            resumeTask(task.id)
        }
    }

    suspend fun updateTaskPriority(taskId: String, newPriority: QueuePriority) {
        val task = taskDao.getTaskById(taskId) ?: return
        taskDao.updatePriorityAndOrder(taskId, newPriority.level, task.queueOrder)
        processQueue()
    }

    suspend fun moveTaskOrder(taskId: String, moveUp: Boolean) {
        val all = taskDao.getAllTasksSnapshot().sortedBy { it.queueOrder }
        val index = all.indexOfFirst { it.id == taskId }
        if (index == -1) return
        val swapIndex = if (moveUp) index - 1 else index + 1
        if (swapIndex !in all.indices) return

        val current = all[index]
        val neighbor = all[swapIndex]
        taskDao.updatePriorityAndOrder(current.id, current.priorityLevel, neighbor.queueOrder)
        taskDao.updatePriorityAndOrder(neighbor.id, neighbor.priorityLevel, current.queueOrder)
        processQueue()
    }

    private suspend fun failTask(
        taskId: String,
        code: DiagnosticCode,
        message: String,
        verificationStatus: VerificationStatus = VerificationStatus.FAILED
    ) {
        val task = taskDao.getTaskById(taskId) ?: return
        DiagnosticLogger.record(code, task.sourceUrl, message)
        val failed = task.copy(
            status = DownloadStatus.FAILED.name,
            speedBytesPerSec = 0L,
            etaSeconds = 0L,
            verificationStatus = verificationStatus.name,
            diagnosticCode = code.name,
            errorMessage = message
        )
        taskDao.updateTask(failed)
        notificationHelper.notifyFailure(taskId, task.title, code.title)
    }

    private fun classifyException(e: Exception): DiagnosticCode {
        if (e is HttpTransferException) return e.code
        val msg = e.message ?: ""
        return when {
            msg.contains("HTTP_AUTH_FAILURE") -> DiagnosticCode.HTTP_AUTH_FAILURE
            msg.contains("ACCESS_RESTRICTED") -> DiagnosticCode.ACCESS_RESTRICTED
            msg.contains("SESSION_EXPIRED") -> DiagnosticCode.SESSION_EXPIRED
            msg.contains("SOURCE_UNAVAILABLE") -> DiagnosticCode.SOURCE_UNAVAILABLE
            msg.contains("timeout", ignoreCase = true) -> DiagnosticCode.NETWORK_TIMEOUT
            e is java.net.UnknownHostException -> DiagnosticCode.DNS_FAILURE
            e is SecurityException -> DiagnosticCode.UNSUPPORTED_SOURCE
            else -> DiagnosticCode.CONNECTION_INTERRUPTED
        }
    }

    private fun isNetworkPermitted(wifiOnly: Boolean, allowCellular: Boolean): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return true
            val network = cm.activeNetwork ?: return true
            val caps = cm.getNetworkCapabilities(network) ?: return true
            val isWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            val isCellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)

            if (wifiOnly && !isWifi) return false
            if (!allowCellular && isCellular && !isWifi) return false
            true
        } catch (_: Exception) {
            true
        }
    }

    private fun isWithinScheduleWindow(startHour: Int, endHour: Int): Boolean {
        val currentHour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return if (startHour <= endHour) {
            currentHour in startHour..endHour
        } else {
            currentHour >= startHour || currentHour <= endHour
        }
    }

    @Synchronized
    private fun updateTelemetrySample(currentSpeedBps: Long) {
        if (currentSpeedBps > peakSpeedBytes) {
            peakSpeedBytes = currentSpeedBps
        }
        if (currentSpeedBps > 0L) {
            speedSamplesSum += currentSpeedBps
            speedSamplesCount++
        }
        val avg = if (speedSamplesCount > 0L) speedSamplesSum / speedSamplesCount else 0L
        val mbps = (currentSpeedBps * 8f) / (1024f * 1024f)

        if (speedHistoryMbps.size >= 24) {
            speedHistoryMbps.removeFirst()
        }
        speedHistoryMbps.addLast(mbps.coerceAtLeast(0f))

        _telemetry.value = SpeedTelemetrySnapshot(
            currentSpeedBytesPerSec = currentSpeedBps,
            peakSpeedBytesPerSec = peakSpeedBytes,
            averageSpeedBytesPerSec = avg,
            historyPointsMbps = speedHistoryMbps.toList()
        )
    }
}
