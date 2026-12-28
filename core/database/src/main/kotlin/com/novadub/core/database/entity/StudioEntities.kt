package com.novadub.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "transcript_segments",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("projectId"), Index(value = ["projectId", "startMs"])]
)
data class TranscriptSegmentEntity(
    @PrimaryKey val id: String,
    val projectId: String,
    val orderIndex: Int,
    val startMs: Long,
    val endMs: Long,
    val speakerLabel: String,
    val sourceText: String,
    val targetText: String,
    val notes: String,
    val updatedAtEpochMs: Long,
    @ColumnInfo(defaultValue = "0") val isDeleted: Boolean = false,
    val deletedAtEpochMs: Long? = null,
    @ColumnInfo(defaultValue = "'PENDING'") val translationStatus: String = "PENDING",
    val translationError: String? = null
)

@Entity(
    tableName = "voice_assignments",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("projectId"), Index(value = ["projectId", "speakerLabel"], unique = true)]
)
data class VoiceAssignmentEntity(
    @PrimaryKey val id: String,
    val projectId: String,
    val speakerLabel: String,
    val voiceProfileId: String,
    val voiceDisplayName: String,
    val speechRate: Float,
    val pitchOffsetSemitones: Float,
    val gainDb: Float,
    val isLocked: Boolean,
    val notes: String
)
