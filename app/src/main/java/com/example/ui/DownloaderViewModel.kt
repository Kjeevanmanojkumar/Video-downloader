package com.example.ui

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.database.DownloadTaskEntity
import com.example.data.preferences.UserPreferencesState
import com.example.diagnostics.DiagnosticCode
import com.example.diagnostics.DiagnosticEvent
import com.example.diagnostics.DiagnosticLogger
import com.example.domain.download.DownloadStatus
import com.example.domain.download.MediaAnalysisResult
import com.example.domain.download.QueuePriority
import com.example.domain.download.VerificationStatus
import com.example.domain.download.VideoQuality
import com.example.domain.licensing.AccountTier
import com.example.downloader.adapters.AdapterAnalysisOutcome
import com.example.downloader.adapters.AuthorizedSampleMediaCatalog
import com.example.downloader.core.EnqueueOutcome
import com.example.downloader.core.SpeedTelemetrySnapshot
import com.example.platform.background.AppContainer
import com.example.platform.background.BackgroundDownloadWorker
import com.example.platform.storage.StorageDestinationManager
import com.example.platform.storage.StorageStatusSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class MainNavTab(val route: String, val label: String) {
    HOME("dashboard", "Home"),
    DOWNLOADS("downloads", "Downloads"),
    QUEUE("queue", "Queue"),
    HISTORY("history", "History"),
    PLAYER("player", "Player")
}

enum class OverlayScreen {
    NONE,
    SETTINGS,
    PREMIUM,
    ONBOARDING
}

enum class DownloadsSortOption(val label: String) {
    NEWEST("Newest"),
    LARGEST("Largest Size"),
    HIGHEST_QUALITY("Highest Quality")
}

data class AnalysisFeedbackState(
    val title: String,
    val code: DiagnosticCode? = null,
    val message: String,
    val recoveryHint: String? = null,
    val isError: Boolean = false
)

data class DashboardUiState(
    val currentTab: MainNavTab = MainNavTab.HOME,
    val overlayScreen: OverlayScreen = OverlayScreen.NONE,
    val urlInput: String = AuthorizedSampleMediaCatalog.presets.first().url,
    val sharePasswordInput: String = "",
    val selectedQuality: VideoQuality = VideoQuality.P1080,
    val selectedFormatId: String? = null,
    val selectedPriority: QueuePriority = QueuePriority.NORMAL,
    val isAnalyzing: Boolean = false,
    val currentAnalysis: MediaAnalysisResult? = null,
    val lastFailedUrl: String? = null,
    val bannerMessage: String? = null,
    val bannerIsError: Boolean = false,
    val feedbackState: AnalysisFeedbackState? = null,
    val pending1080pConversionMessage: String? = null,
    val sharedBatchCandidates: List<String> = emptyList(),
    val downloadsSearchQuery: String = "",
    val downloadsStatusFilter: String = "ALL",
    val downloadsSort: DownloadsSortOption = DownloadsSortOption.NEWEST,
    val historySearchQuery: String = "",
    val activePlayerTaskId: String? = null,
    val isPlayerFullscreenLandscape: Boolean = false,
    val diagnosticEvents: List<DiagnosticEvent> = emptyList()
)

class DownloaderViewModel(
    private val appContext: Context,
    private val container: AppContainer
) : ViewModel() {

    private val _uiState = MutableStateFlow(DashboardUiState())
    val uiState: StateFlow<DashboardUiState> = _uiState.asStateFlow()

    val preferences: StateFlow<UserPreferencesState> = container.preferencesRepository.preferencesFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = UserPreferencesState()
        )

    val allTasks: StateFlow<List<DownloadTaskEntity>> = container.database.downloadTaskDao()
        .observeAllTasks()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val speedTelemetry: StateFlow<SpeedTelemetrySnapshot> = container.downloadEngine.telemetry

    val storageSnapshot: StateFlow<StorageStatusSnapshot> = preferences
        .combine(_uiState) { prefs, _ ->
            container.storageManager.inspectStorage(
                mode = prefs.selectedStorageMode,
                customSafUri = prefs.customSafTreeUri,
                customDisplayName = prefs.customFolderDisplayName
            )
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = container.storageManager.inspectStorage(
                StorageDestinationManager.MODE_APP_STORAGE,
                "",
                "App Downloads (/files/downloads)"
            )
        )

    init {
        // Trigger initial URL analysis so the dashboard shows live verified metadata immediately
        analyzeCurrentUrl()
        // Resume eligible queued tasks
        container.downloadEngine.processQueue()
    }

    fun selectTab(tab: MainNavTab) {
        _uiState.update { it.copy(currentTab = tab, overlayScreen = OverlayScreen.NONE) }
    }

    fun openOverlay(overlay: OverlayScreen) {
        _uiState.update {
            it.copy(
                overlayScreen = overlay,
                diagnosticEvents = DiagnosticLogger.getEvents()
            )
        }
    }

    fun closeOverlay() {
        _uiState.update { it.copy(overlayScreen = OverlayScreen.NONE) }
    }

    fun updateUrlInput(newUrl: String) {
        _uiState.update {
            it.copy(
                urlInput = newUrl,
                lastFailedUrl = if (newUrl.trim() == it.lastFailedUrl) it.lastFailedUrl else null,
                bannerMessage = null,
                feedbackState = null,
                pending1080pConversionMessage = null
            )
        }
    }

    fun updateSharePassword(password: String) {
        _uiState.update { it.copy(sharePasswordInput = password) }
    }

    fun selectSamplePreset(preset: AuthorizedSampleMediaCatalog.SampleEntry) {
        _uiState.update {
            it.copy(
                urlInput = preset.url,
                lastFailedUrl = null,
                bannerMessage = "Loaded authorized test source: ${preset.title}",
                bannerIsError = false,
                feedbackState = AnalysisFeedbackState(
                    title = "Loaded Test Source",
                    message = preset.title,
                    recoveryHint = "Analyzing page/stream metadata and available resolutions...",
                    isError = false
                )
            )
        }
        analyzeCurrentUrl()
    }

    fun selectQuality(quality: VideoQuality, formatId: String? = null) {
        val currentTier = preferences.value.accountTier
        if (currentTier == AccountTier.STANDARD && quality.isPremiumOnly) {
            val msg = "${quality.label} requires Developer/Premium Entitlement. Standard mode is capped at 1080p Full HD."
            _uiState.update {
                it.copy(
                    bannerMessage = msg,
                    bannerIsError = true,
                    feedbackState = AnalysisFeedbackState(
                        title = "1080p Standard Resolution Cap",
                        code = DiagnosticCode.PREMIUM_ENTITLEMENT_UNAVAILABLE,
                        message = msg,
                        recoveryHint = "Select 1080p or lower, or activate Developer Pro in the Premium Panel to unlock 2K/4K/8K.",
                        isError = true
                    )
                )
            }
            return
        }
        _uiState.update {
            it.copy(
                selectedQuality = quality,
                selectedFormatId = formatId,
                bannerMessage = null,
                feedbackState = null
            )
        }
    }

    fun selectPriority(priority: QueuePriority) {
        _uiState.update { it.copy(selectedPriority = priority) }
    }

    fun analyzeCurrentUrl() {
        val rawUrl = _uiState.value.urlInput.trim()
        val password = _uiState.value.sharePasswordInput.trim().takeIf { it.isNotEmpty() }
        if (rawUrl.isEmpty()) {
            val msg = "Enter or paste a video webpage, MP4/HLS/DASH link, or cloud share URL to analyze."
            _uiState.update {
                it.copy(
                    bannerMessage = msg,
                    bannerIsError = true,
                    feedbackState = AnalysisFeedbackState(
                        title = "URL Required",
                        message = msg,
                        recoveryHint = "Paste an HTTPS video webpage URL or tap one of the authorized sample chips above.",
                        isError = true
                    )
                )
            }
            return
        }

        _uiState.update {
            it.copy(
                isAnalyzing = true,
                lastFailedUrl = null,
                bannerMessage = null,
                feedbackState = null,
                pending1080pConversionMessage = null
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            val authAccount = preferences.value.authorizedCloudAccountName
            when (val outcome = container.adapterRegistry.analyzeUrl(rawUrl, password, authAccount)) {
                is AdapterAnalysisOutcome.Error -> {
                    _uiState.update {
                        it.copy(
                            isAnalyzing = false,
                            currentAnalysis = null,
                            lastFailedUrl = rawUrl,
                            bannerMessage = "${outcome.code.title}: ${outcome.message}",
                            bannerIsError = true,
                            feedbackState = AnalysisFeedbackState(
                                title = outcome.code.title,
                                code = outcome.code,
                                message = outcome.message,
                                recoveryHint = outcome.recoveryHint,
                                isError = true
                            ),
                            diagnosticEvents = DiagnosticLogger.getEvents()
                        )
                    }
                }
                is AdapterAnalysisOutcome.Success -> {
                    val analysis = outcome.result
                    val tier = preferences.value.accountTier
                    val currentQual = _uiState.value.selectedQuality
                    val adjustedQuality = if (tier == AccountTier.STANDARD && currentQual.isPremiumOnly) {
                        VideoQuality.P1080
                    } else {
                        currentQual
                    }
                    val isBlocked = !analysis.isDownloadable
                    val feedbackTitle = if (isBlocked) {
                        analysis.diagnosticCode?.title ?: analysis.statusClassification.displayTitle
                    } else {
                        "${analysis.urlCategory.badgeLabel} • ${analysis.sourceWebsite}"
                    }

                    _uiState.update {
                        it.copy(
                            isAnalyzing = false,
                            currentAnalysis = analysis,
                            lastFailedUrl = if (isBlocked) rawUrl else null,
                            selectedQuality = adjustedQuality,
                            selectedFormatId = null,
                            bannerMessage = analysis.statusMessage,
                            bannerIsError = isBlocked,
                            feedbackState = AnalysisFeedbackState(
                                title = feedbackTitle,
                                code = analysis.diagnosticCode,
                                message = analysis.statusMessage,
                                recoveryHint = analysis.recoveryHint,
                                isError = isBlocked
                            ),
                            diagnosticEvents = DiagnosticLogger.getEvents()
                        )
                    }
                }
            }
        }
    }

    fun startDownload(userConfirmed1080pConversion: Boolean = false) {
        val rawUrl = _uiState.value.urlInput.trim()
        val currentAnalysis = _uiState.value.currentAnalysis
        if (currentAnalysis != null && currentAnalysis.originalUrl == rawUrl && !currentAnalysis.isDownloadable) {
            val code = currentAnalysis.diagnosticCode ?: DiagnosticCode.ACCESS_RESTRICTED
            _uiState.update {
                it.copy(
                    lastFailedUrl = rawUrl,
                    bannerMessage = "${code.title}: ${currentAnalysis.statusMessage}",
                    bannerIsError = true,
                    feedbackState = AnalysisFeedbackState(
                        title = code.title,
                        code = code,
                        message = currentAnalysis.statusMessage,
                        recoveryHint = currentAnalysis.recoveryHint ?: code.recoveryAction,
                        isError = true
                    )
                )
            }
            return
        }

        if (currentAnalysis == null || currentAnalysis.originalUrl != rawUrl) {
            // Analyze first, then enqueue only if verified downloadable
            viewModelScope.launch(Dispatchers.IO) {
                val password = _uiState.value.sharePasswordInput.trim().takeIf { it.isNotEmpty() }
                val authAccount = preferences.value.authorizedCloudAccountName
                when (val outcome = container.adapterRegistry.analyzeUrl(rawUrl, password, authAccount)) {
                    is AdapterAnalysisOutcome.Error -> {
                        _uiState.update {
                            it.copy(
                                currentAnalysis = null,
                                lastFailedUrl = rawUrl,
                                bannerMessage = "${outcome.code.title}: ${outcome.message}",
                                bannerIsError = true,
                                feedbackState = AnalysisFeedbackState(
                                    title = outcome.code.title,
                                    code = outcome.code,
                                    message = outcome.message,
                                    recoveryHint = outcome.recoveryHint,
                                    isError = true
                                ),
                                diagnosticEvents = DiagnosticLogger.getEvents()
                            )
                        }
                    }
                    is AdapterAnalysisOutcome.Success -> {
                        _uiState.update {
                            it.copy(
                                currentAnalysis = outcome.result,
                                lastFailedUrl = if (!outcome.result.isDownloadable) rawUrl else null
                            )
                        }
                        enqueueAnalyzedMedia(outcome.result, userConfirmed1080pConversion)
                    }
                }
            }
        } else {
            viewModelScope.launch(Dispatchers.IO) {
                enqueueAnalyzedMedia(currentAnalysis, userConfirmed1080pConversion)
            }
        }
    }

    private suspend fun enqueueAnalyzedMedia(
        analysis: MediaAnalysisResult,
        userConfirmed1080pConversion: Boolean
    ) {
        val outcome = container.downloadEngine.enqueueDownload(
            analysis = analysis,
            requestedQuality = _uiState.value.selectedQuality,
            requestedFormatId = _uiState.value.selectedFormatId,
            priority = _uiState.value.selectedPriority,
            userConfirmed1080pConversion = userConfirmed1080pConversion
        )

        when (outcome) {
            is EnqueueOutcome.Enqueued -> {
                BackgroundDownloadWorker.scheduleBackgroundTransfer(
                    context = appContext,
                    taskId = outcome.taskId,
                    wifiOnly = preferences.value.wifiOnlyDownloads
                )
                val capNote = if (outcome.wasCappedTo1080p) " (Capped to 1080p for Standard mode)" else ""
                val msg = "Download started: ${analysis.title} [${outcome.appliedQuality.shortBadge}]$capNote"
                _uiState.update {
                    it.copy(
                        pending1080pConversionMessage = null,
                        bannerMessage = msg,
                        bannerIsError = false,
                        feedbackState = AnalysisFeedbackState(
                            title = "Transfer Queued",
                            message = msg,
                            isError = false
                        )
                    )
                }
            }
            is EnqueueOutcome.DuplicateDetected -> {
                val msg = "Already in queue: ${outcome.title}"
                _uiState.update {
                    it.copy(
                        bannerMessage = msg,
                        bannerIsError = false,
                        feedbackState = AnalysisFeedbackState(
                            title = "Duplicate Active Download",
                            message = msg,
                            recoveryHint = "Open the Queue or Downloads tab to monitor this existing task.",
                            isError = false
                        )
                    )
                }
            }
            is EnqueueOutcome.ConversionConfirmationNeeded -> {
                _uiState.update {
                    it.copy(
                        pending1080pConversionMessage = outcome.message,
                        bannerMessage = outcome.message,
                        bannerIsError = true,
                        feedbackState = AnalysisFeedbackState(
                            title = "1080p Conversion Confirmation",
                            code = DiagnosticCode.PREMIUM_ENTITLEMENT_UNAVAILABLE,
                            message = outcome.message,
                            recoveryHint = "Confirm conversion to 1080p or activate Developer Pro to download the original higher resolution.",
                            isError = true
                        )
                    )
                }
            }
            is EnqueueOutcome.Rejected -> {
                _uiState.update {
                    it.copy(
                        pending1080pConversionMessage = null,
                        bannerMessage = "${outcome.code.title}: ${outcome.message}",
                        bannerIsError = true,
                        feedbackState = AnalysisFeedbackState(
                            title = outcome.code.title,
                            code = outcome.code,
                            message = outcome.message,
                            recoveryHint = outcome.code.recoveryAction,
                            isError = true
                        ),
                        diagnosticEvents = DiagnosticLogger.getEvents()
                    )
                }
            }
        }
    }

    fun dismissConversionPrompt() {
        _uiState.update { it.copy(pending1080pConversionMessage = null) }
    }

    /**
     * Handles Android Share Intent (`ACTION_SEND`) or bulk text paste.
     * Never silently downloads—validates and analyzes single links or shows a batch review sheet!
     */
    fun handleSharedText(sharedText: String) {
        val urlRegex = Regex("https?://[^\\s\"'<>]+", RegexOption.IGNORE_CASE)
        val extractedUrls = urlRegex.findAll(sharedText).map { it.value.trim() }.distinct().toList()

        if (extractedUrls.isEmpty()) {
            _uiState.update {
                it.copy(
                    currentTab = MainNavTab.HOME,
                    urlInput = sharedText.trim(),
                    bannerMessage = "Received shared text. Tap Analyze to inspect.",
                    bannerIsError = false
                )
            }
            return
        }

        if (extractedUrls.size == 1) {
            _uiState.update {
                it.copy(
                    currentTab = MainNavTab.HOME,
                    overlayScreen = OverlayScreen.NONE,
                    urlInput = extractedUrls.first(),
                    bannerMessage = "Shared URL received. Analyzing available formats — select quality and tap Start Download.",
                    bannerIsError = false
                )
            }
            analyzeCurrentUrl()
        } else {
            _uiState.update {
                it.copy(
                    currentTab = MainNavTab.HOME,
                    overlayScreen = OverlayScreen.NONE,
                    urlInput = extractedUrls.first(),
                    sharedBatchCandidates = extractedUrls,
                    bannerMessage = "Received ${extractedUrls.size} shared URLs. Confirm batch queue import below.",
                    bannerIsError = false
                )
            }
            analyzeCurrentUrl()
        }
    }

    fun confirmBatchImport(urls: List<String>) {
        viewModelScope.launch(Dispatchers.IO) {
            val results = container.downloadEngine.enqueueBatchUrls(
                urls = urls,
                requestedQuality = _uiState.value.selectedQuality
            )
            val enqueuedCount = results.count { it.second is EnqueueOutcome.Enqueued }
            val rejectedCount = results.size - enqueuedCount
            _uiState.update {
                it.copy(
                    sharedBatchCandidates = emptyList(),
                    bannerMessage = "Batch Import: $enqueuedCount queued, $rejectedCount skipped/rejected.",
                    bannerIsError = enqueuedCount == 0 && rejectedCount > 0,
                    diagnosticEvents = DiagnosticLogger.getEvents()
                )
            }
        }
    }

    fun dismissBatchCandidates() {
        _uiState.update { it.copy(sharedBatchCandidates = emptyList()) }
    }

    fun pauseTask(taskId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            container.downloadEngine.pauseTask(taskId)
        }
    }

    fun resumeTask(taskId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            container.downloadEngine.resumeTask(taskId)
        }
    }

    fun cancelTask(taskId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            container.downloadEngine.cancelTask(taskId)
        }
    }

    fun retryTask(taskId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            container.downloadEngine.retryTask(taskId)
        }
    }

    fun pauseAllTasks() {
        viewModelScope.launch(Dispatchers.IO) {
            container.downloadEngine.pauseAllActive()
        }
    }

    fun resumeAllTasks() {
        viewModelScope.launch(Dispatchers.IO) {
            container.downloadEngine.resumeAllPaused()
        }
    }

    fun setTaskPriority(taskId: String, priority: QueuePriority) {
        viewModelScope.launch(Dispatchers.IO) {
            container.downloadEngine.updateTaskPriority(taskId, priority)
        }
    }

    fun moveTaskInQueue(taskId: String, moveUp: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            container.downloadEngine.moveTaskOrder(taskId, moveUp)
        }
    }

    fun deleteFromHistoryOnly(taskId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            container.database.downloadTaskDao().deleteTaskById(taskId)
        }
    }

    fun deleteHistoryAndPhysicalFile(task: DownloadTaskEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            container.storageManager.deleteDownloadedFile(task.destinationUriOrPath)
            container.database.downloadTaskDao().deleteTaskById(task.id)
        }
    }

    fun clearFinishedHistory() {
        viewModelScope.launch(Dispatchers.IO) {
            container.database.downloadTaskDao().clearFinishedHistory()
        }
    }

    fun openInBuiltInPlayer(task: DownloadTaskEntity) {
        _uiState.update {
            it.copy(
                activePlayerTaskId = task.id,
                currentTab = MainNavTab.PLAYER,
                overlayScreen = OverlayScreen.NONE
            )
        }
    }

    fun savePlaybackPosition(taskId: String, positionMs: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            container.database.downloadTaskDao().updatePlaybackPosition(taskId, positionMs)
        }
    }

    fun togglePlayerFullscreen(fullscreen: Boolean) {
        _uiState.update { it.copy(isPlayerFullscreenLandscape = fullscreen) }
    }

    fun updateDownloadsSearch(query: String) {
        _uiState.update { it.copy(downloadsSearchQuery = query) }
    }

    fun updateDownloadsFilter(filter: String) {
        _uiState.update { it.copy(downloadsStatusFilter = filter) }
    }

    fun updateDownloadsSort(sort: DownloadsSortOption) {
        _uiState.update { it.copy(downloadsSort = sort) }
    }

    fun updateHistorySearch(query: String) {
        _uiState.update { it.copy(historySearchQuery = query) }
    }

    // Account & Preferences Mutations
    fun toggleAccountTierMode() {
        viewModelScope.launch(Dispatchers.IO) {
            val current = preferences.value.accountTier
            if (current == AccountTier.DEVELOPER) {
                container.preferencesRepository.switchToStandardMode()
                _uiState.update {
                    it.copy(
                        selectedQuality = if (it.selectedQuality.isPremiumOnly) VideoQuality.P1080 else it.selectedQuality,
                        bannerMessage = "Switched to Standard Mode: 1080p maximum resolution enforced across UI & backend.",
                        bannerIsError = false
                    )
                }
            } else {
                container.preferencesRepository.activateDeveloperEntitlement()
                _uiState.update {
                    it.copy(
                        bannerMessage = "Keystore-signed Developer Entitlement Activated: 2K/4K/8K, Original & Batch unlocked.",
                        bannerIsError = false
                    )
                }
            }
        }
    }

    fun activateDeveloperMode() {
        viewModelScope.launch(Dispatchers.IO) {
            container.preferencesRepository.activateDeveloperEntitlement()
            _uiState.update {
                it.copy(
                    bannerMessage = "Verified Developer Entitlement Active.",
                    bannerIsError = false
                )
            }
        }
    }

    fun switchToStandard1080pMode() {
        viewModelScope.launch(Dispatchers.IO) {
            container.preferencesRepository.switchToStandardMode()
            _uiState.update {
                it.copy(
                    selectedQuality = if (it.selectedQuality.isPremiumOnly) VideoQuality.P1080 else it.selectedQuality,
                    bannerMessage = "Standard 1080p Mode Active.",
                    bannerIsError = false
                )
            }
        }
    }

    fun completeOnboarding() {
        viewModelScope.launch(Dispatchers.IO) {
            container.preferencesRepository.setOnboardingCompleted(true)
            _uiState.update { it.copy(overlayScreen = OverlayScreen.NONE) }
        }
    }

    fun onSafFolderSelected(treeUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val displayLabel = container.storageManager.persistSafFolderPermission(treeUri)
            container.preferencesRepository.setStorageDestination(
                mode = StorageDestinationManager.MODE_SAF_CUSTOM,
                safTreeUri = treeUri.toString(),
                displayName = displayLabel
            )
            _uiState.update {
                it.copy(
                    bannerMessage = "Destination updated to $displayLabel",
                    bannerIsError = false
                )
            }
        }
    }

    fun setStorageMode(mode: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val label = when (mode) {
                StorageDestinationManager.MODE_MEDIASTORE_DOWNLOADS -> "System Downloads (/Download/UniversalHD)"
                else -> "App Downloads (/files/downloads)"
            }
            container.preferencesRepository.setStorageDestination(
                mode = mode,
                safTreeUri = "",
                displayName = label
            )
        }
    }

    fun updateConcurrentLimit(limit: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            container.preferencesRepository.setConcurrentLimit(limit)
            container.downloadEngine.processQueue()
        }
    }

    fun updateBandwidthLimit(kbps: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            container.preferencesRepository.setBandwidthLimitKbps(kbps)
        }
    }

    fun updateNetworkConstraints(wifiOnly: Boolean, allowCellular: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            container.preferencesRepository.setNetworkConstraints(wifiOnly, allowCellular)
        }
    }

    fun updateRetryAttempts(retries: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            container.preferencesRepository.setRetryAttempts(retries)
        }
    }

    fun updateNotificationPrefs(enabled: Boolean, alerts: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            container.preferencesRepository.setNotificationPreferences(enabled, alerts)
        }
    }

    fun updateSchedulePrefs(enabled: Boolean, startHour: Int, endHour: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            container.preferencesRepository.setSchedulePreferences(enabled, startHour, endHour)
        }
    }

    fun updateNeonAnimations(enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            container.preferencesRepository.setNeonAnimations(enabled)
        }
    }

    fun updateAuthorizedCloudAccount(accountName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            container.preferencesRepository.setAuthorizedCloudAccount(accountName)
        }
    }

    fun exportRedactedDiagnostics(): String {
        return DiagnosticLogger.exportRedactedReport(
            appVersion = "1.0.0-Android",
            licenseTier = preferences.value.accountTier.displayName
        )
    }

    class Factory(
        private val context: Context,
        private val container: AppContainer = AppContainer.getInstance(context)
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return DownloaderViewModel(context.applicationContext, container) as T
        }
    }
}
