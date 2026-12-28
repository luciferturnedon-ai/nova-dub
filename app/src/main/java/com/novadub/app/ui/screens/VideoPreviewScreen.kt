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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.MovieFilter
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.novadub.core.designsystem.components.ActiveProjectStrip
import com.novadub.core.designsystem.components.SectionHeader
import com.novadub.core.designsystem.components.StudioCard
import com.novadub.core.designsystem.components.StudioScreenHeader
import com.novadub.core.designsystem.components.StudioSecondaryButton
import com.novadub.core.media.player.StudioPlaybackState
import com.novadub.core.media.player.StudioPlayerController
import com.novadub.core.model.DubProject

@Composable
fun VideoPreviewScreen(
    activeProject: DubProject?,
    playerController: StudioPlayerController,
    playbackState: StudioPlaybackState,
    isWideLayout: Boolean,
    onOpenDashboard: () -> Unit,
    onOpenImport: () -> Unit,
    onOpenWorkspace: () -> Unit,
    onOpenLanguage: () -> Unit,
    onOpenTranscript: () -> Unit,
    onOpenExport: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = if (isWideLayout) 28.dp else 16.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            StudioScreenHeader(
                title = "Video Preview & Playback",
                subtitle = "Android Media3 ExoPlayer monitor with frame-friendly seeking and speed control."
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
                    StudioVideoMonitor(
                        playerController = playerController,
                        playbackState = playbackState,
                        videoUri = activeProject?.videoAsset?.uriString,
                        onRequestImport = onOpenImport,
                        aspectRatio = activeProject?.videoAsset?.aspectRatio ?: (16f / 9f),
                        modifier = Modifier.weight(1.9f)
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        InspectorCard(activeProject, playbackState)
                        QuickWorkflowCard(onOpenWorkspace, onOpenLanguage, onOpenTranscript, onOpenExport)
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    StudioVideoMonitor(
                        playerController = playerController,
                        playbackState = playbackState,
                        videoUri = activeProject?.videoAsset?.uriString,
                        onRequestImport = onOpenImport,
                        aspectRatio = activeProject?.videoAsset?.aspectRatio ?: (16f / 9f)
                    )
                    InspectorCard(activeProject, playbackState)
                    QuickWorkflowCard(onOpenWorkspace, onOpenLanguage, onOpenTranscript, onOpenExport)
                }
            }
        }
    }
}

@Composable
private fun InspectorCard(project: DubProject?, playbackState: StudioPlaybackState) {
    StudioCard {
        SectionHeader(title = "Stream Inspector")
        Spacer(modifier = Modifier.height(8.dp))
        MetadataRow(
            "File",
            project?.videoAsset?.displayName ?: "—"
        )
        MetadataRow(
            "Video Size",
            if (playbackState.videoWidth > 0 && playbackState.videoHeight > 0) {
                "${playbackState.videoWidth}x${playbackState.videoHeight}"
            } else {
                project?.videoAsset?.resolutionLabel ?: "—"
            }
        )
        MetadataRow("Container", project?.videoAsset?.mimeType ?: "—")
        MetadataRow("File Size", project?.videoAsset?.formattedSize ?: "—")
        MetadataRow("Playback Speed", "${playbackState.playbackSpeed}x")
        MetadataRow("Audio Track", "Original (${project?.sourceLanguage?.code ?: "en"})")
        MetadataRow("Dubbed Target", "Telugu (${project?.targetLanguage?.code ?: "te-IN"})")
    }
}

@Composable
private fun QuickWorkflowCard(
    onOpenWorkspace: () -> Unit,
    onOpenLanguage: () -> Unit,
    onOpenTranscript: () -> Unit,
    onOpenExport: () -> Unit
) {
    StudioCard {
        SectionHeader(title = "Continue Studio Workflow")
        Spacer(modifier = Modifier.height(10.dp))
        StudioSecondaryButton(
            text = "Dubbing Workspace",
            icon = Icons.Rounded.MovieFilter,
            onClick = onOpenWorkspace,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(8.dp))
        StudioSecondaryButton(
            text = "Language Config",
            icon = Icons.Rounded.Translate,
            onClick = onOpenLanguage,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(8.dp))
        StudioSecondaryButton(
            text = "Transcript Editor",
            icon = Icons.Rounded.Subtitles,
            onClick = onOpenTranscript,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(8.dp))
        StudioSecondaryButton(
            text = "Export Settings",
            icon = Icons.Rounded.FileUpload,
            onClick = onOpenExport,
            modifier = Modifier.fillMaxWidth()
        )
    }
}
