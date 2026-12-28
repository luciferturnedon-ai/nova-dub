package com.novadub.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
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
    version = 1,
    exportSchema = true
)
abstract class NovaDubDatabase : RoomDatabase() {
    abstract fun projectDao(): ProjectDao
    abstract fun transcriptDao(): TranscriptDao
    abstract fun voiceAssignmentDao(): VoiceAssignmentDao

    companion object {
        const val DATABASE_NAME = "novadub_studio.db"

        @Volatile
        private var instance: NovaDubDatabase? = null

        fun create(context: Context): NovaDubDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    NovaDubDatabase::class.java,
                    DATABASE_NAME
                ).build().also { instance = it }
            }
    }
}
