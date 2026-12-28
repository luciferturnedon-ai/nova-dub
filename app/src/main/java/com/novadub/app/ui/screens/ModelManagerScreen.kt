package com.novadub.app.ui.screens

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.StatFs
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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.novadub.core.ai.registry.PipelineRegistry
import com.novadub.core.designsystem.components.AvailabilityPill
import com.novadub.core.designsystem.components.MetricTile
import com.novadub.core.designsystem.components.NoticeBanner
import com.novadub.core.designsystem.components.PillBadge
import com.novadub.core.designsystem.components.SectionHeader
import com.novadub.core.designsystem.components.StudioCard
import com.novadub.core.designsystem.components.StudioPrimaryButton
import com.novadub.core.designsystem.components.StudioScreenHeader
import com.novadub.core.designsystem.components.StudioSecondaryButton
import com.novadub.core.designsystem.theme.NovaDubTheme
import com.novadub.core.model.WhisperModelStatus
import com.novadub.core.model.formatByteSize

@Composable
fun ModelManagerScreen(
    whisperModels: List<WhisperModelStatus>,
    isWideLayout: Boolean,
    onDownloadModel: (String) -> Unit,
    onCancelDownload: () -> Unit,
    onSelectModel: (String) -> Unit,
    onVerifyModel: (String) -> Unit,
    onDeleteModel: (String) -> Unit,
    onNotifyPlanned: (String, String) -> Unit
) {
    val context = LocalContext.current
    val plannedModels = remember {
        PipelineRegistry.plannedModelCatalog().filterNot { it.id.startsWith("whisper-cpp") }
    }

    var downloadConfirmTarget by remember { mutableStateOf<WhisperModelStatus?>(null) }
    var deleteConfirmTarget by remember { mutableStateOf<WhisperModelStatus?>(null) }

    val deviceStats = remember(whisperModels) {
        val statFs = StatFs(Environment.getDataDirectory().path)
        val freeBytes = statFs.availableBytes
        val totalBytes = statFs.totalBytes
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)
        val abis = Build.SUPPORTED_ABIS.joinToString(", ")
        Triple(freeBytes, totalBytes, memInfo.totalMem to abis)
    }

    val freeBytes = deviceStats.first
    val freeStorage = formatByteSize(freeBytes)
    val totalRam = formatByteSize(deviceStats.third.first)
    val abis = deviceStats.third.second

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = if (isWideLayout) 28.dp else 16.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            StudioScreenHeader(
                title = "Model Manager",
                subtitle = "Download & verify offline English Whisper models in app-private storage (never bundled in the APK)."
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                MetricTile(
                    label = "FREE STORAGE",
                    value = freeStorage,
                    icon = Icons.Rounded.Storage,
                    accent = NovaDubTheme.colors.statusGreen,
                    footnote = "Total: ${formatByteSize(deviceStats.second)}",
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "DEVICE RAM",
                    value = totalRam,
                    icon = Icons.Rounded.Memory,
                    accent = NovaDubTheme.colors.accentCyan,
                    footnote = "tiny.en ≥ 2 GB · base.en ≥ 4 GB",
                    modifier = Modifier.weight(1f)
                )
                if (isWideLayout) {
                    MetricTile(
                        label = "CPU ABI",
                        value = Build.SUPPORTED_ABIS.firstOrNull() ?: "Unknown",
                        icon = Icons.Rounded.VerifiedUser,
                        accent = NovaDubTheme.colors.accentAmber,
                        footnote = abis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        item {
            NoticeBanner(
                title = "Explicit Approval · SHA-256 Verified · Offline Inference",
                message = "Models are downloaded ONLY after you tap Download and confirm. Every file is verified against its published SHA-256 checksum from huggingface.co/ggerganov/whisper.cpp (MIT License). Transcription runs 100% offline.",
                accent = NovaDubTheme.colors.statusGreen,
                background = NovaDubTheme.colors.statusGreenDim.copy(alpha = 0.45f),
                icon = Icons.Rounded.VerifiedUser
            )
        }

        item {
            SectionHeader(title = "Offline English Whisper Models (${whisperModels.size} Available)")
        }

        items(whisperModels, key = { it.spec.id }) { status ->
            val spec = status.spec
            val enoughSpace = freeBytes >= (spec.sizeBytes + 50L * 1024L * 1024L)
            StudioCard(
                borderColor = if (status.isSelected && status.isDownloaded) NovaDubTheme.colors.accentCyan else NovaDubTheme.colors.border
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(spec.displayName, style = MaterialTheme.typography.titleMedium)
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            PillBadge(
                                label = spec.formattedSize,
                                background = NovaDubTheme.colors.accentCyanDim,
                                foreground = NovaDubTheme.colors.accentCyan
                            )
                            PillBadge(
                                label = spec.license,
                                background = NovaDubTheme.colors.surfaceElevated,
                                foreground = NovaDubTheme.colors.textSecondary
                            )
                            if (status.isSelected && status.isDownloaded) {
                                PillBadge(
                                    label = "Active",
                                    background = NovaDubTheme.colors.statusGreenDim,
                                    foreground = NovaDubTheme.colors.statusGreen,
                                    icon = Icons.Rounded.CheckCircle
                                )
                            } else if (status.isDownloaded) {
                                PillBadge(
                                    label = if (status.isVerified) "SHA-256 Verified" else "Downloaded",
                                    background = NovaDubTheme.colors.statusGreenDim,
                                    foreground = NovaDubTheme.colors.statusGreen
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                Text(spec.description, style = MaterialTheme.typography.bodySmall, color = NovaDubTheme.colors.textSecondary)
                Spacer(modifier = Modifier.height(6.dp))
                MetadataRow("Filename", spec.filename)
                MetadataRow("Source", spec.sourceAttribution)
                MetadataRow("SHA-256", "${spec.sha256.take(20)}…")
                MetadataRow("Performance", spec.speedAccuracyNote)
                MetadataRow("Recommended RAM", "${spec.recommendedRamGb} GB+")

                if (status.isDownloading) {
                    Spacer(modifier = Modifier.height(10.dp))
                    LinearProgressIndicator(
                        progress = { status.downloadProgress.coerceIn(0f, 1f) },
                        color = NovaDubTheme.colors.accentCyan,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            text = "${formatByteSize(status.downloadedBytes)} / ${spec.formattedSize}",
                            style = MaterialTheme.typography.labelSmall,
                            color = NovaDubTheme.colors.accentCyan
                        )
                        Text(
                            text = "${(status.downloadProgress * 100).toInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = NovaDubTheme.colors.textSecondary
                        )
                    }
                }

                status.errorMessage?.let { err ->
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = NovaDubTheme.colors.statusRose
                    )
                }

                if (!status.isDownloaded && !enoughSpace) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Insufficient free storage for this model (requires ${spec.formattedSize} + 50 MB buffer).",
                        style = MaterialTheme.typography.bodySmall,
                        color = NovaDubTheme.colors.accentAmber
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                ) {
                    when {
                        status.isDownloading -> {
                            StudioSecondaryButton(
                                text = "Cancel Download",
                                icon = Icons.Rounded.Close,
                                onClick = onCancelDownload
                            )
                        }
                        status.isDownloaded -> {
                            StudioSecondaryButton(
                                text = "Verify SHA-256",
                                icon = Icons.Rounded.VerifiedUser,
                                onClick = { onVerifyModel(spec.id) }
                            )
                            if (!status.isSelected) {
                                StudioPrimaryButton(
                                    text = "Use Model",
                                    icon = Icons.Rounded.CheckCircle,
                                    onClick = { onSelectModel(spec.id) }
                                )
                            }
                            StudioSecondaryButton(
                                text = "Delete",
                                icon = Icons.Rounded.DeleteOutline,
                                onClick = { deleteConfirmTarget = status }
                            )
                        }
                        else -> {
                            StudioPrimaryButton(
                                text = "Download Whisper Model",
                                icon = Icons.Rounded.Download,
                                enabled = enoughSpace,
                                onClick = { downloadConfirmTarget = status }
                            )
                        }
                    }
                }
            }
        }

        item {
            Spacer(modifier = Modifier.height(6.dp))
            SectionHeader(title = "Planned Phase 3+ Open-Source Models (${plannedModels.size})")
        }

        items(plannedModels, key = { it.id }) { model ->
            StudioCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(model.name, style = MaterialTheme.typography.titleMedium)
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            PillBadge(
                                label = model.category,
                                background = NovaDubTheme.colors.accentCyanDim,
                                foreground = NovaDubTheme.colors.accentCyan
                            )
                            PillBadge(
                                label = model.license,
                                background = NovaDubTheme.colors.surfaceElevated,
                                foreground = NovaDubTheme.colors.textSecondary
                            )
                        }
                    }
                    AvailabilityPill(availability = model.availability)
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(model.description, style = MaterialTheme.typography.bodySmall, color = NovaDubTheme.colors.textSecondary)
                Spacer(modifier = Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    StudioSecondaryButton(
                        text = "Integration Plan",
                        onClick = {
                            onNotifyPlanned(
                                model.name,
                                "Scheduled for Phase 3+ after Phase 2 Whisper transcription approval."
                            )
                        }
                    )
                }
            }
        }
    }

    downloadConfirmTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { downloadConfirmTarget = null },
            containerColor = NovaDubTheme.colors.surfaceCard,
            title = { Text("Download ${target.spec.displayName}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "NOVA DUB will download this open-source English model into app-private storage and verify its SHA-256 checksum:",
                        style = MaterialTheme.typography.bodySmall,
                        color = NovaDubTheme.colors.textSecondary
                    )
                    Text("• File: ${target.spec.filename}", style = MaterialTheme.typography.labelSmall)
                    Text("• Size: ${target.spec.formattedSize}", style = MaterialTheme.typography.labelSmall)
                    Text("• License: ${target.spec.license}", style = MaterialTheme.typography.labelSmall)
                    Text("• Free storage: $freeStorage", style = MaterialTheme.typography.labelSmall)
                    Text("• SHA-256: ${target.spec.sha256.take(24)}…", style = MaterialTheme.typography.labelSmall)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val id = target.spec.id
                        downloadConfirmTarget = null
                        onDownloadModel(id)
                    }
                ) {
                    Text("Download & Verify", color = NovaDubTheme.colors.accentCyan)
                }
            },
            dismissButton = {
                TextButton(onClick = { downloadConfirmTarget = null }) { Text("Cancel") }
            }
        )
    }

    deleteConfirmTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteConfirmTarget = null },
            containerColor = NovaDubTheme.colors.surfaceCard,
            title = { Text("Delete ${target.spec.displayName}?") },
            text = {
                Text(
                    "Remove ${target.spec.filename} (${target.spec.formattedSize}) from app-private storage? Your projects and transcripts will NOT be deleted.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = NovaDubTheme.colors.textSecondary
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val id = target.spec.id
                        deleteConfirmTarget = null
                        onDeleteModel(id)
                    }
                ) {
                    Text("Delete", color = NovaDubTheme.colors.statusRose)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirmTarget = null }) { Text("Cancel") }
            }
        )
    }
}
