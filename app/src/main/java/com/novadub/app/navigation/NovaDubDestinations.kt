package com.novadub.app.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.MovieFilter
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.VideoFile
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * All 12 required NOVA DUB studio screens grouped cleanly by production workflow.
 */
enum class StudioDestination(
    val route: String,
    val label: String,
    val shortLabel: String,
    val icon: ImageVector,
    val group: NavGroup,
    val showInCompactBar: Boolean = false
) {
    DASHBOARD("dashboard", "Dashboard", "Home", Icons.Rounded.Dashboard, NavGroup.PROJECT, showInCompactBar = true),
    NEW_PROJECT("new_project", "New Project", "New", Icons.Rounded.AddCircleOutline, NavGroup.PROJECT),
    VIDEO_IMPORT("video_import", "Video Import", "Import", Icons.Rounded.VideoFile, NavGroup.PROJECT, showInCompactBar = true),
    VIDEO_PREVIEW("video_preview", "Video Preview", "Preview", Icons.Rounded.PlayCircle, NavGroup.STUDIO, showInCompactBar = true),
    LANGUAGE_CONFIG("language_config", "Language Config", "Language", Icons.Rounded.Translate, NavGroup.STUDIO),
    DUBBING_WORKSPACE("dubbing_workspace", "Dubbing Workspace", "Workspace", Icons.Rounded.MovieFilter, NavGroup.STUDIO, showInCompactBar = true),
    TRANSCRIPT_EDITOR("transcript_editor", "Transcript Editor", "Transcript", Icons.Rounded.Subtitles, NavGroup.STUDIO),
    VOICE_STUDIO("voice_studio", "Voice Studio", "Voices", Icons.Rounded.RecordVoiceOver, NavGroup.STUDIO),
    TIMELINE("timeline", "Multi-Track Timeline", "Timeline", Icons.Rounded.GraphicEq, NavGroup.STUDIO),
    EXPORT("export", "Export & Render", "Export", Icons.Rounded.FileUpload, NavGroup.OUTPUT),
    MODEL_MANAGER("model_manager", "Model Manager", "Models", Icons.Rounded.Memory, NavGroup.SYSTEM),
    SETTINGS("settings", "App Settings", "Settings", Icons.Rounded.Settings, NavGroup.SYSTEM, showInCompactBar = true);

    companion object {
        fun fromRoute(route: String?): StudioDestination =
            entries.firstOrNull { it.route == route } ?: DASHBOARD
    }
}

enum class NavGroup(val title: String) {
    PROJECT("Projects"),
    STUDIO("Studio"),
    OUTPUT("Delivery"),
    SYSTEM("System")
}
