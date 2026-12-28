package com.novadub.app.state

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.novadub.app.AppContainer
import com.novadub.core.ai.registry.PipelineRegistry
import com.novadub.core.data.repository.CreateProjectParams
import com.novadub.core.data.repository.ProjectRepository
import com.novadub.core.data.repository.SettingsRepository
import com.novadub.core.data.saf.SafVideoImporter
import com.novadub.core.media.audio.AudioExtractionService
import com.novadub.core.media.audio.WavChunkReader
import com.novadub.core.media.player.StudioPlaybackState
import com.novadub.core.media.player.StudioPlayerController
import com.novadub.core.media.worker.MediaHealthCheckWorker
import com.novadub.core.model.AppSettings
import com.novadub.core.model.ContentType
import com.novadub.core.model.DubProject
import com.novadub.core.model.ExportResolution
import com.novadub.core.model.ExportSettings
import com.novadub.core.model.ExtractedAudioAsset
import com.novadub.core.model.LanguageRegister
import com.novadub.core.model.ProcessingMode
import com.novadub.core.model.SourceLanguage
import com.novadub.core.model.SrtFormatter
import com.novadub.core.model.StudioResult
import com.novadub.core.model.TranscriptJsonExporter
import com.novadub.core.model.TranscriptSegment
import com.novadub.core.model.VideoAsset
import com.novadub.core.model.VoiceAssignment
import com.novadub.core.model.WhisperModelStatus
import com.novadub.core.whisper.TranscriptionWorker
import com.novadub.core.whisper.WhisperModelManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

data class AudioExtractionUiState(
    val isExtracting: Boolean = false,
    val progress: Float = 0f,
    val message: String = "",
    val errorMessage: String? = null,
    val extractedAsset: ExtractedAudioAsset? = null
)

data class TranscriptionUiState(
    val isRunning: Boolean = false,
    val progress: Float = 0f,
    val message: String = "",
    val currentChunk: Int = 0,
    val totalChunks: Int = 0,
    val errorMessage: String? = null,
    val lastCompletedSegmentCount: Int? = null
)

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
    private val audioExtractionService: AudioExtractionService,
    val whisperModelManager: WhisperModelManager,
    val playerController: StudioPlayerController,
    val pipelineRegistry: PipelineRegistry
) : ViewModel() {

    private val _uiState = MutableStateFlow(StudioUiState())
    val uiState: StateFlow<StudioUiState> = _uiState.asStateFlow()

    private val _extractionState = MutableStateFlow(AudioExtractionUiState())
    val extractionState: StateFlow<AudioExtractionUiState> = _extractionState.asStateFlow()

    private val _transcriptionState = MutableStateFlow(TranscriptionUiState())
    val transcriptionState: StateFlow<TranscriptionUiState> = _transcriptionState.asStateFlow()

    val whisperModels: StateFlow<List<WhisperModelStatus>> = whisperModelManager.modelStatuses

    val projects: StateFlow<List<DubProject>> = projectRepository.observeProjects()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val settings: StateFlow<AppSettings> = settingsRepository.settings

    val playbackState: StateFlow<StudioPlaybackState> = playerController.state

    private val activeProjectIdFlow = MutableStateFlow<String?>(null)

    private var extractionJob: Job? = null
    private var modelDownloadJob: Job? = null
    private var transcriptionObserverJob: Job? = null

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

    val deletedSegments: StateFlow<List<TranscriptSegment>> = activeProjectIdFlow
        .flatMapLatest { id ->
            if (id == null) flowOf(emptyList()) else projectRepository.observeDeletedTranscriptSegments(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val activeVoiceAssignments: StateFlow<List<VoiceAssignment>> = activeProjectIdFlow
        .flatMapLatest { id ->
            if (id == null) flowOf(emptyList()) else projectRepository.observeVoiceAssignments(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        whisperModelManager.refresh()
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
        refreshExtractedAudioForProject(projectId)
        observeTranscriptionWork(projectId)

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

    private fun refreshExtractedAudioForProject(projectId: String) {
        viewModelScope.launch {
            val found = withContext(Dispatchers.IO) {
                val wav = audioExtractionService.defaultOutputFileForProject(projectId)
                if (wav.exists() && wav.length() >= 44L) {
                    runCatching {
                        val meta = WavChunkReader(wav).readMetadata()
                        val project = projectRepository.getProject(projectId)
                        ExtractedAudioAsset(
                            filePath = wav.absolutePath,
                            sourceVideoUri = project?.videoAsset?.uriString.orEmpty(),
                            sampleRateHz = meta.sampleRateHz,
                            channels = meta.channels,
                            bitsPerSample = meta.bitsPerSample,
                            durationMs = meta.durationMs,
                            fileSizeBytes = wav.length(),
                            createdAtEpochMs = wav.lastModified()
                        )
                    }.getOrNull()
                } else {
                    null
                }
            }
            if (activeProjectIdFlow.value == projectId) {
                _extractionState.update { it.copy(extractedAsset = found, errorMessage = null) }
            }
        }
    }

    private fun observeTranscriptionWork(projectId: String) {
        transcriptionObserverJob?.cancel()
        transcriptionObserverJob = viewModelScope.launch {
            val workManager = WorkManager.getInstance(appContext)
            workManager.getWorkInfosForUniqueWorkFlow(TranscriptionWorker.uniqueWorkName(projectId))
                .collect { infos ->
                    val info = infos.firstOrNull() ?: run {
                        _transcriptionState.value = TranscriptionUiState()
                        return@collect
                    }
                    when (info.state) {
                        WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> {
                            _transcriptionState.update {
                                it.copy(
                                    isRunning = true,
                                    progress = 0.02f,
                                    message = "Queued offline whisper.cpp transcription job…",
                                    errorMessage = null
                                )
                            }
                        }
                        WorkInfo.State.RUNNING -> {
                            val pct = info.progress.getInt(TranscriptionWorker.KEY_PROGRESS_PCT, 0)
                            val msg = info.progress.getString(TranscriptionWorker.KEY_MESSAGE)
                                ?: "Running offline whisper.cpp inference…"
                            val chunk = info.progress.getInt(TranscriptionWorker.KEY_CURRENT_CHUNK, 0)
                            val total = info.progress.getInt(TranscriptionWorker.KEY_TOTAL_CHUNKS, 0)
                            _transcriptionState.update {
                                it.copy(
                                    isRunning = true,
                                    progress = (pct / 100f).coerceIn(0f, 1f),
                                    message = msg,
                                    currentChunk = chunk,
                                    totalChunks = total,
                                    errorMessage = null
                                )
                            }
                        }
                        WorkInfo.State.SUCCEEDED -> {
                            val count = info.outputData.getInt(TranscriptionWorker.KEY_SEGMENT_COUNT, 0)
                            val msg = info.outputData.getString(TranscriptionWorker.KEY_MESSAGE)
                                ?: "Transcribed $count English segment(s)."
                            _transcriptionState.update {
                                it.copy(
                                    isRunning = false,
                                    progress = 1f,
                                    message = msg,
                                    errorMessage = null,
                                    lastCompletedSegmentCount = count
                                )
                            }
                        }
                        WorkInfo.State.FAILED -> {
                            val err = info.outputData.getString(TranscriptionWorker.KEY_ERROR)
                                ?: "Offline transcription failed."
                            _transcriptionState.update {
                                it.copy(
                                    isRunning = false,
                                    progress = 0f,
                                    message = "",
                                    errorMessage = err
                                )
                            }
                        }
                        WorkInfo.State.CANCELLED -> {
                            _transcriptionState.update {
                                it.copy(
                                    isRunning = false,
                                    progress = 0f,
                                    message = "Transcription cancelled.",
                                    errorMessage = null
                                )
                            }
                        }
                    }
                }
        }
    }

    // --- Phase 2: Real English Audio Extraction (MediaExtractor + MediaCodec) ---

    fun extractAudioForActiveProject() {
        val project = activeProject.value ?: run {
            showError("Create or select a project first.")
            return
        }
        val videoAsset = project.videoAsset ?: run {
            showError("Import an English video before extracting audio.")
            return
        }
        if (extractionJob?.isActive == true) {
            showStatus("Audio extraction is already running.")
            return
        }

        extractionJob = viewModelScope.launch {
            _extractionState.update {
                it.copy(
                    isExtracting = true,
                    progress = 0.01f,
                    message = "Preparing MediaExtractor & MediaCodec…",
                    errorMessage = null
                )
            }
            try {
                val result = audioExtractionService.extractToWav(
                    projectId = project.id,
                    sourceVideoUri = videoAsset.uriString,
                    onProgress = { fraction, msg ->
                        _extractionState.update {
                            it.copy(isExtracting = true, progress = fraction, message = msg)
                        }
                    }
                )
                when (result) {
                    is StudioResult.Success -> {
                        _extractionState.update {
                            it.copy(
                                isExtracting = false,
                                progress = 1f,
                                message = "Ready: ${result.data.formatSummary} (${result.data.formattedDuration}, ${result.data.formattedSize})",
                                errorMessage = null,
                                extractedAsset = result.data
                            )
                        }
                        showStatus("Extracted 16 kHz mono WAV (${result.data.formattedSize}). Source video preserved.")
                    }
                    is StudioResult.Error -> {
                        _extractionState.update {
                            it.copy(
                                isExtracting = false,
                                progress = 0f,
                                message = "",
                                errorMessage = result.message
                            )
                        }
                        showError(result.message)
                    }
                }
            } catch (_: CancellationException) {
                _extractionState.update {
                    it.copy(
                        isExtracting = false,
                        progress = 0f,
                        message = "Audio extraction cancelled.",
                        errorMessage = null
                    )
                }
                showStatus("Audio extraction cancelled; temporary file removed.")
            }
        }
    }

    fun cancelAudioExtraction() {
        extractionJob?.cancel()
        extractionJob = null
    }

    // --- Phase 2: Whisper Model Manager ---

    fun downloadWhisperModel(modelId: String) {
        if (modelDownloadJob?.isActive == true) {
            showStatus("A model download is already in progress.")
            return
        }
        modelDownloadJob = viewModelScope.launch {
            try {
                when (val result = whisperModelManager.downloadModel(modelId)) {
                    is StudioResult.Success -> {
                        showStatus("Downloaded and SHA-256 verified ${result.data.name}.")
                    }
                    is StudioResult.Error -> {
                        showError(result.message)
                    }
                }
            } catch (_: CancellationException) {
                showStatus("Model download cancelled; partial file removed.")
            }
        }
    }

    fun cancelModelDownload() {
        modelDownloadJob?.cancel()
        modelDownloadJob = null
    }

    fun selectWhisperModel(modelId: String) {
        whisperModelManager.selectModel(modelId)
        showStatus("Selected Whisper model: $modelId")
    }

    fun verifyWhisperModel(modelId: String) {
        viewModelScope.launch {
            setLoading(true, "Verifying SHA-256 checksum for $modelId…")
            val result = whisperModelManager.verifyModelChecksum(modelId)
            setLoading(false)
            when (result) {
                is StudioResult.Success -> showStatus("SHA-256 checksum verified for $modelId.")
                is StudioResult.Error -> showError(result.message)
            }
        }
    }

    fun deleteWhisperModel(modelId: String) {
        when (val result = whisperModelManager.deleteModel(modelId)) {
            is StudioResult.Success -> showStatus("Deleted model $modelId from app-private storage.")
            is StudioResult.Error -> showError(result.message)
        }
    }

    // --- Phase 2: Offline whisper.cpp Transcription via WorkManager ---

    fun startTranscriptionForActiveProject(replaceExisting: Boolean = true) {
        val project = activeProject.value ?: run {
            showError("Create or select a project first.")
            return
        }
        if (_transcriptionState.value.isRunning) {
            showStatus("Transcription is already running for this project.")
            return
        }
        val wavAsset = _extractionState.value.extractedAsset
        if (wavAsset == null) {
            showError("Extract audio (16 kHz mono WAV) before running Whisper transcription.")
            return
        }
        val selectedModel = whisperModelManager.getSelectedModelId()
        val modelFile = whisperModelManager.getVerifiedModelFile(selectedModel)
        if (modelFile == null) {
            showError("Model '$selectedModel' is not downloaded yet. Open Model Manager to download it.")
            return
        }

        _transcriptionState.update {
            it.copy(
                isRunning = true,
                progress = 0.01f,
                message = "Starting offline whisper.cpp ($selectedModel)…",
                errorMessage = null,
                lastCompletedSegmentCount = null
            )
        }
        TranscriptionWorker.enqueue(
            context = appContext,
            projectId = project.id,
            wavPath = wavAsset.filePath,
            modelId = selectedModel,
            replaceExisting = replaceExisting
        )
        observeTranscriptionWork(project.id)
    }

    fun cancelTranscription() {
        val projectId = activeProjectIdFlow.value ?: return
        TranscriptionWorker.cancel(appContext, projectId)
        showStatus("Cancelling offline transcription…")
    }

    // --- Project Management (Phase 1 preserved) ---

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
                    selectProject(result.data.id, verifyUri = false)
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
            TranscriptionWorker.cancel(appContext, projectId)
            when (val result = projectRepository.deleteProject(projectId)) {
                is StudioResult.Success -> {
                    runCatching {
                        audioExtractionService.defaultOutputFileForProject(projectId).delete()
                    }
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
                        selectProject(created.data.id, verifyUri = false)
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
                        // Invalidate stale extracted WAV when source video changes.
                        runCatching { audioExtractionService.defaultOutputFileForProject(currentId).delete() }
                        _extractionState.value = AudioExtractionUiState()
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

    // --- Transcript CRUD with Delete & Restore + SRT/JSON Export ---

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
            when (val result = withContext(Dispatchers.IO) { projectRepository.deleteTranscriptSegment(segmentId) }) {
                is StudioResult.Success -> {
                    showStatus("Segment moved to Recently Deleted. Use Restore in Transcript Editor to bring it back.")
                }
                is StudioResult.Error -> showError(result.message)
            }
        }
    }

    fun restoreDeletedSegment(segment: TranscriptSegment) {
        viewModelScope.launch {
            when (val result = withContext(Dispatchers.IO) { projectRepository.restoreTranscriptSegment(segment.id) }) {
                is StudioResult.Success -> {
                    val activeCount = withContext(Dispatchers.IO) {
                        projectRepository.getTranscriptSegments(result.data.projectId).size
                    }
                    showStatus("Segment restored ($activeCount active segment(s) saved).")
                }
                is StudioResult.Error -> showError(result.message)
            }
        }
    }

    fun restoreLastDeletedSegment() {
        val projectId = activeProjectIdFlow.value ?: return
        viewModelScope.launch {
            val latest = withContext(Dispatchers.IO) {
                projectRepository.getDeletedTranscriptSegments(projectId).firstOrNull()
            } ?: return@launch
            restoreDeletedSegment(latest)
        }
    }

    fun exportSrtToUri(uri: Uri, useTeluguTarget: Boolean) {
        val projectId = activeProjectIdFlow.value ?: run {
            showError("Create or select a project before exporting SRT.")
            return
        }
        viewModelScope.launch {
            try {
                // Read authoritative rows directly from Room so exports never snapshot a stale StateFlow.
                val segments = withContext(Dispatchers.IO) {
                    projectRepository.getTranscriptSegments(projectId)
                }
                if (segments.isEmpty()) {
                    showError("Add or transcribe at least one segment before exporting SRT.")
                    return@launch
                }
                val content = SrtFormatter.format(segments, useTeluguTarget)
                withContext(Dispatchers.IO) {
                    writeTextTruncating(uri, content)
                }
                showStatus("Exported ${segments.size} segment(s) to SRT subtitle file.")
            } catch (ex: Exception) {
                showError(ex.message ?: "Failed to export SRT file.")
            }
        }
    }

    fun exportJsonToUri(uri: Uri) {
        val projectId = activeProjectIdFlow.value ?: run {
            showError("Create or select a project before exporting JSON.")
            return
        }
        viewModelScope.launch {
            try {
                // Read authoritative rows directly from Room so exports never snapshot a stale StateFlow.
                val (project, segments) = withContext(Dispatchers.IO) {
                    projectRepository.getProject(projectId) to projectRepository.getTranscriptSegments(projectId)
                }
                if (segments.isEmpty()) {
                    showError("Add or transcribe at least one segment before exporting JSON.")
                    return@launch
                }
                val content = TranscriptJsonExporter.format(project, segments)
                withContext(Dispatchers.IO) {
                    writeTextTruncating(uri, content)
                }
                showStatus("Exported ${segments.size} segment(s) to JSON transcript file.")
            } catch (ex: Exception) {
                showError(ex.message ?: "Failed to export JSON file.")
            }
        }
    }

    private fun writeTextTruncating(uri: Uri, content: String) {
        val stream = runCatching {
            appContext.contentResolver.openOutputStream(uri, "wt")
        }.getOrNull() ?: appContext.contentResolver.openOutputStream(uri, "w")
            ?: throw IllegalStateException("Could not open destination file for writing.")
        stream.use { out ->
            out.write(content.toByteArray(Charsets.UTF_8))
            out.flush()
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
                showStatus("Temporary app cache cleared. Projects, models, and source videos are untouched.")
            } else {
                showError("Unable to clear temporary cache.")
            }
        }
    }

    fun notifyPlannedFeature(featureName: String, detail: String) {
        showStatus("$featureName (Planned for Phase 3+): $detail")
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
        extractionJob?.cancel()
        modelDownloadJob?.cancel()
        transcriptionObserverJob?.cancel()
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
                audioExtractionService = container.audioExtractionService,
                whisperModelManager = container.whisperModelManager,
                playerController = container.playerController,
                pipelineRegistry = container.pipelineRegistry
            ) as T
        }
    }
}
