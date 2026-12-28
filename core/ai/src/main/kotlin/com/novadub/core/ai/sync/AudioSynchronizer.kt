package com.novadub.core.ai.sync

import com.novadub.core.model.ModuleAvailability
import com.novadub.core.model.StudioErrorCode
import com.novadub.core.model.StudioResult

data class AudioSyncRequest(
    val segmentId: String,
    val generatedAudioPath: String,
    val targetStartMs: Long,
    val targetEndMs: Long,
    val maxStretchPercent: Int = 15,
    val outputWavPath: String
)

data class AudioSyncResult(
    val segmentId: String,
    val outputWavPath: String,
    val appliedRateFactor: Float,
    val finalDurationMs: Long
)

interface AudioSynchronizer {
    val engineName: String
    val availability: ModuleAvailability
    suspend fun synchronize(request: AudioSyncRequest): StudioResult<AudioSyncResult>
}

class PlannedAudioSynchronizerAdapter : AudioSynchronizer {
    override val engineName: String = "Time-Stretch / Silence Alignment Engine (Planned)"
    override val availability: ModuleAvailability = ModuleAvailability.PLANNED_PHASE_2

    override suspend fun synchronize(request: AudioSyncRequest): StudioResult<AudioSyncResult> =
        StudioResult.Error(
            message = "Audio-to-video timing synchronization is planned for Phase 2 with FFmpeg atempo / rubberband integration.",
            code = StudioErrorCode.FEATURE_PLANNED
        )
}
