package com.novadub.core.ai.mixing

import com.novadub.core.model.ModuleAvailability
import com.novadub.core.model.StudioErrorCode
import com.novadub.core.model.StudioResult

data class AudioMixTrack(
    val trackName: String,
    val audioPath: String,
    val gainPercent: Int,
    val startOffsetMs: Long = 0L
)

data class AudioMixRequest(
    val projectId: String,
    val tracks: List<AudioMixTrack>,
    val normalizeLoudness: Boolean = true,
    val outputPath: String
)

interface AudioMixer {
    val engineName: String
    val availability: ModuleAvailability
    suspend fun mix(request: AudioMixRequest): StudioResult<String>
}

class FFmpegAudioMixerAdapter : AudioMixer {
    override val engineName: String = "FFmpeg Multi-Track Audio Mixer (Planned)"
    override val availability: ModuleAvailability = ModuleAvailability.PLANNED_PHASE_2

    override suspend fun mix(request: AudioMixRequest): StudioResult<String> =
        StudioResult.Error(
            message = "Multi-track audio mixing via FFmpeg is planned for Phase 2.",
            code = StudioErrorCode.FEATURE_PLANNED
        )
}
