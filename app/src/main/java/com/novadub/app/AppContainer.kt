package com.novadub.app

import android.content.Context
import com.novadub.core.ai.registry.PipelineRegistry
import com.novadub.core.data.repository.ProjectRepository
import com.novadub.core.data.repository.RoomProjectRepository
import com.novadub.core.data.repository.SettingsRepository
import com.novadub.core.data.saf.SafVideoImporter
import com.novadub.core.database.NovaDubDatabase
import com.novadub.core.media.audio.AudioExtractionService
import com.novadub.core.media.player.StudioPlayerController
import com.novadub.core.translation.IndicTrans2ModelManager
import com.novadub.core.translation.OnnxIndicTrans2Engine
import com.novadub.core.whisper.WhisperModelManager
import com.novadub.core.whisper.WhisperTranscriptionService

/**
 * Lightweight, explicit dependency container.
 * Phase 3B wires real offline AI4Bharat IndicTrans2 200M INT8 ONNX Runtime Android
 * translation (pure-Kotlin BPE tokenizer + 18-layer KV-cache) alongside Phase 2
 * MediaExtractor/MediaCodec audio extraction and offline whisper.cpp inference.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val database: NovaDubDatabase = NovaDubDatabase.create(appContext)
    val projectRepository: ProjectRepository = RoomProjectRepository(
        projectDao = database.projectDao(),
        transcriptDao = database.transcriptDao(),
        voiceAssignmentDao = database.voiceAssignmentDao()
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

    init {
        indicTrans2Engine = OnnxIndicTrans2Engine(modelManager = translationModelManager)
    }

    val pipelineRegistry: PipelineRegistry = PipelineRegistry(
        audioExtractor = audioExtractionService,
        speechRecognizer = whisperTranscriptionService,
        translator = indicTrans2Engine
    )
}
