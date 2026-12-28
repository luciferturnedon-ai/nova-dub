package com.novadub.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.novadub.core.database.entity.ProjectEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ProjectDao {
    @Query("SELECT * FROM projects ORDER BY updatedAtEpochMs DESC")
    fun observeAllProjects(): Flow<List<ProjectEntity>>

    @Query("SELECT * FROM projects WHERE id = :projectId LIMIT 1")
    fun observeProjectById(projectId: String): Flow<ProjectEntity?>

    @Query("SELECT * FROM projects WHERE id = :projectId LIMIT 1")
    suspend fun getProjectById(projectId: String): ProjectEntity?

    @Query("SELECT * FROM projects ORDER BY updatedAtEpochMs DESC")
    suspend fun getAllProjects(): List<ProjectEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertProject(entity: ProjectEntity)

    @Update
    suspend fun updateProject(entity: ProjectEntity)

    @Query("UPDATE projects SET title = :title, updatedAtEpochMs = :updatedAtEpochMs WHERE id = :projectId")
    suspend fun renameProject(projectId: String, title: String, updatedAtEpochMs: Long)

    @Query("UPDATE projects SET status = :status, lastErrorMessage = :errorMessage, isRecoveryAvailable = :recoveryAvailable, updatedAtEpochMs = :updatedAtEpochMs WHERE id = :projectId")
    suspend fun updateStatus(
        projectId: String,
        status: String,
        errorMessage: String?,
        recoveryAvailable: Boolean,
        updatedAtEpochMs: Long
    )

    @Query("UPDATE projects SET lastOpenedScreen = :screen, updatedAtEpochMs = :updatedAtEpochMs WHERE id = :projectId")
    suspend fun updateLastOpenedScreen(projectId: String, screen: String, updatedAtEpochMs: Long)

    @Query("DELETE FROM projects WHERE id = :projectId")
    suspend fun deleteProjectById(projectId: String)

    @Query("SELECT COUNT(*) FROM projects")
    suspend fun countProjects(): Int
}
