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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VideoFile
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.novadub.core.designsystem.components.ActiveProjectStrip
import com.novadub.core.designsystem.components.NoticeBanner
import com.novadub.core.designsystem.components.SectionHeader
import com.novadub.core.designsystem.components.StudioCard
import com.novadub.core.designsystem.components.StudioPrimaryButton
import com.novadub.core.designsystem.components.StudioScreenHeader
import com.novadub.core.designsystem.components.StudioSecondaryButton
import com.novadub.core.designsystem.theme.NovaDubTheme
import com.novadub.core.model.DubProject
import com.novadub.core.model.ProjectStatus

@Composable
fun VideoImportScreen(
    activeProject: DubProject?,
    isWideLayout: Boolean,
    onImportUri: (android.net.Uri) -> Unit,
    onVerifyHealth: () -> Unit,
    onOpenPreview: () -> Unit,
    onOpenDashboard: () -> Unit
) {
    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            onImportUri(uri)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = if (isWideLayout) 28.dp else 16.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            StudioScreenHeader(
                title = "Video Import & Selection",
                subtitle = "Import English movies or short videos using Android Storage Access Framework (read-only)."
            )
        }

        item {
            ActiveProjectStrip(
                project = activeProject,
                onSelectOrCreate = onOpenDashboard
            )
        }

        item {
            NoticeBanner(
                title = "Source Files Are Always Preserved",
                message = "NOVA DUB requests persistable read-only access via SAF and never moves, renames, overwrites, or deletes your original video files. No READ_EXTERNAL_STORAGE permission is required.",
                accent = NovaDubTheme.colors.statusGreen,
                background = NovaDubTheme.colors.statusGreenDim.copy(alpha = 0.55f),
                icon = Icons.Rounded.Shield
            )
        }

        if (activeProject?.status == ProjectStatus.NEEDS_RECOVERY) {
            item {
                NoticeBanner(
                    title = "Recovery Needed — Source File Unavailable",
                    message = activeProject.lastErrorMessage ?: "Permission expired or file moved. Select the file again to relink without losing project metadata.",
                    icon = Icons.Rounded.WarningAmber,
                    actionLabel = "Relink",
                    onAction = { launcher.launch(arrayOf("video/*")) }
                )
            }
        }

        item {
            StudioCard {
                SectionHeader(title = "Storage Access Framework Picker")
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = if (activeProject == null) {
                        "No active project selected. Importing a video will automatically create a new project named after the file."
                    } else {
                        "Selected video metadata will be attached to \"${activeProject.title}\"."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = NovaDubTheme.colors.textSecondary
                )
                Spacer(modifier = Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    StudioPrimaryButton(
                        text = if (activeProject?.hasSourceVideo == true) "Replace / Relink Video" else "Choose Video File",
                        icon = Icons.Rounded.FolderOpen,
                        onClick = { launcher.launch(arrayOf("video/*")) }
                    )
                    if (activeProject?.hasSourceVideo == true) {
                        StudioSecondaryButton(
                            text = "Verify Access",
                            icon = Icons.Rounded.Refresh,
                            onClick = onVerifyHealth
                        )
                    }
                }
            }
        }

        activeProject?.videoAsset?.let { asset ->
            item {
                StudioCard {
                    SectionHeader(title = "Imported Media Metadata")
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = if (asset.isReadable) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
                            contentDescription = null,
                            tint = if (asset.isReadable) NovaDubTheme.colors.statusGreen else NovaDubTheme.colors.accentAmber
                        )
                        Text(
                            text = asset.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            color = NovaDubTheme.colors.textPrimary
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    MetadataRow("Resolution", asset.resolutionLabel)
                    MetadataRow("Duration", asset.formattedDuration)
                    MetadataRow("File Size", asset.formattedSize)
                    MetadataRow("MIME Type", asset.mimeType)
                    MetadataRow("Frame Rate", asset.frameRate?.let { "%.2f fps".format(it) } ?: "Not reported by container")
                    MetadataRow("Access Status", if (asset.isReadable) "Readable (SAF Read-Only)" else "Needs Relink")
                    MetadataRow("Content URI", asset.uriString)
                    Spacer(modifier = Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StudioPrimaryButton(
                            text = "Open in Media3 Preview",
                            icon = Icons.Rounded.PlayCircle,
                            enabled = asset.isReadable,
                            onClick = onOpenPreview
                        )
                    }
                }
            }
        } ?: item {
            StudioCard {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VideoFile,
                        contentDescription = null,
                        tint = NovaDubTheme.colors.textMuted
                    )
                    Text(
                        text = "Supported containers depend on your tablet's Media3 decoders (MP4, MKV, WebM, MOV recommended).",
                        style = MaterialTheme.typography.bodySmall,
                        color = NovaDubTheme.colors.textSecondary
                    )
                }
            }
        }
    }
}

@Composable
fun MetadataRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(28.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = NovaDubTheme.colors.textMuted
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall,
            color = NovaDubTheme.colors.textPrimary,
            maxLines = 1
        )
    }
}
