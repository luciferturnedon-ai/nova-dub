package com.novadub.core.model

/**
 * Immutable metadata describing a source video imported via Android Storage Access Framework.
 * Source files are never modified, moved, or deleted by NOVA DUB.
 */
data class VideoAsset(
    val uriString: String,
    val displayName: String,
    val mimeType: String,
    val fileSizeBytes: Long,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val frameRate: Float?,
    val isReadable: Boolean = true
) {
    val resolutionLabel: String
        get() = if (width > 0 && height > 0) "${width}x${height}" else "Unknown"

    val formattedDuration: String
        get() = formatTimestamp(durationMs)

    val formattedSize: String
        get() = formatByteSize(fileSizeBytes)

    val aspectRatio: Float
        get() = if (width > 0 && height > 0) width.toFloat() / height.toFloat() else 16f / 9f
}

/**
 * Export profile configuration persisted per project.
 */
data class ExportSettings(
    val resolution: ExportResolution = ExportResolution.FULL_HD_1080P,
    val container: ExportContainer = ExportContainer.MP4,
    val videoCodec: ExportVideoCodec = ExportVideoCodec.H264_OPENH264,
    val audioCodec: ExportAudioCodec = ExportAudioCodec.AAC,
    val bitrateMbps: Int = ExportResolution.FULL_HD_1080P.recommendedBitrateMbps,
    val targetFrameRate: Int = 30,
    val originalAudioMixPercent: Int = 20,
    val teluguVoiceMixPercent: Int = 100,
    val subtitleMode: SubtitleMode = SubtitleMode.SOFT_EMBEDDED,
    val outputUriString: String? = null,
    val outputDisplayName: String? = null
)

/**
 * Core project aggregate stored locally in Room.
 */
data class DubProject(
    val id: String,
    val title: String,
    val description: String = "",
    val contentType: ContentType = ContentType.SHORT_VIDEO,
    val sourceLanguage: SourceLanguage = SourceLanguage.ENGLISH_US,
    val targetLanguage: TargetLanguage = TargetLanguage.TELUGU_IN,
    val languageRegister: LanguageRegister = LanguageRegister.CINEMATIC,
    val pacingTolerancePercent: Int = 15,
    val generateSubtitles: Boolean = true,
    val processingMode: ProcessingMode = ProcessingMode.ON_DEVICE_LOCAL,
    val cloudConsentGranted: Boolean = false,
    val videoAsset: VideoAsset? = null,
    val exportSettings: ExportSettings = ExportSettings(),
    val status: ProjectStatus = ProjectStatus.DRAFT,
    val lastOpenedScreen: String = "dubbing_workspace",
    val lastErrorMessage: String? = null,
    val isRecoveryAvailable: Boolean = false,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long
) {
    val hasSourceVideo: Boolean
        get() = videoAsset != null && videoAsset.uriString.isNotBlank()

    val isReadyForPlayback: Boolean
        get() = videoAsset != null && videoAsset.isReadable && status != ProjectStatus.NEEDS_RECOVERY
}

/**
 * Transcript line representing a time-aligned English source line and Telugu translation.
 * In Phase 1, users can create, edit, and seek segments manually. Automated generation arrives in Phase 2.
 */
data class TranscriptSegment(
    val id: String,
    val projectId: String,
    val orderIndex: Int,
    val startMs: Long,
    val endMs: Long,
    val speakerLabel: String,
    val sourceText: String,
    val targetText: String = "",
    val notes: String = "",
    val updatedAtEpochMs: Long,
    val translationStatus: TranslationStatus = if (targetText.isNotBlank()) TranslationStatus.MANUAL else TranslationStatus.PENDING,
    val translationError: String? = null,
    val localizationStyle: LocalizationStyle = LocalizationStyle.CINEMATIC,
    val localizationQuality: LocalizationQualityLevel? = null,
    val qualityIssuesSummary: String? = null,
    val originalAsrText: String? = null,
    val asrCorrectedText: String? = null
) {
    val durationMs: Long
        get() = (endMs - startMs).coerceAtLeast(0L)

    val hasAppliedAsrCorrection: Boolean
        get() = originalAsrText != null && asrCorrectedText != null
}

/**
 * Catalog entry describing a natural AI-generated Telugu voice (never voice cloning).
 */
data class TeluguVoiceProfile(
    val id: String,
    val displayName: String,
    val roleStyle: String,
    val genderPresentation: String,
    val plannedEngine: String,
    val sampleDescription: String,
    val availability: ModuleAvailability = ModuleAvailability.PLANNED_PHASE_2
)

/**
 * Assignment mapping a character/speaker label inside a project to a natural Telugu voice profile.
 */
data class VoiceAssignment(
    val id: String,
    val projectId: String,
    val speakerLabel: String,
    val voiceProfileId: String,
    val voiceDisplayName: String,
    val speechRate: Float = 1.0f,
    val pitchOffsetSemitones: Float = 0.0f,
    val gainDb: Float = 0.0f,
    val isLocked: Boolean = false,
    val notes: String = ""
)

/**
 * Planned open-source AI model metadata displayed inside Model Manager.
 */
data class AiModelDescriptor(
    val id: String,
    val name: String,
    val category: String,
    val provider: String,
    val license: String,
    val estimatedSizeLabel: String,
    val recommendedRamGb: Int,
    val quantizationNote: String,
    val description: String,
    val checksumPlaceholder: String,
    val availability: ModuleAvailability = ModuleAvailability.PLANNED_PHASE_2
)

/**
 * Global application settings persisted locally on device.
 * Contains zero hardcoded API keys or mandatory cloud dependencies.
 */
data class AppSettings(
    val defaultProcessingMode: ProcessingMode = ProcessingMode.ON_DEVICE_LOCAL,
    val globalCloudUploadConsent: Boolean = false,
    val optionalCloudEndpoint: String = "",
    val defaultExportResolution: ExportResolution = ExportResolution.FULL_HD_1080P,
    val defaultExportContainer: ExportContainer = ExportContainer.MP4,
    val ffmpegLicenseProfile: FfmpegLicenseProfile = FfmpegLicenseProfile.LGPL_COMPLIANT,
    val autoSaveEnabled: Boolean = true,
    val projectRecoveryPromptEnabled: Boolean = true,
    val highContrastDarkMode: Boolean = false,
    val showPhase1Notices: Boolean = true
)

/**
 * Helper formatting utilities used across modules.
 */
fun formatTimestamp(ms: Long): String {
    val safeMs = ms.coerceAtLeast(0L)
    val totalSeconds = safeMs / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%02d:%02d".format(minutes, seconds)
    }
}

fun formatSrtTimestamp(ms: Long): String {
    val safeMs = ms.coerceAtLeast(0L)
    val hours = safeMs / 3_600_000L
    val minutes = (safeMs % 3_600_000L) / 60_000L
    val seconds = (safeMs % 60_000L) / 1_000L
    val millis = safeMs % 1_000L
    return "%02d:%02d:%02d,%03d".format(hours, minutes, seconds, millis)
}

fun formatByteSize(bytes: Long): String {
    if (bytes <= 0L) return "Unknown size"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 1.0 -> "%.2f GB".format(gb)
        mb >= 1.0 -> "%.1f MB".format(mb)
        kb >= 1.0 -> "%.0f KB".format(kb)
        else -> "$bytes B"
    }
}
