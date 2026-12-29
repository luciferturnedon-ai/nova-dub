package com.novadub.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.novadub.app.state.AccentDetectionUiState
import com.novadub.core.designsystem.components.PillBadge
import com.novadub.core.designsystem.components.SectionHeader
import com.novadub.core.designsystem.components.StudioCard
import com.novadub.core.designsystem.components.StudioPrimaryButton
import com.novadub.core.designsystem.components.StudioSecondaryButton
import com.novadub.core.designsystem.theme.NovaDubTheme
import com.novadub.core.model.AccentCategory
import com.novadub.core.model.AccentDetectionConfig
import com.novadub.core.model.AccentDetectionStatus
import com.novadub.core.model.AccentModelStatus
import com.novadub.core.model.formatByteSize

/**
 * Displays Phase 3D automatic English accent detection status, confidence percentage,
 * per-accent score bars, top-2 confirmation buttons, and manual override/threshold controls.
 */
@Composable
fun AccentDetectionStatusCard(
    uiState: AccentDetectionUiState,
    autoEnabled: Boolean,
    hasWavReady: Boolean,
    onDetectNow: () -> Unit,
    onCancelDetection: () -> Unit,
    onConfirmAccent: (AccentCategory) -> Unit,
    onKeepAutoDetect: () -> Unit,
    onOpenThresholds: () -> Unit
) {
    val result = uiState.result
    val (badgeBg, badgeFg) = when (result?.status) {
        AccentDetectionStatus.AUTO_SELECTED ->
            NovaDubTheme.colors.statusGreenDim to NovaDubTheme.colors.statusGreen
        AccentDetectionStatus.CONFIRMATION_REQUIRED, AccentDetectionStatus.MIXED_ACCENT_DETECTED ->
            NovaDubTheme.colors.accentAmberDim to NovaDubTheme.colors.accentAmber
        AccentDetectionStatus.MANUAL_OVERRIDE ->
            NovaDubTheme.colors.accentCyanDim to NovaDubTheme.colors.accentCyan
        AccentDetectionStatus.ERROR, AccentDetectionStatus.AUDIO_REJECTED ->
            NovaDubTheme.colors.statusRoseDim to NovaDubTheme.colors.statusRose
        else -> NovaDubTheme.colors.surfaceElevated to NovaDubTheme.colors.textSecondary
    }

    StudioCard(borderColor = if (result?.status == AccentDetectionStatus.CONFIRMATION_REQUIRED || result?.status == AccentDetectionStatus.MIXED_ACCENT_DETECTED) NovaDubTheme.colors.accentAmber else NovaDubTheme.colors.borderSubtle) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            SectionHeader(title = "Automatic English Accent Detection (Phase 3D)", modifier = Modifier.weight(1f))
            PillBadge(
                label = if (uiState.isDetecting) "Analyzing" else (result?.confidenceTier?.label ?: if (autoEnabled) "Ready" else "Manual"),
                background = badgeBg,
                foreground = badgeFg
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        if (uiState.isDetecting) {
            LinearProgressIndicator(
                progress = { uiState.progress.coerceIn(0f, 1f) },
                color = NovaDubTheme.colors.accentCyan,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(uiState.message, style = MaterialTheme.typography.bodySmall, color = NovaDubTheme.colors.accentCyan)
        } else if (result != null) {
            val detectedLabel = result.detectedAccent?.displayName ?: "General English / Auto Detect"
            Text(
                text = "Detected accent: $detectedLabel",
                style = MaterialTheme.typography.bodyMedium,
                color = NovaDubTheme.colors.textPrimary
            )
            if (result.categoryScores.isNotEmpty() || result.confidence > 0f) {
                Text(
                    text = "Confidence: ${result.confidencePercent}%${if (result.isCachedResult) " (cached)" else ""}",
                    style = MaterialTheme.typography.bodySmall,
                    color = NovaDubTheme.colors.accentCyan
                )
            }
            Text(
                text = "Status: ${result.status.label}",
                style = MaterialTheme.typography.bodySmall,
                color = badgeFg
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = result.reason,
                style = MaterialTheme.typography.bodySmall,
                color = NovaDubTheme.colors.textSecondary
            )

            result.audioQuality?.let { q ->
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Audio quality: ${(q.speechFrameRatio * 100).toInt()}% speech frames · SNR ${"%.1f".format(q.estimatedSnrDb)} dB · ${if (q.isSpeechSuitable) "suitable for classification" else "rejected"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = NovaDubTheme.colors.textMuted
                )
            }

            if (result.categoryScores.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                result.categoryScores.entries.sortedByDescending { it.value }.forEach { (cat, score) ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = cat.shortLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = NovaDubTheme.colors.textSecondary
                        )
                        LinearProgressIndicator(
                            progress = { score.coerceIn(0f, 1f) },
                            color = if (cat == result.detectedAccent) NovaDubTheme.colors.accentCyan else NovaDubTheme.colors.textMuted,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "${(score * 100f).toInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = NovaDubTheme.colors.textSecondary
                        )
                    }
                }
                if (result.outOfSetProbability > 0.01f) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Other / Out-of-set accents: ${(result.outOfSetProbability * 100f).toInt()}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = NovaDubTheme.colors.textMuted
                    )
                }
            }

            if ((result.status == AccentDetectionStatus.CONFIRMATION_REQUIRED || result.status == AccentDetectionStatus.MIXED_ACCENT_DETECTED) &&
                result.topTwoCandidates.size >= 2
            ) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    result.topTwoCandidates.take(2).forEach { (cat, score) ->
                        StudioPrimaryButton(
                            text = "${cat.shortLabel} (${(score * 100).toInt()}%)",
                            onClick = { onConfirmAccent(cat) }
                        )
                    }
                    StudioSecondaryButton(
                        text = "Auto Detect",
                        onClick = onKeepAutoDetect
                    )
                }
            }
        } else {
            Text(
                text = "Analyzes extracted 16 kHz PCM speech independently of Whisper before selecting regional transcription hints. Manual override chips above always take priority.",
                style = MaterialTheme.typography.bodySmall,
                color = NovaDubTheme.colors.textSecondary
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (uiState.isDetecting) {
                StudioSecondaryButton(
                    text = "Cancel Detection",
                    icon = Icons.Rounded.Close,
                    onClick = onCancelDetection
                )
            } else {
                StudioPrimaryButton(
                    text = if (result != null) "Re-Detect Accent" else "Detect Accent",
                    icon = Icons.Rounded.AutoAwesome,
                    enabled = hasWavReady,
                    onClick = onDetectNow
                )
            }
            StudioSecondaryButton(
                text = "Thresholds",
                icon = Icons.Rounded.Tune,
                onClick = onOpenThresholds
            )
        }
    }
}

@Composable
fun AccentThresholdDialog(
    current: AccentDetectionConfig,
    onSave: (AccentDetectionConfig) -> Unit,
    onDismiss: () -> Unit
) {
    var high by remember { mutableFloatStateOf(current.highConfidenceThreshold) }
    var medium by remember { mutableFloatStateOf(current.mediumConfidenceThreshold) }
    var margin by remember { mutableFloatStateOf(current.minMarginForAutoSelect) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = NovaDubTheme.colors.surfaceCard,
        title = { Text("Accent Detection Thresholds") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Auto-select requires confidence ≥ High and margin ≥ Min Margin. Scores between Medium and High prompt for top-2 confirmation; lower scores fall back to General English / Auto Detect.",
                    style = MaterialTheme.typography.bodySmall,
                    color = NovaDubTheme.colors.textSecondary
                )
                Text("High confidence (auto-select): ${(high * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
                Slider(value = high, onValueChange = { high = it }, valueRange = 0.55f..0.95f)

                Text("Medium confidence (top-2 confirm): ${(medium * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
                Slider(value = medium, onValueChange = { medium = it }, valueRange = 0.25f..0.80f)

                Text("Minimum margin over 2nd accent: ${(margin * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
                Slider(value = margin, onValueChange = { margin = it }, valueRange = 0.05f..0.40f)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(
                        current.copy(
                            highConfidenceThreshold = high,
                            mediumConfidenceThreshold = medium,
                            minMarginForAutoSelect = margin
                        ).sanitized()
                    )
                    onDismiss()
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

@Composable
fun AccentModelCard(
    status: AccentModelStatus,
    onImportLocalOnnx: (String) -> Unit,
    onSelect: (String) -> Unit,
    onDelete: (String) -> Unit
) {
    val spec = status.spec
    StudioCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(spec.name, style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PillBadge(
                        label = spec.license,
                        background = NovaDubTheme.colors.accentCyanDim,
                        foreground = NovaDubTheme.colors.accentCyan
                    )
                    PillBadge(
                        label = "${spec.labelCount} classes",
                        background = NovaDubTheme.colors.surfaceElevated,
                        foreground = NovaDubTheme.colors.textSecondary
                    )
                    if (spec.isRecommended) {
                        PillBadge(
                            label = "Recommended",
                            background = NovaDubTheme.colors.statusGreenDim,
                            foreground = NovaDubTheme.colors.statusGreen
                        )
                    }
                }
            }
            PillBadge(
                label = if (status.isOnnxImported) "Imported" else "Not Imported",
                background = if (status.isOnnxImported) NovaDubTheme.colors.statusGreenDim else NovaDubTheme.colors.surfaceElevated,
                foreground = if (status.isOnnxImported) NovaDubTheme.colors.statusGreen else NovaDubTheme.colors.textSecondary
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(spec.architecture, style = MaterialTheme.typography.bodySmall, color = NovaDubTheme.colors.textPrimary)
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            "Upstream checkpoint: ${formatByteSize(spec.upstreamCheckpointBytes)} · ${spec.publishedNote}",
            style = MaterialTheme.typography.bodySmall,
            color = NovaDubTheme.colors.textSecondary
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            spec.limitationNote,
            style = MaterialTheme.typography.bodySmall,
            color = NovaDubTheme.colors.accentAmber
        )
        status.sha256Hex?.let { sha ->
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                "Installed ONNX: ${formatByteSize(status.actualSizeBytes)} · SHA-256: ${sha.take(16)}…",
                style = MaterialTheme.typography.labelSmall,
                color = NovaDubTheme.colors.textMuted
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
        ) {
            if (status.isOnnxImported) {
                if (!status.isSelected) {
                    StudioSecondaryButton(
                        text = "Select",
                        onClick = { onSelect(spec.id) }
                    )
                }
                StudioSecondaryButton(
                    text = "Delete ONNX",
                    icon = Icons.Rounded.DeleteOutline,
                    onClick = { onDelete(spec.id) }
                )
            } else {
                StudioPrimaryButton(
                    text = "Import Local .onnx",
                    icon = Icons.Rounded.FileUpload,
                    onClick = { onImportLocalOnnx(spec.id) }
                )
            }
        }
    }
}
