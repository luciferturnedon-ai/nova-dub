package com.novadub.core.translation

import com.novadub.core.model.AsrCorrectionSuggestion
import com.novadub.core.model.CorrectionConfidence
import com.novadub.core.model.TranscriptSegment

/**
 * Offline, non-destructive ASR Correction Assistant for Whisper.cpp English transcripts.
 *
 * - Scans dialogue using deterministic linguistic/context rules (zero second LLM RAM cost).
 * - Never modifies original English transcription automatically.
 * - Produces reviewable [AsrCorrectionSuggestion] candidates so users can Approve or Dismiss.
 */
object AsrCorrectionAssistant {

    private data class ContextRule(
        val id: String,
        val pattern: Regex,
        val replacement: String,
        val reason: String,
        val confidence: CorrectionConfidence
    )

    private val rules: List<ContextRule> = listOf(
        ContextRule(
            id = "rest_for_occasion",
            pattern = Regex("(?i)\\bmust rest for the occasion\\b"),
            replacement = "must dress for the occasion",
            reason = "Acoustic near-homophone: \"rest\" rarely collocates with \"for the occasion\"; likely \"dress\".",
            confidence = CorrectionConfidence.HIGH
        ),
        ContextRule(
            id = "peace_of_mind_cake",
            pattern = Regex("(?i)\\bpeace of (cake|advice|evidence|paper)\\b"),
            replacement = "piece of $1",
            reason = "Homophone mismatch: \"peace\" vs \"piece\".",
            confidence = CorrectionConfidence.HIGH
        ),
        ContextRule(
            id = "piece_of_mind",
            pattern = Regex("(?i)\\bpiece of mind\\b"),
            replacement = "peace of mind",
            reason = "Homophone mismatch: \"piece of mind\" is usually \"peace of mind\".",
            confidence = CorrectionConfidence.MEDIUM
        ),
        ContextRule(
            id = "their_is",
            pattern = Regex("(?i)\\btheir (is|are|was|were)\\b"),
            replacement = "there $1",
            reason = "Homophone mismatch: \"their\" before linking verb is usually \"there\".",
            confidence = CorrectionConfidence.HIGH
        ),
        ContextRule(
            id = "hear_we_go",
            pattern = Regex("(?i)\\bhear (we|you|they) go\\b"),
            replacement = "here $1 go",
            reason = "Homophone mismatch: \"hear\" vs \"here\".",
            confidence = CorrectionConfidence.HIGH
        ),
        ContextRule(
            id = "your_welcome",
            pattern = Regex("(?i)\\byour (welcome|right|wrong|late|ready|here)\\b"),
            replacement = "you're $1",
            reason = "Contraction mismatch: \"your\" vs \"you're\".",
            confidence = CorrectionConfidence.MEDIUM
        ),
        ContextRule(
            id = "stutter_repeat",
            pattern = Regex("\\b(the|a|an|to|in|is|it|of|and|we|i)\\s+\\1\\b", RegexOption.IGNORE_CASE),
            replacement = "$1",
            reason = "Repeated short word detected (common Whisper boundary artifact).",
            confidence = CorrectionConfidence.MEDIUM
        )
    )

    fun analyze(
        segments: List<TranscriptSegment>,
        dismissedIds: Set<String> = emptySet()
    ): List<AsrCorrectionSuggestion> {
        val suggestions = ArrayList<AsrCorrectionSuggestion>()
        for (segment in segments) {
            val original = segment.sourceText.trim()
            if (original.isEmpty() || IndicTrans2TextProcessor.isNonVerbalTag(original)) continue

            for (rule in rules) {
                val match = rule.pattern.find(original) ?: continue
                val suggestionId = "${segment.id}:${rule.id}"
                if (suggestionId in dismissedIds) continue

                val replaced = match.value.let { matched ->
                    val raw = rule.pattern.replaceFirst(original, rule.replacement)
                    preserveLeadingCase(matched, original, raw)
                }
                if (replaced != original) {
                    suggestions.add(
                        AsrCorrectionSuggestion(
                            id = suggestionId,
                            segmentId = segment.id,
                            originalText = original,
                            suggestedText = replaced,
                            reason = rule.reason,
                            confidence = rule.confidence,
                            ruleId = rule.id
                        )
                    )
                }
            }
        }
        return suggestions
    }

    private fun preserveLeadingCase(matched: String, original: String, replaced: String): String {
        if (original.isEmpty() || replaced.isEmpty()) return replaced
        val startsSentence = original.startsWith(matched, ignoreCase = true)
        return if (startsSentence && original.first().isUpperCase() && replaced.first().isLowerCase()) {
            replaced.replaceFirstChar { it.titlecase() }
        } else {
            replaced
        }
    }
}
