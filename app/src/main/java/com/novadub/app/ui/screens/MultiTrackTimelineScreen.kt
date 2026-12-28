package com.novadub.app.ui.screens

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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material.icons.rounded.ZoomOut
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.novadub.core.designsystem.components.ActiveProjectStrip
import com.novadub.core.designsystem.components.NoticeBanner
import com.novadub.core.designsystem.components.StudioCard
import com.novadub.core.designsystem.components.StudioScreenHeader
import com.novadub.core.designsystem.components.StudioSecondaryButton
import com.novadub.core.designsystem.theme.NovaDubTheme
import com.novadub.core.media.player.StudioPlaybackState
import com.novadub.core.model.DubProject
import com.novadub.core.model.TranscriptSegment
import com.novadub.core.model.formatTimestamp

private data class TimelineTrack(
    val id: String,
    val label: String,
    val tag: String,
    val color: Color
)

@Composable
fun MultiTrackTimelineScreen(
    activeProject: DubProject?,
    segments: List<TranscriptSegment>,
    playbackState: StudioPlaybackState,
    isWideLayout: Boolean,
    onTogglePlay: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onOpenTranscript: () -> Unit,
    onOpenDashboard: () -> Unit
) {
    val tracks = listOf(
        TimelineTrack("video", "Video Track", "SRC", Color(0xFF0EA5E9)),
        TimelineTrack("orig_audio", "Original Audio", "EN", Color(0xFF64748B)),
        TimelineTrack("dub_telugu", "Telugu Dialogue", "TE (Planned)", Color(0xFFF59E0B)),
        TimelineTrack("bgm", "Ambience / Music", "BED", Color(0xFF22C55E)),
        TimelineTrack("subs", "Subtitles", "SRT", Color(0xFFA78BFA))
    )

    val mutedState = remember { mutableStateMapOf<String, Boolean>() }
    val lockedState = remember { mutableStateMapOf<String, Boolean>() }
    var zoom by remember { mutableFloatStateOf(1.0f) }

    val baseDurationMs = maxOf(
        activeProject?.videoAsset?.durationMs ?: 0L,
        playbackState.durationMs,
        segments.maxOfOrNull { it.endMs } ?: 0L,
        30_000L
    )
    val timelineWidthDp: Dp = (640f * zoom).dp
    val scrollState = rememberScrollState()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = if (isWideLayout) 28.dp else 16.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            StudioScreenHeader(
                title = "Multi-Track Timeline",
                subtitle = "Real project duration ruler with synced Media3 playhead and persisted transcript clip blocks.",
                trailing = {
                    StudioSecondaryButton(
                        text = "Edit Segments",
                        icon = Icons.Rounded.Subtitles,
                        onClick = onOpenTranscript
                    )
                }
            )
        }

        item {
            ActiveProjectStrip(project = activeProject, onSelectOrCreate = onOpenDashboard)
        }

        item {
            StudioCard(contentPadding = PaddingValues(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            color = NovaDubTheme.colors.accentCyan,
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            IconButton(onClick = onTogglePlay) {
                                Icon(
                                    imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = if (playbackState.isPlaying) "Pause" else "Play",
                                    tint = Color(0xFF061520)
                                )
                            }
                        }
                        Text(
                            text = "${formatTimestamp(playbackState.currentPositionMs)} / ${formatTimestamp(baseDurationMs)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = NovaDubTheme.colors.accentCyan
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { zoom = (zoom - 0.25f).coerceAtLeast(0.75f) }) {
                            Icon(Icons.Rounded.ZoomOut, contentDescription = "Zoom out")
                        }
                        Text(
                            text = "${(zoom * 100).toInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = NovaDubTheme.colors.textSecondary
                        )
                        IconButton(onClick = { zoom = (zoom + 0.25f).coerceAtMost(4.0f) }) {
                            Icon(Icons.Rounded.ZoomIn, contentDescription = "Zoom in")
                        }
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                Slider(
                    value = (playbackState.currentPositionMs.toFloat() / baseDurationMs.toFloat()).coerceIn(0f, 1f),
                    onValueChange = { frac -> onSeekTo((frac * baseDurationMs).toLong()) }
                )
            }
        }

        item {
            StudioCard(contentPadding = PaddingValues(0.dp)) {
                Row(modifier = Modifier.fillMaxWidth()) {
                    // Left fixed track header column
                    Column(
                        modifier = Modifier
                            .width(if (isWideLayout) 180.dp else 132.dp)
                            .background(NovaDubTheme.colors.surfaceRail)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(34.dp)
                                .border(0.5.dp, NovaDubTheme.colors.border)
                                .padding(horizontal = 10.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            Text(
                                text = "TRACKS",
                                style = MaterialTheme.typography.labelMedium,
                                color = NovaDubTheme.colors.textMuted
                            )
                        }
                        tracks.forEach { track ->
                            val isMuted = mutedState[track.id] == true
                            val isLocked = lockedState[track.id] == true
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(58.dp)
                                    .border(0.5.dp, NovaDubTheme.colors.border)
                                    .padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = track.label,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = NovaDubTheme.colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = track.tag,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = track.color
                                    )
                                }
                                Row {
                                    IconButton(
                                        onClick = { mutedState[track.id] = !isMuted },
                                        modifier = Modifier.width(26.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (isMuted) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp,
                                            contentDescription = "Mute ${track.label}",
                                            tint = if (isMuted) NovaDubTheme.colors.statusRose else NovaDubTheme.colors.textMuted
                                        )
                                    }
                                    if (isWideLayout) {
                                        IconButton(
                                            onClick = { lockedState[track.id] = !isLocked },
                                            modifier = Modifier.width(26.dp)
                                        ) {
                                            Icon(
                                                imageVector = if (isLocked) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                                                contentDescription = "Lock ${track.label}",
                                                tint = if (isLocked) NovaDubTheme.colors.accentAmber else NovaDubTheme.colors.textMuted
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Right horizontally scrollable timeline lanes
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(scrollState)
                    ) {
                        Column(modifier = Modifier.width(timelineWidthDp)) {
                            // Time ruler
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(34.dp)
                                    .background(NovaDubTheme.colors.surfacePanel)
                                    .border(0.5.dp, NovaDubTheme.colors.border),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val tickCount = 6
                                repeat(tickCount) { index ->
                                    val timeMs = (baseDurationMs * index) / tickCount
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(start = 6.dp)
                                    ) {
                                        Text(
                                            text = formatTimestamp(timeMs),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = NovaDubTheme.colors.textMuted
                                        )
                                    }
                                }
                            }

                            tracks.forEach { track ->
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(58.dp)
                                        .background(NovaDubTheme.colors.canvas)
                                        .border(0.5.dp, NovaDubTheme.colors.border)
                                ) {
                                    when (track.id) {
                                        "video", "orig_audio", "bgm" -> {
                                            val clipDuration = activeProject?.videoAsset?.durationMs ?: 0L
                                            if (clipDuration > 0L) {
                                                val frac = (clipDuration.toFloat() / baseDurationMs.toFloat()).coerceIn(0.05f, 1f)
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth(frac)
                                                        .fillMaxHeight()
                                                        .padding(vertical = 8.dp, horizontal = 2.dp)
                                                        .clip(RoundedCornerShape(6.dp))
                                                        .background(track.color.copy(alpha = if (mutedState[track.id] == true) 0.14f else 0.30f))
                                                        .border(1.dp, track.color.copy(alpha = 0.7f), RoundedCornerShape(6.dp))
                                                        .padding(horizontal = 8.dp),
                                                    contentAlignment = Alignment.CenterStart
                                                ) {
                                                    Text(
                                                        text = when (track.id) {
                                                            "video" -> activeProject?.videoAsset?.displayName ?: "Video"
                                                            "orig_audio" -> "English Original Audio (${activeProject?.exportSettings?.originalAudioMixPercent ?: 20}% mix)"
                                                            else -> "Background / Ambience Bed (Phase 2 separation)"
                                                        },
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = NovaDubTheme.colors.textPrimary,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                        }
                                        "dub_telugu", "subs" -> {
                                            segments.forEach { seg ->
                                                val startFrac = (seg.startMs.toFloat() / baseDurationMs.toFloat()).coerceIn(0f, 0.98f)
                                                val widthFrac = ((seg.endMs - seg.startMs).toFloat() / baseDurationMs.toFloat()).coerceAtLeast(0.04f)
                                                val blockOffsetX = timelineWidthDp * startFrac
                                                val blockWidth = (timelineWidthDp * widthFrac).coerceAtLeast(48.dp)
                                                Box(
                                                    modifier = Modifier
                                                        .offset(x = blockOffsetX)
                                                        .width(blockWidth)
                                                        .fillMaxHeight()
                                                        .padding(vertical = 9.dp)
                                                        .clip(RoundedCornerShape(6.dp))
                                                        .background(track.color.copy(alpha = 0.30f))
                                                        .border(1.dp, track.color.copy(alpha = 0.8f), RoundedCornerShape(6.dp))
                                                        .clickable { onSeekTo(seg.startMs) }
                                                        .padding(horizontal = 6.dp),
                                                    contentAlignment = Alignment.CenterStart
                                                ) {
                                                    Text(
                                                        text = if (track.id == "dub_telugu") {
                                                            seg.targetText.ifBlank { seg.speakerLabel }
                                                        } else {
                                                            seg.sourceText.ifBlank { seg.targetText }
                                                        },
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = NovaDubTheme.colors.textPrimary,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    // Playhead indicator
                                    val playheadFrac = (playbackState.currentPositionMs.toFloat() / baseDurationMs.toFloat()).coerceIn(0f, 1f)
                                    Box(
                                        modifier = Modifier
                                            .offset(x = timelineWidthDp * playheadFrac)
                                            .width(2.dp)
                                            .fillMaxHeight()
                                            .background(NovaDubTheme.colors.accentCyan)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            NoticeBanner(
                title = "Live Timeline Preview · Synthesized Waveforms in Phase 2",
                message = "The video, audio, and subtitle lanes reflect your real imported video duration and Room-persisted transcript segments. Synthesized Telugu TTS waveforms will populate the amber lane after Phase 2 model integration."
            )
        }
    }
}
