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
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.novadub.core.designsystem.components.ActiveProjectStrip
import com.novadub.core.designsystem.components.AvailabilityPill
import com.novadub.core.designsystem.components.NoticeBanner
import com.novadub.core.designsystem.components.SectionHeader
import com.novadub.core.designsystem.components.StudioCard
import com.novadub.core.designsystem.components.StudioPrimaryButton
import com.novadub.core.designsystem.components.StudioScreenHeader
import com.novadub.core.designsystem.theme.NovaDubTheme
import com.novadub.core.model.DubProject
import com.novadub.core.model.LanguageRegister
import com.novadub.core.model.ModuleAvailability
import com.novadub.core.model.SourceLanguage

@Composable
fun LanguageConfigScreen(
    activeProject: DubProject?,
    isWideLayout: Boolean,
    onSave: (SourceLanguage, LanguageRegister, Int, Boolean) -> Unit,
    onOpenDashboard: () -> Unit
) {
    var sourceLanguage by remember(activeProject?.id, activeProject?.sourceLanguage) {
        mutableStateOf(activeProject?.sourceLanguage ?: SourceLanguage.ENGLISH_US)
    }
    var register by remember(activeProject?.id, activeProject?.languageRegister) {
        mutableStateOf(activeProject?.languageRegister ?: LanguageRegister.CINEMATIC)
    }
    var pacingPercent by remember(activeProject?.id, activeProject?.pacingTolerancePercent) {
        mutableIntStateOf(activeProject?.pacingTolerancePercent ?: 15)
    }
    var generateSubtitles by remember(activeProject?.id, activeProject?.generateSubtitles) {
        mutableStateOf(activeProject?.generateSubtitles ?: true)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = if (isWideLayout) 28.dp else 16.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            StudioScreenHeader(
                title = "Language Configuration",
                subtitle = "Configure English source dialect, Telugu dialogue style, pacing tolerance, and subtitles."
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
                    SectionHeader(title = "Translation Adapter", modifier = Modifier.weight(1f))
                    AvailabilityPill(availability = ModuleAvailability.PLANNED_PHASE_2)
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Planned Engine: AI4Bharat IndicTrans2 (en-indic 1B, MIT License). Your language preferences are saved locally in Room now and will feed directly into the Phase 2 adapter.",
                    style = MaterialTheme.typography.bodySmall,
                    color = NovaDubTheme.colors.textSecondary
                )
            }
        }

        item {
            StudioCard {
                SectionHeader(title = "Source Language (English)")
                Spacer(modifier = Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SourceLanguage.entries.forEach { lang ->
                        FilterChip(
                            selected = sourceLanguage == lang,
                            onClick = { sourceLanguage = lang },
                            label = { Text("${lang.displayName} (${lang.code})") }
                        )
                    }
                }
            }
        }

        item {
            StudioCard {
                SectionHeader(title = "Target Language — Telugu (తెలుగు)")
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Target locale locked to Telugu (te-IN) for NOVA DUB Phase 1.",
                    style = MaterialTheme.typography.bodySmall,
                    color = NovaDubTheme.colors.accentAmber
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text("Dialogue Register & Tone", style = MaterialTheme.typography.titleSmall)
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
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = register.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = NovaDubTheme.colors.textMuted
                )
            }
        }

        item {
            StudioCard {
                SectionHeader(title = "Timing & Subtitles")
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Telugu Pacing Tolerance", style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = "±$pacingPercent%",
                        style = MaterialTheme.typography.labelSmall,
                        color = NovaDubTheme.colors.accentCyan
                    )
                }
                Slider(
                    value = pacingPercent.toFloat(),
                    onValueChange = { pacingPercent = it.toInt() },
                    valueRange = 0f..35f
                )
                Text(
                    text = "Allows natural speech time-stretch in Phase 2 Audio Synchronization when Telugu phrasing is slightly longer than English.",
                    style = MaterialTheme.typography.bodySmall,
                    color = NovaDubTheme.colors.textMuted
                )
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Generate Telugu Subtitles", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Prepares bilingual SRT export track alongside dubbing.",
                            style = MaterialTheme.typography.bodySmall,
                            color = NovaDubTheme.colors.textMuted
                        )
                    }
                    Switch(
                        checked = generateSubtitles,
                        onCheckedChange = { generateSubtitles = it }
                    )
                }
            }
        }

        if (activeProject == null) {
            item {
                NoticeBanner(
                    title = "No Project Selected",
                    message = "Create or select a project from the Dashboard before saving language settings."
                )
            }
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                StudioPrimaryButton(
                    text = "Save Language Settings",
                    icon = Icons.Rounded.Save,
                    enabled = activeProject != null,
                    onClick = { onSave(sourceLanguage, register, pacingPercent, generateSubtitles) }
                )
            }
        }
    }
}
