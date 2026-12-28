package com.novadub.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.MovieCreation
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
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
import androidx.compose.ui.unit.dp
import com.novadub.core.ai.ffmpeg.FfmpegCommandBuilder
import com.novadub.core.designsystem.components.ActiveProjectStrip
import com.novadub.core.designsystem.components.AvailabilityPill
import com.novadub.core.designsystem.components.NoticeBanner
import com.novadub.core.designsystem.components.SectionHeader
import com.novadub.core.designsystem.components.StudioCard
import com.novadub.core.designsystem.components.StudioPrimaryButton
import com.novadub.core.designsystem.components.StudioScreenHeader
import com.novadub.core.designsystem.components.StudioSecondaryButton
import com.novadub.core.designsystem.theme.NovaDubTheme
import com.novadub.core.model.AppSettings
import com.novadub.core.model.DubProject
import com.novadub.core.model.ExportAudioCodec
import com.novadub.core.model.ExportContainer
import com.novadub.core.model.ExportResolution
import com.novadub.core.model.ExportSettings
import com.novadub.core.model.ExportVideoCodec
import com.novadub.core.model.ModuleAvailability
import com.novadub.core.model.SubtitleMode

@Composable
fun ExportSettingsScreen(
    activeProject: DubProject?,
    appSettings: AppSettings,
    isWideLayout: Boolean,
    onSaveExportSettings: (ExportSettings) -> Unit,
    onPickOutputDestination: (android.net.Uri, String) -> Unit,
    onNotifyPlanned: (String, String) -> Unit,
    onOpenDashboard: () -> Unit
) {
    val current = activeProject?.exportSettings ?: ExportSettings()
    var resolution by remember(activeProject?.id, current.resolution) { mutableStateOf(current.resolution) }
    var container by remember(activeProject?.id, current.container) { mutableStateOf(current.container) }
    var videoCodec by remember(activeProject?.id, current.videoCodec) { mutableStateOf(current.videoCodec) }
    var audioCodec by remember(activeProject?.id, current.audioCodec) { mutableStateOf(current.audioCodec) }
    var bitrateMbps by remember(activeProject?.id, current.bitrateMbps) { mutableIntStateOf(current.bitrateMbps) }
    var targetFps by remember(activeProject?.id, current.targetFrameRate) { mutableIntStateOf(current.targetFrameRate) }
    var origMix by remember(activeProject?.id, current.originalAudioMixPercent) { mutableIntStateOf(current.originalAudioMixPercent) }
    var dubMix by remember(activeProject?.id, current.teluguVoiceMixPercent) { mutableIntStateOf(current.teluguVoiceMixPercent) }
    var subtitleMode by remember(activeProject?.id, current.subtitleMode) { mutableStateOf(current.subtitleMode) }

    val draftSettings = current.copy(
        resolution = resolution,
        container = container,
        videoCodec = videoCodec,
        audioCodec = audioCodec,
        bitrateMbps = bitrateMbps,
        targetFrameRate = targetFps,
        originalAudioMixPercent = origMix,
        teluguVoiceMixPercent = dubMix,
        subtitleMode = subtitleMode
    )

    val outputPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(container.mimeType)
    ) { uri ->
        if (uri != null) {
            val cleanName = "${activeProject?.title?.replace(Regex("[^a-zA-Z0-9_-]"), "_") ?: "novadub"}_telugu.${container.extension}"
            onPickOutputDestination(uri, cleanName)
        }
    }

    val commandPreview = remember(draftSettings, appSettings.ffmpegLicenseProfile, activeProject?.videoAsset?.displayName) {
        FfmpegCommandBuilder.buildRenderCommand(
            inputVideoPath = activeProject?.videoAsset?.displayName ?: "source_video.mp4",
            teluguAudioPath = "dubbed_telugu_mix.wav",
            subtitleSrtPath = if (subtitleMode == SubtitleMode.NONE) null else "telugu_subtitles.srt",
            outputPath = draftSettings.outputDisplayName ?: "output_${resolution.width}x${resolution.height}.${container.extension}",
            settings = draftSettings,
            licenseProfile = appSettings.ffmpegLicenseProfile
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = if (isWideLayout) 28.dp else 16.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            StudioScreenHeader(
                title = "Export Settings & Render",
                subtitle = "Configure 1080p Full HD or 4K Ultra HD output profiles, audio mix balance, and FFmpeg compliance."
            )
        }

        item {
            ActiveProjectStrip(project = activeProject, onSelectOrCreate = onOpenDashboard)
        }

        item {
            StudioCard {
                SectionHeader(title = "Video Output Profile")
                Spacer(modifier = Modifier.height(10.dp))
                Text("Resolution", style = MaterialTheme.typography.titleSmall)
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExportResolution.entries.forEach { res ->
                        FilterChip(
                            selected = resolution == res,
                            onClick = {
                                resolution = res
                                bitrateMbps = res.recommendedBitrateMbps
                            },
                            label = { Text("${res.label} (${res.width}x${res.height})") }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Text("Container Format", style = MaterialTheme.typography.titleSmall)
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExportContainer.entries.forEach { fmt ->
                        FilterChip(
                            selected = container == fmt,
                            onClick = { container = fmt },
                            label = { Text(fmt.displayName) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Text("Video Codec (License Profile: ${appSettings.ffmpegLicenseProfile.displayName})", style = MaterialTheme.typography.titleSmall)
                Spacer(modifier = Modifier.height(6.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ExportVideoCodec.entries.forEach { codec ->
                        val allowed = FfmpegCommandBuilder.isCodecAllowedForProfile(codec, appSettings.ffmpegLicenseProfile)
                        FilterChip(
                            selected = videoCodec == codec,
                            onClick = { videoCodec = codec },
                            label = {
                                Text(
                                    if (allowed) "${codec.displayName} — ${codec.licenseNote}"
                                    else "${codec.displayName} (falls back to OpenH264 under LGPL)"
                                )
                            }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Target Video Bitrate", style = MaterialTheme.typography.titleSmall)
                    Text("$bitrateMbps Mbps", style = MaterialTheme.typography.labelSmall, color = NovaDubTheme.colors.accentCyan)
                }
                Slider(
                    value = bitrateMbps.toFloat(),
                    onValueChange = { bitrateMbps = it.toInt() },
                    valueRange = 4f..80f
                )
                Text("Target Frame Rate", style = MaterialTheme.typography.titleSmall)
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(24, 25, 30, 60).forEach { fps ->
                        FilterChip(
                            selected = targetFps == fps,
                            onClick = { targetFps = fps },
                            label = { Text("$fps fps") }
                        )
                    }
                }
            }
        }

        item {
            StudioCard {
                SectionHeader(title = "Audio Mix & Subtitles")
                Spacer(modifier = Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExportAudioCodec.entries.forEach { codec ->
                        FilterChip(
                            selected = audioCodec == codec,
                            onClick = { audioCodec = codec },
                            label = { Text(codec.displayName) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Original English Ambience Level", style = MaterialTheme.typography.bodySmall)
                    Text("$origMix%", style = MaterialTheme.typography.labelSmall, color = NovaDubTheme.colors.textSecondary)
                }
                Slider(value = origMix.toFloat(), onValueChange = { origMix = it.toInt() }, valueRange = 0f..100f)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Telugu Dubbed Voice Level", style = MaterialTheme.typography.bodySmall)
                    Text("$dubMix%", style = MaterialTheme.typography.labelSmall, color = NovaDubTheme.colors.accentAmber)
                }
                Slider(value = dubMix.toFloat(), onValueChange = { dubMix = it.toInt() }, valueRange = 0f..150f)
                Spacer(modifier = Modifier.height(8.dp))
                Text("Subtitle Output Mode", style = MaterialTheme.typography.titleSmall)
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SubtitleMode.entries.forEach { mode ->
                        FilterChip(
                            selected = subtitleMode == mode,
                            onClick = { subtitleMode = mode },
                            label = { Text(mode.displayName.substringBefore(" (")) }
                        )
                    }
                }
            }
        }

        item {
            StudioCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SectionHeader(title = "FFmpeg Render Command Preview", modifier = Modifier.weight(1f))
                    AvailabilityPill(availability = ModuleAvailability.PLANNED_PHASE_2)
                }
                Spacer(modifier = Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(NovaDubTheme.colors.canvas)
                        .padding(12.dp)
                ) {
                    Text(
                        text = commandPreview,
                        style = MaterialTheme.typography.labelSmall,
                        color = NovaDubTheme.colors.accentCyan
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Destination: ${current.outputDisplayName ?: "Not selected yet"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = NovaDubTheme.colors.textSecondary
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StudioSecondaryButton(
                        text = "Choose Output File",
                        icon = Icons.Rounded.FolderOpen,
                        enabled = activeProject != null,
                        onClick = {
                            val name = "${activeProject?.title?.replace(Regex("[^a-zA-Z0-9_-]"), "_") ?: "novadub"}_te.${container.extension}"
                            outputPicker.launch(name)
                        }
                    )
                    StudioPrimaryButton(
                        text = "Save Export Profile",
                        icon = Icons.Rounded.Save,
                        enabled = activeProject != null,
                        onClick = { onSaveExportSettings(draftSettings) }
                    )
                }
            }
        }

        item {
            NoticeBanner(
                title = "Render Execution Deferred to Phase 2",
                message = "Native FFmpeg transcoding and live progress reporting are not bundled in Phase 1. Your export preset and LGPL/GPL command profile are validated and saved now.",
                icon = Icons.Rounded.MovieCreation,
                actionLabel = "Details",
                onAction = {
                    onNotifyPlanned(
                        "FFmpeg 1080p/4K Rendering",
                        "Video muxing and rendering begin after Phase 1 approval and LGPL/GPL build profile confirmation."
                    )
                }
            )
        }
    }
}
