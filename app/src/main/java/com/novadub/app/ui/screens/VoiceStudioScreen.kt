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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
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
import com.novadub.core.ai.registry.PipelineRegistry
import com.novadub.core.designsystem.components.ActiveProjectStrip
import com.novadub.core.designsystem.components.AvailabilityPill
import com.novadub.core.designsystem.components.EmptyStateCard
import com.novadub.core.designsystem.components.NoticeBanner
import com.novadub.core.designsystem.components.PillBadge
import com.novadub.core.designsystem.components.SectionHeader
import com.novadub.core.designsystem.components.StudioCard
import com.novadub.core.designsystem.components.StudioPrimaryButton
import com.novadub.core.designsystem.components.StudioScreenHeader
import com.novadub.core.designsystem.components.StudioSecondaryButton
import com.novadub.core.designsystem.theme.NovaDubTheme
import com.novadub.core.model.DubProject
import com.novadub.core.model.TeluguVoiceProfile
import com.novadub.core.model.VoiceAssignment
import java.util.UUID

@Composable
fun VoiceStudioScreen(
    activeProject: DubProject?,
    assignments: List<VoiceAssignment>,
    isWideLayout: Boolean,
    onAutoAssign: () -> Unit,
    onSaveAssignment: (VoiceAssignment) -> Unit,
    onDeleteAssignment: (String) -> Unit,
    onOpenDashboard: () -> Unit
) {
    val voiceCatalog = remember { PipelineRegistry.plannedTeluguVoiceCatalog() }
    var showAddCharacterDialog by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = if (isWideLayout) 28.dp else 16.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            StudioScreenHeader(
                title = "Voice Studio (Natural Telugu)",
                subtitle = "Assign preset natural AI-generated Telugu character voices. Voice cloning is disabled by design.",
                trailing = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StudioSecondaryButton(
                            text = "Auto-Map Speakers",
                            icon = Icons.Rounded.AutoFixHigh,
                            enabled = activeProject != null,
                            onClick = onAutoAssign
                        )
                        StudioPrimaryButton(
                            text = "Add Character",
                            icon = Icons.Rounded.Add,
                            enabled = activeProject != null,
                            onClick = { showAddCharacterDialog = true }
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
                title = "Natural Telugu AI Voices Only (No Voice Cloning)",
                message = "Character voice slot mappings, pitch, rate, and gain metadata are persisted in Room now. Audio synthesis via IndicF5 / Indic-Speak (or another verified Telugu TTS model) activates in Phase 2."
            )
        }

        item {
            SectionHeader(title = "Project Character Assignments (${assignments.size})")
        }

        if (assignments.isEmpty()) {
            item {
                EmptyStateCard(
                    icon = Icons.Rounded.RecordVoiceOver,
                    title = "No character voices assigned",
                    description = "Add character slots manually or tap Auto-Map Speakers to assign natural Telugu voice presets to transcript speakers.",
                    actionLabel = if (activeProject != null) "Add Character Slot" else null,
                    onAction = if (activeProject != null) ({ showAddCharacterDialog = true }) else null
                )
            }
        } else {
            items(assignments, key = { it.id }) { assignment ->
                VoiceAssignmentCard(
                    assignment = assignment,
                    catalog = voiceCatalog,
                    onUpdate = onSaveAssignment,
                    onDelete = { onDeleteAssignment(assignment.id) }
                )
            }
        }

        item {
            Spacer(modifier = Modifier.height(6.dp))
            SectionHeader(title = "Planned Open-Source Telugu Voice Catalog (${voiceCatalog.size})")
        }

        items(voiceCatalog, key = { it.id }) { profile ->
            StudioCard(contentPadding = PaddingValues(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(profile.displayName, style = MaterialTheme.typography.titleSmall)
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            "${profile.roleStyle} · ${profile.genderPresentation} · ${profile.plannedEngine}",
                            style = MaterialTheme.typography.labelSmall,
                            color = NovaDubTheme.colors.accentAmber
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            profile.sampleDescription,
                            style = MaterialTheme.typography.bodySmall,
                            color = NovaDubTheme.colors.textSecondary
                        )
                    }
                    AvailabilityPill(availability = profile.availability)
                }
            }
        }
    }

    if (showAddCharacterDialog && activeProject != null) {
        AddCharacterDialog(
            projectId = activeProject.id,
            catalog = voiceCatalog,
            onSave = {
                onSaveAssignment(it)
                showAddCharacterDialog = false
            },
            onDismiss = { showAddCharacterDialog = false }
        )
    }
}

@Composable
private fun VoiceAssignmentCard(
    assignment: VoiceAssignment,
    catalog: List<TeluguVoiceProfile>,
    onUpdate: (VoiceAssignment) -> Unit,
    onDelete: () -> Unit
) {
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
                Text(assignment.speakerLabel, style = MaterialTheme.typography.titleMedium)
                PillBadge(
                    label = assignment.voiceDisplayName,
                    background = NovaDubTheme.colors.accentAmberDim,
                    foreground = NovaDubTheme.colors.accentAmber
                )
            }
            Row {
                IconButton(
                    onClick = { onUpdate(assignment.copy(isLocked = !assignment.isLocked)) }
                ) {
                    Icon(
                        imageVector = if (assignment.isLocked) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                        contentDescription = if (assignment.isLocked) "Unlock voice slot" else "Lock voice slot",
                        tint = if (assignment.isLocked) NovaDubTheme.colors.accentCyan else NovaDubTheme.colors.textMuted
                    )
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Delete voice assignment",
                        tint = NovaDubTheme.colors.statusRose
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            catalog.take(3).forEach { profile ->
                FilterChip(
                    selected = assignment.voiceProfileId == profile.id,
                    onClick = {
                        onUpdate(
                            assignment.copy(
                                voiceProfileId = profile.id,
                                voiceDisplayName = profile.displayName
                            )
                        )
                    },
                    label = { Text(profile.displayName.substringBefore(" ")) }
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Speech Rate", style = MaterialTheme.typography.bodySmall, color = NovaDubTheme.colors.textMuted)
            Text("%.2fx".format(assignment.speechRate), style = MaterialTheme.typography.labelSmall, color = NovaDubTheme.colors.accentCyan)
        }
        Slider(
            value = assignment.speechRate,
            onValueChange = { onUpdate(assignment.copy(speechRate = it)) },
            valueRange = 0.7f..1.4f
        )

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Output Gain", style = MaterialTheme.typography.bodySmall, color = NovaDubTheme.colors.textMuted)
            Text("%+.1f dB".format(assignment.gainDb), style = MaterialTheme.typography.labelSmall, color = NovaDubTheme.colors.accentCyan)
        }
        Slider(
            value = assignment.gainDb,
            onValueChange = { onUpdate(assignment.copy(gainDb = it)) },
            valueRange = -9f..9f
        )
    }
}

@Composable
private fun AddCharacterDialog(
    projectId: String,
    catalog: List<TeluguVoiceProfile>,
    onSave: (VoiceAssignment) -> Unit,
    onDismiss: () -> Unit
) {
    var speakerLabel by remember { mutableStateOf("") }
    var selectedProfile by remember { mutableStateOf(catalog.first()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = NovaDubTheme.colors.surfaceCard,
        title = { Text("Add Character Voice Slot") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = speakerLabel,
                    onValueChange = { speakerLabel = it },
                    label = { Text("Character / Speaker Label") },
                    placeholder = { Text("e.g., Narrator, Hero, Dr. Rao") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Select Natural Telugu Preset", style = MaterialTheme.typography.titleSmall)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    catalog.take(4).forEach { profile ->
                        FilterChip(
                            selected = selectedProfile.id == profile.id,
                            onClick = { selectedProfile = profile },
                            label = { Text(profile.displayName) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = speakerLabel.isNotBlank(),
                onClick = {
                    onSave(
                        VoiceAssignment(
                            id = UUID.randomUUID().toString(),
                            projectId = projectId,
                            speakerLabel = speakerLabel.trim(),
                            voiceProfileId = selectedProfile.id,
                            voiceDisplayName = selectedProfile.displayName
                        )
                    )
                }
            ) {
                Text("Add", color = NovaDubTheme.colors.accentCyan)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
