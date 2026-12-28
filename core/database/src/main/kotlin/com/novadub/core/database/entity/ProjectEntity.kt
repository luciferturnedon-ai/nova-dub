package com.novadub.core.database.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "projects")
data class ProjectEntity(
    @PrimaryKey val id: String,
    val title: String,
    val description: String,
    val contentType: String,
    val sourceLanguage: String,
    val targetLanguage: String,
    val languageRegister: String,
    val pacingTolerancePercent: Int,
    val generateSubtitles: Boolean,
    val processingMode: String,
    val cloudConsentGranted: Boolean,
    // Source video metadata (SAF URI read-only reference; source file never modified)
    val sourceVideoUri: String?,
    val sourceDisplayName: String?,
    val sourceMimeType: String?,
    val sourceFileSizeBytes: Long?,
    val sourceDurationMs: Long?,
    val sourceWidth: Int?,
    val sourceHeight: Int?,
    val sourceFrameRate: Float?,
    val sourceIsReadable: Boolean,
    // Export settings
    val exportResolution: String,
    val exportContainer: String,
    val exportVideoCodec: String,
    val exportAudioCodec: String,
    val exportBitrateMbps: Int,
    val exportTargetFrameRate: Int,
    val originalAudioMixPercent: Int,
    val teluguVoiceMixPercent: Int,
    val subtitleMode: String,
    val exportOutputUri: String?,
    val exportOutputDisplayName: String?,
    // Lifecycle & recovery
    val status: String,
    val lastOpenedScreen: String,
    val lastErrorMessage: String?,
    val isRecoveryAvailable: Boolean,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long
)
