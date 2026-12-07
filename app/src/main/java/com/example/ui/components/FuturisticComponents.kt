package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.download.VerificationStatus
import com.example.domain.licensing.AccountTier
import com.example.downloader.core.SpeedTelemetrySnapshot
import com.example.ui.AnalysisFeedbackState
import com.example.ui.theme.CyberBlack
import com.example.ui.theme.CyberBorderSubtle
import com.example.ui.theme.CyberNavyDark
import com.example.ui.theme.CyberPanelElevated
import com.example.ui.theme.CyberPanelGlass
import com.example.ui.theme.ElectricBlue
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
import com.example.ui.theme.UnverifiedAmber
import com.example.ui.theme.VerifiedGreen
import com.example.ui.theme.WarningOrange
import java.util.Locale

@Composable
fun GlassmorphicCard(
    modifier: Modifier = Modifier,
    glowColor: Color = NeonCyan,
    animateGlow: Boolean = false,
    content: @Composable () -> Unit
) {
    val borderAlpha = if (animateGlow) {
        val transition = rememberInfiniteTransition(label = "neon_glow")
        val alpha by transition.animateFloat(
            initialValue = 0.35f,
            targetValue = 0.90f,
            animationSpec = infiniteRepeatable(
                animation = tween(1600, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "border_alpha"
        )
        alpha
    } else {
        0.42f
    }

    Card(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = CyberPanelGlass.copy(alpha = 0.92f)
        ),
        border = BorderStroke(
            width = 1.2.dp,
            brush = Brush.linearGradient(
                colors = listOf(
                    glowColor.copy(alpha = borderAlpha),
                    CyberBorderSubtle.copy(alpha = 0.5f),
                    NeonPurple.copy(alpha = borderAlpha * 0.7f)
                )
            )
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
    ) {
        content()
    }
}

@Composable
fun NeonCyanButton(
    text: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val brush = if (enabled) {
        Brush.horizontalGradient(listOf(NeonCyan, ElectricBlue))
    } else {
        Brush.horizontalGradient(listOf(CyberBorderSubtle, CyberPanelElevated))
    }

    Box(
        modifier = modifier
            .height(52.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(brush)
            .border(
                width = 1.dp,
                color = if (enabled) NeonCyanBright.copy(alpha = 0.8f) else CyberBorderSubtle,
                shape = RoundedCornerShape(14.dp)
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = text,
                tint = if (enabled) CyberBlack else TextMutedSlate,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                color = if (enabled) CyberBlack else TextMutedSlate,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
fun StatMetricCard(
    title: String,
    value: String,
    subtitle: String,
    icon: ImageVector,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    GlassmorphicCard(
        modifier = modifier.width(164.dp),
        glowColor = accentColor
    ) {
        Column(
            modifier = Modifier.padding(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(accentColor.copy(alpha = 0.16f))
                        .border(1.dp, accentColor.copy(alpha = 0.45f), RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = title,
                        tint = accentColor,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = accentColor
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.headlineMedium,
                color = TextPrimaryWhite,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondaryCyan,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun ExpandableDiagnosticCard(
    feedback: AnalysisFeedbackState,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null
) {
    var expanded by remember(feedback.title, feedback.message) { mutableStateOf(feedback.isError) }
    val accent = if (feedback.isError) ErrorCoral else NeonCyan
    val icon = when {
        feedback.code == com.example.diagnostics.DiagnosticCode.DRM_PROTECTION -> Icons.Default.Security
        feedback.code == com.example.diagnostics.DiagnosticCode.HTTP_AUTH_FAILURE -> Icons.Default.Lock
        feedback.code == com.example.diagnostics.DiagnosticCode.SESSION_EXPIRED -> Icons.Default.Schedule
        feedback.code == com.example.diagnostics.DiagnosticCode.ACCESS_RESTRICTED -> Icons.Default.Block
        feedback.code == com.example.diagnostics.DiagnosticCode.GEO_RESTRICTION -> Icons.Default.Public
        feedback.code == com.example.diagnostics.DiagnosticCode.HTTP_REQUEST_REJECTED -> Icons.Default.WarningAmber
        feedback.isError -> Icons.Default.ErrorOutline
        else -> Icons.Default.CheckCircle
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = accent.copy(alpha = 0.13f),
        border = BorderStroke(1.2.dp, accent.copy(alpha = 0.65f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("diagnostic_error_card")
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !feedback.recoveryHint.isNullOrBlank()) {
                        expanded = !expanded
                    }
                    .testTag("diagnostic_expand_toggle"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = feedback.title,
                        tint = accent,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = feedback.title,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (feedback.isError) ErrorCoral else NeonCyanBright,
                            fontWeight = FontWeight.Bold
                        )
                        if (feedback.code != null) {
                            Text(
                                text = "CODE: ${feedback.code.name}",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 10.sp,
                                color = TextMutedSlate
                            )
                        }
                    }
                }
                if (!feedback.recoveryHint.isNullOrBlank()) {
                    Icon(
                        imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = if (expanded) "Collapse details" else "Expand details",
                        tint = accent,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = feedback.message,
                style = MaterialTheme.typography.bodyMedium,
                color = TextPrimaryWhite
            )

            AnimatedVisibility(visible = expanded && !feedback.recoveryHint.isNullOrBlank()) {
                Column(modifier = Modifier.padding(top = 8.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(CyberBlack.copy(alpha = 0.45f))
                            .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                            .padding(9.dp)
                    ) {
                        Column {
                            Text(
                                text = "GUIDANCE & RECOVERY",
                                style = MaterialTheme.typography.labelSmall,
                                color = accent,
                                fontSize = 10.sp
                            )
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = feedback.recoveryHint ?: "",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondaryCyan
                            )
                            if (!actionLabel.isNullOrBlank() && onActionClick != null) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Button(
                                    onClick = onActionClick,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = NeonPurple,
                                        contentColor = TextPrimaryWhite
                                    ),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .heightIn(min = 44.dp)
                                        .testTag("diagnostic_recovery_action_button")
                                ) {
                                    Text(
                                        text = actionLabel,
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun VerificationBadge(
    status: VerificationStatus,
    modifier: Modifier = Modifier
) {
    val (color, icon) = when (status) {
        VerificationStatus.VERIFIED_COMPLETE -> VerifiedGreen to Icons.Default.Verified
        VerificationStatus.COMPLETED_UNVERIFIED -> UnverifiedAmber to Icons.Default.WarningAmber
        VerificationStatus.PREVIEW_ONLY -> WarningOrange to Icons.Default.WarningAmber
        VerificationStatus.ACCESS_REQUIRED -> NeonPurpleLight to Icons.Default.Lock
        VerificationStatus.DRM_PROTECTED -> ErrorCoral to Icons.Default.Security
        VerificationStatus.FAILED -> ErrorCoral to Icons.Default.ErrorOutline
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = color.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.55f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = status.displayTitle,
                tint = color,
                modifier = Modifier.size(13.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = status.displayTitle,
                style = MaterialTheme.typography.labelSmall,
                color = color,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Animated Neon Line Chart for Real-Time Download Performance (Current, Peak, Average, History).
 */
@Composable
fun DownloadPerformanceChartCard(
    telemetry: SpeedTelemetrySnapshot,
    modifier: Modifier = Modifier
) {
    GlassmorphicCard(
        modifier = modifier.fillMaxWidth(),
        glowColor = NeonCyan
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "DOWNLOAD PERFORMANCE TELEMETRY",
                        style = MaterialTheme.typography.labelLarge,
                        color = NeonCyan
                    )
                    Text(
                        text = "Real-time stream throughput & bandwidth history",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondaryCyan
                    )
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = NeonCyan.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.5f))
                ) {
                    Text(
                        text = formatSpeedBps(telemetry.currentSpeedBytesPerSec),
                        style = MaterialTheme.typography.labelSmall,
                        color = NeonCyanBright,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // 3 Metric Pills: Current, Peak, Average
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SpeedMetricPill(
                    label = "CURRENT",
                    value = formatSpeedBps(telemetry.currentSpeedBytesPerSec),
                    color = NeonCyan,
                    modifier = Modifier.weight(1f)
                )
                SpeedMetricPill(
                    label = "PEAK",
                    value = formatSpeedBps(telemetry.peakSpeedBytesPerSec),
                    color = NeonPurpleLight,
                    modifier = Modifier.weight(1f)
                )
                SpeedMetricPill(
                    label = "AVERAGE",
                    value = formatSpeedBps(telemetry.averageSpeedBytesPerSec),
                    color = VerifiedGreen,
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Neon Line Chart Canvas using DrawScope dimensions
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(110.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(CyberBlack.copy(alpha = 0.7f))
                    .border(1.dp, CyberBorderSubtle.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                    .padding(10.dp)
            ) {
                Canvas(modifier = Modifier.matchParentSize()) {
                    val w = size.width
                    val h = size.height
                    if (w <= 0f || h <= 0f) return@Canvas

                    // Subtle grid lines
                    val gridRows = 3
                    for (r in 0..gridRows) {
                        val y = (h / gridRows) * r
                        drawLine(
                            color = CyberBorderSubtle.copy(alpha = 0.35f),
                            start = Offset(0f, y),
                            end = Offset(w, y),
                            strokeWidth = 1f
                        )
                    }

                    val points = telemetry.historyPointsMbps
                    val maxVal = (points.maxOrNull() ?: 1f).coerceAtLeast(2f)
                    val stepX = if (points.size > 1) w / (points.size - 1) else w

                    val linePath = Path()
                    val fillPath = Path()

                    points.forEachIndexed { index, mbps ->
                        val x = index * stepX
                        val normalizedY = (mbps / maxVal).coerceIn(0f, 1f)
                        val y = h - (normalizedY * (h * 0.85f)) - (h * 0.06f)
                        if (index == 0) {
                            linePath.moveTo(x, y)
                            fillPath.moveTo(x, h)
                            fillPath.lineTo(x, y)
                        } else {
                            linePath.lineTo(x, y)
                            fillPath.lineTo(x, y)
                        }
                    }

                    fillPath.lineTo(w, h)
                    fillPath.close()

                    drawPath(
                        path = fillPath,
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                NeonCyan.copy(alpha = 0.38f),
                                NeonPurple.copy(alpha = 0.12f),
                                Color.Transparent
                            )
                        )
                    )

                    drawPath(
                        path = linePath,
                        brush = Brush.horizontalGradient(
                            colors = listOf(ElectricBlue, NeonCyan, NeonCyanBright)
                        ),
                        style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
            }
        }
    }
}

@Composable
private fun SpeedMetricPill(
    label: String,
    value: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(CyberNavyDark)
            .border(1.dp, color.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = TextMutedSlate,
            fontSize = 10.sp
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = value,
            fontFamily = JetBrainsMonoFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Recreates the Windows reference image's purple Premium Features Panel.
 * Shows "DEVELOPER PRO ACTIVE" with all unlocked capabilities for Developer mode,
 * or shows locked >1080p features & entitlement info for Standard 1080p mode.
 */
@Composable
fun PurplePremiumFeaturesPanel(
    accountTier: AccountTier,
    onOpenPremiumDetails: () -> Unit,
    onSwitchModeQuick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDeveloper = accountTier == AccountTier.DEVELOPER

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = PremiumPanelBg),
        border = BorderStroke(
            width = 1.5.dp,
            brush = Brush.horizontalGradient(
                listOf(NeonPurple, PremiumMagenta, NeonCyan)
            )
        )
    ) {
        Column(
            modifier = Modifier
                .background(
                    Brush.linearGradient(
                        colors = listOf(
                            PremiumPanelBg,
                            Color(0xFF28135A),
                            CyberNavyDark
                        )
                    )
                )
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(NeonPurple.copy(alpha = 0.25f))
                            .border(1.dp, NeonPurpleLight, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isDeveloper) Icons.Default.Bolt else Icons.Default.Lock,
                            contentDescription = "Premium Status",
                            tint = NeonPurpleLight
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = if (isDeveloper) "PREMIUM FEATURES • DEVELOPER ACTIVE" else "PREMIUM FEATURES • 1080P STANDARD CAP",
                            style = MaterialTheme.typography.labelLarge,
                            color = NeonPurpleLight
                        )
                        Text(
                            text = if (isDeveloper) {
                                "Keystore-verified Developer Entitlement: All 2K/4K/8K & Batch features unlocked"
                            } else {
                                "Standard account enforces 1080p maximum resolution across all downloads"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondaryCyan
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            val featureItems = listOf(
                "1440p 2K / 2160p 4K / 4320p 8K Ultra HD Downloads",
                "Original Uncompressed Cloud Source Format & Best Available",
                "Batch Multi-URL TXT Queue Import & Download Scheduling",
                "Full SHA-256 & Container Atom Complete-Video Verification"
            )

            featureItems.forEach { feat ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(vertical = 3.dp)
                ) {
                    Icon(
                        imageVector = if (isDeveloper) Icons.Default.CheckCircle else Icons.Default.Lock,
                        contentDescription = null,
                        tint = if (isDeveloper) VerifiedGreen else UnverifiedAmber,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = feat,
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextPrimaryWhite
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val isNarrow = maxWidth < 340.dp
                if (isNarrow) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onOpenPremiumDetails,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = NeonPurple,
                                contentColor = TextPrimaryWhite
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("open_premium_panel_button")
                        ) {
                            Text(
                                text = if (isDeveloper) "Entitlement Details" else "View Pro Capabilities",
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Button(
                            onClick = onSwitchModeQuick,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CyberPanelElevated,
                                contentColor = NeonCyanBright
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("toggle_account_tier_button")
                        ) {
                            Text(
                                text = if (isDeveloper) "Test Standard 1080p" else "Activate Dev Pro",
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = onOpenPremiumDetails,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = NeonPurple,
                                contentColor = TextPrimaryWhite
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("open_premium_panel_button")
                        ) {
                            Text(
                                text = if (isDeveloper) "Entitlement Details" else "View Pro Capabilities",
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Button(
                            onClick = onSwitchModeQuick,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CyberPanelElevated,
                                contentColor = NeonCyanBright
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("toggle_account_tier_button")
                        ) {
                            Text(
                                text = if (isDeveloper) "Test Standard 1080p" else "Activate Dev Pro",
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

fun formatBytesSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 1.0 -> String.format(Locale.US, "%.2f GB", gb)
        mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
        else -> String.format(Locale.US, "%.0f KB", kb)
    }
}

fun formatSpeedBps(bytesPerSec: Long): String {
    if (bytesPerSec <= 0L) return "0.0 MB/s"
    val mbps = bytesPerSec / (1024.0 * 1024.0)
    return if (mbps >= 1.0) {
        String.format(Locale.US, "%.2f MB/s", mbps)
    } else {
        String.format(Locale.US, "%.0f KB/s", bytesPerSec / 1024.0)
    }
}

fun formatDurationSeconds(seconds: Long?): String {
    if (seconds == null || seconds <= 0L) return "Unknown"
    val hrs = seconds / 3600
    val mins = (seconds % 3600) / 60
    val secs = seconds % 60
    return if (hrs > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
    } else {
        String.format(Locale.US, "%02d:%02d", mins, secs)
    }
}
