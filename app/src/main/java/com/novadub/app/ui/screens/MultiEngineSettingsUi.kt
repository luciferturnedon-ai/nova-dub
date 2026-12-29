package com.novadub.app.ui.screens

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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CompareArrows
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.novadub.app.state.VoskComparisonUiState
import com.novadub.core.ai.multiengine.MultiEngineCatalog
import com.novadub.core.designsystem.components.PillBadge
import com.novadub.core.designsystem.components.SectionHeader
import com.novadub.core.designsystem.components.StudioCard
import com.novadub.core.designsystem.components.StudioPrimaryButton
import com.novadub.core.designsystem.components.StudioSecondaryButton
import com.novadub.core.designsystem.theme.NovaDubTheme
import com.novadub.core.model.AsrEngineId
import com.novadub.core.model.ProviderConfig
import com.novadub.core.model.ProviderHealthResult
import com.novadub.core.model.RecommendationDecision
import com.novadub.core.model.TranscriptSegment
import com.novadub.core.model.TranslationComparisonEntry
import com.novadub.core.model.TranslationProviderId
import com.novadub.core.model.TranslationRoutingMode
import com.novadub.core.model.VoskModelSpec
import com.novadub.core.model.formatByteSize
import com.novadub.core.model.formatTimestamp
import com.novadub.core.multiengine.VoskComparisonRecord
import com.novadub.core.multiengine.VoskComparisonStatus
import com.novadub.core.multiengine.VoskOfflineAsrAdapter

/**
 * Multi-Engine Settings section embedded inside SettingsScreen (Module 13).
 * Preserves OFFLINE_ONLY as default; all cloud APIs are optional BYO-key via Android Keystore.
 */
@Composable
fun MultiEngineSettingsSection(
    selectedAsrEngine: AsrEngineId,
    routingMode: TranslationRoutingMode,
    manualProvider: TranslationProviderId,
    providerConfigs: Map<TranslationProviderId, ProviderConfig>,
    healthResults: Map<TranslationProviderId, ProviderHealthResult>,
    recommendation: RecommendationDecision?,
    sileroVadInstalled: Boolean,
    downloadedVoskIds: Set<String>,
    onSelectAsrEngine: (AsrEngineId) -> Unit,
    onSelectRoutingMode: (TranslationRoutingMode) -> Unit,
    onSelectManualProvider: (TranslationProviderId) -> Unit,
    onSaveProviderConfig: (ProviderConfig, String?) -> Unit,
    onClearProviderKey: (TranslationProviderId) -> Unit,
    onTestProvider: (TranslationProviderId) -> Unit,
    onImportSileroOnnx: (android.net.Uri) -> Unit,
    onDeleteSileroOnnx: () -> Unit,
    onDownloadVoskModel: (VoskModelSpec) -> Unit,
    onDeleteVoskModel: (String) -> Unit
) {
    var editingProvider by remember { mutableStateOf<TranslationProviderId?>(null) }
    val sileroPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) onImportSileroOnnx(uri) }

    StudioCard {
        SectionHeader(title = "Multi-Engine ASR Selection")
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            "Only one ASR model loads into RAM at a time. Whisper.cpp remains protected and active by default.",
            style = MaterialTheme.typography.bodySmall,
            color = NovaDubTheme.colors.textSecondary
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AsrEngineId.entries.forEach { id ->
                val enabled = id != AsrEngineId.SHERPA_ONNX
                FilterChip(
                    selected = selectedAsrEngine == id,
                    enabled = enabled,
                    onClick = { onSelectAsrEngine(id) },
                    label = {
                        Text(
                            if (id == AsrEngineId.SHERPA_ONNX) "${id.displayName} (Disabled)"
                            else id.displayName
                        )
                    }
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            MultiEngineCatalog.SHERPA_ONNX_EVALUATION_NOTE,
            style = MaterialTheme.typography.labelSmall,
            color = NovaDubTheme.colors.textMuted
        )
    }

    StudioCard {
        SectionHeader(title = "Vosk Offline Models (Apache-2.0)")
        Spacer(modifier = Modifier.height(6.dp))
        VoskOfflineAsrAdapter.VOSK_CATALOG.forEach { spec ->
            val downloaded = spec.id in downloadedVoskIds
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(spec.displayName, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "${spec.languageCode} · ${formatByteSize(spec.zipSizeBytes)} · ${spec.accentHint}",
                        style = MaterialTheme.typography.bodySmall,
                        color = NovaDubTheme.colors.textMuted
                    )
                }
                if (downloaded) {
                    StudioSecondaryButton(
                        text = "Delete",
                        icon = Icons.Rounded.DeleteOutline,
                        onClick = { onDeleteVoskModel(spec.id) }
                    )
                } else {
                    StudioSecondaryButton(
                        text = "Download",
                        icon = Icons.Rounded.Download,
                        onClick = { onDownloadVoskModel(spec) }
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
        }
    }

    StudioCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            SectionHeader(title = "Silero VAD v6.3 (~1.25 MB MIT)", modifier = Modifier.weight(1f))
            PillBadge(
                label = if (sileroVadInstalled) "Imported" else "Not Imported",
                background = if (sileroVadInstalled) NovaDubTheme.colors.statusGreenDim else NovaDubTheme.colors.surfaceElevated,
                foreground = if (sileroVadInstalled) NovaDubTheme.colors.statusGreen else NovaDubTheme.colors.textSecondary
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            "Runs on existing ONNX Runtime 1.20.0 (no duplicate libonnxruntime.so). Import silero_vad_16k_op15.onnx locally to enable neural speech/silence segmentation.",
            style = MaterialTheme.typography.bodySmall,
            color = NovaDubTheme.colors.textSecondary
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StudioPrimaryButton(
                text = if (sileroVadInstalled) "Replace .onnx" else "Import .onnx",
                icon = Icons.Rounded.FileUpload,
                onClick = { sileroPicker.launch(arrayOf("application/octet-stream", "*/*")) }
            )
            if (sileroVadInstalled) {
                StudioSecondaryButton(
                    text = "Delete",
                    icon = Icons.Rounded.DeleteOutline,
                    onClick = onDeleteSileroOnnx
                )
            }
        }
    }

    StudioCard {
        SectionHeader(title = "Translation Routing Mode")
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TranslationRoutingMode.entries.forEach { mode ->
                FilterChip(
                    selected = routingMode == mode,
                    onClick = { onSelectRoutingMode(mode) },
                    label = { Text(mode.displayName) }
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(routingMode.description, style = MaterialTheme.typography.bodySmall, color = NovaDubTheme.colors.textSecondary)

        recommendation?.let { rec ->
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                "Active route: ${rec.selectedProvider.displayName} — ${rec.reason}",
                style = MaterialTheme.typography.labelSmall,
                color = NovaDubTheme.colors.accentCyan
            )
        }

        if (routingMode == TranslationRoutingMode.MANUAL) {
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TranslationProviderId.entries.forEach { pid ->
                    FilterChip(
                        selected = manualProvider == pid,
                        onClick = { onSelectManualProvider(pid) },
                        label = { Text(pid.displayName.substringBefore(" (")) }
                    )
                }
            }
        }
    }

    StudioCard {
        SectionHeader(title = "Optional BYO-Key Translation Providers")
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            "API keys are encrypted in Android Keystore (AES-256-GCM). No keys are hardcoded, and offline IndicTrans2 remains default.",
            style = MaterialTheme.typography.bodySmall,
            color = NovaDubTheme.colors.textSecondary
        )
        Spacer(modifier = Modifier.height(8.dp))
        TranslationProviderId.entries.forEach { pid ->
            val cfg = providerConfigs[pid] ?: ProviderConfig(pid)
            val health = healthResults[pid]
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(pid.displayName, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "${pid.licenseNote}${if (cfg.hasApiKeyStored) " · Key saved" else ""}",
                            style = MaterialTheme.typography.labelSmall,
                            color = NovaDubTheme.colors.textMuted
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StudioSecondaryButton(
                            text = "Test",
                            icon = Icons.Rounded.NetworkCheck,
                            onClick = { onTestProvider(pid) }
                        )
                        if (!pid.isOffline) {
                            StudioSecondaryButton(
                                text = "Configure",
                                icon = Icons.Rounded.Key,
                                onClick = { editingProvider = pid }
                            )
                        }
                    }
                }
                health?.let { h ->
                    Text(
                        "${if (h.isAvailable) "OK" else "Unavailable"} (${h.latencyMs} ms): ${h.message}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (h.isAvailable) NovaDubTheme.colors.statusGreen else NovaDubTheme.colors.accentAmber
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }

    StudioCard {
        SectionHeader(title = "Verified Phase 4 Catalog (Metadata Only — Deferred)")
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            "TTS synthesis (Piper/Indic-Tiny-TTS), Demucs source separation, FFmpeg muxing, and speaker diarization are NOT started yet (Phase 4 boundary preserved).",
            style = MaterialTheme.typography.bodySmall,
            color = NovaDubTheme.colors.textSecondary
        )
        Spacer(modifier = Modifier.height(6.dp))
        MultiEngineCatalog.PHASE_4_FUTURE_CATALOG.forEach { item ->
            Text(
                "• ${item.name} (${item.category}) — ${item.sizeLabel} · ${item.license}",
                style = MaterialTheme.typography.labelSmall,
                color = NovaDubTheme.colors.textMuted
            )
        }
    }

    editingProvider?.let { pid ->
        val existing = providerConfigs[pid] ?: ProviderConfig(pid)
        ProviderConfigDialog(
            config = existing,
            onSave = { updated, newKey ->
                onSaveProviderConfig(updated, newKey)
                editingProvider = null
            },
            onClearKey = {
                onClearProviderKey(pid)
                editingProvider = null
            },
            onDismiss = { editingProvider = null }
        )
    }
}

@Composable
private fun ProviderConfigDialog(
    config: ProviderConfig,
    onSave: (ProviderConfig, String?) -> Unit,
    onClearKey: () -> Unit,
    onDismiss: () -> Unit
) {
    var enabled by remember { mutableStateOf(config.enabled) }
    var consent by remember { mutableStateOf(config.consentGranted) }
    var allowLocal by remember { mutableStateOf(config.allowLocalSelfHosted) }
    var endpoint by remember { mutableStateOf(config.endpoint) }
    var modelName by remember { mutableStateOf(config.modelName) }
    var region by remember { mutableStateOf(config.region) }
    var apiKey by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = NovaDubTheme.colors.surfaceCard,
        title = { Text("Configure ${config.providerId.displayName}") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Enable Provider")
                    Switch(checked = enabled, onCheckedChange = { enabled = it })
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Consent to send dialogue text")
                    Switch(checked = consent, onCheckedChange = { consent = it })
                }
                if (config.providerId.supportsContextualPrompt) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Allow self-hosted local URL")
                        Switch(checked = allowLocal, onCheckedChange = { allowLocal = it })
                    }
                }
                OutlinedTextField(
                    value = endpoint,
                    onValueChange = { endpoint = it },
                    label = { Text("Official API Endpoint") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = modelName,
                    onValueChange = { modelName = it },
                    label = { Text("Model Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (config.providerId == TranslationProviderId.MICROSOFT_TRANSLATOR) {
                    OutlinedTextField(
                        value = region,
                        onValueChange = { region = it },
                        label = { Text("Azure Region (e.g. centralindia)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text(if (config.hasApiKeyStored) "Replace API Key (stored encrypted)" else "BYO API Key (AES-GCM Keystore)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(
                        config.copy(
                            enabled = enabled,
                            consentGranted = consent,
                            allowLocalSelfHosted = allowLocal,
                            endpoint = endpoint.trim(),
                            modelName = modelName.trim(),
                            region = region.trim()
                        ),
                        apiKey.takeIf { it.isNotBlank() }
                    )
                }
            ) {
                Text("Save", color = NovaDubTheme.colors.accentCyan)
            }
        },
        dismissButton = {
            Row {
                if (config.hasApiKeyStored) {
                    TextButton(onClick = onClearKey) {
                        Text("Clear Key", color = NovaDubTheme.colors.statusRose)
                    }
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )
}

/**
 * Side-by-side multi-engine translation comparison dialog (Module 6).
 * Displays ONLY configured/available providers and structural quality checks (no LLM self-confidence).
 */
@Composable
fun TranslationComparisonDialog(
    segment: TranscriptSegment,
    entries: List<TranslationComparisonEntry>,
    isRunning: Boolean,
    onApproveTranslation: (String) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = NovaDubTheme.colors.surfaceCard,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Compare Translations")
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Source (${segment.speakerLabel}):", style = MaterialTheme.typography.labelSmall, color = NovaDubTheme.colors.textMuted)
                Text(segment.sourceText, style = MaterialTheme.typography.bodyMedium, color = NovaDubTheme.colors.textPrimary)

                if (isRunning) {
                    Text("Running configured translation providers…", style = MaterialTheme.typography.bodySmall, color = NovaDubTheme.colors.accentCyan)
                } else if (entries.isEmpty()) {
                    Text(
                        "No configured providers returned a comparison. Ensure IndicTrans2 is downloaded or configure an optional BYO-key provider in Settings.",
                        style = MaterialTheme.typography.bodySmall,
                        color = NovaDubTheme.colors.accentAmber
                    )
                } else {
                    entries.forEach { entry ->
                        StudioCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(entry.providerId.displayName, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                                Text("${entry.latencyMs} ms", style = MaterialTheme.typography.labelSmall, color = NovaDubTheme.colors.textMuted)
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            if (entry.succeeded) {
                                Text(entry.contextRefinedTranslation, style = MaterialTheme.typography.bodyMedium, color = NovaDubTheme.colors.accentAmber)
                                entry.structuralQuality?.let { q ->
                                    Text(
                                        "Structural check: ${q.level.label} (${q.scorePercent}%) · ${q.disclaimer}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = NovaDubTheme.colors.textMuted
                                    )
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                    TextButton(onClick = { onApproveTranslation(entry.contextRefinedTranslation) }) {
                                        Text("Approve & Save", color = NovaDubTheme.colors.statusGreen)
                                    }
                                }
                            } else {
                                Text(entry.statusMessage, style = MaterialTheme.typography.bodySmall, color = NovaDubTheme.colors.statusRose)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

/**
 * Opt-in card placed below the Whisper.cpp controls in TranscriptEditorScreen.
 * Triggers the separate `"CompareWithVosk"` WorkManager job without ever altering
 * Whisper.cpp transcripts or running automatically during normal movie dubbing.
 */
@Composable
fun VoskComparisonCard(
    uiState: VoskComparisonUiState,
    downloadedVoskIds: Set<String>,
    hasProject: Boolean,
    hasWavReady: Boolean,
    onSelectModel: (String) -> Unit,
    onStartCompare: () -> Unit,
    onCancelCompare: () -> Unit,
    onViewComparison: (VoskComparisonRecord?) -> Unit,
    onDeleteRecord: (String) -> Unit
) {
    val selectedSpec = VoskOfflineAsrAdapter.VOSK_CATALOG.firstOrNull { it.id == uiState.selectedModelId }
        ?: VoskOfflineAsrAdapter.VOSK_CATALOG.first()
    val modelDownloaded = selectedSpec.id in downloadedVoskIds
    val latest = uiState.latestRecord

    StudioCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            SectionHeader(title = "Compare with Vosk (Optional Secondary ASR)", modifier = Modifier.weight(1f))
            PillBadge(
                label = when {
                    uiState.isRunning -> "Running"
                    latest?.status == VoskComparisonStatus.SUCCEEDED -> "Saved (${latest.voskProcessingTimeMs} ms)"
                    latest?.status == VoskComparisonStatus.FAILED -> "Last Failed"
                    latest?.status == VoskComparisonStatus.CANCELLED -> "Cancelled"
                    else -> "Non-destructive"
                },
                background = when {
                    uiState.isRunning -> NovaDubTheme.colors.accentCyanDim
                    latest?.status == VoskComparisonStatus.SUCCEEDED -> NovaDubTheme.colors.statusGreenDim
                    latest?.status == VoskComparisonStatus.FAILED -> NovaDubTheme.colors.statusRoseDim
                    else -> NovaDubTheme.colors.surfaceElevated
                },
                foreground = when {
                    uiState.isRunning -> NovaDubTheme.colors.accentCyan
                    latest?.status == VoskComparisonStatus.SUCCEEDED -> NovaDubTheme.colors.statusGreen
                    latest?.status == VoskComparisonStatus.FAILED -> NovaDubTheme.colors.statusRose
                    else -> NovaDubTheme.colors.textSecondary
                }
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            "Runs a separate offline WorkManager job (CompareWithVosk) over the same 16 kHz mono WAV. Never modifies or replaces Whisper.cpp transcripts, and never runs automatically.",
            style = MaterialTheme.typography.bodySmall,
            color = NovaDubTheme.colors.textSecondary
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            VoskOfflineAsrAdapter.VOSK_CATALOG.forEach { spec ->
                val isDownloaded = spec.id in downloadedVoskIds
                FilterChip(
                    selected = uiState.selectedModelId == spec.id,
                    onClick = { onSelectModel(spec.id) },
                    label = {
                        Text(
                            if (isDownloaded) "${spec.languageCode} ✓" else "${spec.languageCode} (not dl)"
                        )
                    }
                )
            }
        }
        if (uiState.isRunning) {
            Spacer(modifier = Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { uiState.progress.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
                color = NovaDubTheme.colors.accentCyan,
                trackColor = NovaDubTheme.colors.surfaceElevated
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                uiState.message.ifBlank { "Running offline Vosk comparison…" },
                style = MaterialTheme.typography.labelSmall,
                color = NovaDubTheme.colors.accentCyan
            )
        } else if (uiState.errorMessage != null) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                uiState.errorMessage,
                style = MaterialTheme.typography.bodySmall,
                color = NovaDubTheme.colors.statusRose
            )
        } else if (latest != null) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                "Last run: ${latest.status.name} · Whisper ${latest.whisperLanguageCode} (${latest.whisperSegmentCount} seg) vs Vosk ${latest.voskLanguageCode} (${latest.voskSegmentCount} seg, ${latest.voskProcessingTimeMs} ms)",
                style = MaterialTheme.typography.labelSmall,
                color = NovaDubTheme.colors.textMuted
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (uiState.isRunning) {
                StudioSecondaryButton(
                    text = "Cancel Compare",
                    icon = Icons.Rounded.Close,
                    onClick = onCancelCompare
                )
            } else {
                StudioPrimaryButton(
                    text = if (latest != null) "Run Again (CompareWithVosk)" else "Compare with Vosk",
                    icon = Icons.Rounded.CompareArrows,
                    enabled = hasProject && hasWavReady && modelDownloaded,
                    onClick = onStartCompare
                )
            }
            if (latest != null) {
                StudioSecondaryButton(
                    text = "Side-by-Side (${uiState.history.size})",
                    icon = Icons.Rounded.Visibility,
                    onClick = { onViewComparison(latest) }
                )
                StudioSecondaryButton(
                    text = "Delete Run",
                    icon = Icons.Rounded.DeleteOutline,
                    onClick = { onDeleteRecord(latest.id) }
                )
            }
        }
        if (!modelDownloaded) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                "Download '${selectedSpec.displayName}' in Settings → Vosk Offline Models before running comparison.",
                style = MaterialTheme.typography.labelSmall,
                color = NovaDubTheme.colors.accentAmber
            )
        }
    }
}

/**
 * Side-by-side comparison dialog showing preserved Whisper.cpp output alongside
 * the secondary offline Vosk output, with processing times, language codes, and history switcher.
 */
@Composable
fun VoskComparisonDialog(
    record: VoskComparisonRecord,
    history: List<VoskComparisonRecord>,
    isWideLayout: Boolean,
    onSelectRecord: (VoskComparisonRecord) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier
            .fillMaxWidth(if (isWideLayout) 0.92f else 0.96f)
            .widthIn(max = 980.dp),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        containerColor = NovaDubTheme.colors.surfaceCard,
        title = { Text("Whisper.cpp vs Vosk (Read-Only)") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 500.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "Whisper.cpp remains the default production transcript and was NOT modified.",
                    style = MaterialTheme.typography.labelSmall,
                    color = NovaDubTheme.colors.statusGreen
                )

                if (history.size > 1) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        history.take(5).forEachIndexed { idx, item ->
                            FilterChip(
                                selected = item.id == record.id,
                                onClick = { onSelectRecord(item) },
                                label = { Text("Run ${idx + 1} (${item.voskLanguageCode} · ${item.status.name})") }
                            )
                        }
                    }
                }

                Text(
                    "Status: ${record.status.name} · Vosk model: ${record.voskModelId}",
                    style = MaterialTheme.typography.labelSmall,
                    color = NovaDubTheme.colors.textMuted
                )

                if (!record.errorMessage.isNullOrBlank()) {
                    Text(
                        record.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = NovaDubTheme.colors.statusRose
                    )
                }

                val whisperColumn: @Composable (Modifier) -> Unit = { mod ->
                    StudioCard(modifier = mod) {
                        Text(
                            "Whisper.cpp (Original)",
                            style = MaterialTheme.typography.labelMedium,
                            color = NovaDubTheme.colors.accentCyan
                        )
                        Text(
                            "Lang: ${record.whisperLanguageCode} · ${record.whisperSegmentCount} seg · Time: ${record.whisperProcessingTimeMs?.let { "$it ms" } ?: "Not recorded"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = NovaDubTheme.colors.textMuted
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        if (record.whisperSegments.isEmpty()) {
                            Text("(No Whisper segments recorded)", style = MaterialTheme.typography.bodySmall, color = NovaDubTheme.colors.textMuted)
                        } else {
                            record.whisperSegments.forEach { seg ->
                                Text(
                                    "[${formatTimestamp(seg.startMs)}–${formatTimestamp(seg.endMs)}] ${seg.sourceText}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = NovaDubTheme.colors.textPrimary
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                            }
                        }
                    }
                }

                val voskColumn: @Composable (Modifier) -> Unit = { mod ->
                    StudioCard(modifier = mod) {
                        Text(
                            "Vosk Offline (Secondary)",
                            style = MaterialTheme.typography.labelMedium,
                            color = NovaDubTheme.colors.accentAmber
                        )
                        Text(
                            "Lang: ${record.voskLanguageCode} · ${record.voskSegmentCount} seg · Time: ${record.voskProcessingTimeMs} ms",
                            style = MaterialTheme.typography.labelSmall,
                            color = NovaDubTheme.colors.textMuted
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        if (record.voskSegments.isEmpty()) {
                            Text(
                                if (record.status == VoskComparisonStatus.SUCCEEDED) "(No speech recognized)" else "(No output — ${record.status.name.lowercase()})",
                                style = MaterialTheme.typography.bodySmall,
                                color = NovaDubTheme.colors.textMuted
                            )
                        } else {
                            record.voskSegments.forEach { seg ->
                                Text(
                                    "[${formatTimestamp(seg.startMs)}–${formatTimestamp(seg.endMs)}] ${seg.sourceText}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = NovaDubTheme.colors.textPrimary
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                            }
                        }
                    }
                }

                if (isWideLayout) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        whisperColumn(Modifier.weight(1f))
                        voskColumn(Modifier.weight(1f))
                    }
                } else {
                    whisperColumn(Modifier.fillMaxWidth())
                    voskColumn(Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

