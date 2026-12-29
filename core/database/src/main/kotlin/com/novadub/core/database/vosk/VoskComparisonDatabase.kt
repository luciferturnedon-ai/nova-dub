package com.novadub.core.database.vosk

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

/**
 * Isolated Room entity storing non-destructive Whisper.cpp vs Vosk ASR comparison runs.
 * Stored in a separate database file (`novadub_vosk_comparisons.db`) so existing
 * `NovaDubDatabase` tables, migrations, and transcripts remain completely untouched.
 */
@Entity(
    tableName = "vosk_comparison_records",
    indices = [Index("projectId"), Index("createdAtEpochMs")]
)
data class VoskComparisonEntity(
    @PrimaryKey val id: String,
    val projectId: String,
    val wavPath: String,
    val voskModelId: String,
    val voskLanguageCode: String,
    val whisperLanguageCode: String,
    val whisperSegmentCount: Int,
    val whisperTranscriptText: String,
    val whisperSegmentsJson: String,
    val voskSegmentCount: Int,
    val voskTranscriptText: String,
    val voskSegmentsJson: String,
    val voskProcessingTimeMs: Long,
    val whisperProcessingTimeMs: Long? = null,
    val status: String,
    val errorMessage: String? = null,
    val createdAtEpochMs: Long
)

@Dao
interface VoskComparisonDao {
    @Query("SELECT * FROM vosk_comparison_records WHERE projectId = :projectId ORDER BY createdAtEpochMs DESC")
    fun observeForProject(projectId: String): Flow<List<VoskComparisonEntity>>

    @Query("SELECT * FROM vosk_comparison_records WHERE projectId = :projectId ORDER BY createdAtEpochMs DESC LIMIT 1")
    suspend fun getLatestForProject(projectId: String): VoskComparisonEntity?

    @Query("SELECT * FROM vosk_comparison_records WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): VoskComparisonEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: VoskComparisonEntity)

    @Query("DELETE FROM vosk_comparison_records WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM vosk_comparison_records WHERE projectId = :projectId")
    suspend fun deleteForProject(projectId: String)
}

/**
 * Dedicated additive Room database for optional offline Vosk comparison history.
 * Does not modify or require migrating `novadub_studio.db` (v4).
 */
@Database(
    entities = [VoskComparisonEntity::class],
    version = 1,
    exportSchema = true
)
abstract class VoskComparisonDatabase : RoomDatabase() {
    abstract fun comparisonDao(): VoskComparisonDao

    companion object {
        const val DATABASE_NAME = "novadub_vosk_comparisons.db"

        @Volatile
        private var instance: VoskComparisonDatabase? = null

        fun create(context: Context): VoskComparisonDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    VoskComparisonDatabase::class.java,
                    DATABASE_NAME
                ).build().also { instance = it }
            }
    }
}
