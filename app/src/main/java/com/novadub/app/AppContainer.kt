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
 * Phase 3A adds AI4Bharat IndicTrans2 200M ONNX Runtime Android foundation alongside
 * Phase 2 MediaExtractor/MediaCodec audio extraction and offline whisper.cpp inference.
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
    val translationModelManager: IndicTrans2ModelManager = IndicTrans2ModelManager(appContext)
    val indicTrans2Engine: OnnxIndicTrans2Engine = OnnxIndicTrans2Engine(
        modelManager = translationModelManager
    )
    val pipelineRegistry: PipelineRegistry = PipelineRegistry(
        audioExtractor = audioExtractionService,
        speechRecognizer = whisperTranscriptionService,
        translator = indicTrans2Engine
    )
}
