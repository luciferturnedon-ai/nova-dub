package com.novadub.app.ui.screens

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.novadub.core.designsystem.components.StudioPrimaryButton
import com.novadub.core.designsystem.theme.NovaDubTheme
import com.novadub.core.media.player.StudioPlaybackState
import com.novadub.core.media.player.StudioPlayerController
import com.novadub.core.model.formatTimestamp
import kotlinx.coroutines.delay

/**
 * Reusable Android Media3 ExoPlayer surface with dark studio transport controls.
 */
@OptIn(UnstableApi::class)
@Composable
fun StudioVideoMonitor(
    playerController: StudioPlayerController,
    playbackState: StudioPlaybackState,
    videoUri: String?,
    onRequestImport: () -> Unit,
    modifier: Modifier = Modifier,
    showSpeedControls: Boolean = true,
    aspectRatio: Float = 16f / 9f
) {
    LaunchedEffect(videoUri) {
        if (!videoUri.isNullOrBlank()) {
            playerController.loadUri(videoUri)
        }
    }

    LaunchedEffect(playbackState.isPlaying) {
        while (playbackState.isPlaying) {
            playerController.refreshPosition()
            delay(200L)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            playerController.pause()
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(aspectRatio.coerceIn(0.6f, 2.4f))
                .clip(RoundedCornerShape(12.dp))
                .background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            if (!videoUri.isNullOrBlank() && playbackState.errorMessage == null) {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            useController = false
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                            layoutParams = FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            player = playerController.exoPlayer
                        }
                    },
                    update = { view ->
                        if (view.player !== playerController.exoPlayer) {
                            view.player = playerController.exoPlayer
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
                if (playbackState.isBuffering) {
                    CircularProgressIndicator(
                        color = NovaDubTheme.colors.accentCyan,
                        modifier = Modifier.size(36.dp)
                    )
                }
            } else if (playbackState.errorMessage != null) {
                val errorText = playbackState.errorMessage.orEmpty()
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(24.dp)
                ) {
                    Text(
                        text = errorText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = NovaDubTheme.colors.statusRose
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    StudioPrimaryButton(
                        text = "Relink Video via SAF",
                        onClick = onRequestImport,
                        icon = Icons.Rounded.VideoLibrary
                    )
                }
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(24.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VideoLibrary,
                        contentDescription = null,
                        tint = NovaDubTheme.colors.textMuted,
                        modifier = Modifier.size(44.dp)
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "No video loaded",
                        style = MaterialTheme.typography.titleMedium,
                        color = NovaDubTheme.colors.textPrimary
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Import an English video or movie using Storage Access Framework.",
                        style = MaterialTheme.typography.bodySmall,
                        color = NovaDubTheme.colors.textSecondary
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    StudioPrimaryButton(text = "Import Video", onClick = onRequestImport)
                }
            }
        }

        if (!videoUri.isNullOrBlank() && playbackState.errorMessage == null) {
            Spacer(modifier = Modifier.height(8.dp))
            StudioTransportBar(
                playbackState = playbackState,
                onTogglePlay = { playerController.togglePlayPause() },
                onSeekBack = { playerController.seekRelative(-10_000L) },
                onSeekForward = { playerController.seekRelative(10_000L) },
                onSeekTo = { playerController.seekTo(it) },
                onToggleMute = { playerController.toggleMute() },
                onSelectSpeed = { playerController.setPlaybackSpeed(it) },
                showSpeedControls = showSpeedControls
            )
        }
    }
}

@Composable
private fun StudioTransportBar(
    playbackState: StudioPlaybackState,
    onTogglePlay: () -> Unit,
    onSeekBack: () -> Unit,
    onSeekForward: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onToggleMute: () -> Unit,
    onSelectSpeed: (Float) -> Unit,
    showSpeedControls: Boolean
) {
    val safeDuration = playbackState.durationMs.coerceAtLeast(1L)
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    val currentFraction = if (isDragging) {
        dragFraction
    } else {
        (playbackState.currentPositionMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
    }

    Surface(
        color = NovaDubTheme.colors.surfaceCard,
        shape = MaterialTheme.shapes.medium
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = formatTimestamp(
                        if (isDragging) (dragFraction * safeDuration).toLong() else playbackState.currentPositionMs
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = NovaDubTheme.colors.accentCyan
                )
                Slider(
                    value = currentFraction,
                    onValueChange = {
                        isDragging = true
                        dragFraction = it
                    },
                    onValueChangeFinished = {
                        isDragging = false
                        onSeekTo((dragFraction * safeDuration).toLong())
                    },
                    colors = SliderDefaults.colors(
                        thumbColor = NovaDubTheme.colors.accentCyan,
                        activeTrackColor = NovaDubTheme.colors.accentCyan,
                        inactiveTrackColor = NovaDubTheme.colors.borderStrong
                    ),
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = formatTimestamp(playbackState.durationMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = NovaDubTheme.colors.textSecondary
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onSeekBack) {
                        Icon(
                            imageVector = Icons.Rounded.Replay10,
                            contentDescription = "Back 10 seconds",
                            tint = NovaDubTheme.colors.textPrimary
                        )
                    }
                    Surface(
                        color = NovaDubTheme.colors.accentCyan,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.size(40.dp)
                    ) {
                        IconButton(onClick = onTogglePlay) {
                            Icon(
                                imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (playbackState.isPlaying) "Pause" else "Play",
                                tint = Color(0xFF061520)
                            )
                        }
                    }
                    IconButton(onClick = onSeekForward) {
                        Icon(
                            imageVector = Icons.Rounded.Forward10,
                            contentDescription = "Forward 10 seconds",
                            tint = NovaDubTheme.colors.textPrimary
                        )
                    }
                    IconButton(onClick = onToggleMute) {
                        Icon(
                            imageVector = if (playbackState.isMuted) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp,
                            contentDescription = if (playbackState.isMuted) "Unmute" else "Mute",
                            tint = if (playbackState.isMuted) NovaDubTheme.colors.accentAmber else NovaDubTheme.colors.textPrimary
                        )
                    }
                }

                if (showSpeedControls) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { speed ->
                            val selected = kotlin.math.abs(playbackState.playbackSpeed - speed) < 0.01f
                            FilterChip(
                                selected = selected,
                                onClick = { onSelectSpeed(speed) },
                                label = {
                                    Text(
                                        text = "${speed}x",
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
