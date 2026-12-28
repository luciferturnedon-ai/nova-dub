package com.novadub.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VideoFile
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.novadub.core.designsystem.components.ConfirmDeleteDialog
import com.novadub.core.designsystem.components.EmptyStateCard
import com.novadub.core.designsystem.components.MetricTile
import com.novadub.core.designsystem.components.NoticeBanner
import com.novadub.core.designsystem.components.PillBadge
import com.novadub.core.designsystem.components.RenameProjectDialog
import com.novadub.core.designsystem.components.SectionHeader
import com.novadub.core.designsystem.components.StatusBadge
import com.novadub.core.designsystem.components.StudioCard
import com.novadub.core.designsystem.components.StudioPrimaryButton
import com.novadub.core.designsystem.components.StudioScreenHeader
import com.novadub.core.designsystem.components.StudioSecondaryButton
import com.novadub.core.designsystem.theme.NovaDubTheme
import com.novadub.core.model.ContentType
import com.novadub.core.model.DubProject
import com.novadub.core.model.ProjectStatus
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DashboardScreen(
    projects: List<DubProject>,
    activeProjectId: String?,
    showPhase1Banner: Boolean,
    isWideLayout: Boolean,
    onNewProject: () -> Unit,
    onImportVideo: () -> Unit,
    onOpenModelManager: () -> Unit,
    onOpenProject: (DubProject) -> Unit,
    onPreviewProject: (DubProject) -> Unit,
    onRenameProject: (String, String) -> Unit,
    onDuplicateProject: (String) -> Unit,
    onDeleteProject: (String) -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var filterType by remember { mutableStateOf<ContentType?>(null) }
    var renameTarget by remember { mutableStateOf<DubProject?>(null) }
    var deleteTarget by remember { mutableStateOf<DubProject?>(null) }

    val filtered = remember(projects, searchQuery, filterType) {
        projects.filter { project ->
            val matchesQuery = searchQuery.isBlank() ||
                project.title.contains(searchQuery, ignoreCase = true) ||
                project.videoAsset?.displayName?.contains(searchQuery, ignoreCase = true) == true
            val matchesType = filterType == null || project.contentType == filterType
            matchesQuery && matchesType
        }
    }

    val mediaReadyCount = projects.count { it.hasSourceVideo && it.status != ProjectStatus.NEEDS_RECOVERY }
    val recoveryCount = projects.count { it.status == ProjectStatus.NEEDS_RECOVERY }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = if (isWideLayout) 28.dp else 16.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            StudioScreenHeader(
                title = "NOVA DUB Studio",
                subtitle = "English → Telugu AI Video Dubbing · Local-First Open-Source Workspace",
                trailing = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (isWideLayout) {
                            StudioSecondaryButton(
                                text = "Import Video",
                                onClick = onImportVideo,
                                icon = Icons.Rounded.VideoFile
                            )
                        }
                        StudioPrimaryButton(
                            text = "New Project",
                            onClick = onNewProject,
                            icon = Icons.Rounded.Add
                        )
                    }
                }
            )
        }

        if (showPhase1Banner) {
            item {
                NoticeBanner(
                    title = "Phase 3B Active · Offline Whisper.cpp + IndicTrans2 Telugu",
                    message = "Extract 16 kHz PCM WAV audio, transcribe English offline with whisper.cpp, and translate English → Telugu (eng_Latn → tel_Telu) offline with IndicTrans2 200M INT8 ONNX Runtime + pure-Kotlin BPE tokenizer. Voice synthesis (TTS) and lip-sync remain deferred to Phase 4.",
                    actionLabel = "Models",
                    onAction = onOpenModelManager
                )
            }
        }

        item {
            if (isWideLayout) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    MetricTile(
                        label = "TOTAL PROJECTS",
                        value = projects.size.toString(),
                        icon = Icons.Rounded.FolderOpen,
                        footnote = "Persisted locally in Room",
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        label = "VIDEOS READY",
                        value = mediaReadyCount.toString(),
                        icon = Icons.Rounded.Movie,
                        accent = NovaDubTheme.colors.statusGreen,
                        footnote = "Readable SAF media links",
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        label = "NEEDS RECOVERY",
                        value = recoveryCount.toString(),
                        icon = Icons.Rounded.WarningAmber,
                        accent = if (recoveryCount > 0) NovaDubTheme.colors.accentAmber else NovaDubTheme.colors.textMuted,
                        footnote = if (recoveryCount > 0) "Relink source files" else "All links healthy",
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        label = "PRIVACY MODE",
                        value = "Local",
                        icon = Icons.Rounded.Shield,
                        accent = NovaDubTheme.colors.accentCyan,
                        footnote = "Zero forced uploads",
                        modifier = Modifier.weight(1f)
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MetricTile(
                            label = "PROJECTS",
                            value = projects.size.toString(),
                            icon = Icons.Rounded.FolderOpen,
                            modifier = Modifier.weight(1f)
                        )
                        MetricTile(
                            label = "VIDEOS READY",
                            value = mediaReadyCount.toString(),
                            icon = Icons.Rounded.Movie,
                            accent = NovaDubTheme.colors.statusGreen,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MetricTile(
                            label = "RECOVERY",
                            value = recoveryCount.toString(),
                            icon = Icons.Rounded.WarningAmber,
                            accent = NovaDubTheme.colors.accentAmber,
                            modifier = Modifier.weight(1f)
                        )
                        MetricTile(
                            label = "PRIVACY",
                            value = "Local",
                            icon = Icons.Rounded.Shield,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        item {
            SectionHeader(title = "Quick Actions")
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                StudioCard(
                    onClick = onNewProject,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(14.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        tint = NovaDubTheme.colors.accentCyan
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Create Project", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Movie or short video setup",
                        style = MaterialTheme.typography.bodySmall,
                        color = NovaDubTheme.colors.textMuted
                    )
                }
                StudioCard(
                    onClick = onImportVideo,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(14.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VideoFile,
                        contentDescription = null,
                        tint = NovaDubTheme.colors.statusGreen
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Import Video", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Pick local file via SAF",
                        style = MaterialTheme.typography.bodySmall,
                        color = NovaDubTheme.colors.textMuted
                    )
                }
                if (isWideLayout) {
                    StudioCard(
                        onClick = onOpenModelManager,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(14.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Memory,
                            contentDescription = null,
                            tint = NovaDubTheme.colors.accentAmber
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("Model Manager", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "View planned AI engines",
                            style = MaterialTheme.typography.bodySmall,
                            color = NovaDubTheme.colors.textMuted
                        )
                    }
                }
            }
        }

        item {
            SectionHeader(title = "Recent Projects (${filtered.size})")
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search projects or filenames...") },
                    leadingIcon = {
                        Icon(imageVector = Icons.Rounded.Search, contentDescription = null)
                    },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = filterType == null,
                    onClick = { filterType = null },
                    label = { Text("All") }
                )
                FilterChip(
                    selected = filterType == ContentType.SHORT_VIDEO,
                    onClick = { filterType = ContentType.SHORT_VIDEO },
                    label = { Text("Short Videos") }
                )
                FilterChip(
                    selected = filterType == ContentType.FULL_LENGTH_MOVIE,
                    onClick = { filterType = ContentType.FULL_LENGTH_MOVIE },
                    label = { Text("Full Movies") }
                )
            }
        }

        if (filtered.isEmpty()) {
            item {
                EmptyStateCard(
                    icon = Icons.Rounded.Movie,
                    title = if (projects.isEmpty()) "No dubbing projects yet" else "No matching projects",
                    description = if (projects.isEmpty()) {
                        "Create your first English-to-Telugu project or import a video directly from device storage."
                    } else {
                        "Try clearing your search filter."
                    },
                    actionLabel = if (projects.isEmpty()) "Create First Project" else null,
                    onAction = if (projects.isEmpty()) onNewProject else null
                )
            }
        } else {
            items(filtered, key = { it.id }) { project ->
                ProjectListCard(
                    project = project,
                    isActive = project.id == activeProjectId,
                    onOpen = { onOpenProject(project) },
                    onPreview = { onPreviewProject(project) },
                    onRename = { renameTarget = project },
                    onDuplicate = { onDuplicateProject(project.id) },
                    onDelete = { deleteTarget = project }
                )
            }
        }
    }

    renameTarget?.let { target ->
        RenameProjectDialog(
            initialTitle = target.title,
            onConfirm = { newTitle ->
                onRenameProject(target.id, newTitle)
                renameTarget = null
            },
            onDismiss = { renameTarget = null }
        )
    }

    deleteTarget?.let { target ->
        ConfirmDeleteDialog(
            projectTitle = target.title,
            onConfirm = {
                onDeleteProject(target.id)
                deleteTarget = null
            },
            onDismiss = { deleteTarget = null }
        )
    }
}

@Composable
private fun ProjectListCard(
    project: DubProject,
    isActive: Boolean,
    onOpen: () -> Unit,
    onPreview: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val dateFormatter = remember { SimpleDateFormat("MMM d, yyyy · HH:mm", Locale.getDefault()) }

    StudioCard(
        onClick = onOpen,
        borderColor = if (isActive) NovaDubTheme.colors.accentCyan else NovaDubTheme.colors.border
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = project.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = NovaDubTheme.colors.textPrimary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (isActive) {
                        PillBadge(
                            label = "Active",
                            background = NovaDubTheme.colors.accentCyanDim,
                            foreground = NovaDubTheme.colors.accentCyan
                        )
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "${project.contentType.displayName} · ${project.sourceLanguage.code} → ${project.targetLanguage.code} · ${project.exportSettings.resolution.label}",
                    style = MaterialTheme.typography.bodySmall,
                    color = NovaDubTheme.colors.textSecondary
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = project.videoAsset?.let {
                        "${it.displayName} · ${it.resolutionLabel} · ${it.formattedDuration}"
                    } ?: "No source video attached yet",
                    style = MaterialTheme.typography.labelSmall,
                    color = NovaDubTheme.colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    StatusBadge(status = project.status)
                    Text(
                        text = "Updated ${dateFormatter.format(Date(project.updatedAtEpochMs))}",
                        style = MaterialTheme.typography.bodySmall,
                        color = NovaDubTheme.colors.textMuted
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (project.isReadyForPlayback) {
                    IconButton(onClick = onPreview) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = "Preview video",
                            tint = NovaDubTheme.colors.accentCyan,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = "Project actions",
                        tint = NovaDubTheme.colors.textSecondary
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("Rename") },
                        leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onRename()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Duplicate Metadata") },
                        leadingIcon = { Icon(Icons.Rounded.ContentCopy, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onDuplicate()
                        }
                    )
                    DropdownMenuItem(
                        text = {
                            Text("Delete Project", color = NovaDubTheme.colors.statusRose)
                        },
                        leadingIcon = {
                            Icon(
                                Icons.Rounded.DeleteOutline,
                                contentDescription = null,
                                tint = NovaDubTheme.colors.statusRose
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onDelete()
                        }
                    )
                }
            }
        }
    }
}
