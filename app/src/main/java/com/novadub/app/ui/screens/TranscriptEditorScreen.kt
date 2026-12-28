package com.novadub.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DataObject
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestoreFromTrash
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.novadub.app.state.AudioExtractionUiState
import com.novadub.app.state.TranscriptionUiState
import com.novadub.core.designsystem.components.ActiveProjectStrip
import com.novadub.core.designsystem.components.EmptyStateCard
import com.novadub.core.designsystem.components.PillBadge
import com.novadub.core.designsystem.components.SectionHeader
import com.novadub.core.designsystem.components.StudioCard
import com.novadub.core.designsystem.components.StudioPrimaryButton
import com.novadub.core.designsystem.components.StudioScreenHeader
import com.novadub.core.designsystem.components.StudioSecondaryButton
import com.novadub.core.designsystem.theme.NovaDubTheme
import com.novadub.core.model.DubProject
import com.novadub.core.model.TranscriptSegment
import com.novadub.core.model.WhisperModelStatus
import com.novadub.core.model.formatTimestamp

@Composable
fun TranscriptEditorScreen(
    activeProject: DubProject?,
    segments: List<TranscriptSegment>,
    deletedSegments: List<TranscriptSegment>,
    extractionState: AudioExtractionUiState,
    transcriptionState: TranscriptionUiState,
    whisperModels: List<WhisperModelStatus>,
    currentPlaybackPositionMs: Long,
    isWideLayout: Boolean,
    onExtractAudio: () -> Unit,
    onCancelExtraction: () -> Unit,
    onSelectWhisperModel: (String) -> Unit,
    onStartTranscription: () -> Unit,
    onCancelTranscription: () -> Unit,
    onOpenModelManager: () -> Unit,
    onAddOrUpdateSegment: (
        existingId: String?,
        startMs: Long,
        endMs: Long,
        speakerLabel: String,
        sourceText: String,
        targetText: String,
        notes: String
    ) -> Unit,
    onDeleteSegment: (String) -> Unit,
    onRestoreSegment: (TranscriptSegment) -> Unit,
    onRestoreLastDeleted: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onExportSrt: (android.net.Uri, Boolean) -> Unit,
    onExportJson: (android.net.Uri) -> Unit,
    onOpenDashboard: () -> Unit
) {
    var search by remember { mutableStateOf("") }
    var editingSegment by remember { mutableStateOf<TranscriptSegment?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var showDeletedPanel by remember { mutableStateOf(false) }

    val srtExporter = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/x-subrip")
    ) { uri ->
        if (uri != null) {
            onExportSrt(uri, false)
        }
    }

    val jsonExporter = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            onExportJson(uri)
        }
    }

    val filtered = remember(segments, search) {
        segments.filter {
            search.isBlank() ||
                it.sourceText.contains(search, ignoreCase = true) ||
                it.targetText.contains(search, ignoreCase = true) ||
                it.speakerLabel.contains(search, ignoreCase = true)
        }
    }

    val selectedModel = whisperModels.firstOrNull { it.isSelected } ?: whisperModels.firstOrNull()
    val hasModelReady = selectedModel?.isDownloaded == true
    val hasWavReady = extractionState.extractedAsset != null
    val baseName = activeProject?.title?.replace(Regex("[^a-zA-Z0-9_-]"), "_") ?: "novadub"

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = if (isWideLayout) 28.dp else 16.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            StudioScreenHeader(
                title = "Transcript Editor",
                subtitle = "${segments.size} active segment(s) · Offline Whisper.cpp English recognition, delete/restore, and SRT/JSON export.",
                trailing = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StudioSecondaryButton(
                            text = "SRT",
                            icon = Icons.Rounded.Download,
                            enabled = segments.isNotEmpty(),
                            onClick = { srtExporter.launch("${baseName}_en.srt") }
                        )
                        StudioSecondaryButton(
                            text = "JSON",
                            icon = Icons.Rounded.DataObject,
                            enabled = segments.isNotEmpty(),
                            onClick = { jsonExporter.launch("${baseName}_transcript.json") }
                        )
                        StudioPrimaryButton(
                            text = "Add Line",
                            icon = Icons.Rounded.Add,
                            enabled = activeProject != null,
                            onClick = { showCreateDialog = true }
                        )
                    }
                }
            )
        }

        item {
            ActiveProjectStrip(project = activeProject, onSelectOrCreate = onOpenDashboard)
        }

        item {
            StudioCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SectionHeader(title = "Audio Extraction & Whisper.cpp", modifier = Modifier.weight(1f))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        whisperModels.forEach { m ->
                            FilterChip(
                                selected = m.isSelected,
                                onClick = { onSelectWhisperModel(m.spec.id) },
                                label = { Text(if (m.isDownloaded) "${m.spec.id} ✓" else m.spec.id) }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                if (extractionState.isExtracting) {
                    LinearProgressIndicator(
                        progress = { extractionState.progress.coerceIn(0f, 1f) },
                        color = NovaDubTheme.colors.accentCyan,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(extractionState.message, style = MaterialTheme.typography.bodySmall, color = NovaDubTheme.colors.accentCyan)
                }

                if (transcriptionState.isRunning) {
                    LinearProgressIndicator(
                        progress = { transcriptionState.progress.coerceIn(0f, 1f) },
                        color = NovaDubTheme.colors.accentAmber,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(transcriptionState.message, style = MaterialTheme.typography.bodySmall, color = NovaDubTheme.colors.accentAmber)
                }

                extractionState.errorMessage?.let {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = NovaDubTheme.colors.statusRose)
                }
                transcriptionState.errorMessage?.let {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = NovaDubTheme.colors.statusRose)
                }

                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (extractionState.isExtracting) {
                        StudioSecondaryButton(
                            text = "Cancel Audio",
                            icon = Icons.Rounded.Close,
                            onClick = onCancelExtraction
                        )
                    } else {
                        StudioSecondaryButton(
                            text = if (hasWavReady) "Re-Extract WAV" else "Extract Audio",
                            icon = Icons.Rounded.AudioFile,
                            enabled = activeProject?.hasSourceVideo == true,
                            onClick = onExtractAudio
                        )
                    }

                    if (!hasModelReady) {
                        StudioPrimaryButton(
                            text = "Download Model",
                            icon = Icons.Rounded.Download,
                            onClick = onOpenModelManager
                        )
                    } else if (transcriptionState.isRunning) {
                        StudioSecondaryButton(
                            text = "Cancel Whisper",
                            icon = Icons.Rounded.Close,
                            onClick = onCancelTranscription
                        )
                    } else {
                        StudioPrimaryButton(
                            text = if (transcriptionState.errorMessage != null) "Retry Transcribe" else "Transcribe English",
                            icon = if (transcriptionState.errorMessage != null) Icons.Rounded.Refresh else Icons.Rounded.Memory,
                            enabled = hasWavReady && activeProject != null,
                            onClick = onStartTranscription
                        )
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = { Text("Filter by speaker, English, or Telugu text...") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                if (deletedSegments.isNotEmpty()) {
                    StudioSecondaryButton(
                        text = "Restore (${deletedSegments.size})",
                        icon = Icons.Rounded.RestoreFromTrash,
                        onClick = { showDeletedPanel = !showDeletedPanel }
                    )
                }
            }
        }

        if (showDeletedPanel && deletedSegments.isNotEmpty()) {
            item {
                StudioCard(borderColor = NovaDubTheme.colors.accentAmber) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SectionHeader(title = "Recently Deleted (${deletedSegments.size})", modifier = Modifier.weight(1f))
                        TextButton(onClick = onRestoreLastDeleted) {
                            Text("Restore Latest", color = NovaDubTheme.colors.accentCyan)
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    deletedSegments.forEach { del ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${formatTimestamp(del.startMs)} — ${del.sourceText.ifBlank { del.targetText }}",
                                style = MaterialTheme.typography.bodySmall,
                                color = NovaDubTheme.colors.textSecondary,
                                modifier = Modifier.weight(1f),
                                maxLines = 1
                            )
                            TextButton(onClick = { onRestoreSegment(del) }) {
                                Text("Restore", color = NovaDubTheme.colors.statusGreen)
                            }
                        }
                    }
                }
            }
        }

        if (filtered.isEmpty()) {
            item {
                EmptyStateCard(
                    icon = Icons.Rounded.Subtitles,
                    title = "No transcript segments yet",
                    description = "Extract audio and run offline Whisper.cpp English transcription, or add dialogue lines manually.",
                    actionLabel = if (activeProject != null) "Add Manual Segment" else null,
                    onAction = if (activeProject != null) ({ showCreateDialog = true }) else null
                )
            }
        } else {
            items(filtered, key = { it.id }) { segment ->
                StudioCard(contentPadding = PaddingValues(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            PillBadge(
                                label = "${formatTimestamp(segment.startMs)} → ${formatTimestamp(segment.endMs)}",
                                background = NovaDubTheme.colors.accentCyanDim,
                                foreground = NovaDubTheme.colors.accentCyan
                            )
                            PillBadge(
                                label = segment.speakerLabel,
                                background = NovaDubTheme.colors.surfaceElevated,
                                foreground = NovaDubTheme.colors.textSecondary
                            )
                        }
                        Row {
                            IconButton(onClick = { onSeekTo(segment.startMs) }) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = "Play video from segment",
                                    tint = NovaDubTheme.colors.accentCyan
                                )
                            }
                            IconButton(onClick = { editingSegment = segment }) {
                                Icon(
                                    imageVector = Icons.Rounded.Edit,
                                    contentDescription = "Edit segment",
                                    tint = NovaDubTheme.colors.textSecondary
                                )
                            }
                            IconButton(onClick = { onDeleteSegment(segment.id) }) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = "Delete segment",
                                    tint = NovaDubTheme.colors.statusRose
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "EN: ${segment.sourceText.ifBlank { "—" }}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = NovaDubTheme.colors.textPrimary
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "TE: ${segment.targetText.ifBlank { "(pending Phase 3 IndicTrans2 Telugu translation)" }}",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (segment.targetText.isBlank()) NovaDubTheme.colors.textMuted else NovaDubTheme.colors.accentAmber
                    )
                    if (segment.notes.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Note: ${segment.notes}",
                            style = MaterialTheme.typography.bodySmall,
                            color = NovaDubTheme.colors.textMuted
                        )
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        SegmentEditorDialog(
            initial = null,
            defaultStartMs = currentPlaybackPositionMs,
            onSave = { startMs, endMs, speaker, en, te, notes ->
                onAddOrUpdateSegment(null, startMs, endMs, speaker, en, te, notes)
                showCreateDialog = false
            },
            onDismiss = { showCreateDialog = false }
        )
    }

    editingSegment?.let { seg ->
        SegmentEditorDialog(
            initial = seg,
            defaultStartMs = seg.startMs,
            onSave = { startMs, endMs, speaker, en, te, notes ->
                onAddOrUpdateSegment(seg.id, startMs, endMs, speaker, en, te, notes)
                editingSegment = null
            },
            onDismiss = { editingSegment = null }
        )
    }
}

@Composable
private fun SegmentEditorDialog(
    initial: TranscriptSegment?,
    defaultStartMs: Long,
    onSave: (Long, Long, String, String, String, String) -> Unit,
    onDismiss: () -> Unit
) {
    var startSec by remember { mutableStateOf(((initial?.startMs ?: defaultStartMs) / 1000.0).toString()) }
    var endSec by remember {
        mutableStateOf((((initial?.endMs ?: (defaultStartMs + 4_000L))) / 1000.0).toString())
    }
    var speaker by remember { mutableStateOf(initial?.speakerLabel ?: "Speaker 1") }
    var englishText by remember { mutableStateOf(initial?.sourceText ?: "") }
    var teluguText by remember { mutableStateOf(initial?.targetText ?: "") }
    var notes by remember { mutableStateOf(initial?.notes ?: "") }
    var validationError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = NovaDubTheme.colors.surfaceCard,
        title = { Text(if (initial == null) "Add Transcript Segment" else "Edit Segment") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = startSec,
                        onValueChange = { startSec = it },
                        label = { Text("Start (s)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = endSec,
                        onValueChange = { endSec = it },
                        label = { Text("End (s)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(
                    value = speaker,
                    onValueChange = { speaker = it },
                    label = { Text("Speaker / Character") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = englishText,
                    onValueChange = { englishText = it },
                    label = { Text("English Dialogue") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = teluguText,
                    onValueChange = { teluguText = it },
                    label = { Text("Telugu Target (optional in Phase 2)") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Direction / Tone Notes") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (validationError != null) {
                    Text(
                        text = validationError!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = NovaDubTheme.colors.statusRose
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val parsedStart = startSec.trim().toDoubleOrNull()
                    val parsedEnd = endSec.trim().toDoubleOrNull()
                    val sMs = parsedStart?.let { kotlin.math.round(it * 1000.0).toLong() } ?: -1L
                    val eMs = parsedEnd?.let { kotlin.math.round(it * 1000.0).toLong() } ?: -1L
                    when {
                        sMs < 0L || eMs <= sMs -> validationError = "End time must be greater than start time."
                        englishText.isBlank() && teluguText.isBlank() -> validationError = "Enter English or Telugu text."
                        else -> onSave(sMs, eMs, speaker, englishText, teluguText, notes)
                    }
                }
            ) {
                Text("Save", color = NovaDubTheme.colors.accentCyan)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
