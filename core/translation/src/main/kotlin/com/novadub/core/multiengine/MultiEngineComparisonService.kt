package com.novadub.core.multiengine

import com.novadub.core.ai.multiengine.ProviderTranslationRequest
import com.novadub.core.ai.multiengine.TranslationProvider
import com.novadub.core.model.CharacterMemoryEntry
import com.novadub.core.model.GlossaryEntry
import com.novadub.core.model.LocalizationQualityLevel
import com.novadub.core.model.LocalizationQualityReport
import com.novadub.core.model.LocalizationStyle
import com.novadub.core.model.ProviderConfig
import com.novadub.core.model.StudioResult
import com.novadub.core.model.TranscriptSegment
import com.novadub.core.model.TranslationComparisonEntry
import com.novadub.core.model.TranslationProviderId
import com.novadub.core.translation.ContextEngine

/**
 * Side-by-side translation comparison service (Module 6) integrating ALL providers
 * with the existing untouched Phase 3C [ContextEngine], Glossary, and Character Memory.
 *
 * Safeguards:
 * - Only runs providers that are explicitly configured and available.
 * - Never trusts an LLM's self-reported confidence as proof of semantic accuracy.
 * - Applies deterministic structural quality checks (script presence, glossary match,
 *   empty/untranslated check, length ratio).
 */
class MultiEngineComparisonService(
    private val providers: List<TranslationProvider>,
    private val contextEngine: ContextEngine = ContextEngine()
) {
    fun configuredProviders(
        configs: Map<TranslationProviderId, ProviderConfig>,
        includeOfflineIfAvailable: Boolean = true
    ): List<TranslationProvider> = providers.filter { provider ->
        val cfg = configs[provider.providerId] ?: ProviderConfig(provider.providerId)
        if (provider.supportsOffline) includeOfflineIfAvailable && provider.isConfigured(cfg)
        else provider.isConfigured(cfg)
    }

    suspend fun compareSegment(
        targetSegment: TranscriptSegment,
        allSegments: List<TranscriptSegment>,
        configs: Map<TranslationProviderId, ProviderConfig>,
        glossary: List<GlossaryEntry>,
        characterMemory: List<CharacterMemoryEntry>,
        style: LocalizationStyle = LocalizationStyle.CINEMATIC,
        sourceLanguageCode: String = "en",
        targetLanguageCode: String = "te",
        isOnline: Boolean = false
    ): List<TranslationComparisonEntry> {
        val ordered = allSegments.sortedWith(compareBy({ it.startMs }, { it.orderIndex }))
        val targetIndex = ordered.indexOfFirst { it.id == targetSegment.id }
        val window = if (targetIndex >= 0) contextEngine.buildWindow(ordered, targetIndex) else null
        val speakerMemory = characterMemory.firstOrNull {
            it.speakerId.equals(targetSegment.speakerLabel, ignoreCase = true) ||
                it.characterName.equals(targetSegment.speakerLabel, ignoreCase = true)
        }
        val charNotes = speakerMemory?.let {
            buildString {
                if (it.characterName.isNotBlank()) append("Name=${it.characterName}; ")
                if (it.relationshipNote.isNotBlank()) append("Relation=${it.relationshipNote}; ")
                if (it.preferredAddressForm.isNotBlank()) append("Address=${it.preferredAddressForm}; ")
                if (it.speechPreference.isNotBlank()) append("Voice=${it.speechPreference}")
            }.trim()
        }.orEmpty()
        val glossaryPairs = glossary
            .filter { it.isUserApproved && it.sourceTerm.isNotBlank() && it.targetTerm.isNotBlank() }
            .filter { targetSegment.sourceText.contains(it.sourceTerm, ignoreCase = true) }
            .associate { it.sourceTerm to it.targetTerm }

        val activeProviders = providers.filter { provider ->
            val cfg = configs[provider.providerId] ?: ProviderConfig(provider.providerId)
            if (provider.supportsOffline) provider.isConfigured(cfg)
            else isOnline && provider.isConfigured(cfg)
        }

        val results = mutableListOf<TranslationComparisonEntry>()
        for (provider in activeProviders) {
            val cfg = configs[provider.providerId] ?: ProviderConfig(provider.providerId)
            val req = ProviderTranslationRequest(
                sourceText = targetSegment.sourceText,
                sourceLanguageCode = sourceLanguageCode,
                targetLanguageCode = targetLanguageCode,
                style = style,
                precedingDialogue = window?.preceding?.map { "${it.speakerLabel}: ${it.sourceText}" }.orEmpty(),
                followingDialogue = window?.following?.map { "${it.speakerLabel}: ${it.sourceText}" }.orEmpty(),
                speakerLabel = targetSegment.speakerLabel,
                characterNotes = charNotes,
                sceneContext = window?.sceneLabel.orEmpty(),
                glossaryPairs = glossaryPairs,
                config = cfg
            )
            val started = System.currentTimeMillis()
            when (val res = provider.translate(req)) {
                is StudioResult.Success -> {
                    val refined = applyGlossaryOverlay(res.data.translatedText, glossaryPairs)
                    val quality = evaluateStructuralQuality(
                        source = targetSegment.sourceText,
                        translation = refined,
                        targetLanguageCode = targetLanguageCode,
                        glossaryPairs = glossaryPairs,
                        style = style,
                        contextCount = window?.totalContextSegments ?: 0
                    )
                    results.add(
                        TranslationComparisonEntry(
                            providerId = provider.providerId,
                            rawTranslation = res.data.translatedText,
                            contextRefinedTranslation = refined,
                            latencyMs = res.data.latencyMs,
                            structuralQuality = quality,
                            statusMessage = "OK (${res.data.modelUsed})",
                            succeeded = true
                        )
                    )
                }
                is StudioResult.Error -> {
                    results.add(
                        TranslationComparisonEntry(
                            providerId = provider.providerId,
                            rawTranslation = "",
                            contextRefinedTranslation = "",
                            latencyMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
                            structuralQuality = null,
                            statusMessage = res.message,
                            succeeded = false
                        )
                    )
                }
            }
        }
        return results
    }

    private fun applyGlossaryOverlay(text: String, glossaryPairs: Map<String, String>): String {
        var out = text.trim()
        // Only apply exact user-approved source-term remnants (never invent new wording).
        for ((src, dst) in glossaryPairs) {
            if (out.contains(src, ignoreCase = true) && !out.contains(dst)) {
                out = Regex("""(?i)\b${Regex.escape(src)}\b""").replace(out, dst)
            }
        }
        return out
    }

    private fun evaluateStructuralQuality(
        source: String,
        translation: String,
        targetLanguageCode: String,
        glossaryPairs: Map<String, String>,
        style: LocalizationStyle,
        contextCount: Int
    ): LocalizationQualityReport {
        val issues = mutableListOf<String>()
        var score = 100
        if (translation.isBlank()) {
            issues.add("Empty translation output.")
            score -= 80
        }
        if (targetLanguageCode.startsWith("te")) {
            val teluguChars = translation.count { it in '\u0C00'..'\u0C7F' }
            if (teluguChars == 0 && translation.isNotBlank()) {
                issues.add("No Telugu Unicode characters detected.")
                score -= 50
            }
        }
        var glossaryMatches = 0
        for ((src, dst) in glossaryPairs) {
            if (translation.contains(dst)) glossaryMatches++
            else {
                issues.add("Glossary term missing: $src → $dst")
                score -= 10
            }
        }
        val ratio = translation.length.toFloat() / source.length.coerceAtLeast(1).toFloat()
        if (source.length >= 12 && (ratio < 0.2f || ratio > 4.0f)) {
            issues.add("Unusual length ratio (${"%.2f".format(ratio)}×).")
            score -= 15
        }
        val clamped = score.coerceIn(0, 100)
        val level = when {
            clamped >= 85 -> LocalizationQualityLevel.GOOD
            clamped >= 60 -> LocalizationQualityLevel.ACCEPTABLE
            else -> LocalizationQualityLevel.NEEDS_REVIEW
        }
        return LocalizationQualityReport(
            level = level,
            scorePercent = clamped,
            issues = issues,
            glossaryMatches = glossaryMatches,
            styleApplied = style,
            contextWindowSize = contextCount,
            disclaimer = "Structural check only (not LLM self-confidence). Human Telugu review recommended."
        )
    }
}
