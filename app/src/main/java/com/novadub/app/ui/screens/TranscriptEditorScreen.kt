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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import com.novadub.core.designsystem.components.ActiveProjectStrip
import com.novadub.core.designsystem.components.EmptyStateCard
import com.novadub.core.designsystem.components.NoticeBanner
import com.novadub.core.designsystem.components.PillBadge
import com.novadub.core.designsystem.components.StudioCard
import com.novadub.core.designsystem.components.StudioPrimaryButton
import com.novadub.core.designsystem.components.StudioScreenHeader
import com.novadub.core.designsystem.components.StudioSecondaryButton
import com.novadub.core.designsystem.theme.NovaDubTheme
import com.novadub.core.model.DubProject
import com.novadub.core.model.TranscriptSegment
import com.novadub.core.model.formatTimestamp

@Composable
fun TranscriptEditorScreen(
    activeProject: DubProject?,
    segments: List<TranscriptSegment>,
    currentPlaybackPositionMs: Long,
    isWideLayout: Boolean,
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
    onSeekTo: (Long) -> Unit,
    onExportSrt: (android.net.Uri, Boolean) -> Unit,
    onOpenDashboard: () -> Unit,
    onNotifyPlanned: (String, String) -> Unit
) {
    var search by remember { mutableStateOf("") }
    var editingSegment by remember { mutableStateOf<TranscriptSegment?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }

    val srtExporter = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/x-subrip")
    ) { uri ->
        if (uri != null) {
            onExportSrt(uri, true)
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

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = if (isWideLayout) 28.dp else 16.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            StudioScreenHeader(
                title = "Transcript Editor",
                subtitle = "Bilingual English source & Telugu target script stored locally in Room, with real SRT export.",
                trailing = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StudioSecondaryButton(
                            text = "Export SRT",
                            icon = Icons.Rounded.Download,
                            enabled = segments.isNotEmpty(),
                            onClick = {
                                val baseName = activeProject?.title?.replace(Regex("[^a-zA-Z0-9_-]"), "_") ?: "novadub"
                                srtExporter.launch("${baseName}_te.srt")
                            }
                        )
                        StudioPrimaryButton(
                            text = "Add Segment",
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
            NoticeBanner(
                title = "Manual Editing Active · Whisper.cpp & IndicTrans2 Planned",
                message = "Add, edit, seek, and export SRT dialogue lines right now. Automatic English transcription and Telugu translation arrive in Phase 2.",
                actionLabel = "Status",
                onAction = {
                    onNotifyPlanned(
                        "Whisper.cpp & IndicTrans2",
                        "Automatic STT and EN→TE translation adapters are ready in :core:ai and await Phase 2 model approval."
                    )
                }
            )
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
                StudioSecondaryButton(
                    text = "AI Transcribe",
                    icon = Icons.Rounded.AutoAwesome,
                    onClick = {
                        onNotifyPlanned(
                            "Whisper.cpp Transcription",
                            "Local speech recognition model integration is planned for Phase 2. No fake transcript was generated."
                        )
                    }
                )
            }
        }

        if (filtered.isEmpty()) {
            item {
                EmptyStateCard(
                    icon = Icons.Rounded.Subtitles,
                    title = "No transcript segments yet",
                    description = "Add dialogue segments manually with English source text, Telugu target text, and timestamps.",
                    actionLabel = if (activeProject != null) "Add First Segment" else null,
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
                                    contentDescription = "Seek video to segment",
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
                        text = "TE: ${segment.targetText.ifBlank { "(pending Telugu translation)" }}",
                        style = MaterialTheme.typography.bodyMedium,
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
                    label = { Text("English Source Line") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = teluguText,
                    onValueChange = { teluguText = it },
                    label = { Text("Telugu Target Line (తెలుగు)") },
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
                    val sMs = ((startSec.toDoubleOrNull() ?: -1.0) * 1000.0).toLong()
                    val eMs = ((endSec.toDoubleOrNull() ?: -1.0) * 1000.0).toLong()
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
