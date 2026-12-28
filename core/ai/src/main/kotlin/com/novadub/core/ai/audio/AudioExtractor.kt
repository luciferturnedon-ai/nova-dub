package com.novadub.core.ai.audio

import com.novadub.core.model.ModuleAvailability
import com.novadub.core.model.StudioErrorCode
import com.novadub.core.model.StudioResult

data class AudioExtractionRequest(
    val projectId: String,
    val sourceVideoUri: String,
    val outputWavPath: String,
    val sampleRateHz: Int = 16_000,
    val monoChannel: Boolean = true
)

data class AudioExtractionOutput(
    val outputPath: String,
    val sampleRateHz: Int,
    val channels: Int,
    val durationMs: Long
)

interface AudioExtractor {
    val engineName: String
    val availability: ModuleAvailability
    suspend fun extractAudio(request: AudioExtractionRequest): StudioResult<AudioExtractionOutput>
}

/**
 * Phase 1 adapter stub for FFmpeg-based audio extraction.
 * Native FFmpeg binary integration is intentionally deferred to Phase 2.
 */
class FFmpegAudioExtractorAdapter : AudioExtractor {
    override val engineName: String = "FFmpeg Audio Demuxer (LGPL/GPL adapter)"
    override val availability: ModuleAvailability = ModuleAvailability.PLANNED_PHASE_2

    override suspend fun extractAudio(request: AudioExtractionRequest): StudioResult<AudioExtractionOutput> =
        StudioResult.Error(
            message = "Audio extraction is planned for Phase 2 once FFmpeg native integration is approved.",
            code = StudioErrorCode.FEATURE_PLANNED
        )
}
