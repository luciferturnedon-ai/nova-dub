package com.novadub.core.ai.diarization

import com.novadub.core.model.ModuleAvailability
import com.novadub.core.model.StudioErrorCode
import com.novadub.core.model.StudioResult

data class SpeakerTurn(
    val speakerLabel: String,
    val startMs: Long,
    val endMs: Long,
    val confidence: Float
)

interface SpeakerDiarizer {
    val engineName: String
    val availability: ModuleAvailability
    suspend fun detectSpeakers(audioWavPath: String, maxSpeakers: Int = 8): StudioResult<List<SpeakerTurn>>
}

class PlannedSpeakerDiarizerAdapter : SpeakerDiarizer {
    override val engineName: String = "On-Device Speaker Diarizer (Planned ONNX)"
    override val availability: ModuleAvailability = ModuleAvailability.PLANNED_PHASE_2

    override suspend fun detectSpeakers(audioWavPath: String, maxSpeakers: Int): StudioResult<List<SpeakerTurn>> =
        StudioResult.Error(
            message = "Automatic speaker diarization is planned for Phase 2. Assign speakers manually in Transcript Editor and Voice Studio.",
            code = StudioErrorCode.FEATURE_PLANNED
        )
}
