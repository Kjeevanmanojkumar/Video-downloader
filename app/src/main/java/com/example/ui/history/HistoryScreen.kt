package com.example.ui.history

import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.unit.sp
import com.example.data.database.DownloadTaskEntity
import com.example.domain.download.VerificationStatus
import com.example.ui.components.GlassmorphicCard
import com.example.ui.components.VerificationBadge
import com.example.ui.components.formatBytesSize
import com.example.ui.components.formatDurationSeconds
import com.example.ui.theme.CyberBlack
import com.example.ui.theme.CyberBorderSubtle
import com.example.ui.theme.CyberNavyDark
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonCyanBright
import com.example.ui.theme.NeonPurpleLight
import com.example.ui.theme.TextMutedSlate
import com.example.ui.theme.TextPrimaryWhite
import com.example.ui.theme.TextSecondaryCyan
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HistoryScreen(
    tasks: List<DownloadTaskEntity>,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    onCopySha256: (String) -> Unit,
    onPlayTask: (DownloadTaskEntity) -> Unit,
    onShareTask: (DownloadTaskEntity) -> Unit,
    onClearFinishedHistory: () -> Unit,
    modifier: Modifier = Modifier
) {
    val dateFormatter = remember { SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US) }

    val filteredHistory = remember(tasks, searchQuery) {
        tasks.filter { task ->
            searchQuery.isBlank() ||
                task.title.contains(searchQuery, ignoreCase = true) ||
                task.sourceWebsite.contains(searchQuery, ignoreCase = true) ||
                (task.sha256Checksum?.contains(searchQuery, ignoreCase = true) == true) ||
                task.verificationStatus.contains(searchQuery, ignoreCase = true)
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "VERIFICATION & AUDIT HISTORY",
                        style = MaterialTheme.typography.headlineMedium,
                        color = TextPrimaryWhite
                    )
                    Text(
                        text = "Complete download log with SHA-256 integrity hashes & storage locations",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondaryCyan
                    )
                }

                if (tasks.isNotEmpty()) {
                    OutlinedButton(
                        onClick = onClearFinishedHistory,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.testTag("clear_history_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.DeleteSweep,
                            contentDescription = "Clear History",
                            tint = NeonPurpleLight,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Clear", color = NeonPurpleLight)
                    }
                }
            }
        }

        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchChange,
                leadingIcon = {
                    Icon(Icons.Default.Search, contentDescription = "Search History", tint = NeonCyan)
                },
                label = { Text("Search by title, website, status, or SHA-256 checksum") },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = NeonCyan,
                    unfocusedBorderColor = CyberBorderSubtle,
                    focusedTextColor = TextPrimaryWhite,
                    unfocusedTextColor = TextPrimaryWhite
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("history_search_field")
            )
        }

        if (filteredHistory.isEmpty()) {
            item {
                GlassmorphicCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Default.History,
                            contentDescription = "No History",
                            tint = NeonCyan,
                            modifier = Modifier.size(42.dp)
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "No History Records Found",
                            style = MaterialTheme.typography.titleLarge,
                            color = TextPrimaryWhite
                        )
                        Text(
                            text = "Every download attempt, duration verification, and SHA-256 hash is logged here.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondaryCyan
                        )
                    }
                }
            }
        } else {
            items(filteredHistory, key = { it.id }) { item ->
                val verStatus = runCatching {
                    VerificationStatus.valueOf(item.verificationStatus)
                }.getOrDefault(VerificationStatus.COMPLETED_UNVERIFIED)

                GlassmorphicCard(
                    modifier = Modifier.fillMaxWidth(),
                    glowColor = if (verStatus.isTrustedComplete) NeonCyan else NeonPurpleLight
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = dateFormatter.format(Date(item.completedAtMs ?: item.createdAtMs)),
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 11.sp,
                                color = TextMutedSlate
                            )
                            VerificationBadge(status = verStatus)
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimaryWhite,
                            fontWeight = FontWeight.Bold
                        )

                        Spacer(modifier = Modifier.height(4.dp))

                        Text(
                            text = "Source: ${item.sourceWebsite} (${item.adapterName})",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondaryCyan
                        )
                        Text(
                            text = "Resolution: ${item.resolutionLabel} • Duration: ${
                                formatDurationSeconds(item.verifiedDurationSeconds ?: item.expectedDurationSeconds)
                            } • Size: ${formatBytesSize(item.downloadedBytes)}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = NeonCyan
                        )
                        Text(
                            text = "Location: ${item.destinationFolderLabel}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondaryCyan,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )

                        if (!item.sha256Checksum.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(CyberBlack)
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "SHA-256 INTEGRITY CHECKSUM",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = NeonPurpleLight,
                                        fontSize = 9.sp
                                    )
                                    Text(
                                        text = item.sha256Checksum,
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 11.sp,
                                        color = NeonCyanBright,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(
                                    onClick = { onCopySha256(item.sha256Checksum) },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ContentCopy,
                                        contentDescription = "Copy SHA-256",
                                        tint = NeonCyan,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            IconButton(onClick = { onPlayTask(item) }) {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = "Play in Built-In Player",
                                    tint = NeonCyanBright
                                )
                            }
                            IconButton(onClick = { onShareTask(item) }) {
                                Icon(
                                    imageVector = Icons.Default.Share,
                                    contentDescription = "Share File",
                                    tint = NeonPurpleLight
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
