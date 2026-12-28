package com.novadub.app

import android.content.Context
import com.novadub.core.ai.registry.PipelineRegistry
import com.novadub.core.data.repository.ProjectRepository
import com.novadub.core.data.repository.RoomProjectRepository
import com.novadub.core.data.repository.SettingsRepository
import com.novadub.core.data.saf.SafVideoImporter
import com.novadub.core.database.NovaDubDatabase
import com.novadub.core.media.player.StudioPlayerController

/**
 * Lightweight, explicit dependency container for Phase 1.
 * Avoids unnecessary reflection/annotation-processor overhead while keeping modules cleanly decoupled.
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
    val pipelineRegistry: PipelineRegistry = PipelineRegistry()
}
