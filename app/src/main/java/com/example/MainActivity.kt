package com.example

import android.Manifest
import android.app.PictureInPictureParams
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Queue
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.database.DownloadTaskEntity
import com.example.ui.DownloaderViewModel
import com.example.ui.MainNavTab
import com.example.ui.OverlayScreen
import com.example.ui.dashboard.DashboardScreen
import com.example.ui.downloads.DownloadsScreen
import com.example.ui.history.HistoryScreen
import com.example.ui.player.VideoPlayerScreen
import com.example.ui.queue.QueueScreen
import com.example.ui.settings.FirstRunOnboardingScreen
import com.example.ui.settings.PremiumEntitlementScreen
import com.example.ui.settings.SettingsScreen
import com.example.ui.theme.CyberBlack
import com.example.ui.theme.CyberNavyDark
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonCyanBright
import com.example.ui.theme.NeonPurple
import com.example.ui.theme.TextMutedSlate
import java.io.File

class MainActivity : ComponentActivity() {

    private val viewModel: DownloaderViewModel by viewModels {
        DownloaderViewModel.Factory(applicationContext)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingShareIntent(intent)

        setContent {
            MyApplicationTheme {
                UniversalVideoDownloaderApp(
                    viewModel = viewModel,
                    onEnterPip = { enterPipIfSupported() }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingShareIntent(intent)
    }

    internal fun handleIncomingShareIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!sharedText.isNullOrBlank()) {
                viewModel.handleSharedText(sharedText)
            }
        }
    }

    private fun enterPipIfSupported() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                val params = PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(16, 9))
                    .build()
                enterPictureInPictureMode(params)
            }
        }
    }
}

@Composable
fun UniversalVideoDownloaderApp(
    viewModel: DownloaderViewModel,
    onEnterPip: () -> Unit = {}
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val tasks by viewModel.allTasks.collectAsStateWithLifecycle()
    val telemetry by viewModel.speedTelemetry.collectAsStateWithLifecycle()
    val storage by viewModel.storageSnapshot.collectAsStateWithLifecycle()

    // SAF Directory Picker Launcher (Android Storage Access Framework + SD Card support)
    val safFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            viewModel.onSafFolderSelected(treeUri)
        }
    }

    // Batch TXT File Picker Launcher
    val txtBatchLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { docUri ->
        if (docUri != null) {
            runCatching {
                val lines = context.contentResolver.openInputStream(docUri)
                    ?.bufferedReader()
                    ?.readLines()
                    .orEmpty()
                viewModel.confirmBatchImport(lines)
            }
        }
    }

    // Optional Runtime Notification Permission Launcher for Android 13+
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.updateNotificationPrefs(granted, granted)
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = CyberBlack,
        contentWindowInsets = WindowInsets.safeDrawing,
        bottomBar = {
            if (uiState.overlayScreen == OverlayScreen.NONE && !uiState.isPlayerFullscreenLandscape) {
                NavigationBar(
                    containerColor = CyberNavyDark,
                    modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars)
                ) {
                    val items = listOf(
                        Triple(MainNavTab.HOME, Icons.Default.Home, "nav_home"),
                        Triple(MainNavTab.DOWNLOADS, Icons.Default.Download, "nav_downloads"),
                        Triple(MainNavTab.QUEUE, Icons.Default.Queue, "nav_queue"),
                        Triple(MainNavTab.HISTORY, Icons.Default.History, "nav_history"),
                        Triple(MainNavTab.PLAYER, Icons.Default.PlayCircle, "nav_player")
                    )
                    items.forEach { (tab, icon, tag) ->
                        val selected = uiState.currentTab == tab
                        NavigationBarItem(
                            selected = selected,
                            onClick = { viewModel.selectTab(tab) },
                            icon = {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = tab.label
                                )
                            },
                            label = {
                                Text(
                                    text = tab.label,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    fontSize = 9.5.sp,
                                    letterSpacing = (-0.25).sp
                                )
                            },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = CyberBlack,
                                selectedTextColor = NeonCyanBright,
                                indicatorColor = NeonCyan,
                                unselectedIconColor = TextMutedSlate,
                                unselectedTextColor = TextMutedSlate
                            ),
                            modifier = Modifier.testTag(tag)
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (uiState.overlayScreen) {
                OverlayScreen.ONBOARDING -> {
                    FirstRunOnboardingScreen(
                        preferences = preferences,
                        onPickSafFolder = { safFolderLauncher.launch(null) },
                        onSetWifiOnly = { viewModel.updateNetworkConstraints(it, preferences.allowCellularDownloads) },
                        onSetNotifications = { enabled ->
                            if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                viewModel.updateNotificationPrefs(enabled, enabled)
                            }
                        },
                        onFinishOnboarding = { viewModel.completeOnboarding() }
                    )
                }
                OverlayScreen.SETTINGS -> {
                    SettingsScreen(
                        preferences = preferences,
                        diagnosticEvents = uiState.diagnosticEvents,
                        onBack = { viewModel.closeOverlay() },
                        onPickSafFolder = { safFolderLauncher.launch(null) },
                        onSetStorageMode = { viewModel.setStorageMode(it) },
                        onConcurrentLimitChange = { viewModel.updateConcurrentLimit(it) },
                        onBandwidthLimitChange = { viewModel.updateBandwidthLimit(it) },
                        onNetworkConstraintsChange = { wifi, cell -> viewModel.updateNetworkConstraints(wifi, cell) },
                        onRetryAttemptsChange = { viewModel.updateRetryAttempts(it) },
                        onNotificationsChange = { en, al -> viewModel.updateNotificationPrefs(en, al) },
                        onScheduleChange = { en, s, e -> viewModel.updateSchedulePrefs(en, s, e) },
                        onNeonAnimationsChange = { viewModel.updateNeonAnimations(it) },
                        onAuthorizedAccountChange = { viewModel.updateAuthorizedCloudAccount(it) },
                        onActivateDeveloperMode = { viewModel.activateDeveloperMode() },
                        onSwitchStandardMode = { viewModel.switchToStandard1080pMode() },
                        onExportDiagnostics = {
                            val report = viewModel.exportRedactedDiagnostics()
                            sharePlainText(context, "Universal HD Diagnostics", report)
                        }
                    )
                }
                OverlayScreen.PREMIUM -> {
                    PremiumEntitlementScreen(
                        preferences = preferences,
                        onBack = { viewModel.closeOverlay() },
                        onActivateDeveloperPro = { viewModel.activateDeveloperMode() },
                        onSwitchToStandard1080p = { viewModel.switchToStandard1080pMode() }
                    )
                }
                OverlayScreen.NONE -> {
                    when (uiState.currentTab) {
                        MainNavTab.HOME -> {
                            DashboardScreen(
                                uiState = uiState,
                                preferences = preferences,
                                tasks = tasks,
                                telemetry = telemetry,
                                storage = storage,
                                onUrlChange = { viewModel.updateUrlInput(it) },
                                onPasswordChange = { viewModel.updateSharePassword(it) },
                                onPasteFromClipboard = {
                                    val pasted = readClipboardText(context)
                                    if (!pasted.isNullOrBlank()) {
                                        viewModel.handleSharedText(pasted)
                                    }
                                },
                                onAnalyzeUrl = { viewModel.analyzeCurrentUrl() },
                                onSelectQuality = { q, fmt -> viewModel.selectQuality(q, fmt) },
                                onStartDownload = { confirmed -> viewModel.startDownload(confirmed) },
                                onDismissConversionPrompt = { viewModel.dismissConversionPrompt() },
                                onSelectSamplePreset = { viewModel.selectSamplePreset(it) },
                                onRequestPickFolder = { safFolderLauncher.launch(null) },
                                onRequestBatchTxtImport = {
                                    txtBatchLauncher.launch(arrayOf("text/plain"))
                                },
                                onConfirmSharedBatch = { viewModel.confirmBatchImport(it) },
                                onDismissSharedBatch = { viewModel.dismissBatchCandidates() },
                                onPauseTask = { viewModel.pauseTask(it) },
                                onResumeTask = { viewModel.resumeTask(it) },
                                onCancelTask = { viewModel.cancelTask(it) },
                                onPlayCompletedTask = { viewModel.openInBuiltInPlayer(it) },
                                onOpenSettings = { viewModel.openOverlay(OverlayScreen.SETTINGS) },
                                onOpenPremium = { viewModel.openOverlay(OverlayScreen.PREMIUM) },
                                onToggleAccountTier = { viewModel.toggleAccountTierMode() }
                            )
                        }
                        MainNavTab.DOWNLOADS -> {
                            DownloadsScreen(
                                tasks = tasks,
                                searchQuery = uiState.downloadsSearchQuery,
                                statusFilter = uiState.downloadsStatusFilter,
                                sortOption = uiState.downloadsSort,
                                onSearchQueryChange = { viewModel.updateDownloadsSearch(it) },
                                onStatusFilterChange = { viewModel.updateDownloadsFilter(it) },
                                onSortOptionChange = { viewModel.updateDownloadsSort(it) },
                                onPlayInApp = { viewModel.openInBuiltInPlayer(it) },
                                onOpenExternalFile = { openDownloadedVideoFile(context, it) },
                                onShareFile = { shareDownloadedVideoFile(context, it) },
                                onDeleteFromHistory = { viewModel.deleteFromHistoryOnly(it) },
                                onDeletePhysicalFile = { viewModel.deleteHistoryAndPhysicalFile(it) }
                            )
                        }
                        MainNavTab.QUEUE -> {
                            QueueScreen(
                                tasks = tasks,
                                concurrentLimit = preferences.concurrentDownloadLimit,
                                onConcurrentLimitChange = { viewModel.updateConcurrentLimit(it) },
                                onPauseAll = { viewModel.pauseAllTasks() },
                                onResumeAll = { viewModel.resumeAllTasks() },
                                onPauseTask = { viewModel.pauseTask(it) },
                                onResumeTask = { viewModel.resumeTask(it) },
                                onCancelTask = { viewModel.cancelTask(it) },
                                onRetryTask = { viewModel.retryTask(it) },
                                onSetPriority = { id, prio -> viewModel.setTaskPriority(id, prio) },
                                onMoveOrder = { id, up -> viewModel.moveTaskInQueue(id, up) }
                            )
                        }
                        MainNavTab.HISTORY -> {
                            HistoryScreen(
                                tasks = tasks,
                                searchQuery = uiState.historySearchQuery,
                                onSearchChange = { viewModel.updateHistorySearch(it) },
                                onCopySha256 = { hash ->
                                    copyToClipboard(context, "SHA-256", hash)
                                    Toast.makeText(context, "SHA-256 checksum copied", Toast.LENGTH_SHORT).show()
                                },
                                onPlayTask = { viewModel.openInBuiltInPlayer(it) },
                                onShareTask = { shareDownloadedVideoFile(context, it) },
                                onClearFinishedHistory = { viewModel.clearFinishedHistory() }
                            )
                        }
                        MainNavTab.PLAYER -> {
                            VideoPlayerScreen(
                                tasks = tasks,
                                activeTaskId = uiState.activePlayerTaskId,
                                isFullscreenLandscape = uiState.isPlayerFullscreenLandscape,
                                onSelectTask = { viewModel.openInBuiltInPlayer(it) },
                                onSavePlaybackPosition = { id, pos -> viewModel.savePlaybackPosition(id, pos) },
                                onToggleFullscreenLandscape = { viewModel.togglePlayerFullscreen(it) },
                                onEnterPipMode = onEnterPip,
                                onShareVideo = { shareDownloadedVideoFile(context, it) }
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun readClipboardText(context: Context): String? {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
    val item = cm.primaryClip?.getItemAt(0) ?: return null
    return item.coerceToText(context)?.toString()
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}

private fun sharePlainText(context: Context, subject: String, body: String) {
    runCatching {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, body)
        }
        context.startActivity(Intent.createChooser(intent, subject))
    }
}

private fun openDownloadedVideoFile(context: Context, task: DownloadTaskEntity) {
    runCatching {
        val uri = resolveShareableUri(context, task) ?: return
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "video/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Open Video"))
    }
}

private fun shareDownloadedVideoFile(context: Context, task: DownloadTaskEntity) {
    runCatching {
        val uri = resolveShareableUri(context, task)
        val intent = Intent(Intent.ACTION_SEND).apply {
            if (uri != null) {
                type = "video/mp4"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } else {
                type = "text/plain"
            }
            putExtra(Intent.EXTRA_SUBJECT, task.title)
            putExtra(
                Intent.EXTRA_TEXT,
                "${task.title} (${task.resolutionLabel}) • SHA-256: ${task.sha256Checksum ?: "N/A"}"
            )
        }
        context.startActivity(Intent.createChooser(intent, "Share Video"))
    }
}

private fun resolveShareableUri(context: Context, task: DownloadTaskEntity): android.net.Uri? {
    val path = task.destinationUriOrPath
    if (path.isBlank()) return null
    if (path.startsWith("content://")) {
        return android.net.Uri.parse(path)
    }
    val file = File(path)
    if (!file.exists()) return null
    return FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        file
    )
}
