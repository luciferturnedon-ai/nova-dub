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
import com.novadub.core.model.AsrCorrectionSuggestion
import com.novadub.core.model.CharacterMemoryEntry
import com.novadub.core.model.ExportSettings
import com.novadub.core.model.ExtractedAudioAsset
import com.novadub.core.model.GlossaryCategory
import com.novadub.core.model.GlossaryEntry
import com.novadub.core.model.GlossaryJsonExporter
import com.novadub.core.model.LanguageRegister
import com.novadub.core.model.LocalizationStyle
import com.novadub.core.model.ProcessingMode
import com.novadub.core.model.RegionalEnglishProfiles
import com.novadub.core.model.RegionalTextNormalizer
import com.novadub.core.model.SourceLanguage
import com.novadub.core.model.SrtFormatter
import com.novadub.core.model.StudioResult
import com.novadub.core.model.SupportedModelAdapterInfo
import com.novadub.core.model.TranscriptJsonExporter
import com.novadub.core.model.TranscriptSegment
import com.novadub.core.model.TranslationBatchMode
import com.novadub.core.model.TranslationLanguagePair
import com.novadub.core.model.TranslationModelStatus
import com.novadub.core.model.TranslationStatus
import com.novadub.core.model.VideoAsset
import com.novadub.core.model.VoiceAssignment
import com.novadub.core.model.WhisperModelStatus
import com.novadub.core.accent.AccentModelManager
import com.novadub.core.accent.DefaultEnglishLanguageVerifier
import com.novadub.core.accent.OnnxEnglishAccentDetector
import com.novadub.core.model.AccentCategory
import com.novadub.core.model.AccentConfidenceTier
import com.novadub.core.model.AccentDetectionConfig
import com.novadub.core.model.AccentDetectionResult
import com.novadub.core.model.AccentDetectionStatus
import com.novadub.core.model.AccentModelStatus
import com.novadub.core.translation.AsrCorrectionAssistant
import com.novadub.core.translation.IndicTrans2ModelManager
import com.novadub.core.translation.TranslationAdapterRouter
import com.novadub.core.translation.TranslationWorker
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
import java.io.File
import java.util.UUID

data class AccentDetectionUiState(
    val isDetecting: Boolean = false,
    val progress: Float = 0f,
    val message: String = "",
    val result: AccentDetectionResult? = null
)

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

data class TranslationUiState(
    val isRunning: Boolean = false,
    val progress: Float = 0f,
    val completedCount: Int = 0,
    val totalCount: Int = 0,
    val translatedCount: Int = 0,
    val failedCount: Int = 0,
    val message: String = "",
    val errorMessage: String? = null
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
    val translationModelManager: IndicTrans2ModelManager,
    val playerController: StudioPlayerController,
    val pipelineRegistry: PipelineRegistry,
    val translationAdapterRouter: TranslationAdapterRouter? = null,
    val accentModelManager: AccentModelManager? = null,
    val englishAccentDetector: OnnxEnglishAccentDetector? = null,
    val englishLanguageVerifier: DefaultEnglishLanguageVerifier = DefaultEnglishLanguageVerifier()
) : ViewModel() {

    private val _uiState = MutableStateFlow(StudioUiState())
    val uiState: StateFlow<StudioUiState> = _uiState.asStateFlow()

    private val _extractionState = MutableStateFlow(AudioExtractionUiState())
    val extractionState: StateFlow<AudioExtractionUiState> = _extractionState.asStateFlow()

    private val _transcriptionState = MutableStateFlow(TranscriptionUiState())
    val transcriptionState: StateFlow<TranscriptionUiState> = _transcriptionState.asStateFlow()

    private val _translationState = MutableStateFlow(TranslationUiState())
    val translationState: StateFlow<TranslationUiState> = _translationState.asStateFlow()

    private val _accentDetectionState = MutableStateFlow(AccentDetectionUiState())
    val accentDetectionState: StateFlow<AccentDetectionUiState> = _accentDetectionState.asStateFlow()

    private val _autoAccentEnabled = MutableStateFlow(accentModelManager?.isAutoDetectEnabled() ?: true)
    val autoAccentEnabled: StateFlow<Boolean> = _autoAccentEnabled.asStateFlow()

    val accentModels: StateFlow<List<AccentModelStatus>> = accentModelManager?.modelStatuses
        ?: MutableStateFlow(emptyList())

    val accentConfig: StateFlow<AccentDetectionConfig> = accentModelManager?.config
        ?: MutableStateFlow(AccentDetectionConfig())

    private val _localizationStyle = MutableStateFlow(LocalizationStyle.CINEMATIC)
    val localizationStyle: StateFlow<LocalizationStyle> = _localizationStyle.asStateFlow()

    private val _contextAwareEnabled = MutableStateFlow(true)
    val contextAwareEnabled: StateFlow<Boolean> = _contextAwareEnabled.asStateFlow()

    private val _dismissedAsrIds = MutableStateFlow<Set<String>>(emptySet())

    val whisperModels: StateFlow<List<WhisperModelStatus>> = whisperModelManager.modelStatuses
    val translationModels: StateFlow<List<TranslationModelStatus>> = translationModelManager.modelStatuses

    val projects: StateFlow<List<DubProject>> = projectRepository.observeProjects()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val settings: StateFlow<AppSettings> = settingsRepository.settings

    val playbackState: StateFlow<StudioPlaybackState> = playerController.state

    private val activeProjectIdFlow = MutableStateFlow<String?>(null)

    private var extractionJob: Job? = null
    private var modelDownloadJob: Job? = null
    private var translationDownloadJob: Job? = null
    private var transcriptionObserverJob: Job? = null
    private var translationObserverJob: Job? = null
    private var accentDetectionJob: Job? = null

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

    val activeGlossary: StateFlow<List<GlossaryEntry>> = activeProjectIdFlow
        .flatMapLatest { id ->
            if (id == null) flowOf(emptyList()) else projectRepository.observeGlossary(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val activeCharacterMemory: StateFlow<List<CharacterMemoryEntry>> = activeProjectIdFlow
        .flatMapLatest { id ->
            if (id == null) flowOf(emptyList()) else projectRepository.observeCharacterMemory(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val asrSuggestions: StateFlow<List<AsrCorrectionSuggestion>> = kotlinx.coroutines.flow.combine(
        activeTranscript,
        _dismissedAsrIds
    ) { segments, dismissed ->
        AsrCorrectionAssistant.analyze(segments, dismissed)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val regionalNormalizationSuggestions: StateFlow<List<AsrCorrectionSuggestion>> = kotlinx.coroutines.flow.combine(
        activeProject,
        activeTranscript,
        _dismissedAsrIds
    ) { project, segments, dismissed ->
        val lang = project?.sourceLanguage ?: SourceLanguage.ENGLISH_US
        val profile = RegionalEnglishProfiles.forLanguage(lang)
        RegionalTextNormalizer.toAsrSuggestions(segments, profile, dismissed)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun adapterInfos(): List<SupportedModelAdapterInfo> =
        translationAdapterRouter?.listAdapterInfos().orEmpty()

    fun adapterCapabilitySummary(
        sourceCode: String = TranslationLanguagePair.INDIC_ENGLISH_LATN,
        targetCode: String = TranslationLanguagePair.INDIC_TELUGU_TELU
    ): String = translationAdapterRouter?.capabilitySummary(sourceCode, targetCode)
        ?: "IndicTrans2 200M INT8 · Offline"

    init {
        whisperModelManager.refresh()
        translationModelManager.refresh()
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
        observeTranslationWork(projectId)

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

        val regionalProfile = RegionalEnglishProfiles.forLanguage(project.sourceLanguage)
        val effectiveLanguage = regionalProfile.effectiveWhisperLanguage(selectedModel)
        val initialPrompt = regionalProfile.effectiveInitialPrompt()

        _transcriptionState.update {
            it.copy(
                isRunning = true,
                progress = 0.01f,
                message = "Starting offline whisper.cpp ($selectedModel · ${regionalProfile.bcp47Code})…",
                errorMessage = null,
                lastCompletedSegmentCount = null
            )
        }
        TranscriptionWorker.enqueue(
            context = appContext,
            projectId = project.id,
            wavPath = wavAsset.filePath,
            modelId = selectedModel,
            replaceExisting = replaceExisting,
            languageCode = effectiveLanguage,
            initialPrompt = initialPrompt
        )
        observeTranscriptionWork(project.id)
    }

    fun cancelTranscription() {
        val projectId = activeProjectIdFlow.value ?: return
        TranscriptionWorker.cancel(appContext, projectId)
        showStatus("Cancelling offline transcription…")
    }

    // --- Phase 3A: AI4Bharat IndicTrans2 Telugu Translation (Independent of Whisper) ---

    private fun observeTranslationWork(projectId: String) {
        translationObserverJob?.cancel()
        translationObserverJob = viewModelScope.launch {
            WorkManager.getInstance(appContext)
                .getWorkInfosForUniqueWorkFlow(TranslationWorker.uniqueWorkName(projectId))
                .collect { infos ->
                    val info = infos.firstOrNull() ?: run {
                        _translationState.value = TranslationUiState()
                        return@collect
                    }
                    when (info.state) {
                        WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> {
                            _translationState.update {
                                it.copy(
                                    isRunning = true,
                                    progress = 0.02f,
                                    message = "Queued IndicTrans2 Telugu translation…",
                                    errorMessage = null
                                )
                            }
                        }
                        WorkInfo.State.RUNNING -> {
                            val pct = info.progress.getInt(TranslationWorker.KEY_PROGRESS_PCT, 0)
                            val completed = info.progress.getInt(TranslationWorker.KEY_COMPLETED_COUNT, 0)
                            val total = info.progress.getInt(TranslationWorker.KEY_TOTAL_COUNT, 0)
                            val msg = info.progress.getString(TranslationWorker.KEY_MESSAGE)
                                ?: "Translating English → Telugu (eng_Latn → tel_Telu)…"
                            _translationState.update {
                                it.copy(
                                    isRunning = true,
                                    progress = (pct / 100f).coerceIn(0f, 1f),
                                    completedCount = completed,
                                    totalCount = total,
                                    message = msg,
                                    errorMessage = null
                                )
                            }
                        }
                        WorkInfo.State.SUCCEEDED -> {
                            val translated = info.outputData.getInt(TranslationWorker.KEY_TRANSLATED_COUNT, 0)
                            val failed = info.outputData.getInt(TranslationWorker.KEY_FAILED_COUNT, 0)
                            val msg = info.outputData.getString(TranslationWorker.KEY_MESSAGE)
                                ?: "Translated $translated segment(s)."
                            _translationState.update {
                                it.copy(
                                    isRunning = false,
                                    progress = 1f,
                                    translatedCount = translated,
                                    failedCount = failed,
                                    message = msg,
                                    errorMessage = null
                                )
                            }
                        }
                        WorkInfo.State.FAILED -> {
                            val err = info.outputData.getString(TranslationWorker.KEY_ERROR)
                                ?: "Translation could not complete."
                            _translationState.update {
                                it.copy(
                                    isRunning = false,
                                    progress = 0f,
                                    message = "",
                                    errorMessage = err
                                )
                            }
                        }
                        WorkInfo.State.CANCELLED -> {
                            _translationState.update {
                                it.copy(
                                    isRunning = false,
                                    progress = 0f,
                                    message = "Translation cancelled. Already-saved segments were preserved.",
                                    errorMessage = null
                                )
                            }
                        }
                    }
                }
        }
    }

    fun startTranslationForActiveProject(mode: TranslationBatchMode = TranslationBatchMode.PENDING_AND_FAILED) {
        val project = activeProject.value ?: run {
            showError("Create or select a project first.")
            return
        }
        if (_translationState.value.isRunning) {
            showStatus("Translation is already running for this project.")
            return
        }
        if (activeTranscript.value.isEmpty()) {
            showError("Add or transcribe English segments before translating to Telugu.")
            return
        }
        if (!translationModelManager.isModelComplete()) {
            val msg = "IndicTrans2 200M INT8 ONNX model is not downloaded yet. Open Model Manager to review size (~317 MB) and download."
            _translationState.update { it.copy(errorMessage = msg) }
            showError(msg)
            return
        }
        _translationState.update {
            it.copy(
                isRunning = true,
                progress = 0.01f,
                message = "Starting IndicTrans2 (eng_Latn → tel_Telu)…",
                errorMessage = null
            )
        }
        TranslationWorker.enqueue(appContext, project.id, mode)
        observeTranslationWork(project.id)
    }

    fun cancelTranslation() {
        val projectId = activeProjectIdFlow.value ?: return
        TranslationWorker.cancel(appContext, projectId)
        showStatus("Cancelling translation…")
    }

    fun downloadTranslationModel(modelId: String = IndicTrans2ModelManager.DEFAULT_ONNX_MODEL_ID) {
        if (translationDownloadJob?.isActive == true) {
            showStatus("A translation model download is already in progress.")
            return
        }
        translationDownloadJob = viewModelScope.launch {
            try {
                when (val result = translationModelManager.downloadModelBundle(modelId)) {
                    is StudioResult.Success -> showStatus("Downloaded & verified IndicTrans2 200M INT8 ONNX bundle.")
                    is StudioResult.Error -> showError(result.message)
                }
            } catch (_: CancellationException) {
                showStatus("Translation model download cancelled; partial files removed.")
            }
        }
    }

    fun cancelTranslationModelDownload() {
        translationDownloadJob?.cancel()
        translationDownloadJob = null
    }

    fun selectTranslationModel(modelId: String) {
        translationModelManager.selectModel(modelId)
    }

    fun deleteTranslationModel(modelId: String) {
        when (val result = translationModelManager.deleteModel(modelId)) {
            is StudioResult.Success -> showStatus("Deleted translation model from app-private storage.")
            is StudioResult.Error -> showError(result.message)
        }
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
            TranslationWorker.cancel(appContext, projectId)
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

    fun setActiveSourceLanguage(sourceLanguage: SourceLanguage) {
        val project = activeProject.value ?: run {
            showError("Create or select a project first.")
            return
        }
        viewModelScope.launch {
            when (
                val result = projectRepository.updateLanguageConfig(
                    projectId = project.id,
                    sourceLanguage = sourceLanguage,
                    languageRegister = project.languageRegister,
                    pacingTolerancePercent = project.pacingTolerancePercent,
                    generateSubtitles = project.generateSubtitles
                )
            ) {
                is StudioResult.Success -> {
                    val profile = RegionalEnglishProfiles.forLanguage(sourceLanguage)
                    val prev = _accentDetectionState.value.result
                    _accentDetectionState.update {
                        it.copy(
                            result = AccentDetectionResult(
                                status = AccentDetectionStatus.MANUAL_OVERRIDE,
                                confidenceTier = prev?.confidenceTier ?: AccentConfidenceTier.UNCERTAIN,
                                detectedAccent = AccentCategory.fromSourceLanguage(sourceLanguage),
                                recommendedSourceLanguage = sourceLanguage,
                                confidence = prev?.confidence ?: 0f,
                                categoryScores = prev?.categoryScores.orEmpty(),
                                outOfSetProbability = prev?.outOfSetProbability ?: 0f,
                                topTwoCandidates = prev?.topTwoCandidates.orEmpty(),
                                audioQuality = prev?.audioQuality,
                                modelId = prev?.modelId,
                                isManualOverride = true,
                                reason = "Manually selected ${sourceLanguage.displayName}. Automatic detection will not override this choice."
                            )
                        )
                    }
                    showStatus("English profile set to ${sourceLanguage.displayName} (${profile.bcp47Code}).")
                }
                is StudioResult.Error -> showError(result.message)
            }
        }
    }

    // --- Phase 3D: Automatic English Accent Detection ---

    fun setAutoAccentEnabled(enabled: Boolean) {
        _autoAccentEnabled.value = enabled
        accentModelManager?.setAutoDetectEnabled(enabled)
        showStatus(
            if (enabled) "Automatic English accent detection enabled."
            else "Manual English accent profile mode enabled."
        )
    }

    fun updateAccentConfig(config: AccentDetectionConfig) {
        accentModelManager?.updateConfig(config)
        showStatus(
            "Updated accent thresholds (High ${(config.highConfidenceThreshold * 100).toInt()}% / " +
                "Med ${(config.mediumConfidenceThreshold * 100).toInt()}%)."
        )
    }

    fun detectAccentForActiveProject(forceRefresh: Boolean = false) {
        val project = activeProject.value ?: run {
            showError("Create or select a project first.")
            return
        }
        val wavAsset = _extractionState.value.extractedAsset ?: run {
            showError("Extract 16 kHz mono WAV audio before running accent detection.")
            return
        }
        val detector = englishAccentDetector ?: return
        if (_accentDetectionState.value.isDetecting) {
            showStatus("Accent detection is already running.")
            return
        }

        val wavFile = File(wavAsset.filePath)
        val cfg = accentConfig.value
        val activeModelId = detector.installedModelId()

        if (!forceRefresh && accentModelManager != null) {
            val cached = accentModelManager.getCachedResult(project.id, wavFile, activeModelId, cfg)
            if (cached != null) {
                _accentDetectionState.value = AccentDetectionUiState(result = cached)
                applyAutoAccentDecisionIfHigh(project, cached)
                showStatus("Loaded cached accent detection result (${cached.status.label}).")
                return
            }
        }

        accentDetectionJob = viewModelScope.launch {
            _accentDetectionState.value = AccentDetectionUiState(
                isDetecting = true,
                progress = 0.02f,
                message = "Verifying English language gate…"
            )
            try {
                val transcriptSample = activeTranscript.value.take(10).joinToString(" ") { it.sourceText }
                val verify = englishLanguageVerifier.verifyEnglish(
                    wavPath = wavAsset.filePath,
                    existingTranscriptText = transcriptSample.ifBlank { null },
                    selectedLanguageHint = project.sourceLanguage.code
                )
                val result = detector.detectAccent(
                    wavPath = wavAsset.filePath,
                    config = cfg,
                    englishVerified = verify.isEnglish,
                    onProgress = { frac, msg ->
                        _accentDetectionState.update {
                            it.copy(isDetecting = true, progress = frac, message = msg)
                        }
                    }
                )
                accentModelManager?.saveCachedResult(project.id, wavFile, activeModelId, cfg, result)
                _accentDetectionState.value = AccentDetectionUiState(
                    isDetecting = false,
                    progress = 1f,
                    message = result.status.label,
                    result = result
                )
                applyAutoAccentDecisionIfHigh(project, result)
                val detectedAccent = result.detectedAccent
                showStatus(
                    if (detectedAccent != null) {
                        "Detected accent: ${detectedAccent.displayName} (${result.confidencePercent}%) — ${result.status.label}."
                    } else {
                        "Accent check: ${result.status.label}."
                    }
                )
            } catch (_: CancellationException) {
                _accentDetectionState.update {
                    it.copy(isDetecting = false, progress = 0f, message = "Accent detection cancelled.")
                }
                showStatus("Accent detection cancelled.")
            }
        }
    }

    private fun applyAutoAccentDecisionIfHigh(project: DubProject, result: AccentDetectionResult) {
        if (result.status == AccentDetectionStatus.AUTO_SELECTED && result.detectedAccent != null) {
            val target = result.recommendedSourceLanguage
            if (project.sourceLanguage != target) {
                viewModelScope.launch {
                    projectRepository.updateLanguageConfig(
                        projectId = project.id,
                        sourceLanguage = target,
                        languageRegister = project.languageRegister,
                        pacingTolerancePercent = project.pacingTolerancePercent,
                        generateSubtitles = project.generateSubtitles
                    )
                }
            }
        } else if (
            result.status == AccentDetectionStatus.LOW_CONFIDENCE_FALLBACK ||
            result.status == AccentDetectionStatus.MIXED_ACCENT_DETECTED ||
            result.status == AccentDetectionStatus.AUDIO_REJECTED ||
            result.status == AccentDetectionStatus.MODEL_NOT_INSTALLED
        ) {
            if (project.sourceLanguage != SourceLanguage.ENGLISH_AUTO) {
                viewModelScope.launch {
                    projectRepository.updateLanguageConfig(
                        projectId = project.id,
                        sourceLanguage = SourceLanguage.ENGLISH_AUTO,
                        languageRegister = project.languageRegister,
                        pacingTolerancePercent = project.pacingTolerancePercent,
                        generateSubtitles = project.generateSubtitles
                    )
                }
            }
        }
    }

    fun confirmDetectedAccent(category: AccentCategory) {
        setActiveSourceLanguage(category.sourceLanguage)
    }

    fun keepAutoDetectAfterDetection() {
        setActiveSourceLanguage(SourceLanguage.ENGLISH_AUTO)
    }

    fun cancelAccentDetection() {
        englishAccentDetector?.cancel()
        accentDetectionJob?.cancel()
        accentDetectionJob = null
    }

    fun importAccentOnnxModel(modelId: String, uri: Uri) {
        val manager = accentModelManager ?: return
        viewModelScope.launch {
            setLoading(true, "Importing offline ONNX accent model…")
            val res = manager.importLocalOnnxModel(modelId, uri)
            setLoading(false)
            when (res) {
                is StudioResult.Success -> showStatus("Imported ${res.data.spec.name} (SHA-256 verified).")
                is StudioResult.Error -> showError(res.message)
            }
        }
    }

    fun selectAccentModel(modelId: String) {
        accentModelManager?.selectModel(modelId)
        showStatus("Selected accent model: $modelId")
    }

    fun deleteAccentModel(modelId: String) {
        val manager = accentModelManager ?: return
        when (val res = manager.deleteModel(modelId)) {
            is StudioResult.Success -> showStatus("Deleted accent model $modelId from app-private storage.")
            is StudioResult.Error -> showError(res.message)
        }
    }

    fun applyApprovedAsrCorrection(suggestion: AsrCorrectionSuggestion) {
        viewModelScope.launch {
            when (
                val result = withContext(Dispatchers.IO) {
                    projectRepository.applyApprovedAsrCorrection(suggestion.segmentId, suggestion.suggestedText)
                }
            ) {
                is StudioResult.Success -> {
                    _dismissedAsrIds.update { it + suggestion.id }
                    showStatus("Applied suggestion. Original Whisper text preserved for one-tap Revert ASR.")
                }
                is StudioResult.Error -> showError(result.message)
            }
        }
    }

    fun dismissAsrSuggestion(suggestionId: String) {
        _dismissedAsrIds.update { it + suggestionId }
    }

    fun revertAsrCorrection(segmentId: String) {
        viewModelScope.launch {
            when (
                val result = withContext(Dispatchers.IO) {
                    projectRepository.revertAsrCorrection(segmentId)
                }
            ) {
                is StudioResult.Success -> showStatus("Reverted segment to original Whisper transcription.")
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
            val existing = existingId?.let { id -> activeTranscript.value.firstOrNull { it.id == id } }
            val cleanTarget = targetText.trim()
            val nextStatus = when {
                existing != null && cleanTarget != existing.targetText && cleanTarget.isNotEmpty() -> TranslationStatus.MANUAL
                existing != null && cleanTarget.isEmpty() -> TranslationStatus.PENDING
                existing != null -> existing.translationStatus
                cleanTarget.isNotEmpty() -> TranslationStatus.MANUAL
                else -> TranslationStatus.PENDING
            }
            val segment = TranscriptSegment(
                id = existingId ?: UUID.randomUUID().toString(),
                projectId = projectId,
                orderIndex = existing?.orderIndex ?: activeTranscript.value.size,
                startMs = startMs,
                endMs = endMs,
                speakerLabel = speakerLabel.trim().ifBlank { "Speaker 1" },
                sourceText = sourceText.trim(),
                targetText = cleanTarget,
                notes = notes.trim(),
                updatedAtEpochMs = System.currentTimeMillis(),
                translationStatus = nextStatus,
                translationError = if (nextStatus == TranslationStatus.MANUAL || nextStatus == TranslationStatus.PENDING) null else existing?.translationError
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
        translationDownloadJob?.cancel()
        transcriptionObserverJob?.cancel()
        translationObserverJob?.cancel()
        accentDetectionJob?.cancel()
        englishAccentDetector?.release()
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
                translationModelManager = container.translationModelManager,
                playerController = container.playerController,
                pipelineRegistry = container.pipelineRegistry,
                translationAdapterRouter = container.translationAdapterRouter,
                accentModelManager = container.accentModelManager,
                englishAccentDetector = container.englishAccentDetector,
                englishLanguageVerifier = container.englishLanguageVerifier
            ) as T
        }
    }
}
