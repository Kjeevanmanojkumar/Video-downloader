package com.example.ui.downloads

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PlayCircleFilled
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.database.DownloadTaskEntity
import com.example.domain.download.DownloadStatus
import com.example.domain.download.VerificationStatus
import com.example.ui.DownloadsSortOption
import com.example.ui.components.GlassmorphicCard
import com.example.ui.components.VerificationBadge
import com.example.ui.components.formatBytesSize
import com.example.ui.components.formatDurationSeconds
import com.example.ui.theme.CyberBlack
import com.example.ui.theme.CyberBorderSubtle
import com.example.ui.theme.CyberNavyDark
import com.example.ui.theme.CyberPanelElevated
import com.example.ui.theme.ErrorCoral
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonCyanBright
import com.example.ui.theme.NeonPurple
import com.example.ui.theme.NeonPurpleLight
import com.example.ui.theme.TextMutedSlate
import com.example.ui.theme.TextPrimaryWhite
import com.example.ui.theme.TextSecondaryCyan

@Composable
fun DownloadsScreen(
    tasks: List<DownloadTaskEntity>,
    searchQuery: String,
    statusFilter: String,
    sortOption: DownloadsSortOption,
    onSearchQueryChange: (String) -> Unit,
    onStatusFilterChange: (String) -> Unit,
    onSortOptionChange: (DownloadsSortOption) -> Unit,
    onPlayInApp: (DownloadTaskEntity) -> Unit,
    onOpenExternalFile: (DownloadTaskEntity) -> Unit,
    onShareFile: (DownloadTaskEntity) -> Unit,
    onDeleteFromHistory: (String) -> Unit,
    onDeletePhysicalFile: (DownloadTaskEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    var pendingDeleteFileTask by remember { mutableStateOf<DownloadTaskEntity?>(null) }

    if (pendingDeleteFileTask != null) {
        val target = pendingDeleteFileTask!!
        AlertDialog(
            onDismissRequest = { pendingDeleteFileTask = null },
            containerColor = CyberNavyDark,
            titleContentColor = ErrorCoral,
            textContentColor = TextPrimaryWhite,
            title = { Text("Delete Downloaded Video File?") },
            text = {
                Text(
                    "This will permanently delete \"${target.title}\" (${formatBytesSize(target.downloadedBytes)}) " +
                        "from device storage (${target.destinationFolderLabel}) and remove its history record."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeletePhysicalFile(target)
                        pendingDeleteFileTask = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ErrorCoral, contentColor = TextPrimaryWhite),
                    modifier = Modifier.testTag("confirm_delete_file_button")
                ) {
                    Text("Delete File")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteFileTask = null }) {
                    Text("Cancel", color = TextSecondaryCyan)
                }
            }
        )
    }

    val filteredTasks = remember(tasks, searchQuery, statusFilter, sortOption) {
        tasks
            .filter { task ->
                val matchesQuery = searchQuery.isBlank() ||
                    task.title.contains(searchQuery, ignoreCase = true) ||
                    task.sourceWebsite.contains(searchQuery, ignoreCase = true) ||
                    task.resolutionLabel.contains(searchQuery, ignoreCase = true)
                val matchesStatus = when (statusFilter) {
                    "COMPLETED" -> task.status == DownloadStatus.COMPLETED.name
                    "VERIFIED" -> task.verificationStatus == VerificationStatus.VERIFIED_COMPLETE.name
                    "ACTIVE" -> task.status in setOf(
                        DownloadStatus.QUEUED.name,
                        DownloadStatus.DOWNLOADING.name,
                        DownloadStatus.PAUSED.name
                    )
                    "FAILED" -> task.status == DownloadStatus.FAILED.name
                    else -> true
                }
                matchesQuery && matchesStatus
            }
            .let { list ->
                when (sortOption) {
                    DownloadsSortOption.NEWEST -> list.sortedByDescending { it.createdAtMs }
                    DownloadsSortOption.LARGEST -> list.sortedByDescending { it.downloadedBytes }
                    DownloadsSortOption.HIGHEST_QUALITY -> list.sortedByDescending { it.videoHeight }
                }
            }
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
                text = "DOWNLOADS LIBRARY",
                style = MaterialTheme.typography.headlineMedium,
                color = TextPrimaryWhite
            )
            Text(
                text = "Search, filter, verify, play, and export downloaded HD media",
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondaryCyan
            )
        }

        // Search Field
        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                leadingIcon = {
                    Icon(Icons.Default.Search, contentDescription = "Search", tint = NeonCyan)
                },
                label = { Text("Search downloads by title, source, or quality") },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = NeonCyan,
                    unfocusedBorderColor = CyberBorderSubtle,
                    focusedTextColor = TextPrimaryWhite,
                    unfocusedTextColor = TextPrimaryWhite
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("downloads_search_field")
            )
        }

        // Filter Chips & Sort Options
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf("ALL", "COMPLETED", "VERIFIED", "ACTIVE", "FAILED").forEach { filter ->
                        FilterChip(
                            selected = statusFilter == filter,
                            onClick = { onStatusFilterChange(filter) },
                            label = { Text(filter) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = NeonCyan.copy(alpha = 0.22f),
                                selectedLabelColor = NeonCyanBright
                            )
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Sort,
                        contentDescription = "Sort",
                        tint = NeonPurpleLight,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Sort:",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextMutedSlate
                    )
                    DownloadsSortOption.entries.forEach { option ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (sortOption == option) NeonPurple.copy(alpha = 0.28f) else CyberNavyDark,
                            border = BorderStroke(
                                1.dp,
                                if (sortOption == option) NeonPurpleLight else CyberBorderSubtle
                            ),
                            modifier = Modifier.clickable { onSortOptionChange(option) }
                        ) {
                            Text(
                                text = option.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (sortOption == option) NeonPurpleLight else TextSecondaryCyan,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
            }
        }

        if (filteredTasks.isEmpty()) {
            item {
                GlassmorphicCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Default.VideoLibrary,
                            contentDescription = "Empty Library",
                            tint = NeonCyan,
                            modifier = Modifier.size(44.dp)
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "No Matching Downloads",
                            style = MaterialTheme.typography.titleLarge,
                            color = TextPrimaryWhite
                        )
                        Text(
                            text = "Start a download from the Home Dashboard or adjust your search filters.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondaryCyan
                        )
                    }
                }
            }
        } else {
            items(filteredTasks, key = { it.id }) { task ->
                DownloadItemCard(
                    task = task,
                    onPlayInApp = { onPlayInApp(task) },
                    onOpenExternal = { onOpenExternalFile(task) },
                    onShare = { onShareFile(task) },
                    onDeleteHistory = { onDeleteFromHistory(task.id) },
                    onRequestDeleteFile = { pendingDeleteFileTask = task }
                )
            }
        }
    }
}

@Composable
private fun DownloadItemCard(
    task: DownloadTaskEntity,
    onPlayInApp: () -> Unit,
    onOpenExternal: () -> Unit,
    onShare: () -> Unit,
    onDeleteHistory: () -> Unit,
    onRequestDeleteFile: () -> Unit
) {
    val verificationStatus = runCatching {
        VerificationStatus.valueOf(task.verificationStatus)
    }.getOrDefault(VerificationStatus.COMPLETED_UNVERIFIED)

    GlassmorphicCard(
        modifier = Modifier.fillMaxWidth(),
        glowColor = if (task.status == DownloadStatus.COMPLETED.name) NeonCyan else NeonPurple
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Thumbnail Preview Box
                Box(
                    modifier = Modifier
                        .size(width = 96.dp, height = 64.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(CyberPanelElevated, NeonPurple.copy(alpha = 0.35f), NeonCyan.copy(alpha = 0.25f))
                            )
                        )
                        .border(1.dp, NeonCyan.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                        .clickable(onClick = onPlayInApp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayCircleFilled,
                        contentDescription = "Play Video",
                        tint = NeonCyanBright,
                        modifier = Modifier.size(30.dp)
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = task.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimaryWhite,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${task.sourceWebsite} • ${task.resolutionLabel} • ${task.containerFormat}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondaryCyan
                    )
                    Text(
                        text = "Size: ${formatBytesSize(task.downloadedBytes)} • Duration: ${
                            formatDurationSeconds(task.verifiedDurationSeconds ?: task.expectedDurationSeconds)
                        } • Status: ${task.status}",
                        style = MaterialTheme.typography.labelSmall,
                        color = NeonCyan
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                VerificationBadge(status = verificationStatus)

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onPlayInApp) {
                        Icon(
                            imageVector = Icons.Default.PlayCircleFilled,
                            contentDescription = "Play in Built-In Player",
                            tint = NeonCyanBright
                        )
                    }
                    IconButton(onClick = onOpenExternal) {
                        Icon(
                            imageVector = Icons.Default.FolderOpen,
                            contentDescription = "Open File",
                            tint = TextPrimaryWhite
                        )
                    }
                    IconButton(onClick = onShare) {
                        Icon(
                            imageVector = Icons.Default.Share,
                            contentDescription = "Share File",
                            tint = NeonPurpleLight
                        )
                    }
                    IconButton(onClick = onDeleteHistory) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "Remove from History",
                            tint = TextSecondaryCyan
                        )
                    }
                    IconButton(
                        onClick = onRequestDeleteFile,
                        modifier = Modifier.testTag("delete_file_button_${task.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Default.DeleteForever,
                            contentDescription = "Delete Downloaded File",
                            tint = ErrorCoral
                        )
                    }
                }
            }
        }
    }
}
