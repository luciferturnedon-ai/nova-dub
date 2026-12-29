package com.novadub.core.data

import com.novadub.core.data.repository.CreateProjectParams
import com.novadub.core.data.repository.RoomProjectRepository
import com.novadub.core.database.dao.CharacterMemoryDao
import com.novadub.core.database.dao.GlossaryDao
import com.novadub.core.database.dao.ProjectDao
import com.novadub.core.database.dao.TranscriptDao
import com.novadub.core.database.dao.VoiceAssignmentDao
import com.novadub.core.database.entity.CharacterMemoryEntity
import com.novadub.core.database.entity.GlossaryEntryEntity
import com.novadub.core.database.entity.ProjectEntity
import com.novadub.core.database.entity.TranscriptSegmentEntity
import com.novadub.core.database.entity.VoiceAssignmentEntity
import com.novadub.core.model.CharacterMemoryEntry
import com.novadub.core.model.ContentType
import com.novadub.core.model.ExportResolution
import com.novadub.core.model.GlossaryCategory
import com.novadub.core.model.GlossaryEntry
import com.novadub.core.model.GlossaryJsonExporter
import com.novadub.core.model.LanguageRegister
import com.novadub.core.model.LocalizationQualityLevel
import com.novadub.core.model.LocalizationStyle
import com.novadub.core.model.ProcessingMode
import com.novadub.core.model.ProjectStatus
import com.novadub.core.model.SourceLanguage
import com.novadub.core.model.StudioErrorCode
import com.novadub.core.model.StudioResult
import com.novadub.core.model.TranscriptSegment
import com.novadub.core.model.TranslationStatus
import com.novadub.core.model.VideoAsset
import com.novadub.core.model.VoiceAssignment
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RoomProjectRepositoryTest {

    private lateinit var projectDao: FakeProjectDao
    private lateinit var transcriptDao: FakeTranscriptDao
    private lateinit var voiceDao: FakeVoiceDao
    private lateinit var glossaryDao: FakeGlossaryDao
    private lateinit var characterMemoryDao: FakeCharacterMemoryDao
    private lateinit var repository: RoomProjectRepository
    private var fakeClock = 1_700_000_000_000L

    @Before
    fun setup() {
        projectDao = FakeProjectDao()
        transcriptDao = FakeTranscriptDao()
        voiceDao = FakeVoiceDao()
        glossaryDao = FakeGlossaryDao()
        characterMemoryDao = FakeCharacterMemoryDao()
        repository = RoomProjectRepository(
            projectDao = projectDao,
            transcriptDao = transcriptDao,
            voiceAssignmentDao = voiceDao,
            glossaryDao = glossaryDao,
            characterMemoryDao = characterMemoryDao,
            clock = { fakeClock++ }
        )
    }

    @Test
    fun createProject_rejectsBlankTitle() = runTest {
        val result = repository.createProject(CreateProjectParams(title = "   "))
        assertTrue(result is StudioResult.Error)
        assertEquals(StudioErrorCode.VALIDATION_ERROR, (result as StudioResult.Error).code)
    }

    @Test
    fun createProject_localModeNeverGrantsCloudConsent() = runTest {
        val result = repository.createProject(
            CreateProjectParams(
                title = "Feature Film Dub",
                contentType = ContentType.FULL_LENGTH_MOVIE,
                processingMode = ProcessingMode.ON_DEVICE_LOCAL,
                cloudConsentGranted = true,
                targetResolution = ExportResolution.ULTRA_HD_4K
            )
        )
        assertTrue(result is StudioResult.Success)
        val project = (result as StudioResult.Success).data
        assertEquals(ProjectStatus.DRAFT, project.status)
        assertFalse(project.cloudConsentGranted)
        assertEquals(ExportResolution.ULTRA_HD_4K, project.exportSettings.resolution)
        assertEquals(35, project.exportSettings.bitrateMbps)
    }

    @Test
    fun attachVideo_updatesStatusAndPreservesMetadata() = runTest {
        val created = (repository.createProject(CreateProjectParams(title = "Trailer")) as StudioResult.Success).data
        val asset = VideoAsset(
            uriString = "content://com.android.providers.media.documents/document/video%3A42",
            displayName = "trailer.mp4",
            mimeType = "video/mp4",
            fileSizeBytes = 50_000_000L,
            durationMs = 125_000L,
            width = 1920,
            height = 1080,
            frameRate = 24f
        )

        val updated = (repository.attachVideo(created.id, asset) as StudioResult.Success).data
        assertEquals(ProjectStatus.MEDIA_IMPORTED, updated.status)
        assertTrue(updated.hasSourceVideo)
        assertEquals("1920x1080", updated.videoAsset?.resolutionLabel)
    }

    @Test
    fun renameAndDeleteProject_worksCorrectly() = runTest {
        val created = (repository.createProject(CreateProjectParams(title = "Old Name")) as StudioResult.Success).data
        val renameRes = repository.renameProject(created.id, "New Telugu Cut")
        assertTrue(renameRes is StudioResult.Success)
        assertEquals("New Telugu Cut", repository.getProject(created.id)?.title)

        val deleteRes = repository.deleteProject(created.id)
        assertTrue(deleteRes is StudioResult.Success)
        assertNull(repository.getProject(created.id))
    }

    @Test
    fun markAndClearRecovery_tracksStateReliably() = runTest {
        val asset = VideoAsset("content://vid/1", "movie.mkv", "video/x-matroska", 1024L, 60_000L, 1280, 720, 30f)
        val created = (repository.createProject(CreateProjectParams(title = "Film", videoAsset = asset)) as StudioResult.Success).data

        repository.markProjectNeedsRecovery(created.id, "Permission revoked")
        val recovering = repository.getProject(created.id)
        assertNotNull(recovering)
        assertEquals(ProjectStatus.NEEDS_RECOVERY, recovering!!.status)
        assertTrue(recovering.isRecoveryAvailable)
        assertFalse(recovering.videoAsset!!.isReadable)

        repository.clearProjectRecovery(created.id)
        val restored = repository.getProject(created.id)!!
        assertEquals(ProjectStatus.MEDIA_IMPORTED, restored.status)
        assertFalse(restored.isRecoveryAvailable)
        assertTrue(restored.videoAsset!!.isReadable)
    }

    @Test
    fun duplicateProject_clonesTranscriptAndVoiceAssignments() = runTest {
        val created = (repository.createProject(CreateProjectParams(title = "Original")) as StudioResult.Success).data
        repository.upsertTranscriptSegment(
            TranscriptSegment(
                id = "seg-1",
                projectId = created.id,
                orderIndex = 0,
                startMs = 1000L,
                endMs = 4000L,
                speakerLabel = "Narrator",
                sourceText = "Welcome to the studio.",
                targetText = "స్టూడియోకు స్వాగతం.",
                notes = "",
                updatedAtEpochMs = fakeClock
            )
        )
        repository.upsertVoiceAssignment(
            VoiceAssignment(
                id = "va-1",
                projectId = created.id,
                speakerLabel = "Narrator",
                voiceProfileId = "te_male_narrator_01",
                voiceDisplayName = "Prasad"
            )
        )

        val copy = (repository.duplicateProject(created.id) as StudioResult.Success).data
        assertNotEquals(created.id, copy.id)
        assertEquals("Original (Copy)", copy.title)
        assertEquals(1, transcriptDao.getSegments(copy.id).size)
        assertEquals(1, voiceDao.getAssignments(copy.id).size)
    }

    @Test
    fun updateLanguageConfig_clampsPacingTolerance() = runTest {
        val created = (repository.createProject(CreateProjectParams(title = "Lang Test")) as StudioResult.Success).data
        val updated = (repository.updateLanguageConfig(
            projectId = created.id,
            sourceLanguage = SourceLanguage.ENGLISH_IN,
            languageRegister = LanguageRegister.CONVERSATIONAL,
            pacingTolerancePercent = 99,
            generateSubtitles = false
        ) as StudioResult.Success).data

        assertEquals(SourceLanguage.ENGLISH_IN, updated.sourceLanguage)
        assertEquals(LanguageRegister.CONVERSATIONAL, updated.languageRegister)
        assertEquals(40, updated.pacingTolerancePercent)
        assertFalse(updated.generateSubtitles)
    }

    @Test
    fun transcriptSegment_validatesTimestampsAndText() = runTest {
        val created = (repository.createProject(CreateProjectParams(title = "Script")) as StudioResult.Success).data
        val badTime = repository.upsertTranscriptSegment(
            TranscriptSegment("s1", created.id, 0, 5000L, 4000L, "Hero", "Hello", "", "", fakeClock)
        )
        assertTrue(badTime is StudioResult.Error)

        val emptyText = repository.upsertTranscriptSegment(
            TranscriptSegment("s2", created.id, 0, 1000L, 2000L, "Hero", " ", " ", "", fakeClock)
        )
        assertTrue(emptyText is StudioResult.Error)
    }

    @Test
    fun deleteRestoreMusicSegment_persistsAcrossRestartAndMatchesSrtAndJsonExports() = runTest {
        val created = (repository.createProject(CreateProjectParams(title = "Music Repro")) as StudioResult.Success).data
        val s1 = TranscriptSegment("seg-1", created.id, 0, 0L, 11_000L, "Speaker 1", "English dialogue one.", "", "", fakeClock)
        val s2 = TranscriptSegment("seg-2", created.id, 1, 11_000L, 25_000L, "Speaker 1", "English dialogue two.", "", "", fakeClock)
        val s3 = TranscriptSegment("seg-3", created.id, 2, 30_000L, 33_000L, "Speaker 1", "[MUSIC]", "సంగీతం", "bg cue", fakeClock)

        repository.upsertTranscriptSegment(s1)
        repository.upsertTranscriptSegment(s2)
        repository.upsertTranscriptSegment(s3)
        assertEquals(3, repository.getTranscriptSegments(created.id).size)

        // Step 1: Delete segment 3 ([MUSIC]) — soft-deleted in Room, NOT wiped.
        assertTrue(repository.deleteTranscriptSegment("seg-3") is StudioResult.Success)
        val activeAfterDelete = repository.getTranscriptSegments(created.id)
        val deletedAfterDelete = repository.getDeletedTranscriptSegments(created.id)
        assertEquals(2, activeAfterDelete.size)
        assertEquals(1, deletedAfterDelete.size)
        assertEquals("seg-3", deletedAfterDelete.first().id)
        assertEquals("[MUSIC]", deletedAfterDelete.first().sourceText)

        // Step 2: Export WITHOUT restoring -> both SRT and JSON must have exactly 2 segments.
        val srtDeleted = com.novadub.core.model.SrtFormatter.format(activeAfterDelete, useTeluguTarget = false)
        val jsonDeleted = com.novadub.core.model.TranscriptJsonExporter.format(created, activeAfterDelete)
        assertEquals(2, srtDeleted.trim().split(Regex("\\r?\\n\\r?\\n")).count { it.isNotBlank() })
        assertTrue(jsonDeleted.contains("\"segmentCount\": 2"))
        assertFalse(srtDeleted.contains("[MUSIC]"))
        assertFalse(jsonDeleted.contains("[MUSIC]"))

        // Step 3: Simulate force-stop and reopen with a brand-new repository over the same DB store.
        val reopenedAfterDelete = RoomProjectRepository(projectDao, transcriptDao, voiceDao) { fakeClock++ }
        assertEquals(2, reopenedAfterDelete.getTranscriptSegments(created.id).size)
        assertEquals(1, reopenedAfterDelete.getDeletedTranscriptSegments(created.id).size)

        // Step 4: Restore segment 3 -> must retain ALL original fields with zero duplicates.
        val restoreResult = reopenedAfterDelete.restoreTranscriptSegment("seg-3")
        assertTrue(restoreResult is StudioResult.Success)
        val restoredSeg = (restoreResult as StudioResult.Success).data
        assertEquals("seg-3", restoredSeg.id)
        assertEquals(30_000L, restoredSeg.startMs)
        assertEquals(33_000L, restoredSeg.endMs)
        assertEquals("Speaker 1", restoredSeg.speakerLabel)
        assertEquals("[MUSIC]", restoredSeg.sourceText)
        assertEquals("సంగీతం", restoredSeg.targetText)
        assertEquals(2, restoredSeg.orderIndex)

        // Restoring again must be idempotent (no duplicate IDs or duplicate rows).
        assertTrue(reopenedAfterDelete.restoreTranscriptSegment("seg-3") is StudioResult.Success)
        assertEquals(3, reopenedAfterDelete.getTranscriptSegments(created.id).size)
        assertEquals(0, reopenedAfterDelete.getDeletedTranscriptSegments(created.id).size)

        // Step 5: Simulate force-stop and reopen after restore -> all 3 segments persist.
        val reopenedAfterRestore = RoomProjectRepository(projectDao, transcriptDao, voiceDao) { fakeClock++ }
        val finalActive = reopenedAfterRestore.getTranscriptSegments(created.id)
        assertEquals(3, finalActive.size)
        assertEquals(listOf("seg-1", "seg-2", "seg-3"), finalActive.map { it.id })
        assertEquals(3, finalActive.map { it.id }.toSet().size)

        // Step 6: Export SRT and JSON after restore -> BOTH contain 3 segments with [MUSIC].
        val srtRestored = com.novadub.core.model.SrtFormatter.format(finalActive, useTeluguTarget = false)
        val jsonRestored = com.novadub.core.model.TranscriptJsonExporter.format(created, finalActive)
        assertEquals(3, srtRestored.trim().split(Regex("\\r?\\n\\r?\\n")).count { it.isNotBlank() })
        assertTrue(srtRestored.contains("00:00:30,000 --> 00:00:33,000"))
        assertTrue(srtRestored.contains("[MUSIC]"))
        assertTrue(jsonRestored.contains("\"segmentCount\": 3"))
        assertEquals(3, Regex("\"id\":").findAll(jsonRestored).count())
        assertTrue(jsonRestored.contains("[MUSIC]"))

        // Step 7: Atomic retry replace clears both active and deleted rows without duplicates.
        val retryEntities = listOf(
            TranscriptSegmentEntity("r1", created.id, 0, 0L, 2_500L, "Speaker 1", "Retry one", "", "", fakeClock),
            TranscriptSegmentEntity("r2", created.id, 1, 2_600L, 5_000L, "Speaker 1", "Retry two", "", "", fakeClock)
        )
        transcriptDao.replaceSegmentsForProject(created.id, retryEntities)
        assertEquals(2, reopenedAfterRestore.getTranscriptSegments(created.id).size)
        assertEquals(0, reopenedAfterRestore.getDeletedTranscriptSegments(created.id).size)
    }

    @Test
    fun phase3c_glossaryCharacterMemoryLocalizationAndAsrRevert_persistAndExportCleanly() = runTest {
        val created = (repository.createProject(CreateProjectParams(title = "Cinema Cut")) as StudioResult.Success).data
        val seg = TranscriptSegment("c1", created.id, 0, 1_500L, 5_000L, "Hero", "One must rest for the occasion.", "", "[Scene: Hall]", fakeClock)
        assertTrue(repository.upsertTranscriptSegment(seg) is StudioResult.Success)

        // Glossary CRUD & export
        val entry = GlossaryEntry("g1", created.id, "Arjun", "అర్జున్ గారు", GlossaryCategory.CHARACTER_NAME, "Lead", true, fakeClock)
        assertTrue(repository.upsertGlossaryEntry(entry) is StudioResult.Success)
        assertEquals(1, repository.getGlossary(created.id).size)
        val glossaryJson = GlossaryJsonExporter.format(created, repository.getGlossary(created.id))
        assertTrue(glossaryJson.contains("\"entryCount\": 1"))
        assertTrue(glossaryJson.contains("అర్జున్ గారు"))

        // Character memory CRUD
        val mem = CharacterMemoryEntry("m1", created.id, "Hero", "Arjun", "Mentor", "నువ్వు", "Crisp cinematic", "", "", fakeClock)
        assertTrue(repository.upsertCharacterMemory(mem) is StudioResult.Success)
        assertEquals("నువ్వు", repository.getCharacterMemory(created.id).single().preferredAddressForm)

        // Targeted localization update preserves ID, timestamps, speaker, sourceText, orderIndex
        assertTrue(
            repository.updateSegmentLocalization(
                segmentId = "c1",
                targetText = "సందర్భానికి తగ్గట్టు రెడీ అవ్వాలి.",
                status = TranslationStatus.TRANSLATED,
                errorMessage = null,
                style = LocalizationStyle.CINEMATIC,
                quality = LocalizationQualityLevel.GOOD,
                qualityIssuesSummary = null
            ) is StudioResult.Success
        )
        val localized = repository.getTranscriptSegments(created.id).single()
        assertEquals(1_500L, localized.startMs)
        assertEquals(5_000L, localized.endMs)
        assertEquals("Hero", localized.speakerLabel)
        assertEquals("One must rest for the occasion.", localized.sourceText)
        assertEquals(LocalizationStyle.CINEMATIC, localized.localizationStyle)
        assertEquals(LocalizationQualityLevel.GOOD, localized.localizationQuality)

        // Non-destructive ASR apply & revert preserves original Whisper text
        assertTrue(repository.applyApprovedAsrCorrection("c1", "One must dress for the occasion.") is StudioResult.Success)
        val corrected = repository.getTranscriptSegments(created.id).single()
        assertEquals("One must dress for the occasion.", corrected.sourceText)
        assertEquals("One must rest for the occasion.", corrected.originalAsrText)
        assertTrue(corrected.hasAppliedAsrCorrection)

        // Duplicate project copies glossary and character memory
        val copy = (repository.duplicateProject(created.id) as StudioResult.Success).data
        assertEquals(1, repository.getGlossary(copy.id).size)
        assertEquals(1, repository.getCharacterMemory(copy.id).size)

        // Revert ASR restores untouched original Whisper line
        assertTrue(repository.revertAsrCorrection("c1") is StudioResult.Success)
        val reverted = repository.getTranscriptSegments(created.id).single()
        assertEquals("One must rest for the occasion.", reverted.sourceText)
        assertNull(reverted.asrCorrectedText)

        // SRT & JSON exports reflect localized dialogue & exact segment count
        val srt = com.novadub.core.model.SrtFormatter.format(listOf(reverted), useTeluguTarget = true)
        assertTrue(srt.contains("సందర్భానికి తగ్గట్టు రెడీ అవ్వాలి."))
        val json = com.novadub.core.model.TranscriptJsonExporter.format(created, listOf(reverted))
        assertTrue(json.contains("\"segmentCount\": 1"))
        assertTrue(json.contains("\"localizationStyle\": \"CINEMATIC\""))
        assertTrue(json.contains("\"localizationQuality\": \"GOOD\""))

        // Delete glossary & character memory cleanly
        assertTrue(repository.deleteGlossaryEntry("g1") is StudioResult.Success)
        assertTrue(repository.deleteCharacterMemory("m1") is StudioResult.Success)
        assertTrue(repository.getGlossary(created.id).isEmpty())
        assertTrue(repository.getCharacterMemory(created.id).isEmpty())
    }

    // Minimal in-memory Room DAO fakes for fast deterministic JVM tests.
    private class FakeProjectDao : ProjectDao {
        private val store = MutableStateFlow<Map<String, ProjectEntity>>(emptyMap())

        override fun observeAllProjects(): Flow<List<ProjectEntity>> =
            store.map { it.values.sortedByDescending { e -> e.updatedAtEpochMs } }

        override fun observeProjectById(projectId: String): Flow<ProjectEntity?> =
            store.map { it[projectId] }

        override suspend fun getProjectById(projectId: String): ProjectEntity? = store.value[projectId]
        override suspend fun getAllProjects(): List<ProjectEntity> = store.value.values.toList()
        override suspend fun insertProject(entity: ProjectEntity) { store.value = store.value + (entity.id to entity) }
        override suspend fun updateProject(entity: ProjectEntity) { store.value = store.value + (entity.id to entity) }

        override suspend fun renameProject(projectId: String, title: String, updatedAtEpochMs: Long) {
            store.value[projectId]?.let {
                store.value = store.value + (projectId to it.copy(title = title, updatedAtEpochMs = updatedAtEpochMs))
            }
        }

        override suspend fun updateStatus(
            projectId: String,
            status: String,
            errorMessage: String?,
            recoveryAvailable: Boolean,
            updatedAtEpochMs: Long
        ) {
            store.value[projectId]?.let {
                store.value = store.value + (projectId to it.copy(
                    status = status,
                    lastErrorMessage = errorMessage,
                    isRecoveryAvailable = recoveryAvailable,
                    updatedAtEpochMs = updatedAtEpochMs
                ))
            }
        }

        override suspend fun updateLastOpenedScreen(projectId: String, screen: String, updatedAtEpochMs: Long) {
            store.value[projectId]?.let {
                store.value = store.value + (projectId to it.copy(lastOpenedScreen = screen, updatedAtEpochMs = updatedAtEpochMs))
            }
        }

        override suspend fun deleteProjectById(projectId: String) { store.value = store.value - projectId }
        override suspend fun countProjects(): Int = store.value.size
    }

    private class FakeTranscriptDao : TranscriptDao {
        private val store = MutableStateFlow<Map<String, TranscriptSegmentEntity>>(emptyMap())
        override fun observeSegments(projectId: String): Flow<List<TranscriptSegmentEntity>> =
            store.map { m ->
                m.values.filter { it.projectId == projectId && !it.isDeleted }
                    .sortedWith(compareBy({ it.startMs }, { it.orderIndex }))
            }
        override fun observeDeletedSegments(projectId: String): Flow<List<TranscriptSegmentEntity>> =
            store.map { m ->
                m.values.filter { it.projectId == projectId && it.isDeleted }
                    .sortedWith(compareByDescending<TranscriptSegmentEntity> { it.deletedAtEpochMs ?: 0L }.thenBy { it.startMs })
            }
        override suspend fun getSegments(projectId: String): List<TranscriptSegmentEntity> =
            store.value.values.filter { it.projectId == projectId && !it.isDeleted }
                .sortedWith(compareBy({ it.startMs }, { it.orderIndex }))
        override suspend fun getDeletedSegments(projectId: String): List<TranscriptSegmentEntity> =
            store.value.values.filter { it.projectId == projectId && it.isDeleted }
                .sortedWith(compareByDescending<TranscriptSegmentEntity> { it.deletedAtEpochMs ?: 0L }.thenBy { it.startMs })
        override suspend fun getFailedSegments(projectId: String): List<TranscriptSegmentEntity> =
            store.value.values.filter { it.projectId == projectId && !it.isDeleted && it.translationStatus == "FAILED" }
                .sortedWith(compareBy({ it.startMs }, { it.orderIndex }))
        override suspend fun getSegmentById(segmentId: String): TranscriptSegmentEntity? = store.value[segmentId]
        override suspend fun upsertSegment(entity: TranscriptSegmentEntity) { store.value = store.value + (entity.id to entity) }
        override suspend fun upsertSegments(entities: List<TranscriptSegmentEntity>) {
            val next = store.value.toMutableMap()
            entities.forEach { next[it.id] = it }
            store.value = next
        }
        override suspend fun updateSegmentTranslation(
            segmentId: String,
            targetText: String,
            translationStatus: String,
            translationError: String?,
            updatedAtEpochMs: Long
        ): Int {
            val current = store.value[segmentId] ?: return 0
            store.value = store.value + (segmentId to current.copy(
                targetText = targetText,
                translationStatus = translationStatus,
                translationError = translationError,
                updatedAtEpochMs = updatedAtEpochMs
            ))
            return 1
        }
        override suspend fun updateSegmentLocalization(
            segmentId: String,
            targetText: String,
            translationStatus: String,
            translationError: String?,
            localizationStyle: String,
            localizationQuality: String?,
            qualityIssuesSummary: String?,
            updatedAtEpochMs: Long
        ): Int {
            val current = store.value[segmentId] ?: return 0
            store.value = store.value + (segmentId to current.copy(
                targetText = targetText,
                translationStatus = translationStatus,
                translationError = translationError,
                localizationStyle = localizationStyle,
                localizationQuality = localizationQuality,
                qualityIssuesSummary = qualityIssuesSummary,
                updatedAtEpochMs = updatedAtEpochMs
            ))
            return 1
        }
        override suspend fun applyApprovedAsrCorrection(
            segmentId: String,
            correctedText: String,
            updatedAtEpochMs: Long
        ): Int {
            val current = store.value[segmentId] ?: return 0
            store.value = store.value + (segmentId to current.copy(
                originalAsrText = current.originalAsrText ?: current.sourceText,
                asrCorrectedText = correctedText,
                sourceText = correctedText,
                updatedAtEpochMs = updatedAtEpochMs
            ))
            return 1
        }
        override suspend fun revertAsrCorrection(
            segmentId: String,
            updatedAtEpochMs: Long
        ): Int {
            val current = store.value[segmentId] ?: return 0
            val orig = current.originalAsrText ?: return 0
            store.value = store.value + (segmentId to current.copy(
                sourceText = orig,
                asrCorrectedText = null,
                updatedAtEpochMs = updatedAtEpochMs
            ))
            return 1
        }
        override suspend fun softDeleteSegment(segmentId: String, deletedAtEpochMs: Long): Int {
            val current = store.value[segmentId] ?: return 0
            if (current.isDeleted) return 0
            store.value = store.value + (segmentId to current.copy(isDeleted = true, deletedAtEpochMs = deletedAtEpochMs, updatedAtEpochMs = deletedAtEpochMs))
            return 1
        }
        override suspend fun restoreSegment(segmentId: String, updatedAtEpochMs: Long): Int {
            val current = store.value[segmentId] ?: return 0
            store.value = store.value + (segmentId to current.copy(isDeleted = false, deletedAtEpochMs = null, updatedAtEpochMs = updatedAtEpochMs))
            return 1
        }
        override suspend fun deleteSegmentById(segmentId: String) { store.value = store.value - segmentId }
        override suspend fun deleteSegmentsForProject(projectId: String) {
            store.value = store.value.filterValues { it.projectId != projectId }
        }
    }

    private class FakeVoiceDao : VoiceAssignmentDao {
        private val store = MutableStateFlow<Map<String, VoiceAssignmentEntity>>(emptyMap())
        override fun observeAssignments(projectId: String): Flow<List<VoiceAssignmentEntity>> =
            store.map { m -> m.values.filter { it.projectId == projectId } }
        override suspend fun getAssignments(projectId: String): List<VoiceAssignmentEntity> =
            store.value.values.filter { it.projectId == projectId }
        override suspend fun upsertAssignment(entity: VoiceAssignmentEntity) { store.value = store.value + (entity.id to entity) }
        override suspend fun deleteAssignmentById(assignmentId: String) { store.value = store.value - assignmentId }
    }

    private class FakeGlossaryDao : GlossaryDao {
        private val store = MutableStateFlow<Map<String, GlossaryEntryEntity>>(emptyMap())
        override fun observeGlossary(projectId: String): Flow<List<GlossaryEntryEntity>> =
            store.map { m -> m.values.filter { it.projectId == projectId } }
        override suspend fun getGlossary(projectId: String): List<GlossaryEntryEntity> =
            store.value.values.filter { it.projectId == projectId }
        override suspend fun upsertEntry(entity: GlossaryEntryEntity) { store.value = store.value + (entity.id to entity) }
        override suspend fun deleteEntryById(entryId: String) { store.value = store.value - entryId }
    }

    private class FakeCharacterMemoryDao : CharacterMemoryDao {
        private val store = MutableStateFlow<Map<String, CharacterMemoryEntity>>(emptyMap())
        override fun observeCharacterMemory(projectId: String): Flow<List<CharacterMemoryEntity>> =
            store.map { m -> m.values.filter { it.projectId == projectId } }
        override suspend fun getCharacterMemory(projectId: String): List<CharacterMemoryEntity> =
            store.value.values.filter { it.projectId == projectId }
        override suspend fun upsertMemory(entity: CharacterMemoryEntity) { store.value = store.value + (entity.id to entity) }
        override suspend fun deleteMemoryById(memoryId: String) { store.value = store.value - memoryId }
    }
}
