package com.novadub.app.state

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.novadub.app.AppContainer
import com.novadub.core.model.AsrEngineId
import com.novadub.core.model.CharacterMemoryEntry
import com.novadub.core.model.GlossaryEntry
import com.novadub.core.model.LocalizationStyle
import com.novadub.core.model.ProviderConfig
import com.novadub.core.model.ProviderHealthResult
import com.novadub.core.model.RecommendationDecision
import com.novadub.core.model.StudioResult
import com.novadub.core.model.TranscriptSegment
import com.novadub.core.model.TranslationComparisonEntry
import com.novadub.core.model.TranslationProviderId
import com.novadub.core.model.TranslationRoutingMode
import com.novadub.core.model.VoskModelSpec
import com.novadub.core.multiengine.CompareWithVoskWorker
import com.novadub.core.multiengine.TranslationRecommendationEngine
import com.novadub.core.multiengine.VoskComparisonRecord
import com.novadub.core.multiengine.VoskOfflineAsrAdapter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class VoskComparisonUiState(
    val isRunning: Boolean = false,
    val progress: Float = 0f,
    val message: String = "",
    val errorMessage: String? = null,
    val selectedModelId: String = CompareWithVoskWorker.DEFAULT_VOSK_MODEL_ID,
    val history: List<VoskComparisonRecord> = emptyList(),
    val selectedRecord: VoskComparisonRecord? = null,
    val isDialogVisible: Boolean = false
) {
    val latestRecord: VoskComparisonRecord? get() = selectedRecord ?: history.firstOrNull()
}

/**
 * Isolated controller managing Multi-Engine ASR selection, BYO-key provider configs
 * (Android Keystore encrypted), Silero VAD import, Vosk downloads, auto-recommendation,
 * per-segment translation comparison, and opt-in non-destructive `CompareWithVosk` jobs —
 * keeping StudioViewModel untouched.
 */
class MultiEngineController(
    private val context: Context,
    private val container: AppContainer,
    private val scope: CoroutineScope,
    private val onStatus: (String) -> Unit,
    private val onError: (String) -> Unit
) {
    private val repo = container.providerConfigRepository

    val selectedAsrEngine: StateFlow<AsrEngineId> = repo.selectedAsrEngine
    val routingMode: StateFlow<TranslationRoutingMode> = repo.routingMode
    val manualProvider: StateFlow<TranslationProviderId> = repo.manualProvider
    val providerConfigs: StateFlow<Map<TranslationProviderId, ProviderConfig>> = repo.providerConfigs

    private val _healthResults = MutableStateFlow<Map<TranslationProviderId, ProviderHealthResult>>(emptyMap())
    val healthResults: StateFlow<Map<TranslationProviderId, ProviderHealthResult>> = _healthResults.asStateFlow()

    private val _recommendation = MutableStateFlow<RecommendationDecision?>(null)
    val recommendation: StateFlow<RecommendationDecision?> = _recommendation.asStateFlow()

    private val _sileroInstalled = MutableStateFlow(container.sileroVadEngine.isModelInstalled())
    val sileroInstalled: StateFlow<Boolean> = _sileroInstalled.asStateFlow()

    private val _downloadedVoskIds = MutableStateFlow(container.voskAsrAdapter.installedModelIds().toSet())
    val downloadedVoskIds: StateFlow<Set<String>> = _downloadedVoskIds.asStateFlow()

    private val _comparisonTarget = MutableStateFlow<TranscriptSegment?>(null)
    val comparisonTarget: StateFlow<TranscriptSegment?> = _comparisonTarget.asStateFlow()

    private val _comparisonEntries = MutableStateFlow<List<TranslationComparisonEntry>>(emptyList())
    val comparisonEntries: StateFlow<List<TranslationComparisonEntry>> = _comparisonEntries.asStateFlow()

    private val _isComparing = MutableStateFlow(false)
    val isComparing: StateFlow<Boolean> = _isComparing.asStateFlow()

    private val _voskComparisonState = MutableStateFlow(VoskComparisonUiState())
    val voskComparisonState: StateFlow<VoskComparisonUiState> = _voskComparisonState.asStateFlow()

    private var observedProjectId: String? = null
    private var activeSourceLanguageCode: String = "en-US"
    private var voskHistoryJob: Job? = null
    private var voskWorkJob: Job? = null
    private var userInitiatedVoskJobId: String? = null

    init {
        refreshRecommendation()
        observeVoskWork()
    }

    fun selectAsrEngine(engineId: AsrEngineId) {
        if (engineId == AsrEngineId.SHERPA_ONNX) {
            onStatus("Sherpa-ONNX is evaluated as a contract only until duplicate libonnxruntime.so compatibility is resolved.")
            return
        }
        container.asrEngineRegistry.releaseInactiveEngines(engineId)
        repo.setSelectedAsrEngine(engineId)
        onStatus("Active ASR engine set to ${engineId.displayName}.")
    }

    fun selectRoutingMode(mode: TranslationRoutingMode) {
        repo.setRoutingMode(mode)
        refreshRecommendation()
        onStatus("Translation routing mode: ${mode.displayName}.")
    }

    fun selectManualProvider(providerId: TranslationProviderId) {
        repo.setManualProvider(providerId)
        refreshRecommendation()
        onStatus("Manual translation provider: ${providerId.displayName}.")
    }

    fun saveProviderConfig(config: ProviderConfig, newApiKey: String?) {
        repo.saveProviderConfig(config, newApiKey)
        refreshRecommendation()
        onStatus(
            if (newApiKey != null) "Saved ${config.providerId.displayName} config (API key encrypted in Android Keystore)."
            else "Saved ${config.providerId.displayName} configuration."
        )
    }

    fun clearProviderKey(providerId: TranslationProviderId) {
        repo.clearApiKey(providerId)
        refreshRecommendation()
        onStatus("Cleared stored API key for ${providerId.displayName}.")
    }

    fun testProvider(providerId: TranslationProviderId) {
        val provider = container.translationProviders.firstOrNull { it.providerId == providerId } ?: return
        val cfg = providerConfigs.value[providerId] ?: ProviderConfig(providerId)
        scope.launch {
            onStatus("Checking ${providerId.displayName}…")
            val result = provider.healthCheck(cfg)
            _healthResults.update { it + (providerId to result) }
            refreshRecommendation()
            onStatus("${providerId.displayName}: ${result.message}")
        }
    }

    fun importSileroOnnx(uri: Uri) {
        scope.launch {
            when (val res = container.sileroVadEngine.importLocalOnnx(uri)) {
                is StudioResult.Success -> {
                    _sileroInstalled.value = true
                    onStatus("Imported Silero VAD ONNX (SHA-256: ${res.data.take(12)}…).")
                }
                is StudioResult.Error -> onError(res.message)
            }
        }
    }

    fun deleteSileroOnnx() {
        container.sileroVadEngine.deleteModel()
        _sileroInstalled.value = false
        onStatus("Deleted Silero VAD ONNX model.")
    }

    fun downloadVoskModel(spec: VoskModelSpec) {
        scope.launch(Dispatchers.IO) {
            when (val res = container.voskAsrAdapter.downloadModel(spec) { _, msg -> onStatus(msg) }) {
                is StudioResult.Success -> {
                    _downloadedVoskIds.value = container.voskAsrAdapter.installedModelIds().toSet()
                    onStatus("Downloaded ${spec.displayName}.")
                }
                is StudioResult.Error -> onError(res.message)
            }
        }
    }

    fun deleteVoskModel(modelId: String) {
        container.voskAsrAdapter.deleteModel(modelId)
        _downloadedVoskIds.value = container.voskAsrAdapter.installedModelIds().toSet()
        onStatus("Deleted Vosk model $modelId.")
    }

    // --- Non-destructive CompareWithVosk controls (strictly opt-in; never auto-run) ---

    fun setActiveProject(projectId: String?, sourceLanguageCode: String) {
        activeSourceLanguageCode = sourceLanguageCode
        if (projectId == observedProjectId) return
        observedProjectId = projectId
        voskHistoryJob?.cancel()

        val suggestedModel = CompareWithVoskWorker.defaultModelIdForLanguage(sourceLanguageCode)
        _voskComparisonState.update {
            it.copy(
                selectedModelId = if (it.selectedModelId in VoskOfflineAsrAdapter.VOSK_CATALOG.map { m -> m.id }) {
                    it.selectedModelId
                } else {
                    suggestedModel
                },
                history = emptyList(),
                selectedRecord = null,
                errorMessage = null
            )
        }

        if (projectId != null) {
            voskHistoryJob = scope.launch {
                container.voskComparisonStore.observeForProject(projectId).collect { list ->
                    _voskComparisonState.update { state ->
                        val refreshedSelected = state.selectedRecord?.let { sel ->
                            list.firstOrNull { it.id == sel.id }
                        }
                        state.copy(
                            history = list,
                            selectedRecord = refreshedSelected
                        )
                    }
                }
            }
        }
    }

    fun selectVoskComparisonModel(modelId: String) {
        _voskComparisonState.update { it.copy(selectedModelId = modelId, errorMessage = null) }
    }

    fun startCompareWithVosk(projectId: String, sourceLanguageCode: String) {
        if (_voskComparisonState.value.isRunning) {
            onStatus("A CompareWithVosk job is already running.")
            return
        }
        val wavFile = container.audioExtractionService.defaultOutputFileForProject(projectId)
        if (!wavFile.exists() || wavFile.length() < 44L) {
            val msg = "Extract audio (16 kHz mono WAV) before running CompareWithVosk."
            _voskComparisonState.update { it.copy(errorMessage = msg) }
            onError(msg)
            return
        }
        val modelId = _voskComparisonState.value.selectedModelId
        val spec = VoskOfflineAsrAdapter.VOSK_CATALOG.firstOrNull { it.id == modelId }
        if (spec == null || !container.voskAsrAdapter.isSpecDownloaded(spec)) {
            val msg = "Vosk model '${spec?.displayName ?: modelId}' is not downloaded yet. Download it in Settings → Vosk Offline Models."
            _voskComparisonState.update { it.copy(errorMessage = msg) }
            onError(msg)
            return
        }

        userInitiatedVoskJobId = null
        _voskComparisonState.update {
            it.copy(
                isRunning = true,
                progress = 0.02f,
                message = "Queued CompareWithVosk (${spec.displayName})…",
                errorMessage = null
            )
        }
        CompareWithVoskWorker.enqueue(
            context = context,
            projectId = projectId,
            wavPath = wavFile.absolutePath,
            voskModelId = modelId,
            whisperLanguageCode = sourceLanguageCode
        )
        onStatus("Started offline CompareWithVosk job. Whisper transcript will not be modified.")
    }

    fun cancelCompareWithVosk() {
        CompareWithVoskWorker.cancel(context)
        container.voskAsrAdapter.cancelActiveJob()
        _voskComparisonState.update {
            it.copy(
                isRunning = false,
                progress = 0f,
                message = "Cancelling CompareWithVosk…",
                errorMessage = null
            )
        }
        onStatus("Cancelling CompareWithVosk job.")
    }

    fun openVoskComparisonDialog(record: VoskComparisonRecord? = null) {
        _voskComparisonState.update {
            it.copy(
                selectedRecord = record ?: it.latestRecord,
                isDialogVisible = true
            )
        }
    }

    fun dismissVoskComparisonDialog() {
        _voskComparisonState.update { it.copy(isDialogVisible = false) }
    }

    fun deleteVoskComparison(recordId: String) {
        scope.launch(Dispatchers.IO) {
            container.voskComparisonStore.deleteById(recordId)
            _voskComparisonState.update { state ->
                val remaining = state.history.filterNot { it.id == recordId }
                state.copy(
                    history = remaining,
                    selectedRecord = if (state.selectedRecord?.id == recordId) remaining.firstOrNull() else state.selectedRecord
                )
            }
            onStatus("Deleted Vosk comparison record. Whisper transcript untouched.")
        }
    }

    private fun observeVoskWork() {
        voskWorkJob?.cancel()
        voskWorkJob = scope.launch {
            WorkManager.getInstance(context)
                .getWorkInfosForUniqueWorkFlow(CompareWithVoskWorker.UNIQUE_WORK_NAME)
                .collect { infos ->
                    val info = infos.firstOrNull() ?: return@collect
                    val infoId = info.id.toString()
                    when (info.state) {
                        WorkInfo.State.ENQUEUED,
                        WorkInfo.State.RUNNING -> {
                            userInitiatedVoskJobId = infoId
                            val pct = info.progress.getInt(CompareWithVoskWorker.KEY_PROGRESS_PCT, 0)
                            val msg = info.progress.getString(CompareWithVoskWorker.KEY_MESSAGE)
                                ?: "Running offline Vosk comparison…"
                            _voskComparisonState.update {
                                it.copy(
                                    isRunning = true,
                                    progress = (pct / 100f).coerceIn(0f, 1f),
                                    message = msg,
                                    errorMessage = null
                                )
                            }
                        }
                        WorkInfo.State.SUCCEEDED -> {
                            val msg = info.outputData.getString(CompareWithVoskWorker.KEY_MESSAGE)
                                ?: "Vosk comparison saved."
                            _voskComparisonState.update {
                                it.copy(
                                    isRunning = false,
                                    progress = 1f,
                                    message = msg,
                                    errorMessage = null
                                )
                            }
                            if (userInitiatedVoskJobId == infoId) {
                                userInitiatedVoskJobId = null
                                onStatus(msg)
                            }
                        }
                        WorkInfo.State.FAILED -> {
                            val err = info.outputData.getString(CompareWithVoskWorker.KEY_ERROR)
                                ?: "Vosk comparison failed."
                            _voskComparisonState.update {
                                it.copy(
                                    isRunning = false,
                                    progress = 0f,
                                    message = "",
                                    errorMessage = err
                                )
                            }
                            if (userInitiatedVoskJobId == infoId) {
                                userInitiatedVoskJobId = null
                                onError(err)
                            }
                        }
                        WorkInfo.State.CANCELLED -> {
                            _voskComparisonState.update {
                                it.copy(
                                    isRunning = false,
                                    progress = 0f,
                                    message = "CompareWithVosk cancelled.",
                                    errorMessage = null
                                )
                            }
                            if (userInitiatedVoskJobId == infoId) {
                                userInitiatedVoskJobId = null
                                onStatus("CompareWithVosk cancelled. Whisper transcript untouched.")
                            }
                        }
                        WorkInfo.State.BLOCKED -> Unit
                    }
                }
        }
    }

    fun compareSegment(
        target: TranscriptSegment,
        allSegments: List<TranscriptSegment>,
        glossary: List<GlossaryEntry>,
        characterMemory: List<CharacterMemoryEntry>,
        style: LocalizationStyle
    ) {
        _comparisonTarget.value = target
        _comparisonEntries.value = emptyList()
        _isComparing.value = true
        scope.launch {
            val entries = container.comparisonService.compareSegment(
                targetSegment = target,
                allSegments = allSegments,
                configs = providerConfigs.value,
                glossary = glossary,
                characterMemory = characterMemory,
                style = style,
                sourceLanguageCode = "en",
                targetLanguageCode = "te",
                isOnline = isNetworkConnected()
            )
            _comparisonEntries.value = entries
            _isComparing.value = false
        }
    }

    fun dismissComparison() {
        _comparisonTarget.value = null
        _comparisonEntries.value = emptyList()
        _isComparing.value = false
    }

    fun refreshRecommendation() {
        val latencies = _healthResults.value.mapValues { it.value.latencyMs }
        _recommendation.value = TranslationRecommendationEngine.recommend(
            sourceLanguageCode = "en",
            targetLanguageCode = "te",
            mode = routingMode.value,
            manualProviderId = manualProvider.value,
            configs = providerConfigs.value,
            isOnline = isNetworkConnected(),
            indicTrans2Installed = container.translationModelManager.isModelComplete(),
            lastLatencyMs = latencies
        )
    }

    private fun isNetworkConnected(): Boolean = runCatching {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(false)
}
