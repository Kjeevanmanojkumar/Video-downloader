package com.example.ui.queue

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Queue
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.database.DownloadTaskEntity
import com.example.domain.download.DownloadStatus
import com.example.domain.download.QueuePriority
import com.example.ui.components.GlassmorphicCard
import com.example.ui.components.formatBytesSize
import com.example.ui.components.formatSpeedBps
import com.example.ui.theme.CyberBlack
import com.example.ui.theme.CyberBorderSubtle
import com.example.ui.theme.CyberNavyDark
import com.example.ui.theme.ErrorCoral
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonCyanBright
import com.example.ui.theme.NeonPurple
import com.example.ui.theme.NeonPurpleLight
import com.example.ui.theme.TextMutedSlate
import com.example.ui.theme.TextPrimaryWhite
import com.example.ui.theme.TextSecondaryCyan
import com.example.ui.theme.UnverifiedAmber
import com.example.ui.theme.VerifiedGreen

@Composable
fun QueueScreen(
    tasks: List<DownloadTaskEntity>,
    concurrentLimit: Int,
    onConcurrentLimitChange: (Int) -> Unit,
    onPauseAll: () -> Unit,
    onResumeAll: () -> Unit,
    onPauseTask: (String) -> Unit,
    onResumeTask: (String) -> Unit,
    onCancelTask: (String) -> Unit,
    onRetryTask: (String) -> Unit,
    onSetPriority: (String, QueuePriority) -> Unit,
    onMoveOrder: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val activeDownloading = remember(tasks) {
        tasks.filter {
            it.status in setOf(
                DownloadStatus.DOWNLOADING.name,
                DownloadStatus.ANALYZING.name,
                DownloadStatus.MERGING.name,
                DownloadStatus.VERIFYING.name
            )
        }
    }
    val waitingTasks = remember(tasks) {
        tasks.filter { it.status == DownloadStatus.QUEUED.name }
    }
    val pausedTasks = remember(tasks) {
        tasks.filter { it.status == DownloadStatus.PAUSED.name }
    }
    val failedTasks = remember(tasks) {
        tasks.filter { it.status == DownloadStatus.FAILED.name }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(CyberBlack, CyberNavyDark, CyberBlack))),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text(
                text = "ADVANCED QUEUE MANAGER",
                style = MaterialTheme.typography.headlineMedium,
                color = TextPrimaryWhite
            )
            Text(
                text = "Prioritize, reorder, pause/resume, and control simultaneous workers",
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondaryCyan
            )
        }

        // Concurrency & Batch Controls Card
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
                        Text(
                            text = "SIMULTANEOUS TRANSFERS",
                            style = MaterialTheme.typography.labelLarge,
                            color = NeonCyan
                        )
                        Text(
                            text = "$concurrentLimit WORKER${if (concurrentLimit > 1) "S" else ""}",
                            style = MaterialTheme.typography.labelLarge,
                            color = NeonCyanBright
                        )
                    }

                    Slider(
                        value = concurrentLimit.toFloat(),
                        onValueChange = { onConcurrentLimitChange(it.toInt().coerceIn(1, 6)) },
                        valueRange = 1f..6f,
                        steps = 4,
                        colors = SliderDefaults.colors(
                            thumbColor = NeonCyanBright,
                            activeTrackColor = NeonCyan,
                            inactiveTrackColor = CyberBlack
                        ),
                        modifier = Modifier.testTag("concurrency_slider")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = onPauseAll,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = UnverifiedAmber.copy(alpha = 0.25f),
                                contentColor = UnverifiedAmber
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("pause_all_button")
                        ) {
                            Icon(Icons.Default.Pause, contentDescription = "Pause All", modifier = Modifier.size(17.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Pause All")
                        }

                        Button(
                            onClick = onResumeAll,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = VerifiedGreen.copy(alpha = 0.25f),
                                contentColor = VerifiedGreen
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("resume_all_button")
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "Resume All", modifier = Modifier.size(17.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Resume All")
                        }
                    }
                }
            }
        }

        // Queue Summary Counts
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                QueueCountBadge("Running", activeDownloading.size, NeonCyan, Modifier.weight(1f))
                QueueCountBadge("Waiting", waitingTasks.size, NeonPurpleLight, Modifier.weight(1f))
                QueueCountBadge("Paused", pausedTasks.size, UnverifiedAmber, Modifier.weight(1f))
                QueueCountBadge("Failed", failedTasks.size, ErrorCoral, Modifier.weight(1f))
            }
        }

        val queueTasks = activeDownloading + waitingTasks + pausedTasks + failedTasks
        if (queueTasks.isEmpty()) {
            item {
                GlassmorphicCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(26.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Default.Queue,
                            contentDescription = "Empty Queue",
                            tint = NeonCyan,
                            modifier = Modifier.size(40.dp)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Queue Is Clear",
                            style = MaterialTheme.typography.titleLarge,
                            color = TextPrimaryWhite
                        )
                        Text(
                            text = "All active, waiting, paused, and failed tasks are managed here.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondaryCyan
                        )
                    }
                }
            }
        } else {
            items(queueTasks, key = { it.id }) { task ->
                QueueTaskCard(
                    task = task,
                    onPause = { onPauseTask(task.id) },
                    onResume = { onResumeTask(task.id) },
                    onCancel = { onCancelTask(task.id) },
                    onRetry = { onRetryTask(task.id) },
                    onSetPriority = { priority -> onSetPriority(task.id, priority) },
                    onMoveUp = { onMoveOrder(task.id, true) },
                    onMoveDown = { onMoveOrder(task.id, false) }
                )
            }
        }
    }
}

@Composable
private fun QueueCountBadge(
    label: String,
    count: Int,
    color: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = CyberNavyDark,
        border = BorderStroke(1.dp, color.copy(alpha = 0.5f))
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.titleLarge,
                color = color
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondaryCyan
            )
        }
    }
}

@Composable
private fun QueueTaskCard(
    task: DownloadTaskEntity,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onSetPriority: (QueuePriority) -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit
) {
    val currentPriority = QueuePriority.fromLevel(task.priorityLevel)

    GlassmorphicCard(
        modifier = Modifier.fillMaxWidth(),
        glowColor = when (task.status) {
            DownloadStatus.FAILED.name -> ErrorCoral
            DownloadStatus.PAUSED.name -> UnverifiedAmber
            else -> NeonCyan
        }
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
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

                // Reorder Up / Down Buttons
                Row {
                    IconButton(onClick = onMoveUp) {
                        Icon(
                            imageVector = Icons.Default.ArrowUpward,
                            contentDescription = "Move Up in Queue",
                            tint = NeonCyan
                        )
                    }
                    IconButton(onClick = onMoveDown) {
                        Icon(
                            imageVector = Icons.Default.ArrowDownward,
                            contentDescription = "Move Down in Queue",
                            tint = NeonCyan
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            LinearProgressIndicator(
                progress = { (task.progressPercent / 100f).coerceIn(0f, 1f) },
                color = when (task.status) {
                    DownloadStatus.FAILED.name -> ErrorCoral
                    DownloadStatus.PAUSED.name -> UnverifiedAmber
                    else -> NeonCyan
                },
                trackColor = CyberBlack,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(4.dp))
            )

            if (!task.errorMessage.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = task.errorMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (task.status == DownloadStatus.FAILED.name) ErrorCoral else TextSecondaryCyan
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Priority Chips (High / Normal / Low) & Task Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    QueuePriority.entries.forEach { prio ->
                        val selected = prio == currentPriority
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (selected) NeonPurple.copy(alpha = 0.3f) else CyberNavyDark,
                            border = BorderStroke(
                                1.dp,
                                if (selected) NeonPurpleLight else CyberBorderSubtle
                            ),
                            modifier = Modifier.clickable { onSetPriority(prio) }
                        ) {
                            Text(
                                text = prio.displayLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (selected) NeonPurpleLight else TextMutedSlate,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    when (task.status) {
                        DownloadStatus.FAILED.name -> {
                            OutlinedButton(
                                onClick = onRetry,
                                border = BorderStroke(1.dp, NeonCyan),
                                modifier = Modifier.testTag("retry_task_${task.id}")
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = "Retry", tint = NeonCyan, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Retry", color = NeonCyanBright)
                            }
                        }
                        DownloadStatus.PAUSED.name -> {
                            IconButton(onClick = onResume) {
                                Icon(Icons.Default.PlayArrow, contentDescription = "Resume", tint = VerifiedGreen)
                            }
                        }
                        else -> {
                            IconButton(onClick = onPause) {
                                Icon(Icons.Default.Pause, contentDescription = "Pause", tint = UnverifiedAmber)
                            }
                        }
                    }
                    IconButton(onClick = onCancel) {
                        Icon(Icons.Default.Cancel, contentDescription = "Cancel", tint = ErrorCoral)
                    }
                }
            }
        }
    }
}
