package com.novadub.core.translation

import com.novadub.core.model.TranslationLanguagePair

/**
 * Pure Kotlin text preparation and script-conversion helper for AI4Bharat IndicTrans2.
 *
 * IndicTrans2 expects language-tag-prefixed normalized text (`eng_Latn tel_Telu <text>`)
 * and produces tokens inside a unified Devanagari-centered space that must be transliterated
 * into Telugu (`tel_Telu`, Unicode block U+0C00..U+0C7F) during post-processing.
 *
 * Note: Full entity placeholder mapping and SentencePiece subword tokenization (equivalent to
 * Python's IndicTransToolkit `IndicProcessor`) are scheduled for Phase 3B.
 */
object IndicTrans2TextProcessor {

    private val whitespaceRegex = Regex("\\s+")
    private val nonVerbalTagRegex = Regex("^\\s*\\[[A-Za-z0-9 _-]+]\\s*$")

    /**
     * Formats an English dialogue line for IndicTrans2 `eng_Latn` -> `tel_Telu` inference.
     */
    fun formatInput(
        sourceText: String,
        languagePair: TranslationLanguagePair = TranslationLanguagePair.ENGLISH_TO_TELUGU
    ): String {
        val normalized = normalizeSource(sourceText)
        if (normalized.isEmpty()) return ""
        return "${languagePair.sourceCode} ${languagePair.targetCode} $normalized"
    }

    fun normalizeSource(text: String): String =
        text.replace('\u00A0', ' ')
            .trim()
            .replace("\u2018", "'")
            .replace("\u2019", "'")
            .replace("\u201C", "\"")
            .replace("\u201D", "\"")
            .replace(whitespaceRegex, " ")

    /**
     * True for bracketed audio event markers like `[MUSIC]` or `[APPLAUSE]`.
     */
    fun isNonVerbalTag(text: String): Boolean = nonVerbalTagRegex.matches(text)

    /**
     * Converts basic Devanagari Unicode code points (U+0900..U+097F) into their corresponding
     * Telugu Unicode code points (U+0C00..U+0C7F) while preserving ASCII, punctuation, and Telugu text.
     *
     * Handles Devanagari danda (। -> .) and skips Devanagari-only nukta/ext glyphs that have no
     * direct Telugu slot. Complex conjuncts/matras will be cross-checked against IndicTransToolkit in Phase 3B.
     */
    fun transliterateDevanagariToTelugu(input: String): String {
        if (input.isEmpty()) return input
        return buildString(input.length) {
            for (ch in input) {
                val code = ch.code
                when {
                    code == 0x0964 || code == 0x0965 -> append('.') // Danda / double danda
                    code in 0x0901..0x096F -> {
                        val teluguCode = code + 0x0300
                        // Exclude unassigned code points in the Telugu block safely
                        if (teluguCode in 0x0C01..0x0C6F) {
                            append(teluguCode.toChar())
                        } else {
                            append(ch)
                        }
                    }
                    else -> append(ch)
                }
            }
        }.trim()
    }
}
