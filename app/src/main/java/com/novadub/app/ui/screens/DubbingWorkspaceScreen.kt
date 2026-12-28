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
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.novadub.app.state.AudioExtractionUiState
import com.novadub.app.state.TranscriptionUiState
import com.novadub.core.ai.registry.PipelineRegistry
import com.novadub.core.ai.registry.PipelineStageDescriptor
import com.novadub.core.designsystem.components.ActiveProjectStrip
import com.novadub.core.designsystem.components.AvailabilityPill
import com.novadub.core.designsystem.components.PillBadge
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
import com.novadub.core.model.WhisperModelStatus

@Composable
fun DubbingWorkspaceScreen(
    activeProject: DubProject?,
    transcript: List<TranscriptSegment>,
    voiceAssignments: List<VoiceAssignment>,
    extractionState: AudioExtractionUiState,
    transcriptionState: TranscriptionUiState,
    whisperModels: List<WhisperModelStatus>,
    pipelineRegistry: PipelineRegistry,
    playerController: StudioPlayerController,
    playbackState: StudioPlaybackState,
    isWideLayout: Boolean,
    onExtractAudio: () -> Unit,
    onCancelExtraction: () -> Unit,
    onSelectWhisperModel: (String) -> Unit,
    onStartTranscription: () -> Unit,
    onCancelTranscription: () -> Unit,
    onOpenDashboard: () -> Unit,
    onOpenImport: () -> Unit,
    onOpenTranscript: () -> Unit,
    onOpenVoiceStudio: () -> Unit,
    onOpenTimeline: () -> Unit,
    onOpenExport: () -> Unit,
    onOpenModelManager: () -> Unit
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
                subtitle = "Phase 2 live pipeline: Extract 16 kHz PCM WAV audio → Offline English Whisper.cpp transcription."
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
                        modifier = Modifier.weight(1.35f),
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
                        Phase2PipelineCard(
                            activeProject = activeProject,
                            transcriptCount = transcript.size,
                            voiceCount = voiceAssignments.size,
                            extractionState = extractionState,
                            transcriptionState = transcriptionState,
                            whisperModels = whisperModels,
                            onExtractAudio = onExtractAudio,
                            onCancelExtraction = onCancelExtraction,
                            onSelectWhisperModel = onSelectWhisperModel,
                            onStartTranscription = onStartTranscription,
                            onCancelTranscription = onCancelTranscription,
                            onOpenModelManager = onOpenModelManager,
                            onOpenTranscript = onOpenTranscript
                        )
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
                    Phase2PipelineCard(
                        activeProject = activeProject,
                        transcriptCount = transcript.size,
                        voiceCount = voiceAssignments.size,
                        extractionState = extractionState,
                        transcriptionState = transcriptionState,
                        whisperModels = whisperModels,
                        onExtractAudio = onExtractAudio,
                        onCancelExtraction = onCancelExtraction,
                        onSelectWhisperModel = onSelectWhisperModel,
                        onStartTranscription = onStartTranscription,
                        onCancelTranscription = onCancelTranscription,
                        onOpenModelManager = onOpenModelManager,
                        onOpenTranscript = onOpenTranscript
                    )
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
private fun Phase2PipelineCard(
    activeProject: DubProject?,
    transcriptCount: Int,
    voiceCount: Int,
    extractionState: AudioExtractionUiState,
    transcriptionState: TranscriptionUiState,
    whisperModels: List<WhisperModelStatus>,
    onExtractAudio: () -> Unit,
    onCancelExtraction: () -> Unit,
    onSelectWhisperModel: (String) -> Unit,
    onStartTranscription: () -> Unit,
    onCancelTranscription: () -> Unit,
    onOpenModelManager: () -> Unit,
    onOpenTranscript: () -> Unit
) {
    val selectedModel = whisperModels.firstOrNull { it.isSelected } ?: whisperModels.firstOrNull()
    val hasModelReady = selectedModel?.isDownloaded == true
    val hasWavReady = extractionState.extractedAsset != null

    StudioCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            SectionHeader(title = "Step 1 · Audio Extraction", modifier = Modifier.weight(1f))
            if (hasWavReady) {
                PillBadge(
                    label = "WAV Ready",
                    background = NovaDubTheme.colors.statusGreenDim,
                    foreground = NovaDubTheme.colors.statusGreen,
                    icon = Icons.Rounded.CheckCircle
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        extractionState.extractedAsset?.let { wav ->
            Text(
                text = "${wav.formatSummary} · ${wav.formattedDuration} · ${wav.formattedSize}",
                style = MaterialTheme.typography.labelSmall,
                color = NovaDubTheme.colors.statusGreen
            )
            Spacer(modifier = Modifier.height(6.dp))
        }
        if (extractionState.isExtracting) {
            LinearProgressIndicator(
                progress = { extractionState.progress.coerceIn(0f, 1f) },
                color = NovaDubTheme.colors.accentCyan,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = extractionState.message,
                style = MaterialTheme.typography.bodySmall,
                color = NovaDubTheme.colors.accentCyan
            )
            Spacer(modifier = Modifier.height(8.dp))
            StudioSecondaryButton(
                text = "Cancel Extraction",
                icon = Icons.Rounded.Close,
                onClick = onCancelExtraction,
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            extractionState.errorMessage?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = NovaDubTheme.colors.statusRose
                )
                Spacer(modifier = Modifier.height(6.dp))
            }
            StudioPrimaryButton(
                text = when {
                    extractionState.errorMessage != null -> "Retry Audio Extraction"
                    hasWavReady -> "Re-Extract Audio (16 kHz WAV)"
                    else -> "Extract Audio"
                },
                icon = if (extractionState.errorMessage != null) Icons.Rounded.Refresh else Icons.Rounded.AudioFile,
                enabled = activeProject?.hasSourceVideo == true,
                onClick = onExtractAudio,
                modifier = Modifier.fillMaxWidth()
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        SectionHeader(title = "Step 2 · Whisper English Model")
        Spacer(modifier = Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            whisperModels.forEach { model ->
                FilterChip(
                    selected = model.isSelected,
                    onClick = { onSelectWhisperModel(model.spec.id) },
                    label = {
                        Text(
                            if (model.isDownloaded) "${model.spec.id} ✓" else model.spec.id
                        )
                    }
                )
            }
        }
        if (!hasModelReady) {
            Spacer(modifier = Modifier.height(6.dp))
            StudioSecondaryButton(
                text = "Download Whisper Model (${selectedModel?.spec?.formattedSize ?: ""})",
                icon = Icons.Rounded.Download,
                onClick = onOpenModelManager,
                modifier = Modifier.fillMaxWidth()
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            SectionHeader(title = "Step 3 · Offline Transcription", modifier = Modifier.weight(1f))
            if (transcriptCount > 0 && !transcriptionState.isRunning) {
                PillBadge(
                    label = "$transcriptCount lines",
                    background = NovaDubTheme.colors.accentCyanDim,
                    foreground = NovaDubTheme.colors.accentCyan
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        if (transcriptionState.isRunning) {
            LinearProgressIndicator(
                progress = { transcriptionState.progress.coerceIn(0f, 1f) },
                color = NovaDubTheme.colors.accentAmber,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = transcriptionState.message,
                style = MaterialTheme.typography.bodySmall,
                color = NovaDubTheme.colors.accentAmber
            )
            Spacer(modifier = Modifier.height(8.dp))
            StudioSecondaryButton(
                text = "Cancel Transcription",
                icon = Icons.Rounded.Close,
                onClick = onCancelTranscription,
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            transcriptionState.errorMessage?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = NovaDubTheme.colors.statusRose
                )
                Spacer(modifier = Modifier.height(6.dp))
            }
            if (transcriptionState.message.isNotBlank() && transcriptionState.errorMessage == null) {
                Text(
                    text = transcriptionState.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = NovaDubTheme.colors.statusGreen
                )
                Spacer(modifier = Modifier.height(6.dp))
            }
            StudioPrimaryButton(
                text = if (transcriptionState.errorMessage != null) "Retry Transcribe English" else "Transcribe English",
                icon = if (transcriptionState.errorMessage != null) Icons.Rounded.Refresh else Icons.Rounded.Memory,
                enabled = hasWavReady && hasModelReady && activeProject != null,
                onClick = onStartTranscription,
                modifier = Modifier.fillMaxWidth()
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
        StudioSecondaryButton(
            text = "Open Transcript Editor ($transcriptCount)",
            icon = Icons.Rounded.Subtitles,
            onClick = onOpenTranscript,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(8.dp))
        MetadataRow("Telugu Translation", "Phase 3 (IndicTrans2 Planned)")
        MetadataRow("Voice Slots", "$voiceCount configured")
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
