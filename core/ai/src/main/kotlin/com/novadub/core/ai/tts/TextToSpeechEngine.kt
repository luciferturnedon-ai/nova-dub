package com.novadub.core.ai.tts

import com.novadub.core.model.ModuleAvailability
import com.novadub.core.model.StudioErrorCode
import com.novadub.core.model.StudioResult

data class TtsSynthesisRequest(
    val segmentId: String,
    val teluguText: String,
    val voiceProfileId: String,
    val speechRate: Float = 1.0f,
    val pitchOffsetSemitones: Float = 0.0f,
    val outputWavPath: String
)

data class TtsSynthesisOutput(
    val segmentId: String,
    val audioPath: String,
    val durationMs: Long,
    val sampleRateHz: Int
)

interface TextToSpeechEngine {
    val engineName: String
    val supportsVoiceCloning: Boolean
    val availability: ModuleAvailability
    suspend fun synthesize(request: TtsSynthesisRequest): StudioResult<TtsSynthesisOutput>
}

/**
 * Phase 1 adapter stub for open-source natural Telugu TTS (AI4Bharat IndicF5 / Indic-Speak
 * or another verified compatible model). Voice cloning is intentionally NOT supported.
 */
class IndicTtsEngineAdapter : TextToSpeechEngine {
    override val engineName: String = "AI4Bharat IndicF5 / Indic-Speak (Planned — Pending Verification)"
    override val supportsVoiceCloning: Boolean = false
    override val availability: ModuleAvailability = ModuleAvailability.PLANNED_PHASE_2

    override suspend fun synthesize(request: TtsSynthesisRequest): StudioResult<TtsSynthesisOutput> =
        StudioResult.Error(
            message = "Natural Telugu AI voice synthesis is planned for Phase 2 after verifying a compatible open-source Telugu TTS model.",
            code = StudioErrorCode.FEATURE_PLANNED
        )
}
