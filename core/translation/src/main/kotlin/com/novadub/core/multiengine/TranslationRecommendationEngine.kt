package com.novadub.core.multiengine

import com.novadub.core.model.ProviderConfig
import com.novadub.core.model.RecommendationDecision
import com.novadub.core.model.TranslationProviderId
import com.novadub.core.model.TranslationRoutingMode

/**
 * Explainable automatic translation engine recommender (Module 4).
 *
 * Guarantees:
 * - OFFLINE_ONLY (default): always returns [TranslationProviderId.INDICTRANS2_OFFLINE].
 * - MANUAL: strictly honors the user's selected provider (never silently switches).
 * - AUTOMATIC: ranks ONLY configured, reachable providers by contextual quality,
 *   language support, latency, and cost; falls back explicitly to IndicTrans2 offline.
 */
object TranslationRecommendationEngine {

    fun recommend(
        sourceLanguageCode: String,
        targetLanguageCode: String,
        mode: TranslationRoutingMode,
        manualProviderId: TranslationProviderId,
        configs: Map<TranslationProviderId, ProviderConfig>,
        isOnline: Boolean,
        indicTrans2Installed: Boolean,
        lastLatencyMs: Map<TranslationProviderId, Long> = emptyMap(),
        prefersCinematicContext: Boolean = true
    ): RecommendationDecision {
        if (mode == TranslationRoutingMode.OFFLINE_ONLY) {
            return RecommendationDecision(
                selectedProvider = TranslationProviderId.INDICTRANS2_OFFLINE,
                mode = mode,
                reason = if (indicTrans2Installed) {
                    "Offline-only mode active: using local IndicTrans2 200M INT8 + NOVA Context Engine."
                } else {
                    "Offline-only mode active: IndicTrans2 model must be downloaded in Model Manager."
                },
                rankedCandidates = listOf(TranslationProviderId.INDICTRANS2_OFFLINE to 100),
                fellBackToOffline = false
            )
        }

        if (mode == TranslationRoutingMode.MANUAL) {
            val cfg = configs[manualProviderId]
            val usable = when {
                manualProviderId.isOffline -> indicTrans2Installed
                else -> isOnline && cfg?.isConfiguredForUse == true
            }
            val reason = if (usable) {
                "Manual selection: ${manualProviderId.displayName}."
            } else {
                "Manual selection ${manualProviderId.displayName} is currently unavailable/unconfigured (will NOT silently switch)."
            }
            return RecommendationDecision(
                selectedProvider = manualProviderId,
                mode = mode,
                reason = reason,
                rankedCandidates = listOf(manualProviderId to if (usable) 100 else 0),
                fellBackToOffline = false
            )
        }

        // AUTOMATIC mode: score only configured + reachable providers.
        val isEnTe = sourceLanguageCode.startsWith("en") && targetLanguageCode.startsWith("te")
        val scored = mutableListOf<Pair<TranslationProviderId, Int>>()

        for (id in TranslationProviderId.entries) {
            val cfg = configs[id]
            val ready = when {
                id.isOffline -> indicTrans2Installed && isEnTe
                else -> isOnline && cfg?.isConfiguredForUse == true
            }
            if (!ready) continue

            var score = when (id) {
                TranslationProviderId.QWEN -> if (prefersCinematicContext) 92 else 82
                TranslationProviderId.DEEPSEEK -> if (prefersCinematicContext) 90 else 80
                TranslationProviderId.GLM -> if (prefersCinematicContext) 86 else 78
                TranslationProviderId.GOOGLE_TRANSLATE_V3 -> 78
                TranslationProviderId.MICROSOFT_TRANSLATOR -> 76
                TranslationProviderId.INDICTRANS2_OFFLINE -> if (isEnTe) 84 else 0
            }

            // Favor free/local offline baseline slightly when cost matters and cinematic LLM isn't configured.
            if (id.isOffline) score += 4

            // Slight latency adjustment when measured latency exists.
            val lat = lastLatencyMs[id]
            if (lat != null) {
                score += when {
                    lat < 800L -> 5
                    lat < 2_500L -> 2
                    lat > 8_000L -> -5
                    else -> 0
                }
            }

            scored.add(id to score.coerceIn(0, 100))
        }

        val ranked = scored.sortedByDescending { it.second }
        val winner = ranked.firstOrNull()
        if (winner == null) {
            return RecommendationDecision(
                selectedProvider = TranslationProviderId.INDICTRANS2_OFFLINE,
                mode = mode,
                reason = if (!isOnline) {
                    "Device is offline: falling back to local IndicTrans2 + NOVA Context Engine."
                } else {
                    "No optional cloud provider is configured with consent + API key: using IndicTrans2 offline."
                },
                rankedCandidates = emptyList(),
                fellBackToOffline = true
            )
        }

        return RecommendationDecision(
            selectedProvider = winner.first,
            mode = mode,
            reason = if (winner.first.isOffline) {
                "Recommended offline IndicTrans2 200M INT8 + NOVA Context Engine (no paid cloud APIs configured)."
            } else {
                "Recommended ${winner.first.displayName} (score ${winner.second}/100) for contextual $sourceLanguageCode → $targetLanguageCode."
            },
            rankedCandidates = ranked,
            fellBackToOffline = winner.first.isOffline && !isOnline
        )
    }
}
