package com.novadub.core.database.mapper

import com.novadub.core.database.entity.CharacterMemoryEntity
import com.novadub.core.database.entity.GlossaryEntryEntity
import com.novadub.core.database.entity.ProjectEntity
import com.novadub.core.database.entity.TranscriptSegmentEntity
import com.novadub.core.database.entity.VoiceAssignmentEntity
import com.novadub.core.model.CharacterMemoryEntry
import com.novadub.core.model.ContentType
import com.novadub.core.model.DubProject
import com.novadub.core.model.ExportAudioCodec
import com.novadub.core.model.ExportContainer
import com.novadub.core.model.ExportResolution
import com.novadub.core.model.ExportSettings
import com.novadub.core.model.ExportVideoCodec
import com.novadub.core.model.GlossaryCategory
import com.novadub.core.model.GlossaryEntry
import com.novadub.core.model.LanguageRegister
import com.novadub.core.model.LocalizationQualityLevel
import com.novadub.core.model.LocalizationStyle
import com.novadub.core.model.ProcessingMode
import com.novadub.core.model.ProjectStatus
import com.novadub.core.model.SourceLanguage
import com.novadub.core.model.SubtitleMode
import com.novadub.core.model.TargetLanguage
import com.novadub.core.model.TranscriptSegment
import com.novadub.core.model.VideoAsset
import com.novadub.core.model.VoiceAssignment

private inline fun <reified T : Enum<T>> enumValueOrDefault(value: String?, default: T): T =
    runCatching { enumValueOf<T>(value.orEmpty()) }.getOrDefault(default)

fun ProjectEntity.toDomain(): DubProject {
    val asset = if (!sourceVideoUri.isNullOrBlank()) {
        VideoAsset(
            uriString = sourceVideoUri,
            displayName = sourceDisplayName ?: "Imported Video",
            mimeType = sourceMimeType ?: "video/*",
            fileSizeBytes = sourceFileSizeBytes ?: 0L,
            durationMs = sourceDurationMs ?: 0L,
            width = sourceWidth ?: 0,
            height = sourceHeight ?: 0,
            frameRate = sourceFrameRate,
            isReadable = sourceIsReadable
        )
    } else {
        null
    }

    return DubProject(
        id = id,
        title = title,
        description = description,
        contentType = enumValueOrDefault(contentType, ContentType.SHORT_VIDEO),
        sourceLanguage = enumValueOrDefault(sourceLanguage, SourceLanguage.ENGLISH_US),
        targetLanguage = enumValueOrDefault(targetLanguage, TargetLanguage.TELUGU_IN),
        languageRegister = enumValueOrDefault(languageRegister, LanguageRegister.CINEMATIC),
        pacingTolerancePercent = pacingTolerancePercent,
        generateSubtitles = generateSubtitles,
        processingMode = enumValueOrDefault(processingMode, ProcessingMode.ON_DEVICE_LOCAL),
        cloudConsentGranted = cloudConsentGranted,
        videoAsset = asset,
        exportSettings = ExportSettings(
            resolution = enumValueOrDefault(exportResolution, ExportResolution.FULL_HD_1080P),
            container = enumValueOrDefault(exportContainer, ExportContainer.MP4),
            videoCodec = enumValueOrDefault(exportVideoCodec, ExportVideoCodec.H264_OPENH264),
            audioCodec = enumValueOrDefault(exportAudioCodec, ExportAudioCodec.AAC),
            bitrateMbps = exportBitrateMbps,
            targetFrameRate = exportTargetFrameRate,
            originalAudioMixPercent = originalAudioMixPercent,
            teluguVoiceMixPercent = teluguVoiceMixPercent,
            subtitleMode = enumValueOrDefault(subtitleMode, SubtitleMode.SOFT_EMBEDDED),
            outputUriString = exportOutputUri,
            outputDisplayName = exportOutputDisplayName
        ),
        status = enumValueOrDefault(status, ProjectStatus.DRAFT),
        lastOpenedScreen = lastOpenedScreen,
        lastErrorMessage = lastErrorMessage,
        isRecoveryAvailable = isRecoveryAvailable,
        createdAtEpochMs = createdAtEpochMs,
        updatedAtEpochMs = updatedAtEpochMs
    )
}

fun DubProject.toEntity(): ProjectEntity = ProjectEntity(
    id = id,
    title = title,
    description = description,
    contentType = contentType.name,
    sourceLanguage = sourceLanguage.name,
    targetLanguage = targetLanguage.name,
    languageRegister = languageRegister.name,
    pacingTolerancePercent = pacingTolerancePercent,
    generateSubtitles = generateSubtitles,
    processingMode = processingMode.name,
    cloudConsentGranted = cloudConsentGranted,
    sourceVideoUri = videoAsset?.uriString,
    sourceDisplayName = videoAsset?.displayName,
    sourceMimeType = videoAsset?.mimeType,
    sourceFileSizeBytes = videoAsset?.fileSizeBytes,
    sourceDurationMs = videoAsset?.durationMs,
    sourceWidth = videoAsset?.width,
    sourceHeight = videoAsset?.height,
    sourceFrameRate = videoAsset?.frameRate,
    sourceIsReadable = videoAsset?.isReadable ?: true,
    exportResolution = exportSettings.resolution.name,
    exportContainer = exportSettings.container.name,
    exportVideoCodec = exportSettings.videoCodec.name,
    exportAudioCodec = exportSettings.audioCodec.name,
    exportBitrateMbps = exportSettings.bitrateMbps,
    exportTargetFrameRate = exportSettings.targetFrameRate,
    originalAudioMixPercent = exportSettings.originalAudioMixPercent,
    teluguVoiceMixPercent = exportSettings.teluguVoiceMixPercent,
    subtitleMode = exportSettings.subtitleMode.name,
    exportOutputUri = exportSettings.outputUriString,
    exportOutputDisplayName = exportSettings.outputDisplayName,
    status = status.name,
    lastOpenedScreen = lastOpenedScreen,
    lastErrorMessage = lastErrorMessage,
    isRecoveryAvailable = isRecoveryAvailable,
    createdAtEpochMs = createdAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs
)

fun TranscriptSegmentEntity.toDomain(): TranscriptSegment = TranscriptSegment(
    id = id,
    projectId = projectId,
    orderIndex = orderIndex,
    startMs = startMs,
    endMs = endMs,
    speakerLabel = speakerLabel,
    sourceText = sourceText,
    targetText = targetText,
    notes = notes,
    updatedAtEpochMs = updatedAtEpochMs,
    translationStatus = enumValueOrDefault(
        translationStatus,
        if (targetText.isNotBlank()) com.novadub.core.model.TranslationStatus.MANUAL
        else com.novadub.core.model.TranslationStatus.PENDING
    ),
    translationError = translationError,
    localizationStyle = enumValueOrDefault(localizationStyle, LocalizationStyle.CINEMATIC),
    localizationQuality = localizationQuality?.let { runCatching { LocalizationQualityLevel.valueOf(it) }.getOrNull() },
    qualityIssuesSummary = qualityIssuesSummary,
    originalAsrText = originalAsrText,
    asrCorrectedText = asrCorrectedText
)

fun TranscriptSegment.toEntity(): TranscriptSegmentEntity = TranscriptSegmentEntity(
    id = id,
    projectId = projectId,
    orderIndex = orderIndex,
    startMs = startMs,
    endMs = endMs,
    speakerLabel = speakerLabel,
    sourceText = sourceText,
    targetText = targetText,
    notes = notes,
    updatedAtEpochMs = updatedAtEpochMs,
    translationStatus = translationStatus.name,
    translationError = translationError,
    localizationStyle = localizationStyle.name,
    localizationQuality = localizationQuality?.name,
    qualityIssuesSummary = qualityIssuesSummary,
    originalAsrText = originalAsrText,
    asrCorrectedText = asrCorrectedText
)

fun VoiceAssignmentEntity.toDomain(): VoiceAssignment = VoiceAssignment(
    id = id,
    projectId = projectId,
    speakerLabel = speakerLabel,
    voiceProfileId = voiceProfileId,
    voiceDisplayName = voiceDisplayName,
    speechRate = speechRate,
    pitchOffsetSemitones = pitchOffsetSemitones,
    gainDb = gainDb,
    isLocked = isLocked,
    notes = notes
)

fun VoiceAssignment.toEntity(): VoiceAssignmentEntity = VoiceAssignmentEntity(
    id = id,
    projectId = projectId,
    speakerLabel = speakerLabel,
    voiceProfileId = voiceProfileId,
    voiceDisplayName = voiceDisplayName,
    speechRate = speechRate,
    pitchOffsetSemitones = pitchOffsetSemitones,
    gainDb = gainDb,
    isLocked = isLocked,
    notes = notes
)

fun GlossaryEntryEntity.toDomain(): GlossaryEntry = GlossaryEntry(
    id = id,
    projectId = projectId,
    sourceTerm = sourceTerm,
    targetTerm = targetTerm,
    category = enumValueOrDefault(category, GlossaryCategory.CUSTOM),
    notes = notes,
    isUserApproved = isUserApproved,
    updatedAtEpochMs = updatedAtEpochMs
)

fun GlossaryEntry.toEntity(): GlossaryEntryEntity = GlossaryEntryEntity(
    id = id,
    projectId = projectId,
    sourceTerm = sourceTerm,
    targetTerm = targetTerm,
    category = category.name,
    notes = notes,
    isUserApproved = isUserApproved,
    updatedAtEpochMs = updatedAtEpochMs
)

fun CharacterMemoryEntity.toDomain(): CharacterMemoryEntry = CharacterMemoryEntry(
    id = id,
    projectId = projectId,
    speakerId = speakerId,
    characterName = characterName,
    relationshipNote = relationshipNote,
    preferredAddressForm = preferredAddressForm,
    speechPreference = speechPreference,
    approvedTerminology = approvedTerminology,
    notes = notes,
    updatedAtEpochMs = updatedAtEpochMs
)

fun CharacterMemoryEntry.toEntity(): CharacterMemoryEntity = CharacterMemoryEntity(
    id = id,
    projectId = projectId,
    speakerId = speakerId,
    characterName = characterName,
    relationshipNote = relationshipNote,
    preferredAddressForm = preferredAddressForm,
    speechPreference = speechPreference,
    approvedTerminology = approvedTerminology,
    notes = notes,
    updatedAtEpochMs = updatedAtEpochMs
)
