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
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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
import com.novadub.core.designsystem.components.StudioScreenHeader
import com.novadub.core.designsystem.components.StudioSecondaryButton
import com.novadub.core.designsystem.theme.NovaDubTheme
import com.novadub.core.model.formatByteSize

@Composable
fun ModelManagerScreen(
    isWideLayout: Boolean,
    onNotifyPlanned: (String, String) -> Unit
) {
    val context = LocalContext.current
    val models = remember { PipelineRegistry.plannedModelCatalog() }

    val deviceStats = remember {
        val statFs = StatFs(Environment.getDataDirectory().path)
        val freeBytes = statFs.availableBytes
        val totalBytes = statFs.totalBytes
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)
        val abis = Build.SUPPORTED_ABIS.joinToString(", ")
        Triple(freeBytes, totalBytes, memInfo.totalMem to abis)
    }

    val freeStorage = formatByteSize(deviceStats.first)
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
                subtitle = "Open-source on-device AI engine catalog, tablet hardware diagnostics, and Phase 2 readiness."
            )
        }

        item {
            NoticeBanner(
                title = "No Model Downloads in Phase 1",
                message = "Per your Phase 1 plan, unverified AI models are NOT bundled or downloaded yet. All model slots are abstracted behind clean interfaces inside :core:ai for independent Phase 2 integration."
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
                    footnote = "8 GB+ ideal for 1B models",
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
            SectionHeader(title = "Planned Open-Source Models (${models.size})")
        }

        items(models, key = { it.id }) { model ->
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
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = model.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = NovaDubTheme.colors.textSecondary
                )
                Spacer(modifier = Modifier.height(8.dp))
                MetadataRow("Provider", model.provider)
                MetadataRow("Estimated Size", model.estimatedSizeLabel)
                MetadataRow("Recommended RAM", "${model.recommendedRamGb} GB+")
                MetadataRow("Runtime Note", model.quantizationNote)
                MetadataRow("Integrity Check", model.checksumPlaceholder)
                Spacer(modifier = Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    StudioSecondaryButton(
                        text = "Integration Plan",
                        onClick = {
                            onNotifyPlanned(
                                model.name,
                                "Download & SHA-256 verification activate only after Phase 1 approval and checkpoint license verification."
                            )
                        }
                    )
                }
            }
        }
    }
}
