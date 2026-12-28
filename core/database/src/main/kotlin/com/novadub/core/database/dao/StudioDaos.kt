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
    @Query("SELECT * FROM transcript_segments WHERE projectId = :projectId ORDER BY startMs ASC, orderIndex ASC")
    fun observeSegments(projectId: String): Flow<List<TranscriptSegmentEntity>>

    @Query("SELECT * FROM transcript_segments WHERE projectId = :projectId ORDER BY startMs ASC, orderIndex ASC")
    suspend fun getSegments(projectId: String): List<TranscriptSegmentEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSegment(entity: TranscriptSegmentEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSegments(entities: List<TranscriptSegmentEntity>)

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
