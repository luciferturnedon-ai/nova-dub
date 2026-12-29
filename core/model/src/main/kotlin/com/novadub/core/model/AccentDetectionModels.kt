package com.novadub.core.model

/**
 * The five supported regional English accent categories for Phase 3D automatic detection.
 * Maps 1:1 to existing [SourceLanguage] profiles so downstream Whisper hints,
 * reversible normalization, and IndicTrans2 eng_Latn → tel_Telu routing stay intact.
 */
enum class AccentCategory(
    val bcp47Code: String,
    val displayName: String,
    val shortLabel: String,
    val sourceLanguage: SourceLanguage,
    val rawLabelAliases: Set<String>
) {
    US(
        bcp47Code = "en-US",
        displayName = "English (United States)",
        shortLabel = "US",
        sourceLanguage = SourceLanguage.ENGLISH_US,
        rawLabelAliases = setOf("us", "usa", "united_states", "american", "en-us")
    ),
    GB(
        bcp47Code = "en-GB",
        displayName = "English (United Kingdom)",
        shortLabel = "UK",
        sourceLanguage = SourceLanguage.ENGLISH_GB,
        rawLabelAliases = setOf("england", "uk", "gb", "british", "en-gb")
    ),
    IN(
        bcp47Code = "en-IN",
        displayName = "English (India)",
        shortLabel = "IN",
        sourceLanguage = SourceLanguage.ENGLISH_IN,
        rawLabelAliases = setOf("indian", "india", "in", "en-in")
    ),
    AU(
        bcp47Code = "en-AU",
        displayName = "English (Australia)",
        shortLabel = "AU",
        sourceLanguage = SourceLanguage.ENGLISH_AU,
        rawLabelAliases = setOf("australia", "australian", "au", "en-au")
    ),
    CA(
        bcp47Code = "en-CA",
        displayName = "English (Canada)",
        shortLabel = "CA",
        sourceLanguage = SourceLanguage.ENGLISH_CA,
        rawLabelAliases = setOf("canada", "canadian", "ca", "en-ca")
    );

    companion object {
        fun fromRawLabel(label: String): AccentCategory? {
            val normalized = label.trim().lowercase().replace("'", "")
            return entries.firstOrNull { normalized in it.rawLabelAliases }
        }

        fun fromSourceLanguage(sourceLanguage: SourceLanguage): AccentCategory? =
            entries.firstOrNull { it.sourceLanguage == sourceLanguage }
    }
}

enum class AccentConfidenceTier(val label: String) {
    HIGH("High"),
    MEDIUM("Medium"),
    LOW("Low"),
    MIXED_ACCENT("Mixed Accents"),
    UNCERTAIN("Uncertain")
}

enum class AccentDetectionStatus(val label: String) {
    IDLE("Not analyzed yet"),
    ANALYZING("Analyzing audio…"),
    AUTO_SELECTED("Automatically selected"),
    CONFIRMATION_REQUIRED("Confirm one of the top 2 accents"),
    LOW_CONFIDENCE_FALLBACK("Low confidence — using General English / Auto Detect"),
    MIXED_ACCENT_DETECTED("Mixed-accent dialogue — confirm or use Auto Detect"),
    AUDIO_REJECTED("Audio unsuitable for accent detection — using Auto Detect"),
    NON_ENGLISH_OR_UNVERIFIED("English not verified — accent detection skipped"),
    MODEL_NOT_INSTALLED("Offline accent ONNX model not installed — using Auto Detect"),
    MANUAL_OVERRIDE("Manual override active"),
    ERROR("Detection error")
}

/**
 * Configurable thresholds controlling Phase 3D automatic accent routing.
 * Users can adjust confidence thresholds in Transcript Editor or Settings.
 */
data class AccentDetectionConfig(
    val highConfidenceThreshold: Float = 0.78f,
    val mediumConfidenceThreshold: Float = 0.45f,
    val minMarginForAutoSelect: Float = 0.15f,
    val maxOutOfSetProbability: Float = 0.35f,
    val maxMixedAccentDisagreementRatio: Float = 0.35f,
    val minSpeechRatio: Float = 0.25f,
    val minSnrDb: Double = 6.0,
    val maxMusicFlatnessRatio: Double = 0.42,
    val maxAnalyzedSegments: Int = 12,
    val segmentDurationMs: Long = 4_000L,
    val minAudioDurationMs: Long = 1_500L
) {
    /** Ensures thresholds stay ordered and bounded inside valid probability ranges. */
    fun sanitized(): AccentDetectionConfig {
        val med = mediumConfidenceThreshold.coerceIn(0.25f, 0.85f)
        val high = highConfidenceThreshold.coerceIn((med + 0.05f).coerceAtMost(0.95f), 0.98f)
        return copy(
            highConfidenceThreshold = high,
            mediumConfidenceThreshold = med,
            minMarginForAutoSelect = minMarginForAutoSelect.coerceIn(0.05f, 0.45f),
            maxOutOfSetProbability = maxOutOfSetProbability.coerceIn(0.10f, 0.70f),
            maxMixedAccentDisagreementRatio = maxMixedAccentDisagreementRatio.coerceIn(0.15f, 0.75f),
            minSpeechRatio = minSpeechRatio.coerceIn(0.10f, 0.70f),
            minSnrDb = minSnrDb.coerceIn(0.0, 25.0),
            maxMusicFlatnessRatio = maxMusicFlatnessRatio.coerceIn(0.15, 0.80),
            maxAnalyzedSegments = maxAnalyzedSegments.coerceIn(3, 24),
            segmentDurationMs = segmentDurationMs.coerceIn(2_000L, 10_000L),
            minAudioDurationMs = minAudioDurationMs.coerceIn(500L, 5_000L)
        )
    }
}

/**
 * Objective acoustic signal quality metrics extracted from raw 16 kHz mono PCM samples
 * before running any accent classifier. Prevents forced guesses on silence, music, or noise.
 */
data class AudioQualityAssessment(
    val durationMs: Long,
    val rmsEnergy: Double,
    val peakAmplitude: Double,
    val speechFrameRatio: Double,
    val estimatedSnrDb: Double,
    val zeroCrossingRate: Double,
    val spectralFlatness: Double,
    val spectralFlux: Double,
    val isLikelySilence: Boolean,
    val isLikelyMusic: Boolean,
    val isLikelyNoise: Boolean,
    val isSpeechSuitable: Boolean,
    val rejectionReason: String? = null
)

/**
 * Raw classifier output for a single sampled audio window.
 */
data class AccentSegmentPrediction(
    val segmentIndex: Int,
    val startMs: Long,
    val endMs: Long,
    val scores: Map<AccentCategory, Float>,
    val outOfSetProbability: Float = 0f,
    val audioQuality: AudioQualityAssessment
) {
    val topCategory: AccentCategory? get() = scores.maxByOrNull { it.value }?.key
    val topScore: Float get() = scores.maxByOrNull { it.value }?.value ?: 0f
}

/**
 * Final decision emitted by the Phase 3D English Accent Detection Engine.
 */
data class AccentDetectionResult(
    val status: AccentDetectionStatus,
    val confidenceTier: AccentConfidenceTier,
    val detectedAccent: AccentCategory?,
    val recommendedSourceLanguage: SourceLanguage,
    val confidence: Float,
    val categoryScores: Map<AccentCategory, Float> = emptyMap(),
    val outOfSetProbability: Float = 0f,
    val topTwoCandidates: List<Pair<AccentCategory, Float>> = emptyList(),
    val segmentPredictions: List<AccentSegmentPrediction> = emptyList(),
    val audioQuality: AudioQualityAssessment? = null,
    val englishVerified: Boolean = true,
    val modelId: String? = null,
    val isCachedResult: Boolean = false,
    val isManualOverride: Boolean = false,
    val reason: String,
    val analyzedAtEpochMs: Long = System.currentTimeMillis()
) {
    val confidencePercent: Int get() = (confidence.coerceIn(0f, 1f) * 100f).toInt()
}

data class AccentModelSpec(
    val id: String,
    val name: String,
    val architecture: String,
    val license: String,
    val repoUrl: String,
    val upstreamCheckpointBytes: Long,
    val labelCount: Int,
    val supportsOutOfSetRejection: Boolean,
    val isRecommended: Boolean,
    val inputKind: String,
    val publishedNote: String,
    val limitationNote: String
)

data class AccentModelStatus(
    val spec: AccentModelSpec,
    val isOnnxImported: Boolean = false,
    val isSelected: Boolean = false,
    val localPath: String? = null,
    val actualSizeBytes: Long = 0L,
    val sha256Hex: String? = null,
    val errorMessage: String? = null
)

/**
 * Result of the English-language verification gate executed before accent classification.
 */
data class EnglishVerificationResult(
    val isEnglish: Boolean,
    val detectedLanguageCode: String,
    val confidence: Float?,
    val method: String,
    val reason: String
)
