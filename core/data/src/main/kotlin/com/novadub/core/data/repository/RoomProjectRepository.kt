package com.novadub.core.data.repository

import com.novadub.core.database.dao.CharacterMemoryDao
import com.novadub.core.database.dao.GlossaryDao
import com.novadub.core.database.dao.ProjectDao
import com.novadub.core.database.dao.TranscriptDao
import com.novadub.core.database.dao.VoiceAssignmentDao
import com.novadub.core.database.mapper.toDomain
import com.novadub.core.database.mapper.toEntity
import com.novadub.core.model.CharacterMemoryEntry
import com.novadub.core.model.DubProject
import com.novadub.core.model.ExportSettings
import com.novadub.core.model.GlossaryEntry
import com.novadub.core.model.LanguageRegister
import com.novadub.core.model.LocalizationQualityLevel
import com.novadub.core.model.LocalizationStyle
import com.novadub.core.model.ProcessingMode
import com.novadub.core.model.ProjectStatus
import com.novadub.core.model.SourceLanguage
import com.novadub.core.model.StudioErrorCode
import com.novadub.core.model.StudioResult
import com.novadub.core.model.TranscriptSegment
import com.novadub.core.model.VideoAsset
import com.novadub.core.model.VoiceAssignment
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import java.util.UUID

class RoomProjectRepository(
    private val projectDao: ProjectDao,
    private val transcriptDao: TranscriptDao,
    private val voiceAssignmentDao: VoiceAssignmentDao,
    private val glossaryDao: GlossaryDao? = null,
    private val characterMemoryDao: CharacterMemoryDao? = null,
    private val clock: () -> Long = System::currentTimeMillis
) : ProjectRepository {

    override fun observeProjects(): Flow<List<DubProject>> =
        projectDao.observeAllProjects().map { list -> list.map { it.toDomain() } }

    override fun observeProject(projectId: String): Flow<DubProject?> =
        projectDao.observeProjectById(projectId).map { it?.toDomain() }

    override fun observeTranscriptSegments(projectId: String): Flow<List<TranscriptSegment>> =
        transcriptDao.observeSegments(projectId).map { list -> list.map { it.toDomain() } }

    override fun observeDeletedTranscriptSegments(projectId: String): Flow<List<TranscriptSegment>> =
        transcriptDao.observeDeletedSegments(projectId).map { list -> list.map { it.toDomain() } }

    override fun observeVoiceAssignments(projectId: String): Flow<List<VoiceAssignment>> =
        voiceAssignmentDao.observeAssignments(projectId).map { list -> list.map { it.toDomain() } }

    override fun observeGlossary(projectId: String): Flow<List<GlossaryEntry>> =
        glossaryDao?.observeGlossary(projectId)?.map { list -> list.map { it.toDomain() } } ?: flowOf(emptyList())

    override fun observeCharacterMemory(projectId: String): Flow<List<CharacterMemoryEntry>> =
        characterMemoryDao?.observeCharacterMemory(projectId)?.map { list -> list.map { it.toDomain() } } ?: flowOf(emptyList())

    override suspend fun getProject(projectId: String): DubProject? =
        projectDao.getProjectById(projectId)?.toDomain()

    override suspend fun createProject(params: CreateProjectParams): StudioResult<DubProject> {
        val cleanTitle = params.title.trim()
        if (cleanTitle.isEmpty()) {
            return StudioResult.Error(
                message = "Project title cannot be empty.",
                code = StudioErrorCode.VALIDATION_ERROR
            )
        }
        if (cleanTitle.length > MAX_TITLE_LENGTH) {
            return StudioResult.Error(
                message = "Project title must be $MAX_TITLE_LENGTH characters or fewer.",
                code = StudioErrorCode.VALIDATION_ERROR
            )
        }
        if (params.processingMode == ProcessingMode.HYBRID_OPT_IN && !params.cloudConsentGranted) {
            // Hybrid mode is allowed at creation, but consent remains false until explicitly checked.
        }

        return try {
            val now = clock()
            val initialStatus = if (params.videoAsset != null) {
                ProjectStatus.MEDIA_IMPORTED
            } else {
                ProjectStatus.DRAFT
            }
            val project = DubProject(
                id = UUID.randomUUID().toString(),
                title = cleanTitle,
                description = params.description.trim(),
                contentType = params.contentType,
                sourceLanguage = params.sourceLanguage,
                languageRegister = params.languageRegister,
                processingMode = params.processingMode,
                cloudConsentGranted = if (params.processingMode == ProcessingMode.HYBRID_OPT_IN) {
                    params.cloudConsentGranted
                } else {
                    false
                },
                videoAsset = params.videoAsset,
                exportSettings = ExportSettings(
                    resolution = params.targetResolution,
                    bitrateMbps = params.targetResolution.recommendedBitrateMbps
                ),
                status = initialStatus,
                createdAtEpochMs = now,
                updatedAtEpochMs = now
            )
            projectDao.insertProject(project.toEntity())
            StudioResult.Success(project)
        } catch (ex: Exception) {
            StudioResult.Error(
                message = ex.message ?: "Failed to create project in local database.",
                code = StudioErrorCode.DATABASE_ERROR,
                cause = ex
            )
        }
    }

    override suspend fun renameProject(projectId: String, newTitle: String): StudioResult<Unit> {
        val cleanTitle = newTitle.trim()
        if (cleanTitle.isEmpty()) {
            return StudioResult.Error("Project title cannot be empty.", StudioErrorCode.VALIDATION_ERROR)
        }
        if (cleanTitle.length > MAX_TITLE_LENGTH) {
            return StudioResult.Error(
                "Project title must be $MAX_TITLE_LENGTH characters or fewer.",
                StudioErrorCode.VALIDATION_ERROR
            )
        }
        return try {
            val existing = projectDao.getProjectById(projectId)
                ?: return StudioResult.Error("Project not found.", StudioErrorCode.NOT_FOUND)
            projectDao.renameProject(existing.id, cleanTitle, clock())
            StudioResult.Success(Unit)
        } catch (ex: Exception) {
            StudioResult.Error(ex.message ?: "Failed to rename project.", StudioErrorCode.DATABASE_ERROR, ex)
        }
    }

    override suspend fun deleteProject(projectId: String): StudioResult<Unit> = try {
        projectDao.deleteProjectById(projectId)
        StudioResult.Success(Unit)
    } catch (ex: Exception) {
        StudioResult.Error(ex.message ?: "Failed to delete project.", StudioErrorCode.DATABASE_ERROR, ex)
    }

    override suspend fun duplicateProject(projectId: String): StudioResult<DubProject> = try {
        val original = projectDao.getProjectById(projectId)?.toDomain()
            ?: return StudioResult.Error("Project not found.", StudioErrorCode.NOT_FOUND)
        val now = clock()
        val copy = original.copy(
            id = UUID.randomUUID().toString(),
            title = "${original.title} (Copy)".take(MAX_TITLE_LENGTH),
            createdAtEpochMs = now,
            updatedAtEpochMs = now
        )
        projectDao.insertProject(copy.toEntity())
        // Preserve transcript & voice slot configuration metadata on duplicate.
        transcriptDao.getSegments(projectId).forEach { seg ->
            transcriptDao.upsertSegment(
                seg.copy(id = UUID.randomUUID().toString(), projectId = copy.id, updatedAtEpochMs = now)
            )
        }
        voiceAssignmentDao.getAssignments(projectId).forEach { assign ->
            voiceAssignmentDao.upsertAssignment(
                assign.copy(id = UUID.randomUUID().toString(), projectId = copy.id)
            )
        }
        glossaryDao?.getGlossary(projectId)?.forEach { entry ->
            glossaryDao.upsertEntry(
                entry.copy(id = UUID.randomUUID().toString(), projectId = copy.id, updatedAtEpochMs = now)
            )
        }
        characterMemoryDao?.getCharacterMemory(projectId)?.forEach { mem ->
            characterMemoryDao.upsertMemory(
                mem.copy(id = UUID.randomUUID().toString(), projectId = copy.id, updatedAtEpochMs = now)
            )
        }
        StudioResult.Success(copy)
    } catch (ex: Exception) {
        StudioResult.Error(ex.message ?: "Failed to duplicate project.", StudioErrorCode.DATABASE_ERROR, ex)
    }

    override suspend fun attachVideo(projectId: String, videoAsset: VideoAsset): StudioResult<DubProject> = try {
        val existing = projectDao.getProjectById(projectId)?.toDomain()
            ?: return StudioResult.Error("Project not found.", StudioErrorCode.NOT_FOUND)
        val updated = existing.copy(
            videoAsset = videoAsset.copy(isReadable = true),
            status = ProjectStatus.MEDIA_IMPORTED,
            lastErrorMessage = null,
            isRecoveryAvailable = false,
            updatedAtEpochMs = clock()
        )
        projectDao.updateProject(updated.toEntity())
        StudioResult.Success(updated)
    } catch (ex: Exception) {
        StudioResult.Error(ex.message ?: "Failed to attach video.", StudioErrorCode.DATABASE_ERROR, ex)
    }

    override suspend fun updateLanguageConfig(
        projectId: String,
        sourceLanguage: SourceLanguage,
        languageRegister: LanguageRegister,
        pacingTolerancePercent: Int,
        generateSubtitles: Boolean
    ): StudioResult<DubProject> = try {
        val existing = projectDao.getProjectById(projectId)?.toDomain()
            ?: return StudioResult.Error("Project not found.", StudioErrorCode.NOT_FOUND)
        val updated = existing.copy(
            sourceLanguage = sourceLanguage,
            languageRegister = languageRegister,
            pacingTolerancePercent = pacingTolerancePercent.coerceIn(0, 40),
            generateSubtitles = generateSubtitles,
            updatedAtEpochMs = clock()
        )
        projectDao.updateProject(updated.toEntity())
        StudioResult.Success(updated)
    } catch (ex: Exception) {
        StudioResult.Error(ex.message ?: "Failed to save language settings.", StudioErrorCode.DATABASE_ERROR, ex)
    }

    override suspend fun updateProcessingMode(
        projectId: String,
        processingMode: ProcessingMode,
        cloudConsentGranted: Boolean
    ): StudioResult<DubProject> = try {
        val existing = projectDao.getProjectById(projectId)?.toDomain()
            ?: return StudioResult.Error("Project not found.", StudioErrorCode.NOT_FOUND)
        val updated = existing.copy(
            processingMode = processingMode,
            cloudConsentGranted = processingMode == ProcessingMode.HYBRID_OPT_IN && cloudConsentGranted,
            updatedAtEpochMs = clock()
        )
        projectDao.updateProject(updated.toEntity())
        StudioResult.Success(updated)
    } catch (ex: Exception) {
        StudioResult.Error(ex.message ?: "Failed to update processing mode.", StudioErrorCode.DATABASE_ERROR, ex)
    }

    override suspend fun updateExportSettings(
        projectId: String,
        exportSettings: ExportSettings
    ): StudioResult<DubProject> = try {
        val existing = projectDao.getProjectById(projectId)?.toDomain()
            ?: return StudioResult.Error("Project not found.", StudioErrorCode.NOT_FOUND)
        val nextStatus = if (existing.status == ProjectStatus.MEDIA_IMPORTED) {
            ProjectStatus.EXPORT_CONFIGURED
        } else {
            existing.status
        }
        val updated = existing.copy(
            exportSettings = exportSettings.copy(
                bitrateMbps = exportSettings.bitrateMbps.coerceIn(2, 120),
                originalAudioMixPercent = exportSettings.originalAudioMixPercent.coerceIn(0, 150),
                teluguVoiceMixPercent = exportSettings.teluguVoiceMixPercent.coerceIn(0, 150)
            ),
            status = nextStatus,
            updatedAtEpochMs = clock()
        )
        projectDao.updateProject(updated.toEntity())
        StudioResult.Success(updated)
    } catch (ex: Exception) {
        StudioResult.Error(ex.message ?: "Failed to save export settings.", StudioErrorCode.DATABASE_ERROR, ex)
    }

    override suspend fun markProjectNeedsRecovery(projectId: String, reason: String): StudioResult<Unit> = try {
        val existing = projectDao.getProjectById(projectId)?.toDomain()
            ?: return StudioResult.Error("Project not found.", StudioErrorCode.NOT_FOUND)
        val updated = existing.copy(
            videoAsset = existing.videoAsset?.copy(isReadable = false),
            status = ProjectStatus.NEEDS_RECOVERY,
            lastErrorMessage = reason,
            isRecoveryAvailable = true,
            updatedAtEpochMs = clock()
        )
        projectDao.updateProject(updated.toEntity())
        StudioResult.Success(Unit)
    } catch (ex: Exception) {
        StudioResult.Error(ex.message ?: "Failed to mark project recovery state.", StudioErrorCode.DATABASE_ERROR, ex)
    }

    override suspend fun clearProjectRecovery(projectId: String): StudioResult<Unit> = try {
        val existing = projectDao.getProjectById(projectId)?.toDomain()
            ?: return StudioResult.Error("Project not found.", StudioErrorCode.NOT_FOUND)
        val recoveredStatus = if (existing.hasSourceVideo) ProjectStatus.MEDIA_IMPORTED else ProjectStatus.DRAFT
        val updated = existing.copy(
            videoAsset = existing.videoAsset?.copy(isReadable = true),
            status = recoveredStatus,
            lastErrorMessage = null,
            isRecoveryAvailable = false,
            updatedAtEpochMs = clock()
        )
        projectDao.updateProject(updated.toEntity())
        StudioResult.Success(Unit)
    } catch (ex: Exception) {
        StudioResult.Error(ex.message ?: "Failed to clear recovery flag.", StudioErrorCode.DATABASE_ERROR, ex)
    }

    override suspend fun updateStatus(
        projectId: String,
        status: ProjectStatus,
        errorMessage: String?
    ): StudioResult<Unit> = try {
        projectDao.updateStatus(
            projectId = projectId,
            status = status.name,
            errorMessage = errorMessage,
            recoveryAvailable = status.isAttentionRequired,
            updatedAtEpochMs = clock()
        )
        StudioResult.Success(Unit)
    } catch (ex: Exception) {
        StudioResult.Error(ex.message ?: "Failed to update project status.", StudioErrorCode.DATABASE_ERROR, ex)
    }

    override suspend fun updateLastOpenedScreen(projectId: String, screenRoute: String): StudioResult<Unit> = try {
        projectDao.updateLastOpenedScreen(projectId, screenRoute, clock())
        StudioResult.Success(Unit)
    } catch (ex: Exception) {
        StudioResult.Error(ex.message ?: "Failed to save last screen.", StudioErrorCode.DATABASE_ERROR, ex)
    }

    override suspend fun getTranscriptSegments(projectId: String): List<TranscriptSegment> =
        transcriptDao.getSegments(projectId).map { it.toDomain() }

    override suspend fun getDeletedTranscriptSegments(projectId: String): List<TranscriptSegment> =
        transcriptDao.getDeletedSegments(projectId).map { it.toDomain() }

    override suspend fun getFailedTranscriptSegments(projectId: String): List<TranscriptSegment> =
        transcriptDao.getFailedSegments(projectId).map { it.toDomain() }

    override suspend fun updateSegmentTranslation(
        segmentId: String,
        targetText: String,
        status: com.novadub.core.model.TranslationStatus,
        errorMessage: String?
    ): StudioResult<Unit> = try {
        val affected = transcriptDao.updateSegmentTranslation(
            segmentId = segmentId,
            targetText = targetText,
            translationStatus = status.name,
            translationError = errorMessage,
            updatedAtEpochMs = clock()
        )
        if (affected > 0) {
            StudioResult.Success(Unit)
        } else {
            StudioResult.Error("Transcript segment not found for translation update.", StudioErrorCode.NOT_FOUND)
        }
    } catch (ex: Exception) {
        StudioResult.Error(ex.message ?: "Failed to save translated Telugu text.", StudioErrorCode.DATABASE_ERROR, ex)
    }

    override suspend fun upsertTranscriptSegment(segment: TranscriptSegment): StudioResult<Unit> {
        if (segment.startMs < 0L || segment.endMs <= segment.startMs) {
            return StudioResult.Error(
                "End time must be greater than start time.",
                StudioErrorCode.VALIDATION_ERROR
            )
        }
        if (segment.sourceText.isBlank() && segment.targetText.isBlank()) {
            return StudioResult.Error(
                "Provide either English source text or Telugu translation text.",
                StudioErrorCode.VALIDATION_ERROR
            )
        }
        return try {
            transcriptDao.upsertSegment(segment.copy(updatedAtEpochMs = clock()).toEntity().copy(isDeleted = false, deletedAtEpochMs = null))
            StudioResult.Success(Unit)
        } catch (ex: Exception) {
            StudioResult.Error(ex.message ?: "Failed to save transcript segment.", StudioErrorCode.DATABASE_ERROR, ex)
        }
    }

    override suspend fun deleteTranscriptSegment(segmentId: String): StudioResult<Unit> = try {
        val affected = transcriptDao.softDeleteSegment(segmentId, clock())
        if (affected > 0) {
            StudioResult.Success(Unit)
        } else {
            val existing = transcriptDao.getSegmentById(segmentId)
            if (existing != null && existing.isDeleted) {
                StudioResult.Success(Unit) // Already soft-deleted; idempotent.
            } else {
                StudioResult.Error("Transcript segment not found.", StudioErrorCode.NOT_FOUND)
            }
        }
    } catch (ex: Exception) {
        StudioResult.Error(ex.message ?: "Failed to delete transcript segment.", StudioErrorCode.DATABASE_ERROR, ex)
    }

    override suspend fun restoreTranscriptSegment(segmentId: String): StudioResult<TranscriptSegment> = try {
        val existing = transcriptDao.getSegmentById(segmentId)
            ?: return StudioResult.Error("Deleted transcript segment could not be found in database.", StudioErrorCode.NOT_FOUND)

        val now = clock()
        transcriptDao.restoreSegment(segmentId, now)
        val restored = transcriptDao.getSegmentById(segmentId)
        if (restored == null || restored.isDeleted) {
            StudioResult.Error("Failed to restore segment in local database.", StudioErrorCode.DATABASE_ERROR)
        } else {
            StudioResult.Success(restored.toDomain())
        }
    } catch (ex: Exception) {
        StudioResult.Error(ex.message ?: "Failed to restore transcript segment.", StudioErrorCode.DATABASE_ERROR, ex)
    }

    override suspend fun updateSegmentLocalization(
        segmentId: String,
        targetText: String,
        status: com.novadub.core.model.TranslationStatus,
        errorMessage: String?,
        style: LocalizationStyle,
        quality: LocalizationQualityLevel?,
        qualityIssuesSummary: String?
    ): StudioResult<Unit> = try {
        val affected = transcriptDao.updateSegmentLocalization(
            segmentId = segmentId,
            targetText = targetText,
            translationStatus = status.name,
            translationError = errorMessage,
            localizationStyle = style.name,
            localizationQuality = quality?.name,
            qualityIssuesSummary = qualityIssuesSummary,
            updatedAtEpochMs = clock()
        )
        if (affected > 0) StudioResult.Success(Unit)
        else StudioResult.Error("Transcript segment not found for localization update.", StudioErrorCode.NOT_FOUND)
    } catch (ex: Exception) {
        StudioResult.Error(ex.message ?: "Failed to save localized dialogue.", StudioErrorCode.DATABASE_ERROR, ex)
    }

    override suspend fun applyApprovedAsrCorrection(segmentId: String, correctedText: String): StudioResult<Unit> {
        val clean = correctedText.trim()
        if (clean.isEmpty()) {
            return StudioResult.Error("Corrected transcription text cannot be empty.", StudioErrorCode.VALIDATION_ERROR)
        }
        return try {
            val affected = transcriptDao.applyApprovedAsrCorrection(segmentId, clean, clock())
            if (affected > 0) StudioResult.Success(Unit)
            else StudioResult.Error("Transcript segment not found for ASR correction.", StudioErrorCode.NOT_FOUND)
        } catch (ex: Exception) {
            StudioResult.Error(ex.message ?: "Failed to apply ASR correction.", StudioErrorCode.DATABASE_ERROR, ex)
        }
    }

    override suspend fun revertAsrCorrection(segmentId: String): StudioResult<Unit> = try {
        val affected = transcriptDao.revertAsrCorrection(segmentId, clock())
        if (affected > 0) StudioResult.Success(Unit)
        else StudioResult.Error("No original ASR text stored to revert.", StudioErrorCode.NOT_FOUND)
    } catch (ex: Exception) {
        StudioResult.Error(ex.message ?: "Failed to revert ASR correction.", StudioErrorCode.DATABASE_ERROR, ex)
    }

    override suspend fun upsertVoiceAssignment(assignment: VoiceAssignment): StudioResult<Unit> {
        if (assignment.speakerLabel.isBlank()) {
            return StudioResult.Error("Speaker label cannot be empty.", StudioErrorCode.VALIDATION_ERROR)
        }
        return try {
            voiceAssignmentDao.upsertAssignment(
                assignment.copy(
                    speakerLabel = assignment.speakerLabel.trim(),
                    speechRate = assignment.speechRate.coerceIn(0.6f, 1.5f),
                    pitchOffsetSemitones = assignment.pitchOffsetSemitones.coerceIn(-6f, 6f),
                    gainDb = assignment.gainDb.coerceIn(-12f, 12f)
                ).toEntity()
            )
            StudioResult.Success(Unit)
        } catch (ex: Exception) {
            StudioResult.Error(ex.message ?: "Failed to save voice assignment.", StudioErrorCode.DATABASE_ERROR, ex)
        }
    }

    override suspend fun deleteVoiceAssignment(assignmentId: String): StudioResult<Unit> = try {
        voiceAssignmentDao.deleteAssignmentById(assignmentId)
        StudioResult.Success(Unit)
    } catch (ex: Exception) {
        StudioResult.Error(ex.message ?: "Failed to remove voice assignment.", StudioErrorCode.DATABASE_ERROR, ex)
    }

    override suspend fun getGlossary(projectId: String): List<GlossaryEntry> =
        glossaryDao?.getGlossary(projectId)?.map { it.toDomain() } ?: emptyList()

    override suspend fun upsertGlossaryEntry(entry: GlossaryEntry): StudioResult<Unit> {
        val cleanSource = entry.sourceTerm.trim()
        val cleanTarget = entry.targetTerm.trim()
        if (cleanSource.isEmpty() || cleanTarget.isEmpty()) {
            return StudioResult.Error("Both source term and approved translation are required.", StudioErrorCode.VALIDATION_ERROR)
        }
        val dao = glossaryDao
            ?: return StudioResult.Error("Glossary storage is not initialized.", StudioErrorCode.DATABASE_ERROR)
        return try {
            dao.upsertEntry(
                entry.copy(
                    sourceTerm = cleanSource,
                    targetTerm = cleanTarget,
                    notes = entry.notes.trim(),
                    updatedAtEpochMs = clock()
                ).toEntity()
            )
            StudioResult.Success(Unit)
        } catch (ex: Exception) {
            StudioResult.Error(ex.message ?: "Failed to save glossary entry.", StudioErrorCode.DATABASE_ERROR, ex)
        }
    }

    override suspend fun deleteGlossaryEntry(entryId: String): StudioResult<Unit> {
        val dao = glossaryDao
            ?: return StudioResult.Error("Glossary storage is not initialized.", StudioErrorCode.DATABASE_ERROR)
        return try {
            dao.deleteEntryById(entryId)
            StudioResult.Success(Unit)
        } catch (ex: Exception) {
            StudioResult.Error(ex.message ?: "Failed to delete glossary entry.", StudioErrorCode.DATABASE_ERROR, ex)
        }
    }

    override suspend fun getCharacterMemory(projectId: String): List<CharacterMemoryEntry> =
        characterMemoryDao?.getCharacterMemory(projectId)?.map { it.toDomain() } ?: emptyList()

    override suspend fun upsertCharacterMemory(entry: CharacterMemoryEntry): StudioResult<Unit> {
        val cleanSpeaker = entry.speakerId.trim()
        val cleanName = entry.characterName.trim().ifEmpty { cleanSpeaker }
        if (cleanSpeaker.isEmpty()) {
            return StudioResult.Error("Speaker identifier cannot be empty.", StudioErrorCode.VALIDATION_ERROR)
        }
        val dao = characterMemoryDao
            ?: return StudioResult.Error("Character memory storage is not initialized.", StudioErrorCode.DATABASE_ERROR)
        return try {
            dao.upsertMemory(
                entry.copy(
                    speakerId = cleanSpeaker,
                    characterName = cleanName,
                    relationshipNote = entry.relationshipNote.trim(),
                    preferredAddressForm = entry.preferredAddressForm.trim(),
                    speechPreference = entry.speechPreference.trim(),
                    approvedTerminology = entry.approvedTerminology.trim(),
                    notes = entry.notes.trim(),
                    updatedAtEpochMs = clock()
                ).toEntity()
            )
            StudioResult.Success(Unit)
        } catch (ex: Exception) {
            StudioResult.Error(ex.message ?: "Failed to save character memory.", StudioErrorCode.DATABASE_ERROR, ex)
        }
    }

    override suspend fun deleteCharacterMemory(memoryId: String): StudioResult<Unit> {
        val dao = characterMemoryDao
            ?: return StudioResult.Error("Character memory storage is not initialized.", StudioErrorCode.DATABASE_ERROR)
        return try {
            dao.deleteMemoryById(memoryId)
            StudioResult.Success(Unit)
        } catch (ex: Exception) {
            StudioResult.Error(ex.message ?: "Failed to delete character memory.", StudioErrorCode.DATABASE_ERROR, ex)
        }
    }

    companion object {
        const val MAX_TITLE_LENGTH = 80
    }
}
