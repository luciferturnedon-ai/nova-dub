package com.novadub.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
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

@Database(
    entities = [
        ProjectEntity::class,
        TranscriptSegmentEntity::class,
        VoiceAssignmentEntity::class,
        GlossaryEntryEntity::class,
        CharacterMemoryEntity::class
    ],
    version = 4,
    exportSchema = true
)
abstract class NovaDubDatabase : RoomDatabase() {
    abstract fun projectDao(): ProjectDao
    abstract fun transcriptDao(): TranscriptDao
    abstract fun voiceAssignmentDao(): VoiceAssignmentDao
    abstract fun glossaryDao(): GlossaryDao
    abstract fun characterMemoryDao(): CharacterMemoryDao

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

        /**
         * Lossless Phase 3C migration adding context-aware cinematic localization metadata,
         * non-destructive ASR correction tracking, project glossary, and character memory tables.
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE transcript_segments ADD COLUMN localizationStyle TEXT NOT NULL DEFAULT 'CINEMATIC'"
                )
                db.execSQL(
                    "ALTER TABLE transcript_segments ADD COLUMN localizationQuality TEXT"
                )
                db.execSQL(
                    "ALTER TABLE transcript_segments ADD COLUMN qualityIssuesSummary TEXT"
                )
                db.execSQL(
                    "ALTER TABLE transcript_segments ADD COLUMN originalAsrText TEXT"
                )
                db.execSQL(
                    "ALTER TABLE transcript_segments ADD COLUMN asrCorrectedText TEXT"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `glossary_entries` (
                        `id` TEXT NOT NULL,
                        `projectId` TEXT NOT NULL,
                        `sourceTerm` TEXT NOT NULL,
                        `targetTerm` TEXT NOT NULL,
                        `category` TEXT NOT NULL,
                        `notes` TEXT NOT NULL,
                        `isUserApproved` INTEGER NOT NULL,
                        `updatedAtEpochMs` INTEGER NOT NULL,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`projectId`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_glossary_entries_projectId` ON `glossary_entries` (`projectId`)"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_glossary_entries_projectId_sourceTerm` ON `glossary_entries` (`projectId`, `sourceTerm`)"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `character_memory` (
                        `id` TEXT NOT NULL,
                        `projectId` TEXT NOT NULL,
                        `speakerId` TEXT NOT NULL,
                        `characterName` TEXT NOT NULL,
                        `relationshipNote` TEXT NOT NULL,
                        `preferredAddressForm` TEXT NOT NULL,
                        `speechPreference` TEXT NOT NULL,
                        `approvedTerminology` TEXT NOT NULL,
                        `notes` TEXT NOT NULL,
                        `updatedAtEpochMs` INTEGER NOT NULL,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`projectId`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_character_memory_projectId` ON `character_memory` (`projectId`)"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_character_memory_projectId_speakerId` ON `character_memory` (`projectId`, `speakerId`)"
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
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .build()
                    .also { instance = it }
            }
    }
}
