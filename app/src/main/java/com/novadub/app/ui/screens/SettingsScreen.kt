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
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.novadub.app.BuildConfig
import com.novadub.core.designsystem.components.NoticeBanner
import com.novadub.core.designsystem.components.SectionHeader
import com.novadub.core.designsystem.components.StudioCard
import com.novadub.core.designsystem.components.StudioScreenHeader
import com.novadub.core.designsystem.components.StudioSecondaryButton
import com.novadub.core.designsystem.theme.NovaDubTheme
import com.novadub.core.model.AppSettings
import com.novadub.core.model.ExportContainer
import com.novadub.core.model.ExportResolution
import com.novadub.core.model.FfmpegLicenseProfile
import com.novadub.core.model.ProcessingMode

@Composable
fun SettingsScreen(
    settings: AppSettings,
    isWideLayout: Boolean,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onClearCache: () -> Unit,
    onResetSettings: () -> Unit,
    multiEngineContent: (@Composable () -> Unit)? = null
) {
    var endpointDraft by remember(settings.optionalCloudEndpoint) {
        mutableStateOf(settings.optionalCloudEndpoint)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = if (isWideLayout) 28.dp else 16.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            StudioScreenHeader(
                title = "Application Settings",
                subtitle = "Privacy-first defaults, multi-engine ASR & translation providers, hybrid cloud controls, and studio appearance."
            )
        }

        if (multiEngineContent != null) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    multiEngineContent()
                }
            }
        }

        item {
            StudioCard {
                SectionHeader(title = "Processing & Privacy (Hybrid Architecture)")
                Spacer(modifier = Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ProcessingMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.defaultProcessingMode == mode,
                            onClick = { onUpdateSettings { it.copy(defaultProcessingMode = mode) } },
                            label = { Text(mode.displayName) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                SettingsToggleRow(
                    title = "Global Cloud Upload Consent",
                    description = "OFF by default. Even when enabled, NOVA DUB will ask per project and never uploads videos silently.",
                    checked = settings.globalCloudUploadConsent,
                    onCheckedChange = { checked ->
                        onUpdateSettings { it.copy(globalCloudUploadConsent = checked) }
                    }
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = endpointDraft,
                    onValueChange = { endpointDraft = it },
                    label = { Text("Optional Self-Hosted Cloud Endpoint (HTTPS)") },
                    placeholder = { Text("Leave blank for 100% local on-device mode") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    StudioSecondaryButton(
                        text = "Save Endpoint",
                        onClick = {
                            onUpdateSettings { it.copy(optionalCloudEndpoint = endpointDraft.trim()) }
                        }
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                NoticeBanner(
                    title = "No Subscriptions · No Hardcoded API Keys",
                    message = "NOVA DUB works completely offline in local mode and does not assume free cloud compute is unlimited.",
                    accent = NovaDubTheme.colors.statusGreen,
                    background = NovaDubTheme.colors.statusGreenDim.copy(alpha = 0.55f),
                    icon = Icons.Rounded.Shield
                )
            }
        }

        item {
            StudioCard {
                SectionHeader(title = "Default Export & FFmpeg Licensing")
                Spacer(modifier = Modifier.height(10.dp))
                Text("Default Resolution", style = MaterialTheme.typography.titleSmall)
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExportResolution.entries.forEach { res ->
                        FilterChip(
                            selected = settings.defaultExportResolution == res,
                            onClick = { onUpdateSettings { it.copy(defaultExportResolution = res) } },
                            label = { Text(res.label) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Text("Default Container", style = MaterialTheme.typography.titleSmall)
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExportContainer.entries.forEach { container ->
                        FilterChip(
                            selected = settings.defaultExportContainer == container,
                            onClick = { onUpdateSettings { it.copy(defaultExportContainer = container) } },
                            label = { Text(container.displayName) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Text("FFmpeg License Build Profile", style = MaterialTheme.typography.titleSmall)
                Spacer(modifier = Modifier.height(6.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FfmpegLicenseProfile.entries.forEach { profile ->
                        FilterChip(
                            selected = settings.ffmpegLicenseProfile == profile,
                            onClick = { onUpdateSettings { it.copy(ffmpegLicenseProfile = profile) } },
                            label = { Text(profile.displayName) }
                        )
                        Text(
                            text = profile.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = NovaDubTheme.colors.textMuted
                        )
                    }
                }
            }
        }

        item {
            StudioCard {
                SectionHeader(title = "Workspace & Reliability")
                Spacer(modifier = Modifier.height(8.dp))
                SettingsToggleRow(
                    title = "Auto-Save Project Metadata",
                    description = "Persist language, export, and transcript edits immediately in Room.",
                    checked = settings.autoSaveEnabled,
                    onCheckedChange = { checked -> onUpdateSettings { it.copy(autoSaveEnabled = checked) } }
                )
                SettingsToggleRow(
                    title = "Project Recovery Checks",
                    description = "Verify persisted SAF video permissions in the background when opening a project.",
                    checked = settings.projectRecoveryPromptEnabled,
                    onCheckedChange = { checked -> onUpdateSettings { it.copy(projectRecoveryPromptEnabled = checked) } }
                )
                SettingsToggleRow(
                    title = "High-Contrast Studio Dark",
                    description = "Increases border and text contrast for bright tablet viewing environments.",
                    checked = settings.highContrastDarkMode,
                    onCheckedChange = { checked -> onUpdateSettings { it.copy(highContrastDarkMode = checked) } }
                )
                SettingsToggleRow(
                    title = "Show Phase Status Banner",
                    description = "Displays the current development phase status banner on the Dashboard.",
                    checked = settings.showPhase1Notices,
                    onCheckedChange = { checked -> onUpdateSettings { it.copy(showPhase1Notices = checked) } }
                )
            }
        }

        item {
            StudioCard {
                SectionHeader(title = "Maintenance & About")
                Spacer(modifier = Modifier.height(10.dp))
                MetadataRow("Application", "NOVA DUB Studio")
                MetadataRow("Version", BuildConfig.VERSION_NAME)
                MetadataRow("Architecture", "Kotlin · Compose · Media3 · Room · WorkManager · whisper.cpp · Vosk · ONNX Runtime")
                MetadataRow("Permissions Declared", "INTERNET only (user-approved model downloads; local-first AI)")
                Spacer(modifier = Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StudioSecondaryButton(
                        text = "Clear App Cache",
                        icon = Icons.Rounded.CleaningServices,
                        onClick = onClearCache
                    )
                    StudioSecondaryButton(
                        text = "Reset Defaults",
                        icon = Icons.Rounded.RestartAlt,
                        onClick = onResetSettings
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(64.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = NovaDubTheme.colors.textMuted
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
