package com.novadub.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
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
