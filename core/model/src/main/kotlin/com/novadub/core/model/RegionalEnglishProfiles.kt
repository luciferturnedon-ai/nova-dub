package com.novadub.core.model

import kotlin.math.min

/**
 * A single reversible regional spelling or vocabulary normalization rule.
 * Used ONLY as an opt-in, non-destructive suggestion layer — original Whisper
 * transcripts are never silently overwritten.
 */
data class RegionalNormalizationRule(
    val sourcePattern: String,
    val normalizedForm: String,
    val category: String
)

/**
 * Describes one of NOVA DUB's supported English regional source profiles.
 *
 * NOTE: OpenAI/ggml-org Whisper `tiny.en` and `base.en` are single general English
 * GGML models — there are NO separate regional acoustic models bundled or downloaded.
 * Regional profiles provide:
 * 1. Explicit `whisper.cpp` language mode (`"en"` or `"auto"` when supported by the model).
 * 2. Concise optional `initial_prompt` recognition hints passed to `whisper_full_params`.
 * 3. Non-destructive, reversible regional spelling/vocabulary normalization suggestions
 *    stored via the existing Phase 3C `originalAsrText` / `asrCorrectedText` history columns.
 */
data class RegionalEnglishProfile(
    val sourceLanguage: SourceLanguage,
    val shortLabel: String,
    val bcp47Code: String,
    val whisperLanguageArg: String,
    val recognitionHintPrompt: String,
    val normalizationRules: List<RegionalNormalizationRule>,
    val vocabularyNotes: List<String>,
    val modelLimitationNote: String = RegionalEnglishProfiles.SHARED_MODEL_DISCLAIMER,
    val translationRouteNote: String = RegionalEnglishProfiles.SHARED_TRANSLATION_ROUTE_NOTE
) {
    /**
     * Resolves a safe `whisper.cpp` language parameter for the active GGML model.
     * English-only `.en` models (such as `tiny.en` and `base.en`) do not run multilingual
     * auto-detection, so `"auto"` is mapped safely to `"en"` when an `.en` model is active.
     */
    fun effectiveWhisperLanguage(modelId: String): String {
        val isEnglishOnlyModel = modelId.trim().lowercase().endsWith(".en")
        return if (isEnglishOnlyModel && whisperLanguageArg == "auto") "en" else whisperLanguageArg
    }

    /**
     * Optional `initial_prompt` hint passed to `whisper.cpp`, or null when no hint applies
     * (e.g., General / Auto Detect).
     */
    fun effectiveInitialPrompt(): String? = recognitionHintPrompt.trim().ifEmpty { null }
}

data class RegionalReplacement(
    val original: String,
    val normalized: String,
    val category: String
)

data class NormalizationPreview(
    val originalText: String,
    val normalizedText: String,
    val replacements: List<RegionalReplacement>
) {
    val hasChanges: Boolean get() = replacements.isNotEmpty() && originalText != normalizedText
}

data class WerMetrics(
    val referenceWordCount: Int,
    val hypothesisWordCount: Int,
    val substitutions: Int,
    val deletions: Int,
    val insertions: Int,
    val werPercent: Double
) {
    val totalErrors: Int get() = substitutions + deletions + insertions
}

/**
 * Registry of all 6 supported English regional source profiles.
 */
object RegionalEnglishProfiles {

    const val SHARED_MODEL_DISCLAIMER =
        "Uses the single general English Whisper.cpp model (tiny.en / base.en) — not a separate regional acoustic model. Regional hints guide recognition via initial_prompt; spelling/term normalization is optional and reversible."

    const val SHARED_TRANSLATION_ROUTE_NOTE =
        "Routes through IndicTrans2 (eng_Latn → tel_Telu) offline translation."

    private val COMMON_COMMONWEALTH_SPELLING = listOf(
        RegionalNormalizationRule("colour", "color", "spelling"),
        RegionalNormalizationRule("colours", "colors", "spelling"),
        RegionalNormalizationRule("favour", "favor", "spelling"),
        RegionalNormalizationRule("favourite", "favorite", "spelling"),
        RegionalNormalizationRule("honour", "honor", "spelling"),
        RegionalNormalizationRule("neighbour", "neighbor", "spelling"),
        RegionalNormalizationRule("labour", "labor", "spelling"),
        RegionalNormalizationRule("centre", "center", "spelling"),
        RegionalNormalizationRule("theatre", "theater", "spelling"),
        RegionalNormalizationRule("realise", "realize", "spelling"),
        RegionalNormalizationRule("realised", "realized", "spelling"),
        RegionalNormalizationRule("organise", "organize", "spelling"),
        RegionalNormalizationRule("apologise", "apologize", "spelling"),
        RegionalNormalizationRule("travelled", "traveled", "spelling"),
        RegionalNormalizationRule("travelling", "traveling", "spelling"),
        RegionalNormalizationRule("defence", "defense", "spelling"),
        RegionalNormalizationRule("programme", "program", "spelling"),
        RegionalNormalizationRule("catalogue", "catalog", "spelling"),
        RegionalNormalizationRule("grey", "gray", "spelling")
    )

    private val US_PROFILE = RegionalEnglishProfile(
        sourceLanguage = SourceLanguage.ENGLISH_US,
        shortLabel = "US",
        bcp47Code = "en-US",
        whisperLanguageArg = "en",
        recognitionHintPrompt = "American English movie dialogue with US spellings such as color, center, favorite, realize, theater, apartment, and trunk.",
        normalizationRules = emptyList(),
        vocabularyNotes = listOf(
            "Default reference spelling matches standard US English training distribution.",
            "No spelling normalization rules required for standard US transcripts."
        )
    )

    private val UK_PROFILE = RegionalEnglishProfile(
        sourceLanguage = SourceLanguage.ENGLISH_GB,
        shortLabel = "UK",
        bcp47Code = "en-GB",
        whisperLanguageArg = "en",
        recognitionHintPrompt = "British English movie dialogue with UK spellings and terms such as colour, favour, centre, realise, theatre, lorry, flat, lift, boot, petrol, and bloody.",
        normalizationRules = COMMON_COMMONWEALTH_SPELLING + listOf(
            RegionalNormalizationRule("lorry", "truck", "vocabulary"),
            RegionalNormalizationRule("lorries", "trucks", "vocabulary"),
            RegionalNormalizationRule("flat", "apartment", "vocabulary"),
            RegionalNormalizationRule("petrol", "gas", "vocabulary"),
            RegionalNormalizationRule("biscuit", "cookie", "vocabulary"),
            RegionalNormalizationRule("biscuits", "cookies", "vocabulary"),
            RegionalNormalizationRule("queue", "line", "vocabulary"),
            RegionalNormalizationRule("holiday", "vacation", "vocabulary"),
            RegionalNormalizationRule("mobile phone", "cell phone", "vocabulary")
        ),
        vocabularyNotes = listOf(
            "Commonwealth spellings (colour, centre, realise, theatre).",
            "British everyday terms mapped reversibly for translation clarity (lorry → truck, flat → apartment, petrol → gas)."
        )
    )

    private val IN_PROFILE = RegionalEnglishProfile(
        sourceLanguage = SourceLanguage.ENGLISH_IN,
        shortLabel = "IN",
        bcp47Code = "en-IN",
        whisperLanguageArg = "en",
        recognitionHintPrompt = "Indian English movie dialogue including terms like prepone, lakh, crore, auto, tiffin, petrol, colour, centre, Hyderabad, Chennai, Bengaluru, and Mumbai.",
        normalizationRules = COMMON_COMMONWEALTH_SPELLING + listOf(
            RegionalNormalizationRule("prepone", "reschedule earlier", "vocabulary"),
            RegionalNormalizationRule("preponed", "rescheduled earlier", "vocabulary"),
            RegionalNormalizationRule("passout", "graduate", "vocabulary"),
            RegionalNormalizationRule("cousin brother", "cousin", "vocabulary"),
            RegionalNormalizationRule("cousin sister", "cousin", "vocabulary"),
            RegionalNormalizationRule("petrol", "gas", "vocabulary"),
            RegionalNormalizationRule("do the needful", "take the necessary action", "idiom"),
            RegionalNormalizationRule("revert back", "reply", "idiom"),
            RegionalNormalizationRule("out of station", "out of town", "idiom"),
            RegionalNormalizationRule("lakh", "hundred thousand", "number"),
            RegionalNormalizationRule("lakhs", "hundred thousands", "number"),
            RegionalNormalizationRule("crore", "ten million", "number"),
            RegionalNormalizationRule("crores", "ten millions", "number")
        ),
        vocabularyNotes = listOf(
            "Hints preserve Indian city names and common Indian English phrasing.",
            "Optional reversible rules clarify Indian idioms (prepone, revert back, out of station, lakh/crore) before Telugu translation."
        )
    )

    private val AU_PROFILE = RegionalEnglishProfile(
        sourceLanguage = SourceLanguage.ENGLISH_AU,
        shortLabel = "AU",
        bcp47Code = "en-AU",
        whisperLanguageArg = "en",
        recognitionHintPrompt = "Australian English movie dialogue with terms like arvo, brekkie, mate, servo, colour, centre, realise, ute, petrol, Sydney, and Melbourne.",
        normalizationRules = COMMON_COMMONWEALTH_SPELLING + listOf(
            RegionalNormalizationRule("arvo", "afternoon", "vocabulary"),
            RegionalNormalizationRule("brekkie", "breakfast", "vocabulary"),
            RegionalNormalizationRule("servo", "gas station", "vocabulary"),
            RegionalNormalizationRule("servos", "gas stations", "vocabulary"),
            RegionalNormalizationRule("barbie", "barbecue", "vocabulary"),
            RegionalNormalizationRule("flat", "apartment", "vocabulary"),
            RegionalNormalizationRule("petrol", "gas", "vocabulary"),
            RegionalNormalizationRule("biscuit", "cookie", "vocabulary"),
            RegionalNormalizationRule("biscuits", "cookies", "vocabulary"),
            RegionalNormalizationRule("heaps", "a lot", "vocabulary"),
            RegionalNormalizationRule("reckon", "think", "vocabulary")
        ),
        vocabularyNotes = listOf(
            "Commonwealth spellings plus common Australian slang hints (arvo, brekkie, servo, heaps, reckon).",
            "Reversible normalization only applies when approved by the user."
        )
    )

    private val CA_PROFILE = RegionalEnglishProfile(
        sourceLanguage = SourceLanguage.ENGLISH_CA,
        shortLabel = "CA",
        bcp47Code = "en-CA",
        whisperLanguageArg = "en",
        recognitionHintPrompt = "Canadian English movie dialogue with spellings and terms like colour, favourite, centre, theatre, toque, loonie, washroom, Toronto, and Vancouver.",
        normalizationRules = COMMON_COMMONWEALTH_SPELLING + listOf(
            RegionalNormalizationRule("toque", "beanie", "vocabulary"),
            RegionalNormalizationRule("washroom", "restroom", "vocabulary"),
            RegionalNormalizationRule("parkade", "parking garage", "vocabulary"),
            RegionalNormalizationRule("runners", "sneakers", "vocabulary"),
            RegionalNormalizationRule("hydro", "electricity", "vocabulary")
        ),
        vocabularyNotes = listOf(
            "Mixes Commonwealth spelling hints with Canadian vocabulary (toque, washroom, parkade, runners, hydro).",
            "All normalizations remain optional and reversible."
        )
    )

    private val AUTO_PROFILE = RegionalEnglishProfile(
        sourceLanguage = SourceLanguage.ENGLISH_AUTO,
        shortLabel = "Auto",
        bcp47Code = "auto",
        whisperLanguageArg = "auto",
        recognitionHintPrompt = "",
        normalizationRules = emptyList(),
        vocabularyNotes = listOf(
            "No regional initial_prompt bias or spelling rules applied.",
            "On English-only Whisper models (tiny.en / base.en), language resolves safely to 'en'; multilingual models use Whisper 'auto'."
        )
    )

    private val ALL = listOf(US_PROFILE, UK_PROFILE, IN_PROFILE, AU_PROFILE, CA_PROFILE, AUTO_PROFILE)
    private val BY_LANGUAGE = ALL.associateBy { it.sourceLanguage }

    fun allProfiles(): List<RegionalEnglishProfile> = ALL

    fun forLanguage(sourceLanguage: SourceLanguage): RegionalEnglishProfile =
        BY_LANGUAGE[sourceLanguage] ?: US_PROFILE

    fun fromCode(code: String): RegionalEnglishProfile =
        ALL.firstOrNull { it.bcp47Code.equals(code.trim(), ignoreCase = true) } ?: AUTO_PROFILE
}

/**
 * Non-destructive, reversible regional spelling/vocabulary normalizer.
 *
 * - Never modifies timestamps, speaker labels, IDs, or segment order.
 * - Never mutates non-verbal tags such as `[MUSIC]` or `(laughter)`.
 * - Preserves casing and tracks every replacement for transparent user review.
 */
object RegionalTextNormalizer {

    private val NON_VERBAL_ONLY = Regex("""^\s*[\[\(].*[\]\)]\s*$""")

    fun preview(text: String, profile: RegionalEnglishProfile): NormalizationPreview {
        if (text.isBlank() || profile.normalizationRules.isEmpty() || NON_VERBAL_ONLY.matches(text)) {
            return NormalizationPreview(originalText = text, normalizedText = text, replacements = emptyList())
        }

        // Apply longest phrases first so multi-word idioms ("out of station") match before single words.
        val sortedRules = profile.normalizationRules.sortedByDescending { it.sourcePattern.length }
        var working = text
        val applied = mutableListOf<RegionalReplacement>()

        for (rule in sortedRules) {
            val regex = Regex("""(?i)\b${Regex.escape(rule.sourcePattern)}\b""")
            working = regex.replace(working) { match ->
                // Leave anything inside square brackets [..] untouched.
                val insideBrackets = isInsideBrackets(working, match.range.first)
                if (insideBrackets) {
                    match.value
                } else {
                    val cased = applyCasePattern(match.value, rule.normalizedForm)
                    applied.add(
                        RegionalReplacement(
                            original = match.value,
                            normalized = cased,
                            category = rule.category
                        )
                    )
                    cased
                }
            }
        }

        return NormalizationPreview(
            originalText = text,
            normalizedText = working,
            replacements = applied
        )
    }

    /**
     * Produces non-destructive [AsrCorrectionSuggestion] entries for segments that have
     * approved regional normalization candidates. Original Whisper text stays preserved in
     * Room `originalAsrText` when the user applies a suggestion, enabling one-tap revert.
     */
    fun toAsrSuggestions(
        segments: List<TranscriptSegment>,
        profile: RegionalEnglishProfile,
        dismissedIds: Set<String> = emptySet()
    ): List<AsrCorrectionSuggestion> {
        if (profile.normalizationRules.isEmpty()) return emptyList()
        val suggestions = mutableListOf<AsrCorrectionSuggestion>()
        for (segment in segments) {
            val candidate = segment.sourceText
            if (candidate.isBlank()) continue
            val preview = preview(candidate, profile)
            if (!preview.hasChanges) continue
            val suggestionId = "regional_${profile.sourceLanguage.code}_${segment.id}"
            if (suggestionId in dismissedIds) continue
            val summary = preview.replacements.joinToString(", ") { "${it.original} → ${it.normalized}" }
            suggestions.add(
                AsrCorrectionSuggestion(
                    id = suggestionId,
                    segmentId = segment.id,
                    originalText = preview.originalText,
                    suggestedText = preview.normalizedText,
                    reason = "${profile.sourceLanguage.displayName} normalization ($summary)",
                    confidence = CorrectionConfidence.MEDIUM,
                    ruleId = "regional_${profile.bcp47Code}"
                )
            )
        }
        return suggestions
    }

    private fun isInsideBrackets(text: String, index: Int): Boolean {
        var openSquare = 0
        for (i in 0 until index.coerceAtMost(text.length)) {
            when (text[i]) {
                '[' -> openSquare++
                ']' -> if (openSquare > 0) openSquare--
            }
        }
        return openSquare > 0
    }

    private fun applyCasePattern(matched: String, replacement: String): String {
        if (matched.isEmpty() || replacement.isEmpty()) return replacement
        return when {
            matched.length > 1 && matched.all { !it.isLetter() || it.isUpperCase() } ->
                replacement.uppercase()
            matched[0].isUpperCase() ->
                replacement.replaceFirstChar { it.uppercaseChar() }
            else -> replacement
        }
    }
}

/**
 * Zero-dependency token-level Levenshtein Word Error Rate (WER) calculator.
 *
 * WER = (Substitutions + Deletions + Insertions) / ReferenceWordCount * 100.
 */
object WerCalculator {

    private val NON_WORD_CHAR = Regex("""[^a-z0-9'\s]""")
    private val WHITESPACE = Regex("""\s+""")

    fun tokenize(text: String): List<String> {
        val cleaned = text
            .replace('\u00A0', ' ')
            .lowercase()
            .replace(NON_WORD_CHAR, " ")
            .replace(WHITESPACE, " ")
            .trim()
        return if (cleaned.isEmpty()) emptyList() else cleaned.split(' ')
    }

    fun compute(reference: String, hypothesis: String): WerMetrics {
        val ref = tokenize(reference)
        val hyp = tokenize(hypothesis)

        val n = ref.size
        val m = hyp.size
        if (n == 0) {
            return WerMetrics(
                referenceWordCount = 0,
                hypothesisWordCount = m,
                substitutions = 0,
                deletions = 0,
                insertions = m,
                werPercent = if (m == 0) 0.0 else 100.0
            )
        }

        // Dynamic programming table storing edit distance.
        val dp = Array(n + 1) { IntArray(m + 1) }
        for (i in 0..n) dp[i][0] = i
        for (j in 0..m) dp[0][j] = j
        for (i in 1..n) {
            for (j in 1..m) {
                val cost = if (ref[i - 1] == hyp[j - 1]) 0 else 1
                dp[i][j] = min(
                    min(dp[i - 1][j] + 1, dp[i][j - 1] + 1),
                    dp[i - 1][j - 1] + cost
                )
            }
        }

        // Backtrack to recover exact S, D, I counts.
        var i = n
        var j = m
        var substitutions = 0
        var deletions = 0
        var insertions = 0
        while (i > 0 || j > 0) {
            when {
                i > 0 && j > 0 && ref[i - 1] == hyp[j - 1] && dp[i][j] == dp[i - 1][j - 1] -> {
                    i--
                    j--
                }
                i > 0 && j > 0 && dp[i][j] == dp[i - 1][j - 1] + 1 -> {
                    substitutions++
                    i--
                    j--
                }
                i > 0 && dp[i][j] == dp[i - 1][j] + 1 -> {
                    deletions++
                    i--
                }
                else -> {
                    insertions++
                    j--
                }
            }
        }

        val wer = ((substitutions + deletions + insertions).toDouble() / n.toDouble()) * 100.0
        return WerMetrics(
            referenceWordCount = n,
            hypothesisWordCount = m,
            substitutions = substitutions,
            deletions = deletions,
            insertions = insertions,
            werPercent = wer
        )
    }

    fun computeCorpus(pairs: List<Pair<String, String>>): WerMetrics {
        var refWords = 0
        var hypWords = 0
        var subs = 0
        var dels = 0
        var ins = 0
        for ((ref, hyp) in pairs) {
            val m = compute(ref, hyp)
            refWords += m.referenceWordCount
            hypWords += m.hypothesisWordCount
            subs += m.substitutions
            dels += m.deletions
            ins += m.insertions
        }
        val wer = if (refWords == 0) {
            if (hypWords == 0) 0.0 else 100.0
        } else {
            ((subs + dels + ins).toDouble() / refWords.toDouble()) * 100.0
        }
        return WerMetrics(
            referenceWordCount = refWords,
            hypothesisWordCount = hypWords,
            substitutions = subs,
            deletions = dels,
            insertions = ins,
            werPercent = wer
        )
    }
}
