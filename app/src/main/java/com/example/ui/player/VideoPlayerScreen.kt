package com.example.ui.player

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.example.data.database.DownloadTaskEntity
import com.example.domain.download.DownloadStatus
import com.example.domain.download.VerificationStatus
import com.example.downloader.adapters.AuthorizedSampleMediaCatalog
import com.example.ui.components.GlassmorphicCard
import com.example.ui.components.VerificationBadge
import com.example.ui.components.formatBytesSize
import com.example.ui.components.formatDurationSeconds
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
import kotlinx.coroutines.delay
import java.io.File

@Composable
fun VideoPlayerScreen(
    tasks: List<DownloadTaskEntity>,
    activeTaskId: String?,
    isFullscreenLandscape: Boolean,
    onSelectTask: (DownloadTaskEntity) -> Unit,
    onSavePlaybackPosition: (String, Long) -> Unit,
    onToggleFullscreenLandscape: (Boolean) -> Unit,
    onEnterPipMode: () -> Unit,
    onShareVideo: (DownloadTaskEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val completedTasks = remember(tasks) {
        tasks.filter { it.status == DownloadStatus.COMPLETED.name }
    }
    val currentTask = remember(completedTasks, activeTaskId) {
        completedTasks.firstOrNull { it.id == activeTaskId } ?: completedTasks.firstOrNull()
    }

    if (isFullscreenLandscape) {
        BackHandler {
            onToggleFullscreenLandscape(false)
        }
    }

    var isPlaying by remember { mutableStateOf(false) }
    var currentPosMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }
    var isMuted by remember { mutableStateOf(false) }
    var subtitleTrackInfo by remember { mutableStateOf("Audio: AAC Stereo • Subtitles: Auto") }
    var playbackErrorMessage by remember(currentTask?.id) { mutableStateOf<String?>(null) }

    val exoPlayer = remember(context) {
        runCatching {
            val httpFactory = androidx.media3.datasource.DefaultHttpDataSource.Factory()
                .setUserAgent("Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36")
                .setAllowCrossProtocolRedirects(true)
            val dataSourceFactory = androidx.media3.datasource.DefaultDataSource.Factory(context, httpFactory)
            val mediaSourceFactory = androidx.media3.exoplayer.source.DefaultMediaSourceFactory(dataSourceFactory)
            ExoPlayer.Builder(context)
                .setMediaSourceFactory(mediaSourceFactory)
                .build()
        }.getOrNull()
    }

    // Attach a Player.Listener that reports genuine errors for downloaded tasks instead of silently faking playback
    DisposableEffect(exoPlayer, context, currentTask?.id) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                if (currentTask != null) {
                    playbackErrorMessage = "Playback failed (${error.errorCodeName}): ${error.localizedMessage ?: "Unable to decode local media file."}"
                } else {
                    runCatching {
                        val localDemo = com.example.downloader.core.LocalDemoVideoGenerator.ensurePlayableDemoMp4(context)
                        exoPlayer?.setMediaItem(MediaItem.fromUri(Uri.fromFile(localDemo)))
                        exoPlayer?.prepare()
                    }
                }
            }
        }
        exoPlayer?.addListener(listener)
        onDispose {
            runCatching {
                exoPlayer?.removeListener(listener)
                if (currentTask != null && exoPlayer != null) {
                    onSavePlaybackPosition(currentTask.id, exoPlayer.currentPosition.coerceAtLeast(0L))
                }
                exoPlayer?.release()
            }
        }
    }

    // Load media URI whenever currentTask changes (only using local preview clip when playlist is empty)
    LaunchedEffect(currentTask?.id, exoPlayer) {
        val player = exoPlayer ?: return@LaunchedEffect
        playbackErrorMessage = null
        val mediaUri: Uri? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            if (currentTask != null) {
                val path = currentTask.destinationUriOrPath
                when {
                    path.startsWith("content://") -> Uri.parse(path)
                    path.isNotBlank() && File(path).exists() -> Uri.fromFile(File(path))
                    else -> null
                }
            } else {
                val localDemo = com.example.downloader.core.LocalDemoVideoGenerator.ensurePlayableDemoMp4(context)
                Uri.fromFile(localDemo)
            }
        }

        if (mediaUri == null && currentTask != null) {
            playbackErrorMessage = "Downloaded file not found at saved storage location. Re-download the video to restore local playback."
            return@LaunchedEffect
        }

        if (mediaUri != null) {
            runCatching {
                player.setMediaItem(MediaItem.fromUri(mediaUri))
                player.prepare()
                if (currentTask != null && currentTask.lastPlaybackPositionMs > 0L) {
                    player.seekTo(currentTask.lastPlaybackPositionMs)
                }
            }.onFailure { err ->
                playbackErrorMessage = "Playback initialization failed: ${err.message ?: "Unknown player error"}"
            }
        }
    }

    // Periodic progress polling & persistent playback position saving
    LaunchedEffect(exoPlayer, currentTask?.id) {
        val player = exoPlayer ?: return@LaunchedEffect
        while (true) {
            runCatching {
                isPlaying = player.isPlaying
                currentPosMs = player.currentPosition.coerceAtLeast(0L)
                durationMs = player.duration.takeIf { it > 0L } ?: 0L
                if (currentTask != null && currentPosMs > 0L) {
                    onSavePlaybackPosition(currentTask.id, currentPosMs)
                }
            }
            delay(500L)
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(CyberBlack, CyberNavyDark, CyberBlack))),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (!isFullscreenLandscape) {
            item {
                Text(
                    text = "BUILT-IN MEDIA3 HD PLAYER",
                    style = MaterialTheme.typography.headlineMedium,
                    color = TextPrimaryWhite
                )
                Text(
                    text = "Hardware-accelerated ExoPlayer with timeline scrubbing, speed control, PiP & resume memory",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondaryCyan
                )
            }
        }

        // Video Viewport + Futuristic Transport Controls Card
        item {
            GlassmorphicCard(
                modifier = Modifier.fillMaxWidth(),
                glowColor = NeonCyan
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    // Video Surface Container
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(CyberBlack)
                            .border(1.dp, NeonCyan.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                            .testTag("exo_player_viewport"),
                        contentAlignment = Alignment.Center
                    ) {
                        if (exoPlayer != null) {
                            AndroidView(
                                factory = { ctx ->
                                    PlayerView(ctx).apply {
                                        useController = false
                                        player = exoPlayer
                                    }
                                },
                                update = { view ->
                                    if (view.player != exoPlayer) {
                                        view.player = exoPlayer
                                    }
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.VideoFile,
                                contentDescription = "Video Viewport",
                                tint = NeonCyan,
                                modifier = Modifier.size(48.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // Title & Track Status
                    Text(
                        text = currentTask?.title ?: AuthorizedSampleMediaCatalog.presets.first().title,
                        style = MaterialTheme.typography.titleLarge,
                        color = TextPrimaryWhite,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = subtitleTrackInfo,
                        style = MaterialTheme.typography.labelSmall,
                        color = NeonCyan
                    )

                    if (playbackErrorMessage != null) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = playbackErrorMessage!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = ErrorCoral,
                            modifier = Modifier.testTag("player_error_text")
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // Timeline Scrubbing Slider
                    val fraction = if (durationMs > 0L) {
                        (currentPosMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    Slider(
                        value = fraction,
                        onValueChange = { newFrac ->
                            if (durationMs > 0L) {
                                val target = (newFrac * durationMs).toLong()
                                currentPosMs = target
                                runCatching { exoPlayer?.seekTo(target) }
                            }
                        },
                        colors = SliderDefaults.colors(
                            thumbColor = NeonCyanBright,
                            activeTrackColor = NeonCyan,
                            inactiveTrackColor = CyberBlack
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("player_timeline_scrubber")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = formatDurationSeconds(currentPosMs / 1000L),
                            style = MaterialTheme.typography.labelSmall,
                            color = NeonCyanBright
                        )
                        Text(
                            text = formatDurationSeconds(
                                if (durationMs > 0L) durationMs / 1000L else currentTask?.verifiedDurationSeconds ?: 15L
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondaryCyan
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // Primary Transport Controls Row: Mute | -10s | Play/Pause | +10s | Speed | PiP | Fullscreen
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = {
                                isMuted = !isMuted
                                runCatching { exoPlayer?.volume = if (isMuted) 0f else 1f }
                            },
                            modifier = Modifier.testTag("player_mute_button")
                        ) {
                            Icon(
                                imageVector = if (isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                                contentDescription = if (isMuted) "Unmute" else "Mute",
                                tint = NeonCyan
                            )
                        }

                        IconButton(
                            onClick = {
                                runCatching {
                                    val target = ((exoPlayer?.currentPosition ?: 0L) - 10_000L).coerceAtLeast(0L)
                                    exoPlayer?.seekTo(target)
                                    currentPosMs = target
                                }
                            },
                            modifier = Modifier.testTag("player_rewind_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Replay10,
                                contentDescription = "Seek Backward 10 Seconds",
                                tint = TextPrimaryWhite
                            )
                        }

                        // Large Neon Play/Pause Button
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = NeonCyan,
                            modifier = Modifier
                                .size(54.dp)
                                .clickable {
                                    runCatching {
                                        if (exoPlayer?.isPlaying == true) {
                                            exoPlayer.pause()
                                            isPlaying = false
                                        } else {
                                            exoPlayer?.play()
                                            isPlaying = true
                                        }
                                    }
                                }
                                .testTag("player_play_pause_button")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = if (isPlaying) "Pause" else "Play",
                                    tint = CyberBlack,
                                    modifier = Modifier.size(30.dp)
                                )
                            }
                        }

                        IconButton(
                            onClick = {
                                runCatching {
                                    val target = (exoPlayer?.currentPosition ?: 0L) + 10_000L
                                    exoPlayer?.seekTo(target)
                                    currentPosMs = target
                                }
                            },
                            modifier = Modifier.testTag("player_forward_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Forward10,
                                contentDescription = "Seek Forward 10 Seconds",
                                tint = TextPrimaryWhite
                            )
                        }

                        // Playback Speed Cycle Button (0.5x -> 1.0x -> 1.25x -> 1.5x -> 2.0x)
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = CyberNavyDark,
                            border = BorderStroke(1.dp, NeonPurpleLight),
                            modifier = Modifier
                                .clickable {
                                    val speeds = listOf(0.5f, 1.0f, 1.25f, 1.5f, 2.0f)
                                    val nextIdx = (speeds.indexOf(playbackSpeed) + 1) % speeds.size
                                    playbackSpeed = speeds[nextIdx]
                                    runCatching { exoPlayer?.setPlaybackSpeed(playbackSpeed) }
                                }
                                .testTag("player_speed_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Speed,
                                    contentDescription = "Playback Speed",
                                    tint = NeonPurpleLight,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(3.dp))
                                Text(
                                    text = "${playbackSpeed}x",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NeonPurpleLight
                                )
                            }
                        }

                        IconButton(
                            onClick = onEnterPipMode,
                            modifier = Modifier.testTag("player_pip_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.PictureInPictureAlt,
                                contentDescription = "Picture in Picture",
                                tint = NeonCyan
                            )
                        }

                        IconButton(
                            onClick = { onToggleFullscreenLandscape(!isFullscreenLandscape) },
                            modifier = Modifier.testTag("player_fullscreen_button")
                        ) {
                            Icon(
                                imageVector = if (isFullscreenLandscape) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                                contentDescription = "Toggle Fullscreen Landscape",
                                tint = NeonCyanBright
                            )
                        }
                    }

                    // Secondary Row: Audio/Subtitle Track Selector & Share Action
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = CyberNavyDark,
                            border = BorderStroke(1.dp, CyberBorderSubtle),
                            modifier = Modifier.clickable {
                                subtitleTrackInfo = if (subtitleTrackInfo.contains("Off")) {
                                    "Audio: AAC Primary • Subtitles: English CC"
                                } else {
                                    "Audio: AAC Primary • Subtitles: Off"
                                }
                            }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ClosedCaption,
                                    contentDescription = "Audio and Subtitle Tracks",
                                    tint = NeonCyan,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Tracks / CC",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextPrimaryWhite
                                )
                            }
                        }

                        if (currentTask != null) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = NeonPurple.copy(alpha = 0.25f),
                                border = BorderStroke(1.dp, NeonPurpleLight),
                                modifier = Modifier.clickable { onShareVideo(currentTask) }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Share,
                                        contentDescription = "Share Video",
                                        tint = NeonPurpleLight,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Share Video",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = NeonPurpleLight
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Local Downloaded Videos Playlist
        item {
            Text(
                text = "DOWNLOADED MEDIA PLAYLIST (${completedTasks.size})",
                style = MaterialTheme.typography.labelLarge,
                color = NeonCyan
            )
        }

        if (completedTasks.isEmpty()) {
            item {
                GlassmorphicCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "Playing Authorized Demo Stream",
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimaryWhite
                        )
                        Text(
                            text = "Download any video from the Dashboard to add it to your offline playlist with saved playback position resume.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondaryCyan
                        )
                    }
                }
            }
        } else {
            items(completedTasks, key = { it.id }) { task ->
                val isCurrent = task.id == currentTask?.id
                val verStatus = runCatching {
                    VerificationStatus.valueOf(task.verificationStatus)
                }.getOrDefault(VerificationStatus.COMPLETED_UNVERIFIED)

                GlassmorphicCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelectTask(task) },
                    glowColor = if (isCurrent) NeonCyanBright else CyberBorderSubtle
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = task.title,
                                style = MaterialTheme.typography.titleMedium,
                                color = if (isCurrent) NeonCyanBright else TextPrimaryWhite,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${task.resolutionLabel} • ${formatBytesSize(task.downloadedBytes)} • Resume at ${
                                    formatDurationSeconds(task.lastPlaybackPositionMs / 1000L)
                                }",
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
