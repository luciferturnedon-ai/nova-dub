package com.novadub.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.novadub.core.ai.registry.PipelineRegistry
import com.novadub.core.ai.registry.PipelineStageDescriptor
import com.novadub.core.designsystem.components.ActiveProjectStrip
import com.novadub.core.designsystem.components.AvailabilityPill
import com.novadub.core.designsystem.components.NoticeBanner
import com.novadub.core.designsystem.components.SectionHeader
import com.novadub.core.designsystem.components.StudioCard
import com.novadub.core.designsystem.components.StudioPrimaryButton
import com.novadub.core.designsystem.components.StudioScreenHeader
import com.novadub.core.designsystem.components.StudioSecondaryButton
import com.novadub.core.designsystem.theme.NovaDubTheme
import com.novadub.core.media.player.StudioPlaybackState
import com.novadub.core.media.player.StudioPlayerController
import com.novadub.core.model.DubProject
import com.novadub.core.model.TranscriptSegment
import com.novadub.core.model.VoiceAssignment

@Composable
fun DubbingWorkspaceScreen(
    activeProject: DubProject?,
    transcript: List<TranscriptSegment>,
    voiceAssignments: List<VoiceAssignment>,
    pipelineRegistry: PipelineRegistry,
    playerController: StudioPlayerController,
    playbackState: StudioPlaybackState,
    isWideLayout: Boolean,
    onOpenDashboard: () -> Unit,
    onOpenImport: () -> Unit,
    onOpenTranscript: () -> Unit,
    onOpenVoiceStudio: () -> Unit,
    onOpenTimeline: () -> Unit,
    onOpenExport: () -> Unit,
    onOpenModelManager: () -> Unit,
    onNotifyPlanned: (String, String) -> Unit
) {
    val stages = pipelineRegistry.stageDescriptors()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = if (isWideLayout) 28.dp else 16.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            StudioScreenHeader(
                title = "Dubbing Workspace",
                subtitle = "Unified tablet studio monitor, manual script tools, and honest Phase 1 → Phase 2 pipeline status."
            )
        }

        item {
            ActiveProjectStrip(project = activeProject, onSelectOrCreate = onOpenDashboard)
        }

        item {
            if (isWideLayout) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Column(
                        modifier = Modifier.weight(1.4f),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        StudioVideoMonitor(
                            playerController = playerController,
                            playbackState = playbackState,
                            videoUri = activeProject?.videoAsset?.uriString,
                            onRequestImport = onOpenImport,
                            aspectRatio = activeProject?.videoAsset?.aspectRatio ?: (16f / 9f),
                            showSpeedControls = false
                        )
                        WorkspaceToolsRow(onOpenTranscript, onOpenVoiceStudio, onOpenTimeline, onOpenExport)
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        WorkspaceReadinessCard(activeProject, transcript, voiceAssignments, onOpenModelManager, onNotifyPlanned)
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    StudioVideoMonitor(
                        playerController = playerController,
                        playbackState = playbackState,
                        videoUri = activeProject?.videoAsset?.uriString,
                        onRequestImport = onOpenImport,
                        aspectRatio = activeProject?.videoAsset?.aspectRatio ?: (16f / 9f),
                        showSpeedControls = false
                    )
                    WorkspaceToolsRow(onOpenTranscript, onOpenVoiceStudio, onOpenTimeline, onOpenExport)
                    WorkspaceReadinessCard(activeProject, transcript, voiceAssignments, onOpenModelManager, onNotifyPlanned)
                }
            }
        }

        item {
            SectionHeader(title = "Modular AI Dubbing Pipeline (${stages.size} Modules)")
        }

        items(stages, key = { it.id }) { stage ->
            PipelineStageRow(stage = stage)
        }
    }
}

@Composable
private fun WorkspaceToolsRow(
    onOpenTranscript: () -> Unit,
    onOpenVoiceStudio: () -> Unit,
    onOpenTimeline: () -> Unit,
    onOpenExport: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        StudioSecondaryButton(
            text = "Transcript",
            icon = Icons.Rounded.Subtitles,
            onClick = onOpenTranscript,
            modifier = Modifier.weight(1f)
        )
        StudioSecondaryButton(
            text = "Voices",
            icon = Icons.Rounded.RecordVoiceOver,
            onClick = onOpenVoiceStudio,
            modifier = Modifier.weight(1f)
        )
        StudioSecondaryButton(
            text = "Timeline",
            icon = Icons.Rounded.GraphicEq,
            onClick = onOpenTimeline,
            modifier = Modifier.weight(1f)
        )
        StudioSecondaryButton(
            text = "Export",
            icon = Icons.Rounded.FileUpload,
            onClick = onOpenExport,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun WorkspaceReadinessCard(
    project: DubProject?,
    transcript: List<TranscriptSegment>,
    voiceAssignments: List<VoiceAssignment>,
    onOpenModelManager: () -> Unit,
    onNotifyPlanned: (String, String) -> Unit
) {
    StudioCard {
        SectionHeader(title = "Project Readiness")
        Spacer(modifier = Modifier.height(8.dp))
        MetadataRow("Source Video", if (project?.hasSourceVideo == true) "Linked" else "Not linked")
        MetadataRow("Language Pair", "${project?.sourceLanguage?.code ?: "en"} → ${project?.targetLanguage?.code ?: "te-IN"}")
        MetadataRow("Dialogue Register", project?.languageRegister?.displayName ?: "—")
        MetadataRow("Transcript Segments", "${transcript.size} saved")
        MetadataRow("Voice Slots", "${voiceAssignments.size} configured")
        MetadataRow("Target Export", project?.exportSettings?.resolution?.label ?: "1080p Full HD")
        MetadataRow("Processing Mode", project?.processingMode?.displayName ?: "On-Device (Local)")
        Spacer(modifier = Modifier.height(12.dp))
        NoticeBanner(
            title = "No Fake AI Processing",
            message = "Automated dubbing runs are intentionally paused until Phase 2 model approval (Whisper.cpp, IndicTrans2, Telugu TTS, FFmpeg)."
        )
        Spacer(modifier = Modifier.height(12.dp))
        StudioPrimaryButton(
            text = "Inspect Phase 2 Pipeline",
            icon = Icons.Rounded.Memory,
            onClick = onOpenModelManager,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(8.dp))
        StudioSecondaryButton(
            text = "About Automated Dub Run",
            onClick = {
                onNotifyPlanned(
                    "Automated AI Dubbing Pipeline",
                    "Whisper.cpp, IndicTrans2, Telugu TTS, and FFmpeg native integration begin only after you approve Phase 1."
                )
            },
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun PipelineStageRow(stage: PipelineStageDescriptor) {
    StudioCard(contentPadding = PaddingValues(14.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stage.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = NovaDubTheme.colors.textPrimary
                )
                Text(
                    text = stage.engineName,
                    style = MaterialTheme.typography.labelSmall,
                    color = NovaDubTheme.colors.accentCyan
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = stage.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = NovaDubTheme.colors.textSecondary
                )
            }
            AvailabilityPill(availability = stage.availability)
        }
    }
}
