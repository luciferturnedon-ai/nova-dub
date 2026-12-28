package com.novadub.core.translation

import com.novadub.core.model.TranslationLanguagePair

/**
 * Output of [IndicTrans2TextProcessor.preprocess], preserving entity placeholders so URLs,
 * emails, dates, numerals, and handles are restored accurately after translation.
 */
data class PreprocessResult(
    val formattedText: String,
    val placeholderMap: Map<String, String> = emptyMap()
)

/**
 * IndicTrans2 preprocessing and Telugu (`tel_Telu`, U+0C00..U+0C7F) post-processing pipeline,
 * ported faithfully from `AI4Bharat/IndicTransToolkit` (`processor.pyx`) and
 * `indic-nlp-library` (`UnicodeIndicTransliterator` + `trivial_detokenize_indic`).
 */
object IndicTrans2TextProcessor {

    private val whitespaceRegex = Regex("\\s+")
    private val multiSpaceRegex = Regex("[ ]{2,}")
    private val nonVerbalTagRegex = Regex("^\\s*\\[[A-Za-z0-9 _-]+]\\s*$")

    // Punctuation normalization patterns matching IndicTransToolkit processor.pyx
    private val puncReplacements: List<Pair<Regex, String>> = listOf(
        Regex("\r") to "",
        Regex("\\(\\s*") to "(",
        Regex("\\s*\\)") to ")",
        Regex("\\s:\\s?") to ":",
        Regex("\\s;\\s?") to ";",
        Regex("[`´\u2018\u201A\u2019]") to "'",
        Regex("[\u201E\u201C\u201D\u00AB\u00BB]") to "\"",
        Regex("[\u2013\u2014]") to "-",
        Regex("\u00A0%") to "%",
        Regex("n\u00BA\u00A0") to "n\u00BA ",
        Regex("\u00A0\u00BAC") to " \u00BAC",
        Regex(",\u00A0") to ", "
    )
    private val nbspPuncRegex = Regex("\u00A0([?!;])")
    private val endBracketPuncRegex = Regex("\\) ([.!:?;,])")
    private val digitSpacePercentRegex = Regex("(\\d) %")
    private val doubleQuotPuncRegex = Regex("\"([,.]+)")
    private val digitNbspDigitRegex = Regex("(\\d)\u00A0(\\d)")

    // Entity placeholder patterns matching IndicTransToolkit processor.pyx
    private val emailPattern = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
    private val urlPattern = Regex("\\b(?<![\\w/.])(?:(?:https?|ftp)://)?(?:(?:[\\w-]+\\.)+(?!\\.))(?:[\\w/\\-?#&=%.]+)+(?!\\.\\w+)\\b")
    private val numeralPattern = Regex("(~?\\d+\\.?\\d*\\s?%?\\s?-?\\s?~?\\d+\\.?\\d*\\s?%|~?\\d+%|\\d+[-/.,:']\\d+[-/.,:'+]+\\d+(?:\\.\\d+)?|\\d+[-/.:'+]+\\d+(?:\\.\\d+)?)")
    private val otherPattern = Regex("[A-Za-z0-9]*[#|@]\\w+")

    private val indicFailureCases = listOf(
        "आईडी", "आई . डी . ", "आई . डी .", "आई. डी. ", "आई. डी.",
        "आय. डी. ", "आय. डी.", "आइ. डी. ", "आइ. डी.", "ऐटि", "आयडी", "ऐडि", "आइडि",
        "ఐడి", "ఐ.డి."
    )

    // Moses-compatible English tokenization regexes (preserving `<IDn>` placeholders and digit commas like 1,250)
    private val placeholderTokenRegex = Regex("<ID\\d+>")
    private val contractionRegex = Regex("(?i)\\b(don|doesn|didn|can|couldn|wouldn|shouldn|won|isn|aren|wasn|weren|haven|hasn|hadn|ain|mustn|needn)(n't|'t)\\b|\\b([A-Za-z]+)(n't|'s|'m|'re|'ve|'ll|'d)\\b")
    private val punctLeadTrailRegex = Regex("([!?;:\"()\\[\\]{}])|(?<!\\d),|,(?!\\d)")
    private val colonBetweenDigitsRegex = Regex("(\\d):(\\d)")
    private val ellipsisRegex = Regex("\\.{3,}")
    private val trailingPeriodRegex = Regex("([^.\\s])\\.(?=$|\\s|\")")

    // Indic detokenization regexes verified from indic_detokenize.py
    private val patNumSeq = Regex("([0-9]+ [,.:/] )+[0-9]+")
    private val patLra = Regex(" ([-/\\\\]) ")
    private val patLa = Regex(" ([!%)\\]},.:;>?\u0964\u0965])")
    private val patRa = Regex("([#$(\\[{<@]) ")

    // Devanagari -> Telugu Unicode coordinated block constants (indicnlp.langinfo)
    private const val DEVANAGARI_BASE = 0x0900
    private const val TELUGU_BASE = 0x0C00
    private const val COORDINATED_START = 0x00
    private const val COORDINATED_END = 0x6F

    // Telugu Unicode digits (U+0C66..U+0C6F) -> ASCII digits for model consistency
    private val indicDigitZeroBases = intArrayOf(
        0x0966, 0x09E6, 0x0A66, 0x0AE6, 0x0B66, 0x0C66, 0x0CE6, 0x0660, 0x06F0, 0x1C50, 0xABF0
    )

    private val sentenceBoundaryRegex = Regex("(?<=[.!?])\\s+")

    /**
     * Phase 3A-compatible simple input formatter (`eng_Latn tel_Telu <normalized text>`).
     */
    fun formatInput(
        sourceText: String,
        languagePair: TranslationLanguagePair = TranslationLanguagePair.ENGLISH_TO_TELUGU
    ): String {
        val normalized = normalizeSource(sourceText)
        if (normalized.isEmpty()) return ""
        return "${languagePair.sourceCode} ${languagePair.targetCode} $normalized"
    }

    /**
     * Full IndicTrans2 preprocessing for `eng_Latn` -> `tel_Telu` ONNX inference:
     * punctuation normalization, digit normalization, entity placeholder wrapping,
     * Moses-compatible punctuation separation, and language tag prefixing.
     */
    fun preprocess(
        sourceText: String,
        languagePair: TranslationLanguagePair = TranslationLanguagePair.ENGLISH_TO_TELUGU,
        usePlaceholders: Boolean = true
    ): PreprocessResult {
        if (sourceText.isBlank()) return PreprocessResult("")

        var text = normalizeIndicDigits(normalizePunctuation(sourceText))
        if (text.isEmpty()) return PreprocessResult("")

        val placeholderMap = LinkedHashMap<String, String>()
        if (usePlaceholders) {
            var serial = 1
            val orderedPatterns = listOf(
                Triple("EMAIL", emailPattern, false),
                Triple("URL", urlPattern, true),
                Triple("NUM", numeralPattern, true),
                Triple("OTHER", otherPattern, false)
            )
            for ((kind, pattern, checkMinLen) in orderedPatterns) {
                val matches = pattern.findAll(text).map { it.value }.toSet().sortedByDescending { it.length }
                for (match in matches) {
                    if (kind == "URL" && match.replace(".", "").length < 4) continue
                    if (kind == "NUM" && checkMinLen) {
                        val compact = match.replace(" ", "").replace(".", "").replace(":", "")
                        if (compact.length < 4) continue
                    }
                    // Avoid double-wrapping inside already inserted <IDn> tags
                    if (match.startsWith("<ID") && match.endsWith(">")) continue
                    val ph = "<ID$serial>"
                    if (text.contains(match)) {
                        placeholderMap[ph] = match
                        text = text.replace(match, ph)
                        serial++
                    }
                }
            }
            text = whitespaceRegex.replace(text, " ").replace(">/", ">").replace("]/", "]").trim()
        }

        val tokenized = mosesTokenizeEnglish(text)
        return PreprocessResult(
            formattedText = "${languagePair.sourceCode} ${languagePair.targetCode} $tokenized",
            placeholderMap = placeholderMap
        )
    }

    /**
     * Full IndicTrans2 post-processing for Telugu output:
     * 1) Restores entity placeholders (including Indic failure variants).
     * 2) Transliterates unified Devanagari script tokens to Telugu (`U+0C00..U+0C6F`).
     * 3) Detokenizes Telugu punctuation, numbers/dates, and alternating quotation marks.
     */
    fun postprocess(
        rawDevanagari: String,
        placeholderMap: Map<String, String> = emptyMap()
    ): String {
        if (rawDevanagari.isBlank()) return ""
        var text = rawDevanagari.trim()

        // Restore entity placeholders BEFORE script transliteration so emails/URLs stay ASCII.
        for ((ph, original) in placeholderMap) {
            val num = ph.removePrefix("<ID").removeSuffix(">")
            val variants = buildList {
                add("<ID$num>"); add("< ID$num >"); add("[ID$num]"); add("[ ID$num ]")
                add("[ID $num]"); add("<ID$num]"); add("< ID$num]"); add("<ID$num ]")
                add("<id$num>"); add("< id$num >"); add("[id$num]"); add("[ id$num ]")
                add("[id $num]"); add("<id$num]"); add("< id$num]"); add("<id$num ]")
                for (fc in indicFailureCases) {
                    add("<$fc$num>"); add("< $fc$num >"); add("< $fc $num >")
                    add("[$fc$num]"); add("[$fc $num]"); add("$fc $num"); add("$fc$num")
                }
            }
            for (v in variants) {
                if (text.contains(v)) {
                    text = text.replace(v, original)
                }
            }
        }

        val telugu = transliterateDevanagariToTelugu(text)
        val detok = trivialDetokenizeIndic(telugu)
        return whitespaceRegex.replace(detok, " ")
            .replace(" ...", "...")
            .replace(" ,", ",")
            .replace(" .", ".")
            .trim()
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
     * Splits long multi-sentence paragraphs on sentence boundaries so each ONNX encoder pass
     * stays safely within `max_source_positions = 256` tokens without losing any words.
     */
    fun splitIntoChunks(text: String, maxChars: Int = 380): List<String> {
        val clean = text.trim()
        if (clean.isEmpty()) return emptyList()
        if (clean.length <= maxChars) return listOf(clean)

        val sentences = sentenceBoundaryRegex.split(clean).filter { it.isNotBlank() }
        val chunks = ArrayList<String>()
        val current = StringBuilder()

        for (sentence in sentences) {
            if (sentence.length > maxChars) {
                if (current.isNotEmpty()) {
                    chunks.add(current.toString().trim())
                    current.setLength(0)
                }
                // Fallback word-level split for extremely long single sentences
                val words = sentence.split(whitespaceRegex)
                val part = StringBuilder()
                for (w in words) {
                    if (part.isNotEmpty() && part.length + w.length + 1 > maxChars) {
                        chunks.add(part.toString().trim())
                        part.setLength(0)
                    }
                    if (part.isNotEmpty()) part.append(' ')
                    part.append(w)
                }
                if (part.isNotEmpty()) chunks.add(part.toString().trim())
            } else if (current.isNotEmpty() && current.length + sentence.length + 1 > maxChars) {
                chunks.add(current.toString().trim())
                current.setLength(0)
                current.append(sentence)
            } else {
                if (current.isNotEmpty()) current.append(' ')
                current.append(sentence)
            }
        }
        if (current.isNotEmpty()) chunks.add(current.toString().trim())
        return chunks
    }

    /**
     * Exact IndicNLP coordinated-block Devanagari (`0x0900`) -> Telugu (`0x0C00`) transliterator.
     * Preserves Telugu conjunct virama (`్`, U+0C4D), vowel signs (`U+0C3E..U+0C4C`), ASCII,
     * numerals, punctuation, and converts Devanagari danda (`।` / `॥`) into `.`.
     */
    fun transliterateDevanagariToTelugu(input: String): String {
        if (input.isEmpty()) return input
        return buildString(input.length) {
            for (ch in input) {
                val code = ch.code
                when {
                    code == 0x0964 || code == 0x0965 -> append('.')
                    else -> {
                        val offset = code - DEVANAGARI_BASE
                        if (offset in COORDINATED_START..COORDINATED_END) {
                            val teluguCode = TELUGU_BASE + offset
                            append(teluguCode.toChar())
                        } else {
                            append(ch)
                        }
                    }
                }
            }
        }.trim()
    }

    /**
     * Port of `indicnlp.tokenize.indic_detokenize.trivial_detokenize_indic`.
     */
    internal fun trivialDetokenizeIndic(text: String): String {
        if (text.isEmpty()) return text

        // Collapse spaced numbers/dates like "6 : 30" or "1 , 250"
        val numFixed = StringBuilder(text.length)
        var prev = 0
        for (match in patNumSeq.findAll(text)) {
            if (match.range.first > prev) {
                numFixed.append(text, prev, match.range.first)
            }
            numFixed.append(match.value.replace(" ", ""))
            prev = match.range.last + 1
        }
        numFixed.append(text, prev, text.length)
        var s = numFixed.toString()

        s = patLra.replace(s, "$1")
        s = patLa.replace(s, "$1")
        s = patRa.replace(s, "$1")

        // Alternate right/left attachment for quotation marks and apostrophes.
        for (punc in listOf('\'', '"', '`')) {
            if (s.indexOf(punc) == -1) continue
            var count = 0
            val tagged = StringBuilder(s.length + 16)
            for (ch in s) {
                if (ch == punc) {
                    tagged.append(if (count % 2 == 0) "@RA" else "@LA")
                    count++
                } else {
                    tagged.append(ch)
                }
            }
            s = tagged.toString()
                .replace("@RA ", punc.toString())
                .replace(" @LA", punc.toString())
                .replace("@RA", punc.toString())
                .replace("@LA", punc.toString())
        }
        return s.trim()
    }

    private fun normalizePunctuation(input: String): String {
        var t = input
        for ((regex, repl) in puncReplacements) {
            t = regex.replace(t, repl)
        }
        t = nbspPuncRegex.replace(t, "$1")
        t = t.replace('\u00A0', ' ')
        t = multiSpaceRegex.replace(t, " ")
        t = endBracketPuncRegex.replace(t, ")$1")
        t = digitSpacePercentRegex.replace(t, "$1%")
        t = doubleQuotPuncRegex.replace(t, "$1\"")
        t = digitNbspDigitRegex.replace(t, "$1.$2")
        return t.trim()
    }

    private fun normalizeIndicDigits(input: String): String {
        var changed = false
        for (ch in input) {
            val code = ch.code
            if (indicDigitZeroBases.any { code in it..(it + 9) }) {
                changed = true
                break
            }
        }
        if (!changed) return input
        return buildString(input.length) {
            for (ch in input) {
                val code = ch.code
                val base = indicDigitZeroBases.firstOrNull { code in it..(it + 9) }
                if (base != null) append(('0' + (code - base))) else append(ch)
            }
        }
    }

    /**
     * Moses-compatible English tokenizer separating punctuation and contractions while keeping
     * `<IDn>` placeholders intact so `tokenizer_src.json` sees the exact distribution expected
     * by `ai4bharat/indictrans2-en-indic-dist-200M`.
     */
    internal fun mosesTokenizeEnglish(input: String): String {
        val masked = ArrayList<String>()
        var text = placeholderTokenRegex.replace(input) { m ->
            val idx = masked.size
            masked.add(m.value)
            "\u0002PH${idx}\u0003"
        }

        // Preserve ellipsis as single token
        text = ellipsisRegex.replace(text, " \u0002ELL\u0003 ")
        // Split punctuation surrounding words (while keeping commas between digits like 1,250)
        text = punctLeadTrailRegex.replace(text) { m -> " ${m.value} " }
        // Split colon between digits (e.g., 6:30 -> 6 : 30) and general colons
        text = colonBetweenDigitsRegex.replace(text, "$1 : $2")
        text = text.replace(":", " : ")
        // Split trailing sentence periods
        text = trailingPeriodRegex.replace(text, "$1 .")
        // Handle contractions (don't -> don 't, it's -> it 's, let's -> let 's)
        text = contractionRegex.replace(text) { m ->
            val stem = m.groups[1]?.value ?: m.groups[3]?.value ?: m.value
            val suffix = m.groups[2]?.value ?: m.groups[4]?.value ?: ""
            "$stem $suffix"
        }
        // Normalize remaining standalone ellipsis
        text = text.replace("\u0002ELL\u0003", "...")
        text = whitespaceRegex.replace(text, " ").trim()

        // Restore <IDn> placeholders verbatim
        for (i in masked.indices) {
            text = text.replace("\u0002PH${i}\u0003", masked[i])
        }
        return whitespaceRegex.replace(text, " ").trim()
    }
}
