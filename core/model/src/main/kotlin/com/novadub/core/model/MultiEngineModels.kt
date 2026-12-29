package com.novadub.core.model

/**
 * Supported Automatic Speech Recognition engine IDs (Module 1).
 * Only ONE ASR model is loaded into memory at any time.
 */
enum class AsrEngineId(
    val displayName: String,
    val license: String,
    val isOfflineCapable: Boolean,
    val availability: ModuleAvailability
) {
    WHISPER_CPP("Whisper.cpp (v1.9.6)", "MIT", true, ModuleAvailability.ACTIVE_PHASE_1),
    VOSK("Vosk Offline ASR (Kaldi)", "Apache-2.0", true, ModuleAvailability.ACTIVE_PHASE_1),
    SHERPA_ONNX("Sherpa-ONNX (Contract Only)", "Apache-2.0", true, ModuleAvailability.PLANNED_PHASE_2)
}

/**
 * Capability metadata describing an ASR engine's real supported languages and constraints.
 * Never claims unsupported languages are available.
 */
data class EngineCapabilityMetadata(
    val engineId: AsrEngineId,
    val supportedLanguageCodes: Set<String>,
    val supportsStreaming: Boolean,
    val supportsWordTimestamps: Boolean,
    val requiresDownloadableModel: Boolean,
    val recommendedRamGb: Int,
    val notes: String
)

/**
 * Non-destructive comparison entry keeping an alternative ASR engine's transcript separate
 * from the original Whisper.cpp transcript.
 */
data class AsrComparisonResult(
    val engineId: AsrEngineId,
    val modelId: String,
    val segments: List<TranscriptSegment>,
    val latencyMs: Long,
    val statusMessage: String
)

/**
 * Result of automatic Language Identification (Module 2).
 * English regional accents (en-US/GB/IN/AU/CA) are never reported as separate languages.
 */
data class LidLanguageScore(
    val languageCode: String,
    val displayName: String,
    val score: Float
)

data class LanguageSpan(
    val startMs: Long,
    val endMs: Long,
    val languageCode: String,
    val confidence: Float
)

data class LidResult(
    val detectedLanguageCode: String,
    val displayName: String,
    val confidence: Float,
    val isUncertain: Boolean,
    val isMultilingual: Boolean,
    val languageScores: List<LidLanguageScore> = emptyList(),
    val spans: List<LanguageSpan> = emptyList(),
    val method: String,
    val message: String
)

/**
 * Speech/silence interval produced by Silero VAD (Module 7).
 */
data class VadSpeechSegment(
    val startMs: Long,
    val endMs: Long,
    val meanSpeechProbability: Float
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
}

/**
 * Multi-engine translation provider IDs (Module 3).
 * IndicTrans2 remains the default offline provider; all cloud providers are optional BYO-key.
 */
enum class TranslationProviderId(
    val displayName: String,
    val isOffline: Boolean,
    val requiresApiKey: Boolean,
    val supportsContextualPrompt: Boolean,
    val defaultEndpoint: String,
    val defaultModelName: String,
    val licenseNote: String
) {
    INDICTRANS2_OFFLINE(
        displayName = "IndicTrans2 200M INT8 (Offline)",
        isOffline = true,
        requiresApiKey = false,
        supportsContextualPrompt = false,
        defaultEndpoint = "",
        defaultModelName = "indictrans2-en-indic-dist-200M-ONNX-int8",
        licenseNote = "MIT License · 100% offline"
    ),
    QWEN(
        displayName = "Qwen (DashScope / OpenAI-Compatible)",
        isOffline = false,
        requiresApiKey = true,
        supportsContextualPrompt = true,
        defaultEndpoint = "https://dashscope-intl.aliyuncs.com/compatible-mode/v1/chat/completions",
        defaultModelName = "qwen-plus",
        licenseNote = "API ToS · Qwen3 open weights mostly Apache-2.0"
    ),
    DEEPSEEK(
        displayName = "DeepSeek (Official API)",
        isOffline = false,
        requiresApiKey = true,
        supportsContextualPrompt = true,
        defaultEndpoint = "https://api.deepseek.com/chat/completions",
        defaultModelName = "deepseek-chat",
        licenseNote = "API ToS · V3/R1/V4 weights MIT"
    ),
    GLM(
        displayName = "GLM (Z.ai / Zhipu Official API)",
        isOffline = false,
        requiresApiKey = true,
        supportsContextualPrompt = true,
        defaultEndpoint = "https://api.z.ai/api/paas/v4/chat/completions",
        defaultModelName = "glm-4.6",
        licenseNote = "API ToS · verify per version (4.5/4.6 MIT; 5.x bespoke)"
    ),
    GOOGLE_TRANSLATE_V3(
        displayName = "Google Cloud Translation API v3",
        isOffline = false,
        requiresApiKey = true,
        supportsContextualPrompt = false,
        defaultEndpoint = "https://translation.googleapis.com/language/translate/v2",
        defaultModelName = "nmt",
        licenseNote = "Google Cloud ToS · BYO API key / optional paid"
    ),
    MICROSOFT_TRANSLATOR(
        displayName = "Microsoft Translator API v3",
        isOffline = false,
        requiresApiKey = true,
        supportsContextualPrompt = false,
        defaultEndpoint = "https://api.cognitive.microsofttranslator.com/translate?api-version=3.0",
        defaultModelName = "translator-v3",
        licenseNote = "Azure ToS · BYO key + region / optional paid"
    )
}

/**
 * Routing mode controlling how NOVA DUB picks a translation provider (Module 4).
 * Defaults to [OFFLINE_ONLY] to uphold privacy and zero mandatory paid APIs.
 */
enum class TranslationRoutingMode(val displayName: String, val description: String) {
    OFFLINE_ONLY(
        "Offline Only (Default)",
        "Uses local IndicTrans2 200M INT8 + NOVA Context Engine. Zero network calls."
    ),
    AUTOMATIC(
        "Automatic Recommendation",
        "Selects the best configured, reachable provider for the pair; falls back to IndicTrans2 offline."
    ),
    MANUAL(
        "Manual Provider Selection",
        "Uses only the provider you explicitly selected. Never silently switches."
    )
}

data class ProviderConfig(
    val providerId: TranslationProviderId,
    val enabled: Boolean = providerId.isOffline,
    val endpoint: String = providerId.defaultEndpoint,
    val modelName: String = providerId.defaultModelName,
    val region: String = "", // Used by Microsoft Translator (Ocp-Apim-Subscription-Region)
    val hasApiKeyStored: Boolean = false,
    val allowLocalSelfHosted: Boolean = false,
    val consentGranted: Boolean = false
) {
    val isConfiguredForUse: Boolean
        get() = when {
            providerId.isOffline -> true
            !enabled || !consentGranted -> false
            allowLocalSelfHosted && endpoint.isNotBlank() -> true
            else -> hasApiKeyStored && endpoint.isNotBlank()
        }
}

data class ProviderHealthResult(
    val providerId: TranslationProviderId,
    val isAvailable: Boolean,
    val latencyMs: Long,
    val message: String,
    val checkedAtEpochMs: Long = System.currentTimeMillis()
)

data class RecommendationDecision(
    val selectedProvider: TranslationProviderId,
    val mode: TranslationRoutingMode,
    val reason: String,
    val rankedCandidates: List<Pair<TranslationProviderId, Int>>,
    val fellBackToOffline: Boolean
)

/**
 * Single provider output entry shown in the Translation Quality Comparison UI (Module 6).
 * Note: Never uses an LLM's self-reported confidence as proof of translation accuracy.
 */
data class TranslationComparisonEntry(
    val providerId: TranslationProviderId,
    val rawTranslation: String,
    val contextRefinedTranslation: String,
    val latencyMs: Long,
    val structuralQuality: LocalizationQualityReport?,
    val statusMessage: String,
    val succeeded: Boolean
)

/**
 * Metadata entry describing verified Phase 4 TTS / audio-separation / FFmpeg catalog options.
 * Strictly informational metadata — ZERO Phase 4 synthesis or rendering runs yet.
 */
data class FutureMediaModelSpec(
    val id: String,
    val category: String,
    val name: String,
    val languageCode: String,
    val genderOrRole: String,
    val sizeLabel: String,
    val sampleRateHz: Int?,
    val license: String,
    val commercialUseNote: String,
    val sourceUrl: String,
    val statusNote: String
)

/**
 * Downloadable Vosk model descriptor (verified Apache-2.0 URLs and sizes).
 */
data class VoskModelSpec(
    val id: String,
    val displayName: String,
    val languageCode: String,
    val accentHint: String,
    val zipUrl: String,
    val zipSizeBytes: Long,
    val license: String,
    val notes: String
)
