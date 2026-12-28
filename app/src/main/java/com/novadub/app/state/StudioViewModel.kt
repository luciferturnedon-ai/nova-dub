package com.novadub.app.state

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.novadub.app.AppContainer
import com.novadub.core.ai.registry.PipelineRegistry
import com.novadub.core.data.repository.CreateProjectParams
import com.novadub.core.data.repository.ProjectRepository
import com.novadub.core.data.repository.SettingsRepository
import com.novadub.core.data.saf.SafVideoImporter
import com.novadub.core.media.player.StudioPlaybackState
import com.novadub.core.media.player.StudioPlayerController
import com.novadub.core.media.worker.MediaHealthCheckWorker
import com.novadub.core.model.AppSettings
import com.novadub.core.model.ContentType
import com.novadub.core.model.DubProject
import com.novadub.core.model.ExportResolution
import com.novadub.core.model.ExportSettings
import com.novadub.core.model.LanguageRegister
import com.novadub.core.model.ProcessingMode
import com.novadub.core.model.SourceLanguage
import com.novadub.core.model.SrtFormatter
import com.novadub.core.model.StudioResult
import com.novadub.core.model.TranscriptSegment
import com.novadub.core.model.VideoAsset
import com.novadub.core.model.VoiceAssignment
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

data class StudioUiState(
    val activeProjectId: String? = null,
    val isLoading: Boolean = false,
    val loadingMessage: String = "Loading...",
    val errorMessage: String? = null,
    val statusMessage: String? = null,
    val lastImportedPreviewAsset: VideoAsset? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class StudioViewModel(
    private val appContext: Context,
    private val projectRepository: ProjectRepository,
    private val settingsRepository: SettingsRepository,
    private val safVideoImporter: SafVideoImporter,
    val playerController: StudioPlayerController,
    val pipelineRegistry: PipelineRegistry
) : ViewModel() {

    private val _uiState = MutableStateFlow(StudioUiState())
    val uiState: StateFlow<StudioUiState> = _uiState.asStateFlow()

    val projects: StateFlow<List<DubProject>> = projectRepository.observeProjects()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val settings: StateFlow<AppSettings> = settingsRepository.settings

    val playbackState: StateFlow<StudioPlaybackState> = playerController.state

    private val activeProjectIdFlow = MutableStateFlow<String?>(null)

    val activeProject: StateFlow<DubProject?> = activeProjectIdFlow
        .flatMapLatest { id ->
            if (id == null) flowOf(null) else projectRepository.observeProject(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val activeTranscript: StateFlow<List<TranscriptSegment>> = activeProjectIdFlow
        .flatMapLatest { id ->
            if (id == null) flowOf(emptyList()) else projectRepository.observeTranscriptSegments(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val activeVoiceAssignments: StateFlow<List<VoiceAssignment>> = activeProjectIdFlow
        .flatMapLatest { id ->
            if (id == null) flowOf(emptyList()) else projectRepository.observeVoiceAssignments(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        viewModelScope.launch {
            projects.collect { list ->
                val current = activeProjectIdFlow.value
                if (current == null && list.isNotEmpty()) {
                    selectProject(list.first().id, verifyUri = true)
                } else if (current != null && list.none { it.id == current }) {
                    activeProjectIdFlow.value = list.firstOrNull()?.id
                    _uiState.update { it.copy(activeProjectId = activeProjectIdFlow.value) }
                }
            }
        }
    }

    fun selectProject(projectId: String, verifyUri: Boolean = true) {
        activeProjectIdFlow.value = projectId
        _uiState.update { it.copy(activeProjectId = projectId, errorMessage = null) }
        if (verifyUri) {
            viewModelScope.launch {
                val project = projectRepository.getProject(projectId) ?: return@launch
                val asset = project.videoAsset ?: return@launch
                MediaHealthCheckWorker.enqueue(appContext, projectId, asset.uriString)
                val readable = safVideoImporter.isUriReadable(asset.uriString)
                if (!readable) {
                    projectRepository.markProjectNeedsRecovery(
                        projectId,
                        "Source video URI is unavailable or read permission expired. Use Relink Video to restore access."
                    )
                } else {
                    if (project.isRecoveryAvailable) {
                        projectRepository.clearProjectRecovery(projectId)
                    }
                    playerController.loadUri(asset.uriString)
                }
            }
        }
    }

    fun recordScreenVisit(route: String) {
        val id = activeProjectIdFlow.value ?: return
        viewModelScope.launch {
            projectRepository.updateLastOpenedScreen(id, route)
        }
    }

    fun createProject(
        title: String,
        description: String,
        contentType: ContentType,
        sourceLanguage: SourceLanguage,
        languageRegister: LanguageRegister,
        processingMode: ProcessingMode,
        cloudConsentGranted: Boolean,
        targetResolution: ExportResolution,
        videoAsset: VideoAsset?,
        onCreated: (DubProject) -> Unit
    ) {
        viewModelScope.launch {
            setLoading(true, "Creating project...")
            val result = projectRepository.createProject(
                CreateProjectParams(
                    title = title,
                    description = description,
                    contentType = contentType,
                    sourceLanguage = sourceLanguage,
                    languageRegister = languageRegister,
                    processingMode = processingMode,
                    cloudConsentGranted = cloudConsentGranted,
                    targetResolution = targetResolution,
                    videoAsset = videoAsset
                )
            )
            setLoading(false)
            when (result) {
                is StudioResult.Success -> {
                    activeProjectIdFlow.value = result.data.id
                    _uiState.update {
                        it.copy(
                            activeProjectId = result.data.id,
                            lastImportedPreviewAsset = null,
                            statusMessage = "Project \"${result.data.title}\" created."
                        )
                    }
                    result.data.videoAsset?.let { playerController.loadUri(it.uriString) }
                    onCreated(result.data)
                }
                is StudioResult.Error -> showError(result.message)
            }
        }
    }

    fun renameProject(projectId: String, newTitle: String) {
        viewModelScope.launch {
            when (val result = projectRepository.renameProject(projectId, newTitle)) {
                is StudioResult.Success -> showStatus("Project renamed to \"$newTitle\".")
                is StudioResult.Error -> showError(result.message)
            }
        }
    }

    fun deleteProject(projectId: String) {
        viewModelScope.launch {
            when (val result = projectRepository.deleteProject(projectId)) {
                is StudioResult.Success -> {
                    if (activeProjectIdFlow.value == projectId) {
                        playerController.pause()
                    }
                    showStatus("Project deleted. Original source video file was preserved.")
                }
                is StudioResult.Error -> showError(result.message)
            }
        }
    }

    fun duplicateProject(projectId: String) {
        viewModelScope.launch {
            setLoading(true, "Duplicating project metadata...")
            val result = projectRepository.duplicateProject(projectId)
            setLoading(false)
            when (result) {
                is StudioResult.Success -> {
                    selectProject(result.data.id, verifyUri = false)
                    showStatus("Created copy \"${result.data.title}\".")
                }
                is StudioResult.Error -> showError(result.message)
            }
        }
    }

    fun importVideoForDraft(uri: Uri, onImported: (VideoAsset) -> Unit = {}) {
        viewModelScope.launch {
            setLoading(true, "Inspecting video metadata...")
            val result = safVideoImporter.importVideo(uri)
            setLoading(false)
            when (result) {
                is StudioResult.Success -> {
                    _uiState.update {
                        it.copy(
                            lastImportedPreviewAsset = result.data,
                            statusMessage = "Selected ${result.data.displayName} (${result.data.resolutionLabel})."
                        )
                    }
                    onImported(result.data)
                }
                is StudioResult.Error -> showError(result.message)
            }
        }
    }

    fun importVideoIntoActiveProject(uri: Uri, onAttached: (DubProject) -> Unit = {}) {
        viewModelScope.launch {
            setLoading(true, "Importing video via Storage Access Framework...")
            val importResult = safVideoImporter.importVideo(uri)
            if (importResult is StudioResult.Error) {
                setLoading(false)
                showError(importResult.message)
                return@launch
            }
            val asset = (importResult as StudioResult.Success).data
            val currentId = activeProjectIdFlow.value
            if (currentId == null) {
                // Automatically create a project named after the imported video file.
                val inferredTitle = asset.displayName.substringBeforeLast('.').ifBlank { "Untitled Dub Project" }
                val created = projectRepository.createProject(
                    CreateProjectParams(
                        title = inferredTitle.take(80),
                        videoAsset = asset,
                        processingMode = settings.value.defaultProcessingMode,
                        targetResolution = settings.value.defaultExportResolution
                    )
                )
                setLoading(false)
                when (created) {
                    is StudioResult.Success -> {
                        activeProjectIdFlow.value = created.data.id
                        _uiState.update {
                            it.copy(
                                activeProjectId = created.data.id,
                                statusMessage = "Imported \"${asset.displayName}\" into new project."
                            )
                        }
                        playerController.loadUri(asset.uriString)
                        onAttached(created.data)
                    }
                    is StudioResult.Error -> showError(created.message)
                }
            } else {
                val attachResult = projectRepository.attachVideo(currentId, asset)
                setLoading(false)
                when (attachResult) {
                    is StudioResult.Success -> {
                        playerController.loadUri(asset.uriString)
                        showStatus("Linked \"${asset.displayName}\" (source file preserved).")
                        onAttached(attachResult.data)
                    }
                    is StudioResult.Error -> showError(attachResult.message)
                }
            }
        }
    }

    fun verifyActiveProjectVideoHealth() {
        val project = activeProject.value ?: return
        val asset = project.videoAsset ?: return
        viewModelScope.launch {
            setLoading(true, "Verifying source video access...")
            val readable = safVideoImporter.isUriReadable(asset.uriString)
            setLoading(false)
            if (readable) {
                projectRepository.clearProjectRecovery(project.id)
                playerController.loadUri(asset.uriString)
                showStatus("Source video is readable and ready for Media3 playback.")
            } else {
                projectRepository.markProjectNeedsRecovery(
                    project.id,
                    "Source file could not be opened. Relink using Storage Access Framework."
                )
                showError("Source video URI is no longer readable. Please relink the file.")
            }
        }
    }

    fun saveLanguageConfig(
        sourceLanguage: SourceLanguage,
        languageRegister: LanguageRegister,
        pacingTolerancePercent: Int,
        generateSubtitles: Boolean
    ) {
        val projectId = activeProjectIdFlow.value ?: run {
            showError("Create or select a project first.")
            return
        }
        viewModelScope.launch {
            when (
                val result = projectRepository.updateLanguageConfig(
                    projectId, sourceLanguage, languageRegister, pacingTolerancePercent, generateSubtitles
                )
            ) {
                is StudioResult.Success -> showStatus("Language configuration saved locally.")
                is StudioResult.Error -> showError(result.message)
            }
        }
    }

    fun saveProjectProcessingMode(mode: ProcessingMode, cloudConsent: Boolean) {
        val projectId = activeProjectIdFlow.value ?: return
        viewModelScope.launch {
            when (val result = projectRepository.updateProcessingMode(projectId, mode, cloudConsent)) {
                is StudioResult.Success -> showStatus("Processing mode updated to ${mode.displayName}.")
                is StudioResult.Error -> showError(result.message)
            }
        }
    }

    fun saveExportSettings(exportSettings: ExportSettings) {
        val projectId = activeProjectIdFlow.value ?: run {
            showError("Create or select a project first.")
            return
        }
        viewModelScope.launch {
            when (val result = projectRepository.updateExportSettings(projectId, exportSettings)) {
                is StudioResult.Success -> showStatus("Export profile saved (${exportSettings.resolution.label}).")
                is StudioResult.Error -> showError(result.message)
            }
        }
    }

    fun setExportOutputUri(uri: Uri, displayName: String) {
        val project = activeProject.value ?: return
        runCatching {
            appContext.contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        saveExportSettings(
            project.exportSettings.copy(
                outputUriString = uri.toString(),
                outputDisplayName = displayName
            )
        )
    }

    fun addOrUpdateSegment(
        existingId: String?,
        startMs: Long,
        endMs: Long,
        speakerLabel: String,
        sourceText: String,
        targetText: String,
        notes: String
    ) {
        val projectId = activeProjectIdFlow.value ?: run {
            showError("Select a project before editing transcript segments.")
            return
        }
        viewModelScope.launch {
            val segment = TranscriptSegment(
                id = existingId ?: UUID.randomUUID().toString(),
                projectId = projectId,
                orderIndex = activeTranscript.value.size,
                startMs = startMs,
                endMs = endMs,
                speakerLabel = speakerLabel.trim().ifBlank { "Speaker 1" },
                sourceText = sourceText.trim(),
                targetText = targetText.trim(),
                notes = notes.trim(),
                updatedAtEpochMs = System.currentTimeMillis()
            )
            when (val result = projectRepository.upsertTranscriptSegment(segment)) {
                is StudioResult.Success -> showStatus("Transcript segment saved.")
                is StudioResult.Error -> showError(result.message)
            }
        }
    }

    fun deleteSegment(segmentId: String) {
        viewModelScope.launch {
            when (val result = projectRepository.deleteTranscriptSegment(segmentId)) {
                is StudioResult.Success -> showStatus("Segment removed.")
                is StudioResult.Error -> showError(result.message)
            }
        }
    }

    fun exportSrtToUri(uri: Uri, useTeluguTarget: Boolean) {
        val segments = activeTranscript.value
        if (segments.isEmpty()) {
            showError("Add at least one transcript segment before exporting SRT.")
            return
        }
        viewModelScope.launch {
            try {
                val content = SrtFormatter.format(segments, useTeluguTarget)
                appContext.contentResolver.openOutputStream(uri)?.use { stream ->
                    stream.write(content.toByteArray(Charsets.UTF_8))
                } ?: throw IllegalStateException("Could not open destination file for writing.")
                showStatus("Exported ${segments.size} segments to SRT subtitle file.")
            } catch (ex: Exception) {
                showError(ex.message ?: "Failed to export SRT file.")
            }
        }
    }

    fun autoAssignVoiceSlotsFromTranscript() {
        val projectId = activeProjectIdFlow.value ?: return
        val speakers = activeTranscript.value.map { it.speakerLabel }.distinct()
        if (speakers.isEmpty()) {
            showError("Add speaker labels in Transcript Editor or add a character slot manually.")
            return
        }
        val assigned = pipelineRegistry.voiceAssigner.assignDefaultVoices(
            projectId = projectId,
            speakerLabels = speakers,
            availableVoices = PipelineRegistry.plannedTeluguVoiceCatalog(),
            existingAssignments = activeVoiceAssignments.value
        )
        viewModelScope.launch {
            assigned.forEach { projectRepository.upsertVoiceAssignment(it) }
            showStatus("Assigned natural Telugu voice slots for ${assigned.size} speaker(s).")
        }
    }

    fun saveVoiceAssignment(assignment: VoiceAssignment) {
        viewModelScope.launch {
            when (val result = projectRepository.upsertVoiceAssignment(assignment)) {
                is StudioResult.Success -> showStatus("Saved voice profile for ${assignment.speakerLabel}.")
                is StudioResult.Error -> showError(result.message)
            }
        }
    }

    fun deleteVoiceAssignment(assignmentId: String) {
        viewModelScope.launch {
            when (val result = projectRepository.deleteVoiceAssignment(assignmentId)) {
                is StudioResult.Success -> showStatus("Character voice slot removed.")
                is StudioResult.Error -> showError(result.message)
            }
        }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        settingsRepository.update(transform)
    }

    fun resetSettings() {
        settingsRepository.resetToDefaults()
        showStatus("Settings reset to privacy-safe local defaults.")
    }

    fun clearTemporaryCache() {
        viewModelScope.launch {
            val deleted = runCatching {
                appContext.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
                true
            }.getOrDefault(false)
            if (deleted) {
                showStatus("Temporary app cache cleared. Projects and source videos are untouched.")
            } else {
                showError("Unable to clear temporary cache.")
            }
        }
    }

    fun notifyPlannedFeature(featureName: String, detail: String) {
        showStatus("$featureName (Planned for Phase 2): $detail")
    }

    fun showError(message: String) {
        _uiState.update { it.copy(errorMessage = message) }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun showStatus(message: String) {
        _uiState.update { it.copy(statusMessage = message) }
    }

    fun clearStatus() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    private fun setLoading(loading: Boolean, message: String = "Loading...") {
        _uiState.update { it.copy(isLoading = loading, loadingMessage = message) }
    }

    override fun onCleared() {
        playerController.pause()
        super.onCleared()
    }

    class Factory(
        private val context: Context,
        private val container: AppContainer
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return StudioViewModel(
                appContext = context.applicationContext,
                projectRepository = container.projectRepository,
                settingsRepository = container.settingsRepository,
                safVideoImporter = container.safVideoImporter,
                playerController = container.playerController,
                pipelineRegistry = container.pipelineRegistry
            ) as T
        }
    }
}
