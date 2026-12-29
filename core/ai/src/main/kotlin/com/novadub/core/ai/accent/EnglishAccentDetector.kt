package com.novadub.core.ai.accent

import com.novadub.core.model.AccentDetectionConfig
import com.novadub.core.model.AccentDetectionResult
import com.novadub.core.model.EnglishVerificationResult
import com.novadub.core.model.ModuleAvailability

/**
 * Pre-gate verifying spoken audio is English before accent classification runs.
 */
interface EnglishLanguageVerifier {
    suspend fun verifyEnglish(
        wavPath: String,
        existingTranscriptText: String? = null,
        selectedLanguageHint: String = "en"
    ): EnglishVerificationResult
}

/**
 * Offline-first English accent classification contract (Phase 3D).
 *
 * Implementations analyze speech audio features independently of Whisper transcription,
 * return per-category confidence scores across US/GB/IN/AU/CA plus uncertainty mass,
 * and never force a classification when audio quality or confidence is insufficient.
 */
interface EnglishAccentDetector {
    val engineName: String
    val availability: ModuleAvailability

    fun isModelInstalled(): Boolean
    fun installedModelId(): String?

    suspend fun detectAccent(
        wavPath: String,
        config: AccentDetectionConfig = AccentDetectionConfig(),
        englishVerified: Boolean = true,
        onProgress: (fraction: Float, message: String) -> Unit = { _, _ -> }
    ): AccentDetectionResult

    fun cancel()
    fun release()
}
