package com.novadub.core.data

import com.novadub.core.data.repository.CreateProjectParams
import com.novadub.core.data.repository.RoomProjectRepository
import com.novadub.core.database.dao.ProjectDao
import com.novadub.core.database.dao.TranscriptDao
import com.novadub.core.database.dao.VoiceAssignmentDao
import com.novadub.core.database.entity.ProjectEntity
import com.novadub.core.database.entity.TranscriptSegmentEntity
import com.novadub.core.database.entity.VoiceAssignmentEntity
import com.novadub.core.model.ContentType
import com.novadub.core.model.ExportResolution
import com.novadub.core.model.LanguageRegister
import com.novadub.core.model.ProcessingMode
import com.novadub.core.model.ProjectStatus
import com.novadub.core.model.SourceLanguage
import com.novadub.core.model.StudioErrorCode
import com.novadub.core.model.StudioResult
import com.novadub.core.model.TranscriptSegment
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
    private lateinit var repository: RoomProjectRepository
    private var fakeClock = 1_700_000_000_000L

    @Before
    fun setup() {
        projectDao = FakeProjectDao()
        transcriptDao = FakeTranscriptDao()
        voiceDao = FakeVoiceDao()
        repository = RoomProjectRepository(
            projectDao = projectDao,
            transcriptDao = transcriptDao,
            voiceAssignmentDao = voiceDao,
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
    fun transcriptDeleteRestoreAndRetryReplace_keepsExactCountWithoutDuplicates() = runTest {
        val created = (repository.createProject(CreateProjectParams(title = "Audit Test")) as StudioResult.Success).data
        val s1 = TranscriptSegment("s1", created.id, 0, 0L, 2_000L, "Speaker 1", "One", "", "", fakeClock)
        val s2 = TranscriptSegment("s2", created.id, 1, 2_100L, 4_000L, "Speaker 1", "Two", "", "", fakeClock)
        val s3 = TranscriptSegment("s3", created.id, 2, 4_100L, 6_000L, "Speaker 1", "Three", "", "", fakeClock)

        repository.upsertTranscriptSegment(s1)
        repository.upsertTranscriptSegment(s2)
        repository.upsertTranscriptSegment(s3)
        assertEquals(3, repository.getTranscriptSegments(created.id).size)

        // Delete middle segment -> authoritative DB read returns 2.
        repository.deleteTranscriptSegment("s2")
        assertEquals(2, repository.getTranscriptSegments(created.id).size)

        // Restore middle segment -> authoritative DB read returns 3 in chronological order.
        repository.upsertTranscriptSegment(s2)
        val restored = repository.getTranscriptSegments(created.id)
        assertEquals(3, restored.size)
        assertEquals(listOf("s1", "s2", "s3"), restored.map { it.id })

        // Atomic retry replace -> replaces previous rows with zero duplicates.
        val retryEntities = listOf(
            TranscriptSegmentEntity("r1", created.id, 0, 0L, 2_500L, "Speaker 1", "Retry one", "", "", fakeClock),
            TranscriptSegmentEntity("r2", created.id, 1, 2_600L, 5_000L, "Speaker 1", "Retry two", "", "", fakeClock)
        )
        transcriptDao.replaceSegmentsForProject(created.id, retryEntities)
        val afterRetry = repository.getTranscriptSegments(created.id)
        assertEquals(2, afterRetry.size)
        assertEquals(listOf("r1", "r2"), afterRetry.map { it.id })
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
            store.map { m -> m.values.filter { it.projectId == projectId }.sortedBy { it.startMs } }
        override suspend fun getSegments(projectId: String): List<TranscriptSegmentEntity> =
            store.value.values.filter { it.projectId == projectId }.sortedBy { it.startMs }
        override suspend fun upsertSegment(entity: TranscriptSegmentEntity) { store.value = store.value + (entity.id to entity) }
        override suspend fun upsertSegments(entities: List<TranscriptSegmentEntity>) {
            val next = store.value.toMutableMap()
            entities.forEach { next[it.id] = it }
            store.value = next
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
}
