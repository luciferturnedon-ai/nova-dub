package com.novadub.core.data.repository

import com.novadub.core.model.CharacterMemoryEntry
import com.novadub.core.model.ContentType
import com.novadub.core.model.DubProject
import com.novadub.core.model.ExportResolution
import com.novadub.core.model.ExportSettings
import com.novadub.core.model.GlossaryEntry
import com.novadub.core.model.LanguageRegister
import com.novadub.core.model.LocalizationQualityLevel
import com.novadub.core.model.LocalizationStyle
import com.novadub.core.model.ProcessingMode
import com.novadub.core.model.ProjectStatus
import com.novadub.core.model.SourceLanguage
import com.novadub.core.model.StudioResult
import com.novadub.core.model.TranscriptSegment
import com.novadub.core.model.VideoAsset
import com.novadub.core.model.VoiceAssignment
import kotlinx.coroutines.flow.Flow

data class CreateProjectParams(
    val title: String,
    val description: String = "",
    val contentType: ContentType = ContentType.SHORT_VIDEO,
    val sourceLanguage: SourceLanguage = SourceLanguage.ENGLISH_US,
    val languageRegister: LanguageRegister = LanguageRegister.CINEMATIC,
    val processingMode: ProcessingMode = ProcessingMode.ON_DEVICE_LOCAL,
    val cloudConsentGranted: Boolean = false,
    val targetResolution: ExportResolution = ExportResolution.FULL_HD_1080P,
    val videoAsset: VideoAsset? = null
)

interface ProjectRepository {
    fun observeProjects(): Flow<List<DubProject>>
    fun observeProject(projectId: String): Flow<DubProject?>
    fun observeTranscriptSegments(projectId: String): Flow<List<TranscriptSegment>>
    fun observeDeletedTranscriptSegments(projectId: String): Flow<List<TranscriptSegment>>
    fun observeVoiceAssignments(projectId: String): Flow<List<VoiceAssignment>>
    fun observeGlossary(projectId: String): Flow<List<GlossaryEntry>>
    fun observeCharacterMemory(projectId: String): Flow<List<CharacterMemoryEntry>>

    suspend fun getProject(projectId: String): DubProject?
    suspend fun createProject(params: CreateProjectParams): StudioResult<DubProject>
    suspend fun renameProject(projectId: String, newTitle: String): StudioResult<Unit>
    suspend fun deleteProject(projectId: String): StudioResult<Unit>
    suspend fun duplicateProject(projectId: String): StudioResult<DubProject>
    suspend fun attachVideo(projectId: String, videoAsset: VideoAsset): StudioResult<DubProject>
    suspend fun updateLanguageConfig(
        projectId: String,
        sourceLanguage: SourceLanguage,
        languageRegister: LanguageRegister,
        pacingTolerancePercent: Int,
        generateSubtitles: Boolean
    ): StudioResult<DubProject>
    suspend fun updateProcessingMode(
        projectId: String,
        processingMode: ProcessingMode,
        cloudConsentGranted: Boolean
    ): StudioResult<DubProject>
    suspend fun updateExportSettings(
        projectId: String,
        exportSettings: ExportSettings
    ): StudioResult<DubProject>
    suspend fun markProjectNeedsRecovery(projectId: String, reason: String): StudioResult<Unit>
    suspend fun clearProjectRecovery(projectId: String): StudioResult<Unit>
    suspend fun updateStatus(
        projectId: String,
        status: ProjectStatus,
        errorMessage: String? = null
    ): StudioResult<Unit>
    suspend fun updateLastOpenedScreen(projectId: String, screenRoute: String): StudioResult<Unit>

    // Transcript CRUD (manual Phase 1 editing, persisted in Room with soft-delete & restore)
    suspend fun getTranscriptSegments(projectId: String): List<TranscriptSegment>
    suspend fun getDeletedTranscriptSegments(projectId: String): List<TranscriptSegment>
    suspend fun getFailedTranscriptSegments(projectId: String): List<TranscriptSegment>
    suspend fun upsertTranscriptSegment(segment: TranscriptSegment): StudioResult<Unit>
    suspend fun updateSegmentTranslation(
        segmentId: String,
        targetText: String,
        status: com.novadub.core.model.TranslationStatus,
        errorMessage: String? = null
    ): StudioResult<Unit>
    suspend fun updateSegmentLocalization(
        segmentId: String,
        targetText: String,
        status: com.novadub.core.model.TranslationStatus,
        errorMessage: String? = null,
        style: LocalizationStyle = LocalizationStyle.CINEMATIC,
        quality: LocalizationQualityLevel? = null,
        qualityIssuesSummary: String? = null
    ): StudioResult<Unit>
    suspend fun applyApprovedAsrCorrection(segmentId: String, correctedText: String): StudioResult<Unit>
    suspend fun revertAsrCorrection(segmentId: String): StudioResult<Unit>
    suspend fun deleteTranscriptSegment(segmentId: String): StudioResult<Unit>
    suspend fun restoreTranscriptSegment(segmentId: String): StudioResult<TranscriptSegment>

    // Character Voice Assignment CRUD
    suspend fun upsertVoiceAssignment(assignment: VoiceAssignment): StudioResult<Unit>
    suspend fun deleteVoiceAssignment(assignmentId: String): StudioResult<Unit>

    // Phase 3C Project Glossary & Character Memory CRUD
    suspend fun getGlossary(projectId: String): List<GlossaryEntry>
    suspend fun upsertGlossaryEntry(entry: GlossaryEntry): StudioResult<Unit>
    suspend fun deleteGlossaryEntry(entryId: String): StudioResult<Unit>
    suspend fun getCharacterMemory(projectId: String): List<CharacterMemoryEntry>
    suspend fun upsertCharacterMemory(entry: CharacterMemoryEntry): StudioResult<Unit>
    suspend fun deleteCharacterMemory(memoryId: String): StudioResult<Unit>
}
