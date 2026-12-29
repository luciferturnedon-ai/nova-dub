package com.novadub.core.multiengine

import com.novadub.core.ai.multiengine.LanguageIdentificationEngine
import com.novadub.core.model.LanguageSpan
import com.novadub.core.model.LidLanguageScore
import com.novadub.core.model.LidResult
import com.novadub.core.model.ModuleAvailability
import com.novadub.core.model.TranscriptSegment

/**
 * Lightweight, zero-dependency Language Identification engine (Module 2).
 *
 * - Distinguishes Unicode scripts & major language stopwords (en, te, hi, ta, kn, ml, es, fr, de).
 * - NEVER reports English regional accents (en-US/GB/IN/AU/CA) as separate languages.
 * - Detects multilingual dialogue & language switches across timestamped segments.
 * - Documents honestly that audio-native Whisper LID requires a multilingual Whisper model
 *   (not `.en`) and optional fastText `lid.176.ftz` (917 KB, CC-BY-SA-3.0).
 */
class DefaultLanguageIdentificationEngine : LanguageIdentificationEngine {

    override val engineName: String = "NOVA Script & Lexical LID (Offline)"
    override val availability: ModuleAvailability = ModuleAvailability.ACTIVE_PHASE_1

    private val enStops = setOf("the", "and", "to", "of", "in", "is", "it", "you", "that", "for", "with", "we", "are", "this", "not", "was", "have", "my", "your", "he", "she", "they", "what", "will", "go", "colour", "centre", "flat", "lorry", "prepone", "arvo", "toque")
    private val esStops = setOf("el", "la", "de", "que", "y", "en", "un", "una", "por", "con", "no", "es", "los", "las", "para", "como", "hola", "gracias", "muy")
    private val frStops = setOf("le", "la", "les", "de", "des", "et", "est", "un", "une", "pour", "dans", "pas", "que", "qui", "bonjour", "merci", "vous", "nous")
    private val deStops = setOf("der", "die", "das", "und", "ist", "ein", "eine", "nicht", "mit", "für", "auf", "ich", "du", "wir", "sie", "hallo", "danke")

    override suspend fun identifyFromText(text: String): LidResult {
        val clean = text.trim()
        if (clean.isEmpty()) {
            return LidResult(
                detectedLanguageCode = "unknown",
                displayName = "Unknown",
                confidence = 0f,
                isUncertain = true,
                isMultilingual = false,
                method = "script_lexical_v1",
                message = "No text provided for language identification."
            )
        }

        val scriptCounts = mutableMapOf<String, Int>()
        var alphaTotal = 0
        for (ch in clean) {
            if (!ch.isLetter()) continue
            alphaTotal++
            val bucket = when (ch.code) {
                in 0x0C00..0x0C7F -> "te"
                in 0x0900..0x097F -> "hi"
                in 0x0B80..0x0BFF -> "ta"
                in 0x0C80..0x0CFF -> "kn"
                in 0x0D00..0x0D7F -> "ml"
                in 0x0600..0x06FF -> "ar"
                in 0x4E00..0x9FFF -> "zh"
                in 0x3040..0x30FF -> "ja"
                in 0xAC00..0xD7AF -> "ko"
                in 0x0400..0x04FF -> "ru"
                else -> "latin"
            }
            scriptCounts[bucket] = (scriptCounts[bucket] ?: 0) + 1
        }
        if (alphaTotal == 0) {
            return LidResult("unknown", "Unknown", 0f, isUncertain = true, isMultilingual = false, method = "script_lexical_v1", message = "No alphabetic characters found.")
        }

        val nonLatinActive = scriptCounts.filterKeys { it != "latin" && it.isNotEmpty() && (scriptCounts[it] ?: 0).toFloat() / alphaTotal >= 0.12f }
        val scores = mutableListOf<LidLanguageScore>()

        for ((code, count) in scriptCounts) {
            if (code == "latin") continue
            val ratio = count.toFloat() / alphaTotal.toFloat()
            if (ratio >= 0.05f) {
                scores.add(LidLanguageScore(code, displayNameFor(code), ratio.coerceIn(0f, 1f)))
            }
        }

        val latinRatio = (scriptCounts["latin"] ?: 0).toFloat() / alphaTotal.toFloat()
        if (latinRatio >= 0.05f) {
            val words = clean.lowercase().split(Regex("""[^a-z']+""")).filter { it.isNotEmpty() }
            val enH = words.count { it in enStops }
            val esH = words.count { it in esStops }
            val frH = words.count { it in frStops }
            val deH = words.count { it in deStops }
            val totalHits = (enH + esH + frH + deH).coerceAtLeast(1)
            val latinLangs = listOf("en" to enH, "es" to esH, "fr" to frH, "de" to deH)
            if (enH + esH + frH + deH == 0) {
                // Default Latin script cautiously with low confidence (uncertain).
                scores.add(LidLanguageScore("en", "English", (latinRatio * 0.45f).coerceIn(0f, 0.45f)))
            } else {
                latinLangs.filter { it.second > 0 }.forEach { (code, hits) ->
                    val frac = hits.toFloat() / totalHits.toFloat()
                    scores.add(LidLanguageScore(code, displayNameFor(code), (latinRatio * frac).coerceIn(0f, 1f)))
                }
            }
        }

        val ranked = scores.sortedByDescending { it.score }
        val top = ranked.firstOrNull() ?: LidLanguageScore("unknown", "Unknown", 0f)
        val second = ranked.getOrNull(1)
        val isMultilingual = nonLatinActive.size >= 2 || (nonLatinActive.isNotEmpty() && latinRatio >= 0.20f) ||
            (second != null && second.score >= 0.28f && top.score < 0.72f)
        val isUncertain = top.score < 0.55f || (second != null && (top.score - second.score) < 0.15f)

        return LidResult(
            detectedLanguageCode = top.languageCode,
            displayName = top.displayName,
            confidence = top.score,
            isUncertain = isUncertain,
            isMultilingual = isMultilingual,
            languageScores = ranked,
            method = "script_lexical_v1",
            message = when {
                isMultilingual -> "Multiple languages detected (${ranked.take(2).joinToString(" + ") { it.displayName }})."
                isUncertain -> "Low confidence (${(top.score * 100).toInt()}%) — please confirm source language manually."
                else -> "Identified ${top.displayName} (${(top.score * 100).toInt()}%). Regional English accents stay grouped as 'en'."
            }
        )
    }

    override suspend fun identifyFromAudio(wavPath: String, existingTranscriptText: String?): LidResult {
        if (!existingTranscriptText.isNullOrBlank()) {
            return identifyFromText(existingTranscriptText)
        }
        return LidResult(
            detectedLanguageCode = "unknown",
            displayName = "Audio LID requires multilingual model",
            confidence = 0f,
            isUncertain = true,
            isMultilingual = false,
            method = "audio_lid_unavailable",
            message = "English-only Whisper models (tiny.en / base.en) cannot run multilingual spoken-LID. Transcribe first or download a multilingual model / optional fastText lid.176.ftz (917 KB, CC-BY-SA-3.0)."
        )
    }

    /** Detects language shifts across timestamped transcript segments. */
    suspend fun identifyTimeline(segments: List<TranscriptSegment>): LidResult {
        if (segments.isEmpty()) return identifyFromText("")
        val spans = mutableListOf<LanguageSpan>()
        val aggregate = mutableMapOf<String, Float>()
        for (seg in segments) {
            val r = identifyFromText(seg.sourceText)
            if (r.detectedLanguageCode != "unknown") {
                spans.add(LanguageSpan(seg.startMs, seg.endMs, r.detectedLanguageCode, r.confidence))
                aggregate[r.detectedLanguageCode] = (aggregate[r.detectedLanguageCode] ?: 0f) + r.confidence
            }
        }
        val total = aggregate.values.sum().coerceAtLeast(1e-5f)
        val ranked = aggregate.entries
            .map { LidLanguageScore(it.key, displayNameFor(it.key), (it.value / total).coerceIn(0f, 1f)) }
            .sortedByDescending { it.score }
        val distinctConfident = spans.filter { it.confidence >= 0.55f }.map { it.languageCode }.distinct()
        val top = ranked.firstOrNull() ?: LidLanguageScore("unknown", "Unknown", 0f)
        val isMulti = distinctConfident.size >= 2
        return LidResult(
            detectedLanguageCode = top.languageCode,
            displayName = top.displayName,
            confidence = top.score,
            isUncertain = top.score < 0.55f,
            isMultilingual = isMulti,
            languageScores = ranked,
            spans = spans,
            method = "timeline_script_lexical_v1",
            message = if (isMulti) {
                "Language switch detected across segments: ${distinctConfident.joinToString(" → ") { displayNameFor(it) }}."
            } else {
                "Consistent ${top.displayName} dialogue across ${spans.size} segment(s)."
            }
        )
    }

    private fun displayNameFor(code: String): String = when (code) {
        "en" -> "English"
        "te" -> "Telugu"
        "hi" -> "Hindi"
        "ta" -> "Tamil"
        "kn" -> "Kannada"
        "ml" -> "Malayalam"
        "es" -> "Spanish"
        "fr" -> "French"
        "de" -> "German"
        "ar" -> "Arabic"
        "zh" -> "Chinese"
        "ja" -> "Japanese"
        "ko" -> "Korean"
        "ru" -> "Russian"
        else -> code.uppercase()
    }
}
