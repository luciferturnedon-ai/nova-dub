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
import com.novadub.core.whisper.WhisperModelManager
import com.novadub.core.whisper.WhisperTranscriptionService

/**
 * Lightweight, explicit dependency container.
 * Phase 2 wires real Android MediaExtractor/MediaCodec audio extraction and
 * offline ggml-org/whisper.cpp inference while keeping Telugu translation/TTS
 * cleanly deferred behind interfaces for Phase 3+.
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
    val pipelineRegistry: PipelineRegistry = PipelineRegistry(
        audioExtractor = audioExtractionService,
        speechRecognizer = whisperTranscriptionService
    )
}
