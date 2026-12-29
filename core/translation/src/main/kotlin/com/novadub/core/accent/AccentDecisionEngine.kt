package com.novadub.core.accent

import com.novadub.core.model.AccentCategory
import com.novadub.core.model.AccentConfidenceTier
import com.novadub.core.model.AccentDetectionConfig
import com.novadub.core.model.AccentDetectionResult
import com.novadub.core.model.AccentDetectionStatus
import com.novadub.core.model.AccentSegmentPrediction
import com.novadub.core.model.AudioQualityAssessment
import com.novadub.core.model.SourceLanguage
import kotlin.math.exp

/**
 * Pure-Kotlin aggregation and confidence policy engine for Phase 3D.
 *
 * Rules:
 * - Never forces a classification when speech quality is poor, out-of-set mass is high,
 *   dialogue mixes accents, or confidence/margin fall below configurable thresholds.
 * - HIGH confidence  → automatically selects detected accent.
 * - MEDIUM confidence → returns top 2 candidates for user confirmation.
 * - LOW / MIXED / UNCERTAIN → safely falls back to General English / Auto Detect.
 */
object AccentDecisionEngine {

    /** Numerically stable softmax converting raw model logits to probabilities. */
    fun softmax(logits: FloatArray, temperature: Float = 1.0f): FloatArray {
        if (logits.isEmpty()) return FloatArray(0)
        val temp = temperature.coerceAtLeast(0.05f)
        var maxVal = Float.NEGATIVE_INFINITY
        for (v in logits) {
            val scaled = v / temp
            if (scaled > maxVal) maxVal = scaled
        }
        val exps = DoubleArray(logits.size)
        var sum = 0.0
        for (i in logits.indices) {
            val e = exp(((logits[i] / temp) - maxVal).toDouble())
            exps[i] = e
            sum += e
        }
        return if (sum <= 0.0) {
            FloatArray(logits.size) { 1f / logits.size.toFloat() }
        } else {
            FloatArray(logits.size) { i -> (exps[i] / sum).toFloat() }
        }
    }

    /**
     * Maps raw probability distribution and model label list into the 5 supported
     * [AccentCategory] buckets plus aggregated `outOfSetProbability` (for 16-class
     * CommonAccent models covering Scotland, Ireland, NZ, Singapore, etc.).
     */
    fun mapLabelProbabilities(
        labels: List<String>,
        probabilities: FloatArray
    ): Pair<Map<AccentCategory, Float>, Float> {
        val scores = AccentCategory.entries.associateWith { 0f }.toMutableMap()
        var outOfSet = 0f
        val count = minOf(labels.size, probabilities.size)
        for (i in 0 until count) {
            val p = probabilities[i].coerceIn(0f, 1f)
            val cat = AccentCategory.fromRawLabel(labels[i])
            if (cat != null) {
                scores[cat] = (scores[cat] ?: 0f) + p
            } else {
                outOfSet += p
            }
        }
        return scores to outOfSet.coerceIn(0f, 1f)
    }

    fun decide(
        segmentPredictions: List<AccentSegmentPrediction>,
        config: AccentDetectionConfig = AccentDetectionConfig(),
        aggregateQuality: AudioQualityAssessment? = null,
        englishVerified: Boolean = true,
        modelId: String? = null
    ): AccentDetectionResult {
        val cfg = config.sanitized()

        if (!englishVerified) {
            return AccentDetectionResult(
                status = AccentDetectionStatus.NON_ENGLISH_OR_UNVERIFIED,
                confidenceTier = AccentConfidenceTier.UNCERTAIN,
                detectedAccent = null,
                recommendedSourceLanguage = SourceLanguage.ENGLISH_AUTO,
                confidence = 0f,
                audioQuality = aggregateQuality,
                englishVerified = false,
                modelId = modelId,
                reason = "Audio has not been verified as English. Accent detection was skipped to avoid false classification."
            )
        }

        val usable = segmentPredictions.filter { it.audioQuality.isSpeechSuitable }
        if (usable.isEmpty()) {
            val reason = aggregateQuality?.rejectionReason
                ?: segmentPredictions.firstOrNull()?.audioQuality?.rejectionReason
                ?: "No clear English speech segments detected (silence, music, or excessive noise)."
            return AccentDetectionResult(
                status = AccentDetectionStatus.AUDIO_REJECTED,
                confidenceTier = AccentConfidenceTier.UNCERTAIN,
                detectedAccent = null,
                recommendedSourceLanguage = SourceLanguage.ENGLISH_AUTO,
                confidence = 0f,
                segmentPredictions = segmentPredictions,
                audioQuality = aggregateQuality,
                modelId = modelId,
                reason = reason
            )
        }

        // Speech-quality-weighted aggregation across usable segments.
        val weightedScores = AccentCategory.entries.associateWith { 0.0 }.toMutableMap()
        var weightedOutOfSet = 0.0
        var totalWeight = 0.0

        for (seg in usable) {
            val snrFactor = ((seg.audioQuality.estimatedSnrDb - cfg.minSnrDb).coerceAtLeast(1.0) / 20.0)
                .coerceIn(0.25, 1.5)
            val weight = seg.audioQuality.speechFrameRatio.coerceIn(0.1, 1.0) * snrFactor
            totalWeight += weight
            for (cat in AccentCategory.entries) {
                weightedScores[cat] = (weightedScores[cat] ?: 0.0) + (seg.scores[cat] ?: 0f).toDouble() * weight
            }
            weightedOutOfSet += seg.outOfSetProbability.toDouble() * weight
        }

        val normScores = AccentCategory.entries.associateWith { cat ->
            if (totalWeight > 0.0) ((weightedScores[cat] ?: 0.0) / totalWeight).toFloat().coerceIn(0f, 1f) else 0f
        }
        val avgOutOfSet = if (totalWeight > 0.0) (weightedOutOfSet / totalWeight).toFloat().coerceIn(0f, 1f) else 0f
        val ranked = normScores.entries.sortedByDescending { it.value }.map { it.key to it.value }
        val top = ranked.getOrNull(0) ?: (AccentCategory.US to 0f)
        val second = ranked.getOrNull(1) ?: (AccentCategory.GB to 0f)
        val margin = (top.second - second.second).coerceAtLeast(0f)
        val topTwo = ranked.take(2)

        // Check out-of-set accent probability mass (e.g., Scottish/Irish/NZ/Singaporean English).
        if (avgOutOfSet > cfg.maxOutOfSetProbability) {
            return AccentDetectionResult(
                status = AccentDetectionStatus.LOW_CONFIDENCE_FALLBACK,
                confidenceTier = AccentConfidenceTier.UNCERTAIN,
                detectedAccent = null,
                recommendedSourceLanguage = SourceLanguage.ENGLISH_AUTO,
                confidence = top.second,
                categoryScores = normScores,
                outOfSetProbability = avgOutOfSet,
                topTwoCandidates = topTwo,
                segmentPredictions = segmentPredictions,
                audioQuality = aggregateQuality,
                modelId = modelId,
                reason = "High probability (${(avgOutOfSet * 100).toInt()}%) of an accent outside US/UK/IN/AU/CA. Using General English / Auto Detect."
            )
        }

        // Detect mixed-accent dialogue when multiple confident segments disagree strongly.
        if (usable.size >= 2) {
            val confidentWinners = usable
                .filter { it.topCategory != null && it.topScore >= cfg.mediumConfidenceThreshold }
                .mapNotNull { it.topCategory }
            if (confidentWinners.size >= 2) {
                val winnerCounts = confidentWinners.groupingBy { it }.eachCount()
                val dominantCount = winnerCounts.values.maxOrNull() ?: 0
                val disagreementRatio = 1.0f - (dominantCount.toFloat() / confidentWinners.size.toFloat())
                if (disagreementRatio >= cfg.maxMixedAccentDisagreementRatio) {
                    val distinctTopTwo = winnerCounts.entries
                        .sortedByDescending { it.value }
                        .take(2)
                        .map { it.key to (normScores[it.key] ?: 0f) }
                    return AccentDetectionResult(
                        status = AccentDetectionStatus.MIXED_ACCENT_DETECTED,
                        confidenceTier = AccentConfidenceTier.MIXED_ACCENT,
                        detectedAccent = null,
                        recommendedSourceLanguage = SourceLanguage.ENGLISH_AUTO,
                        confidence = top.second,
                        categoryScores = normScores,
                        outOfSetProbability = avgOutOfSet,
                        topTwoCandidates = if (distinctTopTwo.size == 2) distinctTopTwo else topTwo,
                        segmentPredictions = segmentPredictions,
                        audioQuality = aggregateQuality,
                        modelId = modelId,
                        reason = "Multiple accents detected across ${usable.size} speech segments (${(disagreementRatio * 100).toInt()}% disagreement). Choose an accent or keep Auto Detect."
                    )
                }
            }
        }

        // High confidence → automatic selection.
        if (top.second >= cfg.highConfidenceThreshold && margin >= cfg.minMarginForAutoSelect) {
            return AccentDetectionResult(
                status = AccentDetectionStatus.AUTO_SELECTED,
                confidenceTier = AccentConfidenceTier.HIGH,
                detectedAccent = top.first,
                recommendedSourceLanguage = top.first.sourceLanguage,
                confidence = top.second,
                categoryScores = normScores,
                outOfSetProbability = avgOutOfSet,
                topTwoCandidates = topTwo,
                segmentPredictions = segmentPredictions,
                audioQuality = aggregateQuality,
                modelId = modelId,
                reason = "High confidence across ${usable.size} speech segment(s) (margin ${(margin * 100).toInt()}% over ${second.first.shortLabel})."
            )
        }

        // Medium confidence (or high score with narrow margin between e.g. US & CA) → confirm top 2.
        if (top.second >= cfg.mediumConfidenceThreshold) {
            val detail = if (top.second >= cfg.highConfidenceThreshold) {
                "Close margin (${(margin * 100).toInt()}%) between ${top.first.shortLabel} and ${second.first.shortLabel}."
            } else {
                "Moderate confidence (${(top.second * 100).toInt()}%)."
            }
            return AccentDetectionResult(
                status = AccentDetectionStatus.CONFIRMATION_REQUIRED,
                confidenceTier = AccentConfidenceTier.MEDIUM,
                detectedAccent = top.first,
                recommendedSourceLanguage = SourceLanguage.ENGLISH_AUTO,
                confidence = top.second,
                categoryScores = normScores,
                outOfSetProbability = avgOutOfSet,
                topTwoCandidates = topTwo,
                segmentPredictions = segmentPredictions,
                audioQuality = aggregateQuality,
                modelId = modelId,
                reason = "$detail Please confirm ${top.first.displayName} or ${second.first.displayName}, or keep Auto Detect."
            )
        }

        // Low confidence → never force a guess.
        return AccentDetectionResult(
            status = AccentDetectionStatus.LOW_CONFIDENCE_FALLBACK,
            confidenceTier = AccentConfidenceTier.LOW,
            detectedAccent = null,
            recommendedSourceLanguage = SourceLanguage.ENGLISH_AUTO,
            confidence = top.second,
            categoryScores = normScores,
            outOfSetProbability = avgOutOfSet,
            topTwoCandidates = topTwo,
            segmentPredictions = segmentPredictions,
            audioQuality = aggregateQuality,
            modelId = modelId,
            reason = "Insufficient confidence (${(top.second * 100).toInt()}% < ${(cfg.mediumConfidenceThreshold * 100).toInt()}% threshold). Using General English / Auto Detect."
        )
    }
}
