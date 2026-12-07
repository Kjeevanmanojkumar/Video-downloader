package com.example.ui.dashboard

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.data.database.DownloadTaskEntity
import com.example.data.preferences.UserPreferencesState
import com.example.domain.download.DownloadStatus
import com.example.domain.download.MediaAnalysisResult
import com.example.domain.download.VerificationStatus
import com.example.domain.download.VideoQuality
import com.example.domain.licensing.AccountTier
import com.example.downloader.adapters.AuthorizedSampleMediaCatalog
import com.example.downloader.core.SpeedTelemetrySnapshot
import com.example.platform.storage.StorageStatusSnapshot
import com.example.ui.AnalysisFeedbackState
import com.example.ui.DashboardUiState
import com.example.ui.components.DownloadPerformanceChartCard
import com.example.ui.components.ExpandableDiagnosticCard
import com.example.ui.components.GlassmorphicCard
import com.example.ui.components.NeonCyanButton
import com.example.ui.components.PurplePremiumFeaturesPanel
import com.example.ui.components.StatMetricCard
import com.example.ui.components.VerificationBadge
import com.example.ui.components.formatBytesSize
import com.example.ui.components.formatDurationSeconds
import com.example.ui.components.formatSpeedBps
import com.example.ui.theme.CyberBlack
import com.example.ui.theme.CyberBorderSubtle
import com.example.ui.theme.CyberNavyDark
import com.example.ui.theme.CyberPanelElevated
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ErrorCoral
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonCyanBright
import com.example.ui.theme.NeonPurple
import com.example.ui.theme.NeonPurpleLight
import com.example.ui.theme.PremiumMagenta
import com.example.ui.theme.TextMutedSlate
import com.example.ui.theme.TextPrimaryWhite
import com.example.ui.theme.TextSecondaryCyan
import com.example.ui.theme.UnverifiedAmber
import com.example.ui.theme.VerifiedGreen

@Composable
fun DashboardScreen(
    uiState: DashboardUiState,
    preferences: UserPreferencesState,
    tasks: List<DownloadTaskEntity>,
    telemetry: SpeedTelemetrySnapshot,
    storage: StorageStatusSnapshot,
    onUrlChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onPasteFromClipboard: () -> Unit,
    onAnalyzeUrl: () -> Unit,
    onSelectQuality: (VideoQuality, String?) -> Unit,
    onStartDownload: (Boolean) -> Unit,
    onDismissConversionPrompt: () -> Unit,
    onSelectSamplePreset: (AuthorizedSampleMediaCatalog.SampleEntry) -> Unit,
    onRequestPickFolder: () -> Unit,
    onRequestBatchTxtImport: () -> Unit,
    onConfirmSharedBatch: (List<String>) -> Unit,
    onDismissSharedBatch: () -> Unit,
    onPauseTask: (String) -> Unit,
    onResumeTask: (String) -> Unit,
    onCancelTask: (String) -> Unit,
    onPlayCompletedTask: (DownloadTaskEntity) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenPremium: () -> Unit,
    onToggleAccountTier: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activeTasks = remember(tasks) {
        tasks.filter {
            it.status in setOf(
                DownloadStatus.QUEUED.name,
                DownloadStatus.ANALYZING.name,
                DownloadStatus.DOWNLOADING.name,
                DownloadStatus.MERGING.name,
                DownloadStatus.VERIFYING.name,
                DownloadStatus.PAUSED.name
            )
        }
    }
    val completedTasks = remember(tasks) {
        tasks.filter { it.status == DownloadStatus.COMPLETED.name }
    }
    val totalDownloadedBytes = remember(completedTasks) {
        completedTasks.sumOf { it.downloadedBytes }
    }
    val verifiedCount = remember(completedTasks) {
        completedTasks.count { it.verificationStatus == VerificationStatus.VERIFIED_COMPLETE.name }
    }

    // 1080p conversion confirmation dialog for Standard users when a cloud file is only hosted above 1080p
    if (uiState.pending1080pConversionMessage != null) {
        AlertDialog(
            onDismissRequest = onDismissConversionPrompt,
            containerColor = CyberNavyDark,
            titleContentColor = NeonCyanBright,
            textContentColor = TextPrimaryWhite,
            title = { Text("1080p Standard Limit Confirmation") },
            text = { Text(uiState.pending1080pConversionMessage) },
            confirmButton = {
                Button(
                    onClick = { onStartDownload(true) },
                    colors = ButtonDefaults.buttonColors(containerColor = NeonCyan, contentColor = CyberBlack)
                ) {
                    Text("Convert & Download 1080p")
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissConversionPrompt) {
                    Text("Cancel", color = TextSecondaryCyan)
                }
            }
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(CyberBlack, CyberNavyDark, CyberBlack)
                )
            ),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 1. Top Futuristic Branding Header
        item {
            DashboardHeaderBar(
                accountTier = preferences.accountTier,
                onOpenPremium = onOpenPremium,
                onOpenSettings = onOpenSettings
            )
        }

        // 2. Horizontally Scrollable Statistic Cards
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                StatMetricCard(
                    title = "Active Downloads",
                    value = activeTasks.size.toString(),
                    subtitle = "QUEUE LIVE",
                    icon = Icons.Default.CloudDownload,
                    accentColor = NeonCyan
                )
                StatMetricCard(
                    title = "Completed",
                    value = completedTasks.size.toString(),
                    subtitle = "FINISHED",
                    icon = Icons.Default.CheckCircle,
                    accentColor = VerifiedGreen
                )
                StatMetricCard(
                    title = "Downloaded Size",
                    value = formatBytesSize(totalDownloadedBytes),
                    subtitle = "STORAGE",
                    icon = Icons.Default.SdStorage,
                    accentColor = ElectricBlue
                )
                StatMetricCard(
                    title = "Verified Complete",
                    value = if (completedTasks.isEmpty()) "READY" else "$verifiedCount/${completedTasks.size}",
                    subtitle = "SHA-256",
                    icon = Icons.Default.Verified,
                    accentColor = NeonPurpleLight
                )
            }
        }

        // Shared Multi-URL Batch Candidate Confirmation Banner
        if (uiState.sharedBatchCandidates.isNotEmpty()) {
            item {
                GlassmorphicCard(glowColor = NeonPurpleLight) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = "SHARED MULTI-LINK BATCH DETECTED (${uiState.sharedBatchCandidates.size} URLS)",
                            style = MaterialTheme.typography.labelLarge,
                            color = NeonPurpleLight
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Universal HD Video Downloader never silently starts shared links. Review and confirm queuing below.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondaryCyan
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = { onConfirmSharedBatch(uiState.sharedBatchCandidates) },
                                colors = ButtonDefaults.buttonColors(containerColor = NeonCyan, contentColor = CyberBlack)
                            ) {
                                Text("Queue All (${uiState.selectedQuality.shortBadge})")
                            }
                            OutlinedButton(onClick = onDismissSharedBatch) {
                                Text("Dismiss", color = TextSecondaryCyan)
                            }
                        }
                    }
                }
            }
        }

        // 3. Main Futuristic Download Card
        item {
            MainDownloadControlCard(
                uiState = uiState,
                preferences = preferences,
                storage = storage,
                onUrlChange = onUrlChange,
                onPasteFromClipboard = onPasteFromClipboard,
                onAnalyzeUrl = onAnalyzeUrl,
                onSelectQuality = onSelectQuality,
                onStartDownload = { onStartDownload(false) },
                onSelectSamplePreset = onSelectSamplePreset,
                onRequestPickFolder = onRequestPickFolder,
                onRequestBatchTxtImport = onRequestBatchTxtImport,
                onOpenSettings = onOpenSettings
            )
        }

        // 4. Media Preview Card (After URL Analysis)
        if (uiState.currentAnalysis != null) {
            item {
                AnalyzedMediaPreviewCard(
                    analysis = uiState.currentAnalysis,
                    accountTier = preferences.accountTier,
                    selectedQuality = uiState.selectedQuality,
                    selectedFormatId = uiState.selectedFormatId,
                    sharePasswordInput = uiState.sharePasswordInput,
                    onPasswordChange = onPasswordChange,
                    onAnalyzeWithPassword = onAnalyzeUrl,
                    onSelectFormat = { format ->
                        onSelectQuality(format.quality, format.formatId)
                    }
                )
            }
        }

        // 5. Active Downloads Section
        item {
            ActiveDownloadsSection(
                activeTasks = activeTasks,
                onPauseTask = onPauseTask,
                onResumeTask = onResumeTask,
                onCancelTask = onCancelTask
            )
        }

        // 6. Animated Download Performance Line Chart
        item {
            DownloadPerformanceChartCard(telemetry = telemetry)
        }

        // 7. Storage Destination & Usage Card
        item {
            StorageOverviewCard(
                storage = storage,
                onRequestPickFolder = onRequestPickFolder
            )
        }

        // 8. Purple Premium Features Panel (Matching Windows Reference Image)
        item {
            PurplePremiumFeaturesPanel(
                accountTier = preferences.accountTier,
                onOpenPremiumDetails = onOpenPremium,
                onSwitchModeQuick = onToggleAccountTier
            )
        }

        // 9. Recent Activity Section
        item {
            RecentActivitySection(
                recentTasks = tasks.take(5),
                onPlayTask = onPlayCompletedTask
            )
        }
    }
}

@Composable
private fun DashboardHeaderBar(
    accountTier: AccountTier,
    onOpenPremium: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Neon Gradient Logo Emblem
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(NeonCyan, ElectricBlue, NeonPurple)
                        )
                    )
                    .border(1.dp, NeonCyanBright, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Download,
                    contentDescription = "Universal HD Video Downloader Logo",
                    tint = CyberBlack,
                    modifier = Modifier.size(24.dp)
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "UNIVERSAL HD",
                    style = MaterialTheme.typography.titleLarge,
                    color = TextPrimaryWhite,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "VIDEO DOWNLOADER",
                        style = MaterialTheme.typography.labelSmall,
                        color = NeonCyan,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (accountTier == AccountTier.DEVELOPER) {
                            NeonPurple.copy(alpha = 0.28f)
                        } else {
                            CyberPanelElevated
                        },
                        border = BorderStroke(
                            1.dp,
                            if (accountTier == AccountTier.DEVELOPER) NeonPurpleLight else NeonCyan.copy(alpha = 0.5f)
                        ),
                        modifier = Modifier
                            .clickable(onClick = onOpenPremium)
                            .testTag("premium_badge_button")
                    ) {
                        Text(
                            text = if (accountTier == AccountTier.DEVELOPER) "DEV PRO" else "1080P STD",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (accountTier == AccountTier.DEVELOPER) NeonPurpleLight else NeonCyanBright,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            fontSize = 10.sp,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = onOpenPremium,
                modifier = Modifier.testTag("notifications_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Notifications,
                    contentDescription = "Notifications & Entitlement",
                    tint = NeonCyan
                )
            }
            IconButton(
                onClick = onOpenSettings,
                modifier = Modifier.testTag("settings_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Settings,
                    contentDescription = "Settings",
                    tint = TextPrimaryWhite
                )
            }
        }
    }
}

@Composable
private fun MainDownloadControlCard(
    uiState: DashboardUiState,
    preferences: UserPreferencesState,
    storage: StorageStatusSnapshot,
    onUrlChange: (String) -> Unit,
    onPasteFromClipboard: () -> Unit,
    onAnalyzeUrl: () -> Unit,
    onSelectQuality: (VideoQuality, String?) -> Unit,
    onStartDownload: () -> Unit,
    onSelectSamplePreset: (AuthorizedSampleMediaCatalog.SampleEntry) -> Unit,
    onRequestPickFolder: () -> Unit,
    onRequestBatchTxtImport: () -> Unit,
    onOpenSettings: () -> Unit
) {
    var qualityDropdownExpanded by remember { mutableStateOf(false) }

    GlassmorphicCard(
        modifier = Modifier.fillMaxWidth(),
        glowColor = NeonCyan,
        animateGlow = preferences.neonGlowAnimationsEnabled
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            // Glowing Header Banner inside Card
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                CyberPanelElevated,
                                NeonPurple.copy(alpha = 0.25f),
                                NeonCyan.copy(alpha = 0.18f)
                            )
                        )
                    )
                    .border(1.dp, NeonCyan.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(NeonCyan.copy(alpha = 0.18f))
                        .border(1.dp, NeonCyan, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.VideoFile,
                        contentDescription = "Video Engine",
                        tint = NeonCyanBright
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "ULTRA HD STREAM EXTRACTOR & VERIFIER",
                        style = MaterialTheme.typography.labelLarge,
                        color = NeonCyanBright
                    )
                    Text(
                        text = "Webpages • MP4 • HLS • DASH • TeraBox • DiskWala",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondaryCyan
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Quick Authorized Source Presets Row (for instant real network testing)
            Text(
                text = "AUTHORIZED TEST STREAMS & CLOUD SHARES (TAP TO LOAD):",
                style = MaterialTheme.typography.labelSmall,
                color = TextMutedSlate
            )
            Spacer(modifier = Modifier.height(6.dp))
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(AuthorizedSampleMediaCatalog.presets) { preset ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (uiState.urlInput == preset.url) {
                            NeonCyan.copy(alpha = 0.22f)
                        } else {
                            CyberNavyDark
                        },
                        border = BorderStroke(
                            1.dp,
                            if (uiState.urlInput == preset.url) NeonCyan else CyberBorderSubtle
                        ),
                        modifier = Modifier.clickable { onSelectSamplePreset(preset) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = null,
                                tint = NeonCyan,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = preset.badge,
                                style = MaterialTheme.typography.labelSmall,
                                color = TextPrimaryWhite
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Video URL Input Field
            OutlinedTextField(
                value = uiState.urlInput,
                onValueChange = onUrlChange,
                label = { Text("Paste Video Webpage, MP4, HLS/DASH or Cloud URL") },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = NeonCyan,
                    unfocusedBorderColor = CyberBorderSubtle,
                    focusedTextColor = TextPrimaryWhite,
                    unfocusedTextColor = TextPrimaryWhite,
                    focusedLabelColor = NeonCyan,
                    unfocusedLabelColor = TextSecondaryCyan,
                    focusedContainerColor = CyberBlack.copy(alpha = 0.55f),
                    unfocusedContainerColor = CyberBlack.copy(alpha = 0.55f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("url_input_field")
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Responsive Action Controls & Quality/Folder Selectors for Narrow Screens (<340dp inner width)
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val isNarrowCard = maxWidth < 340.dp

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (isNarrowCard) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = onPasteFromClipboard,
                                border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.6f)),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("paste_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ContentPaste,
                                    contentDescription = "Paste",
                                    tint = NeonCyan,
                                    modifier = Modifier.size(17.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Paste", color = TextPrimaryWhite, maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = onRequestBatchTxtImport,
                                border = BorderStroke(1.dp, NeonPurpleLight.copy(alpha = 0.6f)),
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("batch_import_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PlaylistAdd,
                                    contentDescription = "Batch TXT Import",
                                    tint = NeonPurpleLight,
                                    modifier = Modifier.size(17.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Batch TXT",
                                    color = NeonPurpleLight,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Button(
                            onClick = onAnalyzeUrl,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ElectricBlue,
                                contentColor = TextPrimaryWhite
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("analyze_button")
                        ) {
                            if (uiState.isAnalyzing) {
                                CircularProgressIndicator(
                                    color = TextPrimaryWhite,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(16.dp)
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.Analytics,
                                    contentDescription = "Analyze",
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Analyze Video Link", maxLines = 1)
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = onPasteFromClipboard,
                                border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.6f)),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("paste_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ContentPaste,
                                    contentDescription = "Paste",
                                    tint = NeonCyan,
                                    modifier = Modifier.size(17.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Paste", color = TextPrimaryWhite, maxLines = 1)
                            }

                            Button(
                                onClick = onAnalyzeUrl,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = ElectricBlue,
                                    contentColor = TextPrimaryWhite
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1.2f)
                                    .heightIn(min = 48.dp)
                                    .testTag("analyze_button")
                            ) {
                                if (uiState.isAnalyzing) {
                                    CircularProgressIndicator(
                                        color = TextPrimaryWhite,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(16.dp)
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.Analytics,
                                        contentDescription = "Analyze",
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Analyze", maxLines = 1)
                            }

                            OutlinedButton(
                                onClick = onRequestBatchTxtImport,
                                border = BorderStroke(1.dp, NeonPurpleLight.copy(alpha = 0.6f)),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("batch_import_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PlaylistAdd,
                                    contentDescription = "Batch TXT Import",
                                    tint = NeonPurpleLight,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("TXT", color = NeonPurpleLight, maxLines = 1)
                            }
                        }
                    }

                    val qualitySelectorBlock: @Composable (Modifier) -> Unit = { boxMod ->
                        Box(modifier = boxMod) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = CyberNavyDark,
                                border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.5f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 52.dp)
                                    .clickable { qualityDropdownExpanded = true }
                                    .testTag("quality_selector_button")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = Icons.Default.HighQuality,
                                            contentDescription = "Quality",
                                            tint = NeonCyan,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Column {
                                            Text(
                                                text = "QUALITY",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = TextMutedSlate,
                                                fontSize = 10.sp
                                            )
                                            Text(
                                                text = uiState.selectedQuality.label,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = TextPrimaryWhite,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }

                            DropdownMenu(
                                expanded = qualityDropdownExpanded,
                                onDismissRequest = { qualityDropdownExpanded = false },
                                modifier = Modifier.background(CyberNavyDark)
                            ) {
                                val availableQualities = uiState.currentAnalysis?.availableFormats
                                    ?.map { it.quality }
                                    ?.distinct()
                                    ?.ifEmpty { VideoQuality.entries }
                                    ?: VideoQuality.entries

                                VideoQuality.entries.forEach { quality ->
                                    val isLockedForStandard = preferences.accountTier == AccountTier.STANDARD && quality.isPremiumOnly
                                    val isSupportedBySource = quality in availableQualities ||
                                        quality == VideoQuality.BEST_AVAILABLE ||
                                        quality == VideoQuality.ORIGINAL_SOURCE

                                    DropdownMenuItem(
                                        text = {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Text(
                                                    text = quality.label,
                                                    color = when {
                                                        !isSupportedBySource -> TextMutedSlate
                                                        isLockedForStandard -> NeonPurpleLight
                                                        else -> TextPrimaryWhite
                                                    }
                                                )
                                                Spacer(modifier = Modifier.width(8.dp))
                                                if (quality.isPremiumOnly) {
                                                    Surface(
                                                        shape = RoundedCornerShape(6.dp),
                                                        color = NeonPurple.copy(alpha = 0.25f),
                                                        border = BorderStroke(1.dp, NeonPurpleLight)
                                                    ) {
                                                        Row(
                                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                            verticalAlignment = Alignment.CenterVertically
                                                        ) {
                                                            if (isLockedForStandard) {
                                                                Icon(
                                                                    imageVector = Icons.Default.Lock,
                                                                    contentDescription = "Locked",
                                                                    tint = NeonPurpleLight,
                                                                    modifier = Modifier.size(11.dp)
                                                                )
                                                                Spacer(modifier = Modifier.width(3.dp))
                                                            }
                                                            Text(
                                                                text = "PRO",
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = NeonPurpleLight,
                                                                fontSize = 10.sp
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        },
                                        onClick = {
                                            qualityDropdownExpanded = false
                                            onSelectQuality(quality, null)
                                        }
                                    )
                                }
                            }
                        }
                    }

                    val folderSelectorBlock: @Composable (Modifier) -> Unit = { surfMod ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = CyberNavyDark,
                            border = BorderStroke(1.dp, CyberBorderSubtle),
                            modifier = surfMod
                                .heightIn(min = 52.dp)
                                .clickable(onClick = onRequestPickFolder)
                                .testTag("change_folder_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.FolderOpen,
                                    contentDescription = "Destination Folder",
                                    tint = NeonPurpleLight,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column {
                                    Text(
                                        text = "OUTPUT FOLDER",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextMutedSlate,
                                        fontSize = 10.sp
                                    )
                                    Text(
                                        text = storage.displayPath,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = TextPrimaryWhite,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    if (isNarrowCard) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            qualitySelectorBlock(Modifier.fillMaxWidth())
                            folderSelectorBlock(Modifier.fillMaxWidth())
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            qualitySelectorBlock(Modifier.weight(1f))
                            folderSelectorBlock(Modifier.weight(1f))
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Expandable Status / Diagnostic Feedback Card inside Main Card
            val resolvedFeedback = uiState.feedbackState ?: uiState.bannerMessage?.takeIf { it.isNotBlank() }?.let { msg ->
                AnalysisFeedbackState(
                    title = if (uiState.bannerIsError) "Notice" else "Status",
                    message = msg,
                    isError = uiState.bannerIsError
                )
            }
            AnimatedVisibility(visible = resolvedFeedback != null) {
                if (resolvedFeedback != null) {
                    ExpandableDiagnosticCard(
                        feedback = resolvedFeedback,
                        actionLabel = if (resolvedFeedback.code == com.example.diagnostics.DiagnosticCode.HTTP_AUTH_FAILURE) {
                            "Configure Auth Session in Settings"
                        } else {
                            null
                        },
                        onActionClick = if (resolvedFeedback.code == com.example.diagnostics.DiagnosticCode.HTTP_AUTH_FAILURE) {
                            onOpenSettings
                        } else {
                            null
                        },
                        modifier = Modifier.padding(bottom = 12.dp)
                    )
                }
            }

            // Disable Start Download whenever the current URL is inaccessible, DRM-locked, expired, or failed
            val trimmedUrl = uiState.urlInput.trim()
            val matchingAnalysis = uiState.currentAnalysis?.takeIf { it.originalUrl == trimmedUrl }
            val isBlockedAnalysis = matchingAnalysis != null && !matchingAnalysis.isDownloadable
            val isFailedAnalysis = uiState.lastFailedUrl != null &&
                uiState.lastFailedUrl == trimmedUrl &&
                matchingAnalysis == null
            val canStartDownload = trimmedUrl.isNotEmpty() &&
                !uiState.isAnalyzing &&
                !isBlockedAnalysis &&
                !isFailedAnalysis

            val startButtonText = when {
                uiState.isAnalyzing -> "ANALYZING MEDIA..."
                isBlockedAnalysis -> when {
                    matchingAnalysis.isDrmProtected -> "DOWNLOAD DISABLED • DRM PROTECTED"
                    matchingAnalysis.isPreviewClip -> "DOWNLOAD DISABLED • PREVIEW ONLY"
                    matchingAnalysis.requiresPassword -> "ENTER SHARE PASSWORD TO UNLOCK"
                    matchingAnalysis.diagnosticCode == com.example.diagnostics.DiagnosticCode.SESSION_EXPIRED -> "DOWNLOAD DISABLED • LINK EXPIRED"
                    matchingAnalysis.diagnosticCode == com.example.diagnostics.DiagnosticCode.GEO_RESTRICTION -> "DOWNLOAD DISABLED • REGION BLOCKED"
                    matchingAnalysis.diagnosticCode == com.example.diagnostics.DiagnosticCode.HTTP_AUTH_FAILURE -> "DOWNLOAD DISABLED • AUTH REQUIRED"
                    matchingAnalysis.diagnosticCode == com.example.diagnostics.DiagnosticCode.ACCESS_RESTRICTED -> "DOWNLOAD DISABLED • ACCESS RESTRICTED"
                    else -> "DOWNLOAD UNAVAILABLE"
                }
                isFailedAnalysis -> when (uiState.feedbackState?.code) {
                    com.example.diagnostics.DiagnosticCode.SESSION_EXPIRED -> "DOWNLOAD DISABLED • LINK EXPIRED"
                    com.example.diagnostics.DiagnosticCode.HTTP_AUTH_FAILURE -> "DOWNLOAD DISABLED • AUTH REQUIRED"
                    com.example.diagnostics.DiagnosticCode.ACCESS_RESTRICTED -> "DOWNLOAD DISABLED • ACCESS RESTRICTED"
                    com.example.diagnostics.DiagnosticCode.GEO_RESTRICTION -> "DOWNLOAD DISABLED • REGION BLOCKED"
                    com.example.diagnostics.DiagnosticCode.DRM_PROTECTION -> "DOWNLOAD DISABLED • DRM PROTECTED"
                    else -> "DOWNLOAD UNAVAILABLE"
                }
                else -> "START DOWNLOAD (${uiState.selectedQuality.shortBadge})"
            }

            // Large Cyan START DOWNLOAD Button (automatically disabled for inaccessible media)
            NeonCyanButton(
                text = startButtonText,
                icon = if (canStartDownload) Icons.Default.Download else Icons.Default.Lock,
                onClick = onStartDownload,
                enabled = canStartDownload,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("start_download_button")
            )
        }
    }
}

@Composable
private fun AnalyzedMediaPreviewCard(
    analysis: MediaAnalysisResult,
    accountTier: AccountTier,
    selectedQuality: VideoQuality,
    selectedFormatId: String?,
    sharePasswordInput: String,
    onPasswordChange: (String) -> Unit,
    onAnalyzeWithPassword: () -> Unit,
    onSelectFormat: (com.example.domain.download.VideoFormatOption) -> Unit
) {
    GlassmorphicCard(
        modifier = Modifier.fillMaxWidth(),
        glowColor = if (!analysis.isDownloadable) ErrorCoral else ElectricBlue
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val isNarrowPreview = maxWidth < 330.dp
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (isNarrowPreview) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "ANALYZED MEDIA METADATA",
                                style = MaterialTheme.typography.labelLarge,
                                color = NeonCyan
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = NeonPurple.copy(alpha = 0.22f),
                                    border = BorderStroke(1.dp, NeonPurpleLight.copy(alpha = 0.55f))
                                ) {
                                    Text(
                                        text = analysis.urlCategory.badgeLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = NeonPurpleLight,
                                        fontSize = 10.sp,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                                    )
                                }
                                VerificationBadge(status = analysis.statusClassification)
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = "ANALYZED MEDIA",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = NeonCyan,
                                    maxLines = 1
                                )
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = NeonPurple.copy(alpha = 0.22f),
                                    border = BorderStroke(1.dp, NeonPurpleLight.copy(alpha = 0.55f))
                                ) {
                                    Text(
                                        text = analysis.urlCategory.badgeLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = NeonPurpleLight,
                                        fontSize = 10.sp,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        maxLines = 1
                                    )
                                }
                            }
                            VerificationBadge(status = analysis.statusClassification)
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    val thumbBlock: @Composable (Modifier) -> Unit = { thumbMod ->
                        Box(
                            modifier = thumbMod
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    Brush.linearGradient(
                                        listOf(CyberPanelElevated, NeonPurple.copy(alpha = 0.4f), NeonCyan.copy(alpha = 0.3f))
                                    )
                                )
                                .border(1.dp, NeonCyan.copy(alpha = 0.45f), RoundedCornerShape(12.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.VideoFile,
                                contentDescription = analysis.title,
                                tint = NeonCyanBright,
                                modifier = Modifier.size(28.dp)
                            )
                            if (analysis.thumbnailUrl.isNotBlank()) {
                                AsyncImage(
                                    model = analysis.thumbnailUrl,
                                    contentDescription = analysis.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.matchParentSize()
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = CyberBlack.copy(alpha = 0.8f),
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(4.dp)
                            ) {
                                Text(
                                    text = formatDurationSeconds(analysis.expectedDurationSeconds),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NeonCyanBright,
                                    fontSize = 10.sp,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }

                    val metaBlock: @Composable (Modifier) -> Unit = { metaMod ->
                        Column(modifier = metaMod) {
                            Text(
                                text = analysis.title,
                                style = MaterialTheme.typography.titleMedium,
                                color = TextPrimaryWhite,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "${analysis.sourceWebsite} • ${analysis.adapterName}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextSecondaryCyan
                            )
                            Text(
                                text = when {
                                    analysis.isDrmProtected -> "Status: DRM-PROTECTED STREAM (Download disabled)"
                                    analysis.isPreviewClip -> "Classification: PREVIEW CLIP (${analysis.expectedDurationSeconds ?: 30}s teaser vs ${analysis.fullVideoDurationSeconds ?: 1440}s full)"
                                    !analysis.isDownloadable -> "Status: ${analysis.diagnosticCode?.title ?: analysis.statusClassification.displayTitle} (Download disabled)"
                                    analysis.expectedDurationSeconds != null -> "Classification: FULL VIDEO (${formatDurationSeconds(analysis.expectedDurationSeconds)})"
                                    else -> "Classification: UNKNOWN DURATION (Will mark COMPLETED_UNVERIFIED)"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (!analysis.isDownloadable) ErrorCoral else VerifiedGreen
                            )
                        }
                    }

                    if (isNarrowPreview) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            thumbBlock(Modifier.fillMaxWidth().height(120.dp))
                            metaBlock(Modifier.fillMaxWidth())
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            thumbBlock(Modifier.size(width = 110.dp, height = 68.dp))
                            Spacer(modifier = Modifier.width(12.dp))
                            metaBlock(Modifier.weight(1f))
                        }
                    }
                }
            }

            // Password Input if TeraBox / Cloud share requires password
            if (analysis.requiresPassword) {
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = sharePasswordInput,
                        onValueChange = onPasswordChange,
                        label = { Text("Share Extraction Password") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("share_password_input")
                    )
                    Button(
                        onClick = onAnalyzeWithPassword,
                        colors = ButtonDefaults.buttonColors(containerColor = NeonCyan, contentColor = CyberBlack)
                    ) {
                        Text("Unlock")
                    }
                }
            }

            // Cloud Files Listing if TeraBox / DiskWala package contains shared files
            if (analysis.cloudFiles.isNotEmpty()) {
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "SHARED CLOUD PACKAGE FILES (${analysis.cloudFiles.size}):",
                    style = MaterialTheme.typography.labelSmall,
                    color = NeonPurpleLight
                )
                Spacer(modifier = Modifier.height(6.dp))
                analysis.cloudFiles.forEach { cf ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(CyberNavyDark)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = cf.fileName,
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextPrimaryWhite,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${cf.maxSourceHeight}p • ${formatBytesSize(cf.fileSizeBytes)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = NeonCyan
                        )
                    }
                }
            }

            // Available Verified Formats Chips
            if (analysis.availableFormats.isNotEmpty()) {
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "VERIFIED AVAILABLE FORMATS & CODECS:",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextMutedSlate
                )
                Spacer(modifier = Modifier.height(8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(analysis.availableFormats) { format ->
                        val isLocked = accountTier == AccountTier.STANDARD &&
                            (format.height > 1080 || format.quality.isPremiumOnly)
                        val isSelected = selectedFormatId == format.formatId ||
                            (selectedFormatId == null && selectedQuality == format.quality)

                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = when {
                                isSelected -> NeonCyan.copy(alpha = 0.22f)
                                isLocked -> CyberBlack.copy(alpha = 0.6f)
                                else -> CyberNavyDark
                            },
                            border = BorderStroke(
                                1.dp,
                                when {
                                    isSelected -> NeonCyan
                                    isLocked -> NeonPurple.copy(alpha = 0.5f)
                                    else -> CyberBorderSubtle
                                }
                            ),
                            modifier = Modifier.clickable { onSelectFormat(format) }
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (isLocked) {
                                        Icon(
                                            imageVector = Icons.Default.Lock,
                                            contentDescription = "Pro Only",
                                            tint = NeonPurpleLight,
                                            modifier = Modifier.size(12.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                    }
                                    Text(
                                        text = "${format.height}p • ${format.container}",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (isLocked) NeonPurpleLight else TextPrimaryWhite
                                    )
                                }
                                Text(
                                    text = "${format.videoCodec} + ${format.audioCodec}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondaryCyan,
                                    fontSize = 10.sp
                                )
                                Text(
                                    text = "${formatBytesSize(format.estimatedSizeBytes)} • ${format.protocol.badge}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NeonCyan,
                                    fontSize = 10.sp
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActiveDownloadsSection(
    activeTasks: List<DownloadTaskEntity>,
    onPauseTask: (String) -> Unit,
    onResumeTask: (String) -> Unit,
    onCancelTask: (String) -> Unit
) {
    GlassmorphicCard(
        modifier = Modifier.fillMaxWidth(),
        glowColor = ElectricBlue
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "ACTIVE DOWNLOAD QUEUE (${activeTasks.size})",
                    style = MaterialTheme.typography.labelLarge,
                    color = NeonCyan
                )
                Text(
                    text = if (activeTasks.isEmpty()) "IDLE" else "TRANSFERRING",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (activeTasks.isEmpty()) TextMutedSlate else VerifiedGreen
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            if (activeTasks.isEmpty()) {
                Text(
                    text = "No active transfers right now. Paste a URL above and tap Start Download.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondaryCyan
                )
            } else {
                activeTasks.forEach { task ->
                    ActiveTransferRowCard(
                        task = task,
                        onPause = { onPauseTask(task.id) },
                        onResume = { onResumeTask(task.id) },
                        onCancel = { onCancelTask(task.id) }
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                }
            }
        }
    }
}

@Composable
private fun ActiveTransferRowCard(
    task: DownloadTaskEntity,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit
) {
    val isPaused = task.status == DownloadStatus.PAUSED.name

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(CyberNavyDark)
            .border(1.dp, NeonCyan.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
            .padding(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = task.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimaryWhite,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${task.resolutionLabel} • ${task.status} • ${formatBytesSize(task.downloadedBytes)} / ${formatBytesSize(task.totalBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondaryCyan
                )
            }

            Row {
                if (isPaused) {
                    IconButton(onClick = onResume) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = "Resume",
                            tint = VerifiedGreen
                        )
                    }
                } else {
                    IconButton(onClick = onPause) {
                        Icon(
                            imageVector = Icons.Default.Pause,
                            contentDescription = "Pause",
                            tint = UnverifiedAmber
                        )
                    }
                }
                IconButton(onClick = onCancel) {
                    Icon(
                        imageVector = Icons.Default.Cancel,
                        contentDescription = "Cancel",
                        tint = ErrorCoral
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        LinearProgressIndicator(
            progress = { (task.progressPercent / 100f).coerceIn(0f, 1f) },
            color = if (isPaused) UnverifiedAmber else NeonCyan,
            trackColor = CyberBlack,
            modifier = Modifier
                .fillMaxWidth()
                .height(7.dp)
                .clip(RoundedCornerShape(4.dp))
        )

        Spacer(modifier = Modifier.height(6.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "${task.progressPercent}%",
                fontFamily = JetBrainsMonoFamily,
                fontSize = 11.sp,
                color = NeonCyanBright
            )
            Text(
                text = "${formatSpeedBps(task.speedBytesPerSec)} • ETA ${task.etaSeconds}s",
                fontFamily = JetBrainsMonoFamily,
                fontSize = 11.sp,
                color = TextSecondaryCyan
            )
        }
    }
}

@Composable
private fun StorageOverviewCard(
    storage: StorageStatusSnapshot,
    onRequestPickFolder: () -> Unit
) {
    val usedBytes = (storage.totalBytes - storage.availableBytes).coerceAtLeast(0L)
    val usageFraction = if (storage.totalBytes > 0L) {
        (usedBytes.toFloat() / storage.totalBytes.toFloat()).coerceIn(0f, 1f)
    } else {
        0.2f
    }

    GlassmorphicCard(
        modifier = Modifier.fillMaxWidth(),
        glowColor = NeonPurple
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "STORAGE DESTINATION & CAPACITY",
                        style = MaterialTheme.typography.labelLarge,
                        color = NeonPurpleLight
                    )
                    Text(
                        text = storage.displayPath,
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextPrimaryWhite,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                OutlinedButton(
                    onClick = onRequestPickFolder,
                    border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.6f)),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.FolderOpen,
                        contentDescription = "Change Folder",
                        tint = NeonCyan,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Change Folder", color = NeonCyanBright)
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            LinearProgressIndicator(
                progress = { usageFraction },
                color = if (storage.isLowStorageWarning) ErrorCoral else NeonPurpleLight,
                trackColor = CyberBlack,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
            )

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Available: ${formatBytesSize(storage.availableBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = VerifiedGreen
                )
                Text(
                    text = "Total: ${formatBytesSize(storage.totalBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondaryCyan
                )
            }
        }
    }
}

@Composable
private fun RecentActivitySection(
    recentTasks: List<DownloadTaskEntity>,
    onPlayTask: (DownloadTaskEntity) -> Unit
) {
    GlassmorphicCard(
        modifier = Modifier.fillMaxWidth(),
        glowColor = NeonCyan
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "RECENT VERIFIED ACTIVITY",
                style = MaterialTheme.typography.labelLarge,
                color = NeonCyan
            )
            Spacer(modifier = Modifier.height(10.dp))
            if (recentTasks.isEmpty()) {
                Text(
                    text = "Completed, paused, failed, and verified downloads will appear here.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondaryCyan
                )
            } else {
                recentTasks.forEach { task ->
                    val verStatus = runCatching {
                        VerificationStatus.valueOf(task.verificationStatus)
                    }.getOrDefault(VerificationStatus.COMPLETED_UNVERIFIED)

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 5.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(CyberNavyDark)
                            .clickable(enabled = task.status == DownloadStatus.COMPLETED.name) {
                                onPlayTask(task)
                            }
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = task.title,
                                style = MaterialTheme.typography.bodyLarge,
                                color = TextPrimaryWhite,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${task.resolutionLabel} • ${task.status} • ${formatBytesSize(task.downloadedBytes)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondaryCyan
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        VerificationBadge(status = verStatus)
                    }
                }
            }
        }
    }
}
