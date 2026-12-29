package com.novadub.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.novadub.core.database.entity.CharacterMemoryEntity
import com.novadub.core.database.entity.GlossaryEntryEntity
import com.novadub.core.database.entity.TranscriptSegmentEntity
import com.novadub.core.database.entity.VoiceAssignmentEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface TranscriptDao {
    @Query("SELECT * FROM transcript_segments WHERE projectId = :projectId AND isDeleted = 0 ORDER BY startMs ASC, orderIndex ASC")
    fun observeSegments(projectId: String): Flow<List<TranscriptSegmentEntity>>

    @Query("SELECT * FROM transcript_segments WHERE projectId = :projectId AND isDeleted = 1 ORDER BY deletedAtEpochMs DESC, startMs ASC, orderIndex ASC")
    fun observeDeletedSegments(projectId: String): Flow<List<TranscriptSegmentEntity>>

    @Query("SELECT * FROM transcript_segments WHERE projectId = :projectId AND isDeleted = 0 ORDER BY startMs ASC, orderIndex ASC")
    suspend fun getSegments(projectId: String): List<TranscriptSegmentEntity>

    @Query("SELECT * FROM transcript_segments WHERE projectId = :projectId AND isDeleted = 1 ORDER BY deletedAtEpochMs DESC, startMs ASC, orderIndex ASC")
    suspend fun getDeletedSegments(projectId: String): List<TranscriptSegmentEntity>

    @Query("SELECT * FROM transcript_segments WHERE projectId = :projectId AND isDeleted = 0 AND translationStatus = 'FAILED' ORDER BY startMs ASC, orderIndex ASC")
    suspend fun getFailedSegments(projectId: String): List<TranscriptSegmentEntity>

    @Query("SELECT * FROM transcript_segments WHERE id = :segmentId LIMIT 1")
    suspend fun getSegmentById(segmentId: String): TranscriptSegmentEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSegment(entity: TranscriptSegmentEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSegments(entities: List<TranscriptSegmentEntity>)

    /**
     * Updates ONLY translated Telugu text, status, and error detail in place.
     * Guarantees segment ID, timestamps, speakerLabel, sourceText, orderIndex, and isDeleted are never modified.
     */
    @Query("UPDATE transcript_segments SET targetText = :targetText, translationStatus = :translationStatus, translationError = :translationError, updatedAtEpochMs = :updatedAtEpochMs WHERE id = :segmentId")
    suspend fun updateSegmentTranslation(
        segmentId: String,
        targetText: String,
        translationStatus: String,
        translationError: String?,
        updatedAtEpochMs: Long
    ): Int

    /**
     * Updates ONLY localization output and quality metadata in place (Phase 3C).
     * Never alters segment ID, timestamps, speakerLabel, sourceText, orderIndex, or isDeleted.
     */
    @Query(
        """
        UPDATE transcript_segments
        SET targetText = :targetText,
            translationStatus = :translationStatus,
            translationError = :translationError,
            localizationStyle = :localizationStyle,
            localizationQuality = :localizationQuality,
            qualityIssuesSummary = :qualityIssuesSummary,
            updatedAtEpochMs = :updatedAtEpochMs
        WHERE id = :segmentId
        """
    )
    suspend fun updateSegmentLocalization(
        segmentId: String,
        targetText: String,
        translationStatus: String,
        translationError: String?,
        localizationStyle: String,
        localizationQuality: String?,
        qualityIssuesSummary: String?,
        updatedAtEpochMs: Long
    ): Int

    /**
     * Applies a user-approved ASR correction while preserving the untouched original Whisper text.
     */
    @Query(
        """
        UPDATE transcript_segments
        SET originalAsrText = COALESCE(originalAsrText, sourceText),
            asrCorrectedText = :correctedText,
            sourceText = :correctedText,
            updatedAtEpochMs = :updatedAtEpochMs
        WHERE id = :segmentId
        """
    )
    suspend fun applyApprovedAsrCorrection(
        segmentId: String,
        correctedText: String,
        updatedAtEpochMs: Long
    ): Int

    /**
     * Reverts a previously approved ASR correction back to the untouched original Whisper text.
     */
    @Query(
        """
        UPDATE transcript_segments
        SET sourceText = originalAsrText,
            asrCorrectedText = NULL,
            updatedAtEpochMs = :updatedAtEpochMs
        WHERE id = :segmentId AND originalAsrText IS NOT NULL
        """
    )
    suspend fun revertAsrCorrection(
        segmentId: String,
        updatedAtEpochMs: Long
    ): Int

    /**
     * Soft-deletes a segment in place so all original metadata (ID, timestamps, speaker, text, orderIndex)
     * survives app restarts and can be restored without risking duplicate IDs.
     */
    @Query("UPDATE transcript_segments SET isDeleted = 1, deletedAtEpochMs = :deletedAtEpochMs, updatedAtEpochMs = :deletedAtEpochMs WHERE id = :segmentId AND isDeleted = 0")
    suspend fun softDeleteSegment(segmentId: String, deletedAtEpochMs: Long): Int

    /**
     * Restores a soft-deleted segment in place, preserving its original ID, timestamps, text, and orderIndex.
     */
    @Query("UPDATE transcript_segments SET isDeleted = 0, deletedAtEpochMs = NULL, updatedAtEpochMs = :updatedAtEpochMs WHERE id = :segmentId")
    suspend fun restoreSegment(segmentId: String, updatedAtEpochMs: Long): Int

    @Query("DELETE FROM transcript_segments WHERE id = :segmentId")
    suspend fun deleteSegmentById(segmentId: String)

    @Query("DELETE FROM transcript_segments WHERE projectId = :projectId")
    suspend fun deleteSegmentsForProject(projectId: String)

    @Transaction
    suspend fun replaceSegmentsForProject(projectId: String, segments: List<TranscriptSegmentEntity>) {
        deleteSegmentsForProject(projectId)
        if (segments.isNotEmpty()) {
            upsertSegments(segments)
        }
    }
}

@Dao
interface VoiceAssignmentDao {
    @Query("SELECT * FROM voice_assignments WHERE projectId = :projectId ORDER BY speakerLabel ASC")
    fun observeAssignments(projectId: String): Flow<List<VoiceAssignmentEntity>>

    @Query("SELECT * FROM voice_assignments WHERE projectId = :projectId ORDER BY speakerLabel ASC")
    suspend fun getAssignments(projectId: String): List<VoiceAssignmentEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAssignment(entity: VoiceAssignmentEntity)

    @Query("DELETE FROM voice_assignments WHERE id = :assignmentId")
    suspend fun deleteAssignmentById(assignmentId: String)
}

@Dao
interface GlossaryDao {
    @Query("SELECT * FROM glossary_entries WHERE projectId = :projectId ORDER BY category ASC, sourceTerm ASC")
    fun observeGlossary(projectId: String): Flow<List<GlossaryEntryEntity>>

    @Query("SELECT * FROM glossary_entries WHERE projectId = :projectId ORDER BY category ASC, sourceTerm ASC")
    suspend fun getGlossary(projectId: String): List<GlossaryEntryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEntry(entity: GlossaryEntryEntity)

    @Query("DELETE FROM glossary_entries WHERE id = :entryId")
    suspend fun deleteEntryById(entryId: String)
}

@Dao
interface CharacterMemoryDao {
    @Query("SELECT * FROM character_memory WHERE projectId = :projectId ORDER BY characterName ASC, speakerId ASC")
    fun observeCharacterMemory(projectId: String): Flow<List<CharacterMemoryEntity>>

    @Query("SELECT * FROM character_memory WHERE projectId = :projectId ORDER BY characterName ASC, speakerId ASC")
    suspend fun getCharacterMemory(projectId: String): List<CharacterMemoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMemory(entity: CharacterMemoryEntity)

    @Query("DELETE FROM character_memory WHERE id = :memoryId")
    suspend fun deleteMemoryById(memoryId: String)
}
