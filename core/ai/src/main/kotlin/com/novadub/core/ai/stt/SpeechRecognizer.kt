package com.novadub.core.ai.stt

import com.novadub.core.model.ModuleAvailability
import com.novadub.core.model.SourceLanguage
import com.novadub.core.model.StudioErrorCode
import com.novadub.core.model.StudioResult
import com.novadub.core.model.TranscriptSegment

data class SpeechRecognitionRequest(
    val projectId: String,
    val audioWavPath: String,
    val sourceLanguage: SourceLanguage,
    val modelId: String = "whisper-cpp-medium-en",
    val maxSegmentSeconds: Int = 15
)

interface SpeechRecognizer {
    val engineName: String
    val availability: ModuleAvailability
    suspend fun transcribe(request: SpeechRecognitionRequest): StudioResult<List<TranscriptSegment>>
}

/**
 * Phase 1 adapter stub for Whisper.cpp (on-device open-source speech recognition).
 * Never generates fake transcripts; returns FEATURE_PLANNED until Phase 2 model approval.
 */
class WhisperCppSpeechRecognizerAdapter : SpeechRecognizer {
    override val engineName: String = "Whisper.cpp (Planned)"
    override val availability: ModuleAvailability = ModuleAvailability.PLANNED_PHASE_2

    override suspend fun transcribe(request: SpeechRecognitionRequest): StudioResult<List<TranscriptSegment>> =
        StudioResult.Error(
            message = "Automated English transcription via Whisper.cpp is planned for Phase 2. You can add/edit transcript segments manually in Phase 1.",
            code = StudioErrorCode.FEATURE_PLANNED
        )
}
