package com.novadub.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.novadub.core.database.dao.ProjectDao
import com.novadub.core.database.dao.TranscriptDao
import com.novadub.core.database.dao.VoiceAssignmentDao
import com.novadub.core.database.entity.ProjectEntity
import com.novadub.core.database.entity.TranscriptSegmentEntity
import com.novadub.core.database.entity.VoiceAssignmentEntity

@Database(
    entities = [
        ProjectEntity::class,
        TranscriptSegmentEntity::class,
        VoiceAssignmentEntity::class
    ],
    version = 3,
    exportSchema = true
)
abstract class NovaDubDatabase : RoomDatabase() {
    abstract fun projectDao(): ProjectDao
    abstract fun transcriptDao(): TranscriptDao
    abstract fun voiceAssignmentDao(): VoiceAssignmentDao

    companion object {
        const val DATABASE_NAME = "novadub_studio.db"

        /**
         * Lossless migration preserving all existing projects, transcripts, and voice assignments
         * while enabling Room-persisted soft-delete & restore for transcript segments.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE transcript_segments ADD COLUMN isDeleted INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    "ALTER TABLE transcript_segments ADD COLUMN deletedAtEpochMs INTEGER"
                )
            }
        }

        /**
         * Lossless migration adding per-segment IndicTrans2 translation state & error tracking
         * without modifying any existing Phase 2 IDs, timestamps, speakers, English text, or soft-delete flags.
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE transcript_segments ADD COLUMN translationStatus TEXT NOT NULL DEFAULT 'PENDING'"
                )
                db.execSQL(
                    "ALTER TABLE transcript_segments ADD COLUMN translationError TEXT"
                )
            }
        }

        @Volatile
        private var instance: NovaDubDatabase? = null

        fun create(context: Context): NovaDubDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    NovaDubDatabase::class.java,
                    DATABASE_NAME
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .build()
                    .also { instance = it }
            }
    }
}
