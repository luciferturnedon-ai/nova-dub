package com.novadub.app

import android.content.Context
import com.novadub.core.ai.registry.PipelineRegistry
import com.novadub.core.data.repository.ProjectRepository
import com.novadub.core.data.repository.RoomProjectRepository
import com.novadub.core.data.repository.SettingsRepository
import com.novadub.core.data.saf.SafVideoImporter
import com.novadub.core.database.NovaDubDatabase
import com.novadub.core.database.vosk.VoskComparisonDatabase
import com.novadub.core.media.audio.AudioExtractionService
import com.novadub.core.media.player.StudioPlayerController
import com.novadub.core.accent.AccentModelManager
import com.novadub.core.accent.DefaultEnglishLanguageVerifier
import com.novadub.core.accent.OnnxEnglishAccentDetector
import com.novadub.core.ai.multiengine.AsrEngineRegistry
import com.novadub.core.ai.multiengine.TranslationProvider
import com.novadub.core.model.TranslationProviderId
import com.novadub.core.multiengine.DefaultLanguageIdentificationEngine
import com.novadub.core.multiengine.GoogleTranslateApiProvider
import com.novadub.core.multiengine.IndicTrans2ProviderAdapter
import com.novadub.core.multiengine.MicrosoftTranslatorApiProvider
import com.novadub.core.multiengine.MultiEngineComparisonService
import com.novadub.core.multiengine.OpenAiCompatibleLlmProvider
import com.novadub.core.multiengine.ProviderConfigRepository
import com.novadub.core.multiengine.RoomVoskComparisonStore
import com.novadub.core.multiengine.SherpaOnnxContractAdapter
import com.novadub.core.multiengine.SileroVadEngine
import com.novadub.core.multiengine.VoskOfflineAsrAdapter
import com.novadub.core.multiengine.WhisperCppMultiEngineAdapter
import com.novadub.core.translation.IndicTrans2ModelManager
import com.novadub.core.translation.IndicTrans2OnnxAdapter
import com.novadub.core.translation.NllbOfflineAdapter
import com.novadub.core.translation.OnnxIndicTrans2Engine
import com.novadub.core.translation.OptionalCloudProviderAdapter
import com.novadub.core.translation.TranslationAdapterRouter
import com.novadub.core.whisper.WhisperModelManager
import com.novadub.core.whisper.WhisperTranscriptionService

/**
 * Lightweight, explicit dependency container.
 * Preserves Phase 2 whisper.cpp, Phase 3B IndicTrans2 200M INT8 ONNX, Phase 3C localization,
 * and Phase 3D accent detection untouched while adding pluggable multi-engine ASR/LID/VAD/BYO-key providers.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val database: NovaDubDatabase = NovaDubDatabase.create(appContext)
    val projectRepository: ProjectRepository = RoomProjectRepository(
        projectDao = database.projectDao(),
        transcriptDao = database.transcriptDao(),
        voiceAssignmentDao = database.voiceAssignmentDao(),
        glossaryDao = database.glossaryDao(),
        characterMemoryDao = database.characterMemoryDao()
    )
    val settingsRepository: SettingsRepository = SettingsRepository(appContext)
    val safVideoImporter: SafVideoImporter = SafVideoImporter(appContext)
    val playerController: StudioPlayerController = StudioPlayerController(appContext)
    val audioExtractionService: AudioExtractionService = AudioExtractionService(appContext)
    val whisperModelManager: WhisperModelManager = WhisperModelManager(appContext)
    val whisperTranscriptionService: WhisperTranscriptionService = WhisperTranscriptionService(
        modelManager = whisperModelManager
    )
    lateinit var indicTrans2Engine: OnnxIndicTrans2Engine
        private set
    val translationModelManager: IndicTrans2ModelManager = IndicTrans2ModelManager(
        context = appContext,
        onBeforeDelete = {
            if (::indicTrans2Engine.isInitialized) indicTrans2Engine.release()
        }
    )
    lateinit var englishAccentDetector: OnnxEnglishAccentDetector
        private set
    val accentModelManager: AccentModelManager = AccentModelManager(
        context = appContext,
        onBeforeDelete = {
            if (::englishAccentDetector.isInitialized) englishAccentDetector.release()
        }
    )
    val englishLanguageVerifier: DefaultEnglishLanguageVerifier = DefaultEnglishLanguageVerifier()
    val providerConfigRepository: ProviderConfigRepository = ProviderConfigRepository(appContext)
    val voskAsrAdapter: VoskOfflineAsrAdapter = VoskOfflineAsrAdapter(appContext)
    val voskComparisonDatabase: VoskComparisonDatabase = VoskComparisonDatabase.create(appContext)
    val voskComparisonStore: RoomVoskComparisonStore = RoomVoskComparisonStore(voskComparisonDatabase.comparisonDao())
    val asrEngineRegistry: AsrEngineRegistry = AsrEngineRegistry(
        adapters = listOf(
            WhisperCppMultiEngineAdapter(whisperTranscriptionService),
            voskAsrAdapter,
            SherpaOnnxContractAdapter()
        )
    )
    val lidEngine: DefaultLanguageIdentificationEngine = DefaultLanguageIdentificationEngine()
    val sileroVadEngine: SileroVadEngine = SileroVadEngine(appContext)
    val translationProviders: List<TranslationProvider>
    val comparisonService: MultiEngineComparisonService
    val translationAdapterRouter: TranslationAdapterRouter

    init {
        indicTrans2Engine = OnnxIndicTrans2Engine(modelManager = translationModelManager)
        englishAccentDetector = OnnxEnglishAccentDetector(modelManager = accentModelManager)
        val keyLookup: (TranslationProviderId) -> String? = { pid -> providerConfigRepository.keyStore.getApiKey(pid) }
        translationProviders = listOf(
            IndicTrans2ProviderAdapter(indicTrans2Engine),
            OpenAiCompatibleLlmProvider(TranslationProviderId.QWEN, keyLookup),
            OpenAiCompatibleLlmProvider(TranslationProviderId.DEEPSEEK, keyLookup),
            OpenAiCompatibleLlmProvider(TranslationProviderId.GLM, keyLookup),
            GoogleTranslateApiProvider(keyLookup),
            MicrosoftTranslatorApiProvider(keyLookup)
        )
        comparisonService = MultiEngineComparisonService(providers = translationProviders)
        translationAdapterRouter = TranslationAdapterRouter(
            adapters = listOf(
                IndicTrans2OnnxAdapter(indicTrans2Engine),
                NllbOfflineAdapter(),
                OptionalCloudProviderAdapter(
                    endpointProvider = { settingsRepository.settings.value.optionalCloudEndpoint },
                    consentGrantedProvider = { settingsRepository.settings.value.globalCloudUploadConsent }
                )
            )
        )
    }

    val pipelineRegistry: PipelineRegistry = PipelineRegistry(
        audioExtractor = audioExtractionService,
        speechRecognizer = whisperTranscriptionService,
        translator = indicTrans2Engine
    )
}
