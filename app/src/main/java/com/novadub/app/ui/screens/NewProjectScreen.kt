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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.VideoFile
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.novadub.core.designsystem.components.NoticeBanner
import com.novadub.core.designsystem.components.SectionHeader
import com.novadub.core.designsystem.components.StudioCard
import com.novadub.core.designsystem.components.StudioPrimaryButton
import com.novadub.core.designsystem.components.StudioScreenHeader
import com.novadub.core.designsystem.components.StudioSecondaryButton
import com.novadub.core.designsystem.theme.NovaDubTheme
import com.novadub.core.model.AppSettings
import com.novadub.core.model.ContentType
import com.novadub.core.model.ExportResolution
import com.novadub.core.model.LanguageRegister
import com.novadub.core.model.ProcessingMode
import com.novadub.core.model.SourceLanguage
import com.novadub.core.model.VideoAsset

@Composable
fun NewProjectScreen(
    settings: AppSettings,
    draftVideoAsset: VideoAsset?,
    isWideLayout: Boolean,
    onPickVideo: (android.net.Uri) -> Unit,
    onCreateProject: (
        title: String,
        description: String,
        contentType: ContentType,
        sourceLanguage: SourceLanguage,
        languageRegister: LanguageRegister,
        processingMode: ProcessingMode,
        cloudConsent: Boolean,
        targetResolution: ExportResolution,
        videoAsset: VideoAsset?
    ) -> Unit,
    onCancel: () -> Unit
) {
    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var contentType by remember { mutableStateOf(ContentType.SHORT_VIDEO) }
    var sourceLanguage by remember { mutableStateOf(SourceLanguage.ENGLISH_US) }
    var register by remember { mutableStateOf(LanguageRegister.CINEMATIC) }
    var processingMode by remember { mutableStateOf(settings.defaultProcessingMode) }
    var cloudConsent by remember { mutableStateOf(false) }
    var targetResolution by remember { mutableStateOf(settings.defaultExportResolution) }
    var titleError by remember { mutableStateOf<String?>(null) }

    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            onPickVideo(uri)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = if (isWideLayout) 28.dp else 16.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            StudioScreenHeader(
                title = "Create New Project",
                subtitle = "Configure source language, Telugu target profile, processing mode, and optional source video."
            )
        }

        item {
            StudioCard {
                SectionHeader(title = "Project Details")
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = title,
                    onValueChange = {
                        title = it
                        if (titleError != null && it.isNotBlank()) titleError = null
                    },
                    label = { Text("Project Title *") },
                    placeholder = { Text("e.g., Documentary Trailer — Telugu Dub") },
                    isError = titleError != null,
                    supportingText = titleError?.let { { Text(it) } },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Notes / Description (optional)") },
                    placeholder = { Text("Scene notes, target audience, or episode number") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(14.dp))
                Text("Content Format", style = MaterialTheme.typography.titleSmall)
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ContentType.entries.forEach { type ->
                        FilterChip(
                            selected = contentType == type,
                            onClick = { contentType = type },
                            label = { Text(type.displayName) }
                        )
                    }
                }
                Text(
                    text = contentType.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = NovaDubTheme.colors.textMuted
                )
            }
        }

        item {
            StudioCard {
                SectionHeader(title = "Language & Export Defaults")
                Spacer(modifier = Modifier.height(10.dp))
                Text("Source Language (English)", style = MaterialTheme.typography.titleSmall)
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SourceLanguage.entries.forEach { lang ->
                        FilterChip(
                            selected = sourceLanguage == lang,
                            onClick = { sourceLanguage = lang },
                            label = { Text(lang.code) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Text("Target Language: Telugu (te-IN · తెలుగు)", style = MaterialTheme.typography.titleSmall)
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LanguageRegister.entries.forEach { style ->
                        FilterChip(
                            selected = register == style,
                            onClick = { register = style },
                            label = { Text(style.displayName) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
                Text("Target Export Resolution", style = MaterialTheme.typography.titleSmall)
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExportResolution.entries.forEach { res ->
                        FilterChip(
                            selected = targetResolution == res,
                            onClick = { targetResolution = res },
                            label = { Text(res.label) }
                        )
                    }
                }
            }
        }

        item {
            StudioCard {
                SectionHeader(title = "Processing Mode & Privacy")
                Spacer(modifier = Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ProcessingMode.entries.forEach { mode ->
                        FilterChip(
                            selected = processingMode == mode,
                            onClick = {
                                processingMode = mode
                                if (mode == ProcessingMode.ON_DEVICE_LOCAL) cloudConsent = false
                            },
                            label = { Text(mode.displayName) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = processingMode.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = NovaDubTheme.colors.textSecondary
                )
                if (processingMode == ProcessingMode.HYBRID_OPT_IN) {
                    Spacer(modifier = Modifier.height(10.dp))
                    NoticeBanner(
                        title = "Cloud Compute is Optional & Disabled in Phase 1",
                        message = "NOVA DUB never uploads user videos automatically and never requires paid APIs or subscriptions."
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = cloudConsent,
                            onCheckedChange = { cloudConsent = it }
                        )
                        Text(
                            text = "I understand optional cloud processing will only activate when explicitly configured and confirmed.",
                            style = MaterialTheme.typography.bodySmall,
                            color = NovaDubTheme.colors.textSecondary
                        )
                    }
                }
            }
        }

        item {
            StudioCard {
                SectionHeader(title = "Source Video (Optional at Creation)")
                Spacer(modifier = Modifier.height(10.dp))
                if (draftVideoAsset != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = NovaDubTheme.colors.statusGreen
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(draftVideoAsset.displayName, style = MaterialTheme.typography.titleSmall)
                            Text(
                                "${draftVideoAsset.resolutionLabel} · ${draftVideoAsset.formattedDuration} · ${draftVideoAsset.formattedSize}",
                                style = MaterialTheme.typography.bodySmall,
                                color = NovaDubTheme.colors.textSecondary
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }
                StudioSecondaryButton(
                    text = if (draftVideoAsset == null) "Select Video via SAF" else "Change Video",
                    onClick = { videoPicker.launch(arrayOf("video/*")) },
                    icon = Icons.Rounded.VideoFile
                )
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                StudioSecondaryButton(text = "Cancel", onClick = onCancel)
                Spacer(modifier = Modifier.width(12.dp))
                StudioPrimaryButton(
                    text = "Create Project",
                    icon = Icons.Rounded.AddCircleOutline,
                    onClick = {
                        val clean = title.trim()
                        if (clean.isEmpty()) {
                            titleError = "Enter a project title to continue."
                        } else {
                            onCreateProject(
                                clean,
                                description,
                                contentType,
                                sourceLanguage,
                                register,
                                processingMode,
                                cloudConsent,
                                targetResolution,
                                draftVideoAsset
                            )
                        }
                    }
                )
            }
        }
    }
}
