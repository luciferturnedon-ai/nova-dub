package com.novadub.core.ai.registry

import com.novadub.core.ai.audio.AudioExtractor
import com.novadub.core.ai.audio.FFmpegAudioExtractorAdapter
import com.novadub.core.ai.cloud.CloudProcessingGateway
import com.novadub.core.ai.cloud.DisabledCloudProcessingGateway
import com.novadub.core.ai.diarization.PlannedSpeakerDiarizerAdapter
import com.novadub.core.ai.diarization.SpeakerDiarizer
import com.novadub.core.ai.lipsync.LipSynchronizer
import com.novadub.core.ai.lipsync.PlannedLipSynchronizerAdapter
import com.novadub.core.ai.mixing.AudioMixer
import com.novadub.core.ai.mixing.FFmpegAudioMixerAdapter
import com.novadub.core.ai.rendering.FFmpegVideoRendererAdapter
import com.novadub.core.ai.rendering.VideoRenderer
import com.novadub.core.ai.stt.SpeechRecognizer
import com.novadub.core.ai.stt.WhisperCppSpeechRecognizerAdapter
import com.novadub.core.ai.sync.AudioSynchronizer
import com.novadub.core.ai.sync.PlannedAudioSynchronizerAdapter
import com.novadub.core.ai.translation.IndicTrans2TranslatorAdapter
import com.novadub.core.ai.translation.Translator
import com.novadub.core.ai.tts.IndicTtsEngineAdapter
import com.novadub.core.ai.tts.TextToSpeechEngine
import com.novadub.core.ai.voice.CharacterVoiceAssigner
import com.novadub.core.ai.voice.DefaultCharacterVoiceAssigner
import com.novadub.core.model.AiModelDescriptor
import com.novadub.core.model.ModuleAvailability
import com.novadub.core.model.TeluguVoiceProfile

data class PipelineStageDescriptor(
    val id: String,
    val title: String,
    val engineName: String,
    val description: String,
    val availability: ModuleAvailability
)

/**
 * Central registry exposing every modular AI/media adapter and its honest Phase 1 status.
 * Swapping in Phase 2 implementations requires changing only the adapter bindings here.
 */
class PipelineRegistry(
    val audioExtractor: AudioExtractor = FFmpegAudioExtractorAdapter(),
    val speechRecognizer: SpeechRecognizer = WhisperCppSpeechRecognizerAdapter(),
    val translator: Translator = IndicTrans2TranslatorAdapter(),
    val diarizer: SpeakerDiarizer = PlannedSpeakerDiarizerAdapter(),
    val voiceAssigner: CharacterVoiceAssigner = DefaultCharacterVoiceAssigner(),
    val ttsEngine: TextToSpeechEngine = IndicTtsEngineAdapter(),
    val audioSynchronizer: AudioSynchronizer = PlannedAudioSynchronizerAdapter(),
    val audioMixer: AudioMixer = FFmpegAudioMixerAdapter(),
    val videoRenderer: VideoRenderer = FFmpegVideoRendererAdapter(),
    val lipSynchronizer: LipSynchronizer = PlannedLipSynchronizerAdapter(),
    val cloudGateway: CloudProcessingGateway = DisabledCloudProcessingGateway()
) {
    fun stageDescriptors(): List<PipelineStageDescriptor> = listOf(
        PipelineStageDescriptor(
            id = "saf_import",
            title = "SAF Video Import & Metadata",
            engineName = "Android Storage Access Framework + MediaMetadataRetriever",
            description = "Persists read-only URI permission and extracts real clip metadata.",
            availability = ModuleAvailability.ACTIVE_PHASE_1
        ),
        PipelineStageDescriptor(
            id = "playback",
            title = "Video Preview & Playback",
            engineName = "Android Media3 ExoPlayer",
            description = "Hardware-accelerated tablet preview with seek, speed, and transport controls.",
            availability = ModuleAvailability.ACTIVE_PHASE_1
        ),
        PipelineStageDescriptor(
            id = "audio_extract",
            title = "Audio Extraction",
            engineName = audioExtractor.engineName,
            description = "Demuxes English dialogue track to 16 kHz mono WAV for speech recognition.",
            availability = audioExtractor.availability
        ),
        PipelineStageDescriptor(
            id = "stt",
            title = "English Speech Recognition",
            engineName = speechRecognizer.engineName,
            description = "Generates timestamped English dialogue segments on-device.",
            availability = speechRecognizer.availability
        ),
        PipelineStageDescriptor(
            id = "diarization",
            title = "Speaker Diarization",
            engineName = diarizer.engineName,
            description = "Separates dialogue turns by speaker for consistent Telugu casting.",
            availability = diarizer.availability
        ),
        PipelineStageDescriptor(
            id = "translation",
            title = "English → Telugu Translation",
            engineName = translator.engineName,
            description = "Translates English segments into natural Telugu dialogue.",
            availability = translator.availability
        ),
        PipelineStageDescriptor(
            id = "voice_assign",
            title = "Character Voice Assignment",
            engineName = "Deterministic Voice Slot Assigner",
            description = "Maps project speakers to natural Telugu voice slots and respects locks.",
            availability = ModuleAvailability.ACTIVE_PHASE_1
        ),
        PipelineStageDescriptor(
            id = "tts",
            title = "Telugu Voice Synthesis",
            engineName = ttsEngine.engineName,
            description = "Natural AI-generated Telugu voices (no voice cloning).",
            availability = ttsEngine.availability
        ),
        PipelineStageDescriptor(
            id = "sync",
            title = "Audio Synchronization",
            engineName = audioSynchronizer.engineName,
            description = "Aligns generated Telugu dialogue duration to source time slots.",
            availability = audioSynchronizer.availability
        ),
        PipelineStageDescriptor(
            id = "mix",
            title = "Audio Mixing",
            engineName = audioMixer.engineName,
            description = "Balances original background ambience with Telugu dialogue track.",
            availability = audioMixer.availability
        ),
        PipelineStageDescriptor(
            id = "render",
            title = "1080p / 4K Video Rendering",
            engineName = videoRenderer.engineName,
            description = "Muxes dubbed audio and subtitles into MP4/MKV output.",
            availability = videoRenderer.availability
        ),
        PipelineStageDescriptor(
            id = "lipsync",
            title = "Lip Synchronization",
            engineName = lipSynchronizer.engineName,
            description = "Optional visual lip-sync module for close-up dialogue scenes.",
            availability = lipSynchronizer.availability
        ),
        PipelineStageDescriptor(
            id = "cloud",
            title = "Hybrid Cloud Offload",
            engineName = cloudGateway.providerName,
            description = "Consent-gated optional cloud compute for heavy 4K movie jobs.",
            availability = cloudGateway.availability
        )
    )

    companion object {
        fun plannedModelCatalog(): List<AiModelDescriptor> = listOf(
            AiModelDescriptor(
                id = "whisper-cpp-medium-en",
                name = "Whisper.cpp (medium.en / q5_0)",
                category = "Speech Recognition (EN)",
                provider = "OpenAI Whisper / whisper.cpp",
                license = "MIT License",
                estimatedSizeLabel = "~540 MB (planned)",
                recommendedRamGb = 6,
                quantizationNote = "GGML q5_0 quantized for ARM64 NEON",
                description = "Accurate on-device English transcription with segment timestamps.",
                checksumPlaceholder = "SHA-256 verification enabled in Phase 2"
            ),
            AiModelDescriptor(
                id = "indictrans2-en-indic-1b",
                name = "AI4Bharat IndicTrans2 (en-indic 1B)",
                category = "Translation (EN → TE)",
                provider = "AI4Bharat",
                license = "MIT License",
                estimatedSizeLabel = "~1.1 GB (planned quantized)",
                recommendedRamGb = 8,
                quantizationNote = "INT8 ONNX/CT2 candidate pending tablet benchmark",
                description = "High-quality open-source neural translation tuned for Indian languages including Telugu.",
                checksumPlaceholder = "SHA-256 verification enabled in Phase 2"
            ),
            AiModelDescriptor(
                id = "indic-tts-telugu-candidate",
                name = "AI4Bharat IndicF5 / Indic-Speak (Telugu Candidate)",
                category = "Natural Telugu TTS",
                provider = "AI4Bharat / Open-Source",
                license = "Open-source (verify exact checkpoint license before bundling)",
                estimatedSizeLabel = "TBD after Phase 2 verification",
                recommendedRamGb = 8,
                quantizationNote = "Natural preset Telugu voices only — voice cloning disabled",
                description = "Expressive natural Telugu speech synthesis adapter awaiting Phase 2 compatibility and license verification.",
                checksumPlaceholder = "Pending verified release artifact"
            ),
            AiModelDescriptor(
                id = "diarization-onnx-lite",
                name = "Lightweight Speaker Diarizer",
                category = "Speaker Diarization",
                provider = "Open-Source ONNX Candidate",
                license = "MIT / Apache-2.0 candidate",
                estimatedSizeLabel = "~90–180 MB (planned)",
                recommendedRamGb = 4,
                quantizationNote = "Segmented window inference for long movies",
                description = "Identifies speaker changes so character Telugu voices stay consistent.",
                checksumPlaceholder = "Pending Phase 2 selection"
            ),
            AiModelDescriptor(
                id = "ffmpeg-engine-lgpl",
                name = "FFmpeg Media Engine (LGPL Profile)",
                category = "Audio / Video Processing",
                provider = "FFmpeg Project",
                license = "LGPL v2.1+ (default) / optional GPL build",
                estimatedSizeLabel = "~25–45 MB native libs (arm64-v8a)",
                recommendedRamGb = 2,
                quantizationNote = "Dynamic linking / compliance notes in docs/FFMPEG_LICENSING.md",
                description = "Handles audio extraction, time-stretch filters, mixing, subtitles, and 1080p/4K muxing.",
                checksumPlaceholder = "Verified native build in Phase 2"
            ),
            AiModelDescriptor(
                id = "optional-lipsync-adapter",
                name = "Optional Lip-Sync Module",
                category = "Visual Post-Processing",
                provider = "TBD Open-Source Adapter",
                license = "To be verified before integration",
                estimatedSizeLabel = "Optional future download",
                recommendedRamGb = 12,
                quantizationNote = "Best suited for optional GPU cloud offload",
                description = "Experimental lip alignment adapter for close-up shots in future phases.",
                checksumPlaceholder = "Not scheduled for Phase 1",
                availability = ModuleAvailability.OPTIONAL_FUTURE
            )
        )

        fun plannedTeluguVoiceCatalog(): List<TeluguVoiceProfile> = listOf(
            TeluguVoiceProfile(
                id = "te_male_hero_01",
                displayName = "Arjun (Natural Male — Lead)",
                roleStyle = "Cinematic / Heroic",
                genderPresentation = "Male",
                plannedEngine = "IndicF5 / Indic-Speak (Planned)",
                sampleDescription = "Warm, resonant baritone suited for lead dialogue and action trailers."
            ),
            TeluguVoiceProfile(
                id = "te_female_lead_01",
                displayName = "Kavya (Natural Female — Lead)",
                roleStyle = "Expressive / Conversational",
                genderPresentation = "Female",
                plannedEngine = "IndicF5 / Indic-Speak (Planned)",
                sampleDescription = "Clear, expressive mid-register voice for lead characters and drama."
            ),
            TeluguVoiceProfile(
                id = "te_male_narrator_01",
                displayName = "Prasad (Natural Male — Narrator)",
                roleStyle = "Documentary / Formal",
                genderPresentation = "Male",
                plannedEngine = "IndicF5 / Indic-Speak (Planned)",
                sampleDescription = "Measured, articulate tone for voice-over narration and explainers."
            ),
            TeluguVoiceProfile(
                id = "te_female_narrator_01",
                displayName = "Ananya (Natural Female — Narrator)",
                roleStyle = "Calm / Broadcast",
                genderPresentation = "Female",
                plannedEngine = "IndicF5 / Indic-Speak (Planned)",
                sampleDescription = "Balanced, welcoming voice for documentaries, shorts, and education."
            ),
            TeluguVoiceProfile(
                id = "te_male_elder_01",
                displayName = "Raghav (Natural Male — Senior)",
                roleStyle = "Mature / Authoritative",
                genderPresentation = "Male",
                plannedEngine = "IndicF5 / Indic-Speak (Planned)",
                sampleDescription = "Deep, composed delivery for mentor or supporting elder characters."
            ),
            TeluguVoiceProfile(
                id = "te_female_support_01",
                displayName = "Divya (Natural Female — Supporting)",
                roleStyle = "Energetic / Casual",
                genderPresentation = "Female",
                plannedEngine = "IndicF5 / Indic-Speak (Planned)",
                sampleDescription = "Bright, natural pacing for everyday dialogue and short-form video."
            )
        )
    }
}
