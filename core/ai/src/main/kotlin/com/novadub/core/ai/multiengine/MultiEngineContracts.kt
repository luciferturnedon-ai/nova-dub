package com.novadub.core.ai.multiengine

import com.novadub.core.ai.stt.SpeechRecognizer
import com.novadub.core.model.AsrEngineId
import com.novadub.core.model.EngineCapabilityMetadata
import com.novadub.core.model.FutureMediaModelSpec
import com.novadub.core.model.LidResult
import com.novadub.core.model.LocalizationStyle
import com.novadub.core.model.ModuleAvailability
import com.novadub.core.model.ProviderConfig
import com.novadub.core.model.ProviderHealthResult
import com.novadub.core.model.StudioResult
import com.novadub.core.model.TranslationProviderId
import com.novadub.core.model.VadSpeechSegment

/**
 * Pluggable ASR registry (Module 1).
 * Tracks engine metadata and ensures multiple large ASR models are never loaded simultaneously.
 */
interface MultiEngineAsrAdapter {
    val engineId: AsrEngineId
    val capability: EngineCapabilityMetadata
    val recognizer: SpeechRecognizer?
    fun isModelAvailable(languageCode: String): Boolean
    fun releaseResources()
}

class AsrEngineRegistry(
    private val adapters: List<MultiEngineAsrAdapter>
) {
    fun allCapabilities(): List<EngineCapabilityMetadata> = adapters.map { it.capability }

    fun adapterFor(engineId: AsrEngineId): MultiEngineAsrAdapter? =
        adapters.firstOrNull { it.engineId == engineId }

    fun supportsLanguage(engineId: AsrEngineId, languageCode: String): Boolean {
        val cap = adapterFor(engineId)?.capability ?: return false
        val base = languageCode.lowercase().substringBefore('-')
        return cap.supportedLanguageCodes.any {
            val c = it.lowercase()
            c == languageCode.lowercase() || c == base || c == "*"
        }
    }

    /** Releases every engine except [activeEngineId] to bound tablet RAM. */
    fun releaseInactiveEngines(activeEngineId: AsrEngineId) {
        adapters.filter { it.engineId != activeEngineId }.forEach {
            runCatching { it.releaseResources() }
        }
    }

    fun releaseAll() {
        adapters.forEach { runCatching { it.releaseResources() } }
    }
}

/**
 * Automatic Language Identification contract (Module 2).
 */
interface LanguageIdentificationEngine {
    val engineName: String
    val availability: ModuleAvailability
    suspend fun identifyFromText(text: String): LidResult
    suspend fun identifyFromAudio(wavPath: String, existingTranscriptText: String? = null): LidResult
}

/**
 * Voice Activity Detection contract (Module 7 — Silero VAD on ONNX Runtime Android).
 */
interface VoiceActivityDetector {
    val engineName: String
    val availability: ModuleAvailability
    fun isModelInstalled(): Boolean
    suspend fun detectSpeechSegments(
        wavPath: String,
        speechThreshold: Float = 0.50f,
        minSpeechMs: Long = 250L,
        minSilenceMs: Long = 400L,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): StudioResult<List<VadSpeechSegment>>
    fun cancel()
    fun release()
}

/**
 * Rich contextual prompt bundle passed to contextual LLM providers alongside existing
 * Phase 3C ContextEngine data (no competing context engine).
 */
data class ProviderTranslationRequest(
    val sourceText: String,
    val sourceLanguageCode: String,
    val targetLanguageCode: String,
    val style: LocalizationStyle = LocalizationStyle.CINEMATIC,
    val precedingDialogue: List<String> = emptyList(),
    val followingDialogue: List<String> = emptyList(),
    val speakerLabel: String = "",
    val characterNotes: String = "",
    val sceneContext: String = "",
    val glossaryPairs: Map<String, String> = emptyMap(),
    val config: ProviderConfig
)

data class ProviderTranslationResponse(
    val providerId: TranslationProviderId,
    val translatedText: String,
    val latencyMs: Long,
    val modelUsed: String
)

/**
 * Unified interface for all translation providers (offline IndicTrans2 + optional BYO-key APIs).
 */
interface TranslationProvider {
    val providerId: TranslationProviderId
    val supportsOffline: Boolean
    val supportsLanguagePairs: Boolean
    fun isConfigured(config: ProviderConfig): Boolean
    suspend fun healthCheck(config: ProviderConfig): ProviderHealthResult
    suspend fun translate(request: ProviderTranslationRequest): StudioResult<ProviderTranslationResponse>
    fun cancel()
    fun releaseResources()
}

/**
 * Verified catalog metadata for Phase 4-deferred TTS voices, Demucs, and FFmpeg (LGPL).
 * STRICTLY METADATA ONLY — NO Phase 4 synthesis, audio mixing, or video rendering is executed.
 */
object MultiEngineCatalog {

    val SHERPA_ONNX_EVALUATION_NOTE =
        "Adapter contract only (disabled). Prebuilt k2-fsa/sherpa-onnx Android AAR bundles its own ONNX Runtime C++ binary, risking libonnxruntime.so symbol collisions with com.microsoft.onnxruntime:onnxruntime-android:1.20.0. Revisit only after resolving single-runtime linking."

    val FASTTEXT_LID_NOTE =
        "Optional text-based LID model: lid.176.ftz (917 KB, 176 languages, CC-BY-SA-3.0 ShareAlike attribution required). Does not process raw audio directly."

    /** Verified Phase 4 TTS, Demucs, and FFmpeg catalog entries (metadata only). */
    val PHASE_4_FUTURE_CATALOG: List<FutureMediaModelSpec> = listOf(
        FutureMediaModelSpec(
            id = "piper-te-padmavathi-medium",
            category = "Telugu TTS (Piper VITS ONNX)",
            name = "te_IN-padmavathi-medium",
            languageCode = "te-IN",
            genderOrRole = "Female (1 speaker)",
            sizeLabel = "63.5 MB (.onnx + .json)",
            sampleRateHz = 22_050,
            license = "CC-BY-4.0 (ai4bharat/indicvoices_r)",
            commercialUseNote = "Permitted with CC-BY-4.0 attribution; verify dataset notice.",
            sourceUrl = "https://huggingface.co/rhasspy/piper-voices/tree/main/te/te_IN/padmavathi/medium",
            statusNote = "Verified model exists on Hugging Face. Deferred to Phase 4 (not active yet)."
        ),
        FutureMediaModelSpec(
            id = "piper-te-venkatesh-medium",
            category = "Telugu TTS (Piper VITS ONNX)",
            name = "te_IN-venkatesh-medium",
            languageCode = "te-IN",
            genderOrRole = "Male (1 speaker)",
            sizeLabel = "63.5 MB (.onnx + .json)",
            sampleRateHz = 22_050,
            license = "CC-BY-4.0 (ai4bharat/indicvoices_r)",
            commercialUseNote = "Permitted with CC-BY-4.0 attribution; verify dataset notice.",
            sourceUrl = "https://huggingface.co/rhasspy/piper-voices/tree/main/te/te_IN/venkatesh/medium",
            statusNote = "Verified model exists on Hugging Face. Deferred to Phase 4 (not active yet)."
        ),
        FutureMediaModelSpec(
            id = "piper-te-maya-medium",
            category = "Telugu TTS (Piper VITS ONNX)",
            name = "te_IN-maya-medium",
            languageCode = "te-IN",
            genderOrRole = "Female (1 speaker)",
            sizeLabel = "63.2 MB (.onnx + .json)",
            sampleRateHz = 22_050,
            license = "IITM IndicTTS license (review PDF before bundling)",
            commercialUseNote = "Check iitm.ac.in/donlab/indictts/downloads/license.pdf before commercial use.",
            sourceUrl = "https://huggingface.co/rhasspy/piper-voices/tree/main/te/te_IN/maya/medium",
            statusNote = "Verified model exists on Hugging Face. Deferred to Phase 4 (not active yet)."
        ),
        FutureMediaModelSpec(
            id = "indic-tiny-tts-telugu",
            category = "Telugu TTS (ONNX Runtime)",
            name = "sulabhkatiyar/indic-tiny-tts-telugu",
            languageCode = "te-IN",
            genderOrRole = "Male + Female (2 speakers, 22.5M params)",
            sizeLabel = "91.0 MB ONNX (encoder 17.7 + flow 19.2 + vocoder 54.2 MB)",
            sampleRateHz = 24_000,
            license = "CC-BY-4.0 (AI4Bharat Rasa)",
            commercialUseNote = "Permitted with CC-BY-4.0 attribution.",
            sourceUrl = "https://huggingface.co/sulabhkatiyar/indic-tiny-tts-telugu",
            statusNote = "Verified ONNX files exist on Hugging Face. Deferred to Phase 4 (not active yet)."
        ),
        FutureMediaModelSpec(
            id = "demucs-source-separation",
            category = "Audio Separation (Demucs)",
            name = "HTDemucs / Demucs (Dialogue vs Music/SFX)",
            languageCode = "language-agnostic",
            genderOrRole = "Source separation",
            sizeLabel = "~80–320 MB",
            sampleRateHz = 44_100,
            license = "MIT",
            commercialUseNote = "Heavy CPU/RAM on Android tablets; better suited for Phase 4 optional offload.",
            sourceUrl = "https://github.com/facebookresearch/demucs",
            statusNote = "Deferred to Phase 4. Contract only."
        ),
        FutureMediaModelSpec(
            id = "ffmpeg-lgpl-profile",
            category = "Media Processing (FFmpeg LGPL)",
            name = "FFmpeg (LGPL-2.1+ profile)",
            languageCode = "language-agnostic",
            genderOrRole = "Audio extraction, normalization, muxing & rendering",
            sizeLabel = "~15–30 MB / ABI",
            sampleRateHz = null,
            license = "LGPL-2.1+ (avoid GPL x264/x265 unless GPL-compliant)",
            commercialUseNote = "LGPL-friendly default already modeled by FfmpegCommandBuilder.",
            sourceUrl = "https://ffmpeg.org/",
            statusNote = "Deferred to Phase 4. Binary not bundled yet."
        ),
        FutureMediaModelSpec(
            id = "pyannote-speaker-diarization",
            category = "Speaker Diarization",
            name = "pyannote.audio (ONNX export candidate)",
            languageCode = "language-agnostic",
            genderOrRole = "Multi-speaker clustering",
            sizeLabel = "~100–300 MB",
            sampleRateHz = 16_000,
            license = "MIT code (gated HF weights — check license terms)",
            commercialUseNote = "Requires HF gated access & ONNX conversion before Android use.",
            sourceUrl = "https://github.com/pyannote/pyannote-audio",
            statusNote = "Optional future module. Adapter contract only; diarization labels are never treated as verified character names."
        )
    )
}
