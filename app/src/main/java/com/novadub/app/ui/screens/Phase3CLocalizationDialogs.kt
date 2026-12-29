package com.novadub.app.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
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
import com.novadub.core.designsystem.components.PillBadge
import com.novadub.core.designsystem.components.StudioSecondaryButton
import com.novadub.core.designsystem.theme.NovaDubTheme
import com.novadub.core.model.CharacterMemoryEntry
import com.novadub.core.model.GlossaryCategory
import com.novadub.core.model.GlossaryEntry

@Composable
fun GlossaryManagerDialog(
    projectTitle: String,
    entries: List<GlossaryEntry>,
    onSave: (existingId: String?, sourceTerm: String, targetTerm: String, category: GlossaryCategory, notes: String) -> Unit,
    onDelete: (String) -> Unit,
    onExportGlossaryJson: (Uri) -> Unit,
    onDismiss: () -> Unit
) {
    var sourceTerm by remember { mutableStateOf("") }
    var targetTerm by remember { mutableStateOf("") }
    var category by remember { mutableStateOf(GlossaryCategory.CHARACTER_NAME) }
    var notes by remember { mutableStateOf("") }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) onExportGlossaryJson(uri)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = NovaDubTheme.colors.surfaceCard,
        title = { Text("Project Glossary (${entries.size})") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "User-approved glossary terms override automatic phrasing across the entire movie.",
                    style = MaterialTheme.typography.bodySmall,
                    color = NovaDubTheme.colors.textSecondary
                )
                OutlinedTextField(
                    value = sourceTerm,
                    onValueChange = { sourceTerm = it },
                    label = { Text("Source Term (e.g. Raju, Hyderabad)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = targetTerm,
                    onValueChange = { targetTerm = it },
                    label = { Text("Approved Translation (e.g. రాజు)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    GlossaryCategory.entries.forEach { cat ->
                        FilterChip(
                            selected = category == cat,
                            onClick = { category = cat },
                            label = { Text(cat.displayName) }
                        )
                    }
                }
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Notes (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StudioSecondaryButton(
                        text = "Add Term",
                        enabled = sourceTerm.isNotBlank() && targetTerm.isNotBlank(),
                        onClick = {
                            onSave(null, sourceTerm, targetTerm, category, notes)
                            sourceTerm = ""
                            targetTerm = ""
                            notes = ""
                        }
                    )
                    if (entries.isNotEmpty()) {
                        StudioSecondaryButton(
                            text = "Export JSON",
                            icon = Icons.Rounded.FileDownload,
                            onClick = {
                                val safe = projectTitle.ifBlank { "novadub" }.replace(Regex("[^A-Za-z0-9_-]"), "_")
                                exportLauncher.launch("${safe}_glossary.json")
                            }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                if (entries.isEmpty()) {
                    Text(
                        "No glossary entries yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = NovaDubTheme.colors.textMuted
                    )
                } else {
                    entries.forEach { entry ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "${entry.sourceTerm} → ${entry.targetTerm}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = NovaDubTheme.colors.textPrimary
                                )
                                PillBadge(
                                    label = entry.category.displayName,
                                    background = NovaDubTheme.colors.surfaceElevated,
                                    foreground = NovaDubTheme.colors.textSecondary
                                )
                            }
                            IconButton(onClick = { onDelete(entry.id) }) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = "Delete glossary entry",
                                    tint = NovaDubTheme.colors.statusRose
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done", color = NovaDubTheme.colors.accentCyan)
            }
        }
    )
}

@Composable
fun CharacterMemoryDialog(
    entries: List<CharacterMemoryEntry>,
    onSave: (
        existingId: String?,
        speakerId: String,
        characterName: String,
        relationshipNote: String,
        preferredAddressForm: String,
        speechPreference: String,
        approvedTerminology: String,
        notes: String
    ) -> Unit,
    onDelete: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var speakerId by remember { mutableStateOf("") }
    var characterName by remember { mutableStateOf("") }
    var relationshipNote by remember { mutableStateOf("") }
    var preferredAddressForm by remember { mutableStateOf("") }
    var speechPreference by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = NovaDubTheme.colors.surfaceCard,
        title = { Text("Character Memory (${entries.size})") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "All character details and address forms are strictly user-provided — never inferred or invented.",
                    style = MaterialTheme.typography.bodySmall,
                    color = NovaDubTheme.colors.textSecondary
                )
                OutlinedTextField(
                    value = speakerId,
                    onValueChange = { speakerId = it },
                    label = { Text("Speaker ID (e.g. Speaker 1)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = characterName,
                    onValueChange = { characterName = it },
                    label = { Text("Character Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = relationshipNote,
                    onValueChange = { relationshipNote = it },
                    label = { Text("Relationship Note (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("మీరు", "నువ్వు", "").forEach { form ->
                        FilterChip(
                            selected = preferredAddressForm == form,
                            onClick = { preferredAddressForm = form },
                            label = { Text(form.ifEmpty { "Default" }) }
                        )
                    }
                }
                OutlinedTextField(
                    value = speechPreference,
                    onValueChange = { speechPreference = it },
                    label = { Text("Speech Style Preference (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                StudioSecondaryButton(
                    text = "Save Character",
                    enabled = speakerId.isNotBlank(),
                    onClick = {
                        onSave(null, speakerId, characterName, relationshipNote, preferredAddressForm, speechPreference, "", "")
                        speakerId = ""
                        characterName = ""
                        relationshipNote = ""
                        preferredAddressForm = ""
                        speechPreference = ""
                    }
                )

                Spacer(modifier = Modifier.height(6.dp))
                if (entries.isEmpty()) {
                    Text(
                        "No character memory profiles yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = NovaDubTheme.colors.textMuted
                    )
                } else {
                    entries.forEach { entry ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "${entry.characterName} (${entry.speakerId})",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = NovaDubTheme.colors.textPrimary
                                )
                                val detail = listOfNotNull(
                                    entry.preferredAddressForm.takeIf { it.isNotBlank() }?.let { "Address: $it" },
                                    entry.relationshipNote.takeIf { it.isNotBlank() },
                                    entry.speechPreference.takeIf { it.isNotBlank() }
                                ).joinToString(" · ")
                                if (detail.isNotBlank()) {
                                    Text(detail, style = MaterialTheme.typography.bodySmall, color = NovaDubTheme.colors.textMuted)
                                }
                            }
                            IconButton(onClick = { onDelete(entry.id) }) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = "Delete character memory",
                                    tint = NovaDubTheme.colors.statusRose
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done", color = NovaDubTheme.colors.accentCyan)
            }
        }
    )
}
