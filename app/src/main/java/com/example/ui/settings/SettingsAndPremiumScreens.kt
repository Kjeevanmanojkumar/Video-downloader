package com.example.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.preferences.UserPreferencesState
import com.example.diagnostics.DiagnosticEvent
import com.example.domain.download.VideoQuality
import com.example.domain.licensing.AccountTier
import com.example.platform.storage.StorageDestinationManager
import com.example.ui.components.GlassmorphicCard
import com.example.ui.components.NeonCyanButton
import com.example.ui.theme.CyberBlack
import com.example.ui.theme.CyberBorderSubtle
import com.example.ui.theme.CyberNavyDark
import com.example.ui.theme.CyberPanelElevated
import com.example.ui.theme.ErrorCoral
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonCyanBright
import com.example.ui.theme.NeonPurple
import com.example.ui.theme.NeonPurpleLight
import com.example.ui.theme.PremiumMagenta
import com.example.ui.theme.PremiumPanelBg
import com.example.ui.theme.TextMutedSlate
import com.example.ui.theme.TextPrimaryWhite
import com.example.ui.theme.TextSecondaryCyan
import com.example.ui.theme.VerifiedGreen

@Composable
fun SettingsScreen(
    preferences: UserPreferencesState,
    diagnosticEvents: List<DiagnosticEvent>,
    onBack: () -> Unit,
    onPickSafFolder: () -> Unit,
    onSetStorageMode: (String) -> Unit,
    onConcurrentLimitChange: (Int) -> Unit,
    onBandwidthLimitChange: (Int) -> Unit,
    onNetworkConstraintsChange: (Boolean, Boolean) -> Unit,
    onRetryAttemptsChange: (Int) -> Unit,
    onNotificationsChange: (Boolean, Boolean) -> Unit,
    onScheduleChange: (Boolean, Int, Int) -> Unit,
    onNeonAnimationsChange: (Boolean) -> Unit,
    onAuthorizedAccountChange: (String) -> Unit,
    onActivateDeveloperMode: () -> Unit,
    onSwitchStandardMode: () -> Unit,
    onExportDiagnostics: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler { onBack() }

    var accountInput by remember(preferences.authorizedCloudAccountName) {
        mutableStateOf(preferences.authorizedCloudAccountName)
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(CyberBlack, CyberNavyDark, CyberBlack))),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("settings_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back to Dashboard",
                        tint = NeonCyan
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Column {
                    Text(
                        text = "ENGINE & SECURITY SETTINGS",
                        style = MaterialTheme.typography.headlineMedium,
                        color = TextPrimaryWhite
                    )
                    Text(
                        text = "Storage, network, scheduling, Keystore entitlement & diagnostics",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondaryCyan
                    )
                }
            }
        }

        // 1. License & Account Entitlement Section
        item {
            GlassmorphicCard(
                modifier = Modifier.fillMaxWidth(),
                glowColor = NeonPurpleLight
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "LICENSE & ENTITLEMENT STATUS (ANDROID KEYSTORE HMAC)",
                        style = MaterialTheme.typography.labelLarge,
                        color = NeonPurpleLight
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Active Role: ${preferences.accountTier.displayName}",
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimaryWhite
                    )
                    Text(
                        text = preferences.licenseSummary,
                        style = MaterialTheme.typography.bodyMedium,
                        color = VerifiedGreen
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = onActivateDeveloperMode,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = NeonPurple,
                                contentColor = TextPrimaryWhite
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("settings_activate_dev_button")
                        ) {
                            Text("Developer Mode (4K/8K)")
                        }
                        OutlinedButton(
                            onClick = onSwitchStandardMode,
                            border = BorderStroke(1.dp, NeonCyan),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("settings_activate_std_button")
                        ) {
                            Text("Standard (1080p Cap)", color = NeonCyanBright)
                        }
                    }
                }
            }
        }

        // 2. Storage Destination Selection (App Storage / MediaStore / SAF & SD Card)
        item {
            GlassmorphicCard(
                modifier = Modifier.fillMaxWidth(),
                glowColor = NeonCyan
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "STORAGE DESTINATION & SD CARD SAF ACCESS",
                        style = MaterialTheme.typography.labelLarge,
                        color = NeonCyan
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Current: ${preferences.customFolderDisplayName}",
                        style = MaterialTheme.typography.bodyLarge,
                        color = TextPrimaryWhite
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StorageModeButton(
                            title = "App Folder",
                            selected = preferences.selectedStorageMode == StorageDestinationManager.MODE_APP_STORAGE,
                            onClick = { onSetStorageMode(StorageDestinationManager.MODE_APP_STORAGE) },
                            modifier = Modifier.weight(1f)
                        )
                        StorageModeButton(
                            title = "Downloads",
                            selected = preferences.selectedStorageMode == StorageDestinationManager.MODE_MEDIASTORE_DOWNLOADS,
                            onClick = { onSetStorageMode(StorageDestinationManager.MODE_MEDIASTORE_DOWNLOADS) },
                            modifier = Modifier.weight(1f)
                        )
                        StorageModeButton(
                            title = "SAF / SD Card",
                            selected = preferences.selectedStorageMode == StorageDestinationManager.MODE_SAF_CUSTOM,
                            onClick = onPickSafFolder,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // 3. Concurrency, Bandwidth, Network & Retry Controls
        item {
            GlassmorphicCard(
                modifier = Modifier.fillMaxWidth(),
                glowColor = NeonCyan
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "TRANSFER ENGINE & NETWORK LIMITS",
                        style = MaterialTheme.typography.labelLarge,
                        color = NeonCyan
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    Text(
                        text = "Concurrent Download Workers: ${preferences.concurrentDownloadLimit}",
                        style = MaterialTheme.typography.bodyLarge,
                        color = TextPrimaryWhite
                    )
                    Slider(
                        value = preferences.concurrentDownloadLimit.toFloat(),
                        onValueChange = { onConcurrentLimitChange(it.toInt().coerceIn(1, 6)) },
                        valueRange = 1f..6f,
                        steps = 4,
                        colors = SliderDefaults.colors(thumbColor = NeonCyanBright, activeTrackColor = NeonCyan)
                    )

                    val bwLabel = if (preferences.bandwidthLimitKbps == 0) {
                        "Unlimited"
                    } else {
                        "${preferences.bandwidthLimitKbps} KB/s"
                    }
                    Text(
                        text = "Bandwidth Limit: $bwLabel",
                        style = MaterialTheme.typography.bodyLarge,
                        color = TextPrimaryWhite
                    )
                    Slider(
                        value = preferences.bandwidthLimitKbps.toFloat(),
                        onValueChange = { onBandwidthLimitChange((it.toInt() / 256) * 256) },
                        valueRange = 0f..10240f,
                        colors = SliderDefaults.colors(thumbColor = NeonPurpleLight, activeTrackColor = NeonPurple)
                    )

                    Text(
                        text = "Automatic Exponential Backoff Retries: ${preferences.maxRetryAttempts}",
                        style = MaterialTheme.typography.bodyLarge,
                        color = TextPrimaryWhite
                    )
                    Slider(
                        value = preferences.maxRetryAttempts.toFloat(),
                        onValueChange = { onRetryAttemptsChange(it.toInt().coerceIn(0, 5)) },
                        valueRange = 0f..5f,
                        steps = 4,
                        colors = SliderDefaults.colors(thumbColor = NeonCyanBright, activeTrackColor = NeonCyan)
                    )

                    SettingToggleRow(
                        title = "Wi-Fi Only Downloads",
                        subtitle = "Pause transfers automatically when on metered cellular networks",
                        checked = preferences.wifiOnlyDownloads,
                        onCheckedChange = { onNetworkConstraintsChange(it, preferences.allowCellularDownloads) }
                    )

                    SettingToggleRow(
                        title = "Allow Mobile Data Downloads",
                        subtitle = "Permit background transfers over 4G/5G cellular connections",
                        checked = preferences.allowCellularDownloads,
                        onCheckedChange = { onNetworkConstraintsChange(preferences.wifiOnlyDownloads, it) }
                    )

                    SettingToggleRow(
                        title = "Off-Peak Download Scheduling (${preferences.scheduleStartHour}:00 - ${preferences.scheduleEndHour}:00)",
                        subtitle = "Defer queued transfers to the configured off-peak window",
                        checked = preferences.scheduledDownloadsEnabled,
                        onCheckedChange = {
                            onScheduleChange(it, preferences.scheduleStartHour, preferences.scheduleEndHour)
                        }
                    )
                }
            }
        }

        // 4. Notifications, Theme & Privacy Controls
        item {
            GlassmorphicCard(
                modifier = Modifier.fillMaxWidth(),
                glowColor = NeonPurpleLight
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "NOTIFICATIONS, THEME & PRIVACY",
                        style = MaterialTheme.typography.labelLarge,
                        color = NeonPurpleLight
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    SettingToggleRow(
                        title = "Persistent Transfer Progress Notifications",
                        subtitle = "Show Pause/Resume/Cancel controls in the Android notification shade",
                        checked = preferences.notificationsEnabled,
                        onCheckedChange = { onNotificationsChange(it, preferences.completionAlertsEnabled) }
                    )

                    SettingToggleRow(
                        title = "Integrity Verification Completion Alerts",
                        subtitle = "Notify when SHA-256 and duration verification finishes",
                        checked = preferences.completionAlertsEnabled,
                        onCheckedChange = { onNotificationsChange(preferences.notificationsEnabled, it) }
                    )

                    SettingToggleRow(
                        title = "Neon Breathing Glow Animations",
                        subtitle = "Disable to conserve battery or respect reduced-motion preference",
                        checked = preferences.neonGlowAnimationsEnabled,
                        onCheckedChange = onNeonAnimationsChange
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Authorized Session Credential (Host-Scoped, Optional)",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondaryCyan
                    )
                    Text(
                        text = "Supports legitimate Bearer <token>, Basic <token>, or Cookie: ... (e.g. ndus=... for TeraBox). Sent only to the matching host and redacted from logs.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMutedSlate
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = accountInput,
                            onValueChange = { accountInput = it },
                            label = { Text("Bearer token or Cookie (Redacted in logs)") },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = NeonCyan,
                                unfocusedBorderColor = CyberBorderSubtle,
                                focusedTextColor = TextPrimaryWhite,
                                unfocusedTextColor = TextPrimaryWhite
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("authorized_session_input")
                        )
                        Button(
                            onClick = { onAuthorizedAccountChange(accountInput) },
                            colors = ButtonDefaults.buttonColors(containerColor = NeonCyan, contentColor = CyberBlack),
                            modifier = Modifier.testTag("save_authorized_session_button")
                        ) {
                            Text("Save")
                        }
                    }
                }
            }
        }

        // 5. Diagnostics & Redacted Export Section
        item {
            GlassmorphicCard(
                modifier = Modifier.fillMaxWidth(),
                glowColor = NeonCyan
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "STRUCTURED DIAGNOSTIC SYSTEM (${diagnosticEvents.size})",
                                style = MaterialTheme.typography.labelLarge,
                                color = NeonCyan
                            )
                            Text(
                                text = "Tokens, signed URLs, and passwords are automatically redacted",
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextSecondaryCyan
                            )
                        }
                        Button(
                            onClick = onExportDiagnostics,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = NeonPurple,
                                contentColor = TextPrimaryWhite
                            ),
                            modifier = Modifier.testTag("export_diagnostics_button")
                        ) {
                            Icon(Icons.Default.Share, contentDescription = "Export Diagnostics", modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Export")
                        }
                    }

                    if (diagnosticEvents.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        diagnosticEvents.take(5).forEach { ev ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(CyberBlack)
                                    .padding(10.dp)
                            ) {
                                Text(
                                    text = "${ev.code.name} • ${ev.code.title}",
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 11.sp,
                                    color = ErrorCoral
                                )
                                Text(
                                    text = ev.technicalDetail,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = TextPrimaryWhite
                                )
                                Text(
                                    text = "Recovery: ${ev.code.recoveryAction}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NeonCyan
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
private fun StorageModeButton(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = if (selected) NeonCyan.copy(alpha = 0.22f) else CyberNavyDark,
        border = BorderStroke(1.dp, if (selected) NeonCyan else CyberBorderSubtle)
    ) {
        Box(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) NeonCyanBright else TextSecondaryCyan,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
            )
        }
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = TextPrimaryWhite,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondaryCyan
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = CyberBlack,
                checkedTrackColor = NeonCyan
            )
        )
    }
}

/**
 * Dedicated Purple Premium Features & Developer Entitlement Screen.
 */
@Composable
fun PremiumEntitlementScreen(
    preferences: UserPreferencesState,
    onBack: () -> Unit,
    onActivateDeveloperPro: () -> Unit,
    onSwitchToStandard1080p: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler { onBack() }

    val isDev = preferences.accountTier == AccountTier.DEVELOPER

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(PremiumPanelBg, CyberNavyDark, CyberBlack)
                )
            ),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("premium_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = NeonPurpleLight
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Column {
                    Text(
                        text = "DEVELOPER & PREMIUM ENTITLEMENT",
                        style = MaterialTheme.typography.headlineMedium,
                        color = TextPrimaryWhite
                    )
                    Text(
                        text = "Android Keystore HMAC-SHA256 Verified Access Control",
                        style = MaterialTheme.typography.bodyMedium,
                        color = NeonPurpleLight
                    )
                }
            }
        }

        item {
            GlassmorphicCard(
                modifier = Modifier.fillMaxWidth(),
                glowColor = NeonPurpleLight,
                animateGlow = true
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (isDev) Icons.Default.VerifiedUser else Icons.Default.Lock,
                            contentDescription = null,
                            tint = if (isDev) VerifiedGreen else NeonPurpleLight,
                            modifier = Modifier.size(32.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = if (isDev) "PREMIUM ACTIVE • DEVELOPER PRO" else "STANDARD MODE • 1080P CAP ENFORCED",
                                style = MaterialTheme.typography.titleLarge,
                                color = TextPrimaryWhite
                            )
                            Text(
                                text = preferences.licenseSummary,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (isDev) VerifiedGreen else TextSecondaryCyan
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    val comparisonRows = listOf(
                        "480p / 720p / 1080p Full HD Downloads" to true,
                        "Complete-Video Duration & SHA-256 Verification" to true,
                        "1440p 2K QHD & 2160p 4K Ultra HD" to isDev,
                        "4320p 8K Master & Original Source Format" to isDev,
                        "Best Available Uncapped Selection" to isDev,
                        "Multi-URL TXT Batch Import & Scheduling" to isDev
                    )

                    comparisonRows.forEach { (feature, unlocked) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 5.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = feature,
                                style = MaterialTheme.typography.bodyLarge,
                                color = TextPrimaryWhite,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = if (unlocked) "UNLOCKED" else "PRO ONLY (1080P MAX)",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (unlocked) VerifiedGreen else NeonPurpleLight
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = onActivateDeveloperPro,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = NeonPurple,
                                contentColor = TextPrimaryWhite
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("premium_activate_dev_button")
                        ) {
                            Text("Verify Developer Pro")
                        }
                        OutlinedButton(
                            onClick = onSwitchToStandard1080p,
                            border = BorderStroke(1.dp, NeonCyan),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("premium_switch_std_button")
                        ) {
                            Text("Test Standard 1080p", color = NeonCyanBright)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Phase 13 — 8-Step First-Run Onboarding Experience
 */
@Composable
fun FirstRunOnboardingScreen(
    preferences: UserPreferencesState,
    onPickSafFolder: () -> Unit,
    onSetWifiOnly: (Boolean) -> Unit,
    onSetNotifications: (Boolean) -> Unit,
    onFinishOnboarding: () -> Unit,
    modifier: Modifier = Modifier
) {
    var stepIndex by remember { mutableIntStateOf(0) }
    val steps = listOf(
        "1. Welcome to Universal HD Video Downloader",
        "2. Core Architecture & Feature Overview",
        "3. Choose Download Destination Folder",
        "4. Configure Wi-Fi & Mobile Data Policy",
        "5. Configure Transfer Notifications",
        "6. Review Zero-Tracking Privacy & Security",
        "7. Verify Keystore Developer Entitlement",
        "8. Launch Futuristic Dashboard"
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(CyberBlack, CyberNavyDark, PremiumPanelBg)))
            .padding(20.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "FIRST-RUN SETUP (${stepIndex + 1}/8)",
                    style = MaterialTheme.typography.labelLarge,
                    color = NeonCyan
                )
                Text(
                    text = "Skip to Dashboard",
                    style = MaterialTheme.typography.labelLarge,
                    color = NeonPurpleLight,
                    modifier = Modifier
                        .clickable(onClick = onFinishOnboarding)
                        .testTag("onboarding_skip_button")
                )
            }

            Spacer(modifier = Modifier.height(20.dp))

            GlassmorphicCard(
                modifier = Modifier.fillMaxWidth(),
                glowColor = NeonCyan,
                animateGlow = true
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text(
                        text = steps[stepIndex],
                        style = MaterialTheme.typography.headlineMedium,
                        color = TextPrimaryWhite
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    when (stepIndex) {
                        0 -> Text(
                            text = "Welcome to the mobile counterpart of Universal HD Video Downloader. " +
                                "Engineered with real HTTP/HLS/DASH & cloud share adapters, complete-video duration verification, " +
                                "SHA-256 hashing, and a built-in Media3 player.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = TextSecondaryCyan
                        )
                        1 -> Text(
                            text = "• Never silently substitutes a preview clip for a full video.\n" +
                                "• Supports Direct MP4, HLS, DASH, TeraBox & DiskWala shares.\n" +
                                "• Android Share-to-Downloader integration & background WorkManager transfers.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = TextSecondaryCyan
                        )
                        2 -> {
                            Text(
                                text = "Current destination: ${preferences.customFolderDisplayName}",
                                style = MaterialTheme.typography.bodyLarge,
                                color = NeonCyanBright
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedButton(onClick = onPickSafFolder) {
                                Icon(Icons.Default.FolderOpen, contentDescription = null, tint = NeonCyan)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Select Custom / SD Card Folder", color = TextPrimaryWhite)
                            }
                        }
                        3 -> SettingToggleRow(
                            title = "Wi-Fi Only Transfers",
                            subtitle = "Prevent large 4K/8K downloads over metered mobile data",
                            checked = preferences.wifiOnlyDownloads,
                            onCheckedChange = onSetWifiOnly
                        )
                        4 -> SettingToggleRow(
                            title = "Persistent Progress & Verification Notifications",
                            subtitle = "Control Pause, Resume, and Cancel directly from the notification shade",
                            checked = preferences.notificationsEnabled,
                            onCheckedChange = onSetNotifications
                        )
                        5 -> Text(
                            text = "Privacy-First Security:\n" +
                                "• Strict HTTPS & SSRF/DNS-rebinding protection.\n" +
                                "• No browser cookie scraping or unauthorized DRM bypass.\n" +
                                "• All tokens & signed URLs are redacted in diagnostic exports.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = TextSecondaryCyan
                        )
                        6 -> Text(
                            text = "Entitlement Verified: ${preferences.accountTier.displayName}\n" +
                                "${preferences.licenseSummary}\n" +
                                "You can switch between Developer Pro (4K/8K) and Standard User (1080p Cap) anytime.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = VerifiedGreen
                        )
                        else -> Text(
                            text = "Configuration saved. Tap Launch Dashboard below to start analyzing and downloading HD media.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = NeonCyanBright
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (stepIndex > 0) {
                OutlinedButton(
                    onClick = { stepIndex-- },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Previous", color = TextSecondaryCyan)
                }
            }
            NeonCyanButton(
                text = if (stepIndex < 7) "NEXT STEP" else "OPEN DASHBOARD",
                icon = Icons.Default.CheckCircle,
                onClick = {
                    if (stepIndex < 7) {
                        stepIndex++
                    } else {
                        onFinishOnboarding()
                    }
                },
                modifier = Modifier
                    .weight(1.5f)
                    .testTag("onboarding_next_button")
            )
        }
    }
}
