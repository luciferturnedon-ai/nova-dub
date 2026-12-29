package com.novadub.core.model

/**
 * Target dialogue localization style for Phase 3C Cinematic Localization Engine.
 * [CINEMATIC] is the default when Telugu (`tel_Telu`) is selected.
 */
enum class LocalizationStyle(val displayName: String, val guidance: String) {
    CINEMATIC("Cinematic", "Natural contemporary spoken Telugu crafted for film dubbing"),
    ROMANTIC("Romantic", "Warm, gentle, emotionally intimate phrasing"),
    DRAMATIC("Dramatic", "High-stakes, intense delivery preserving tension"),
    CASUAL("Casual", "Relaxed everyday conversational dialogue"),
    HUMOROUS("Humorous", "Snappy timing keeping comedic rhythm and wit"),
    FORMAL("Formal", "Respectful, clear standard register for narration/authority"),
    ACTION("Action", "Crisp, punchy short lines synced for fast pacing")
}

/**
 * Category tags for project-level [GlossaryEntry] items.
 */
enum class GlossaryCategory(val displayName: String) {
    CHARACTER_NAME("Character Name"),
    PLACE("Place"),
    TITLE("Title / Honorific"),
    EXPRESSION("Repeated Expression"),
    TECHNICAL("Technical Term"),
    CULTURAL("Cultural Reference"),
    CUSTOM("Custom")
}

/**
 * User-curated terminology rule ensuring consistent translations across an entire movie.
 * User-approved entries always take priority over automatic model output.
 */
data class GlossaryEntry(
    val id: String,
    val projectId: String,
    val sourceTerm: String,
    val targetTerm: String,
    val category: GlossaryCategory = GlossaryCategory.CUSTOM,
    val notes: String = "",
    val isUserApproved: Boolean = true,
    val updatedAtEpochMs: Long
)

/**
 * Project-level memory for a character/speaker.
 * All relationship/address fields are explicitly user-provided — never inferred or invented.
 */
data class CharacterMemoryEntry(
    val id: String,
    val projectId: String,
    val speakerId: String,
    val characterName: String,
    val relationshipNote: String = "",
    val preferredAddressForm: String = "",
    val speechPreference: String = "",
    val approvedTerminology: String = "",
    val notes: String = "",
    val updatedAtEpochMs: Long
)

/**
 * Confidence bucket for rule/context-based ASR correction candidates.
 */
enum class CorrectionConfidence(val label: String) {
    LOW("Low"),
    MEDIUM("Medium"),
    HIGH("High")
}

/**
 * Non-destructive suggestion emitted by the offline ASR Correction Assistant.
 * Original Whisper transcription is never modified until the user explicitly approves.
 */
data class AsrCorrectionSuggestion(
    val id: String,
    val segmentId: String,
    val originalText: String,
    val suggestedText: String,
    val reason: String,
    val confidence: CorrectionConfidence = CorrectionConfidence.MEDIUM,
    val ruleId: String,
    val isDismissed: Boolean = false
)

/**
 * Quality review verdict emitted by the Phase 3C Localization Quality Review stage.
 * Evaluates structural/consistency signals only — never claims human-verified semantic accuracy.
 */
enum class LocalizationQualityLevel(val label: String) {
    NEEDS_REVIEW("Review"),
    ACCEPTABLE("Acceptable"),
    GOOD("Good"),
    USER_APPROVED("Approved")
}

data class LocalizationQualityReport(
    val level: LocalizationQualityLevel,
    val scorePercent: Int,
    val issues: List<String> = emptyList(),
    val glossaryMatches: Int = 0,
    val styleApplied: LocalizationStyle = LocalizationStyle.CINEMATIC,
    val contextWindowSize: Int = 0,
    val disclaimer: String = "Automated structural check only; native review recommended for idioms and nuance."
)

/**
 * Descriptor describing a multilingual translation adapter's verified capabilities and license.
 */
data class SupportedModelAdapterInfo(
    val adapterId: String,
    val displayName: String,
    val modelName: String,
    val license: String,
    val isCommercialUseAllowed: Boolean,
    val isOffline: Boolean,
    val isInstalled: Boolean,
    val isRunnableNow: Boolean,
    val estimatedSizeLabel: String,
    val minRamGb: Int,
    val supportedSourceCodes: Set<String>,
    val supportedTargetCodes: Set<String>,
    val availability: ModuleAvailability,
    val notes: String
)

/**
 * Deterministic zero-dependency JSON exporter for a project's [GlossaryEntry] list.
 */
object GlossaryJsonExporter {
    fun format(project: DubProject?, entries: List<GlossaryEntry>): String {
        val ordered = entries.sortedWith(compareBy({ it.category.name }, { it.sourceTerm.lowercase() }))
        return buildString {
            appendLine("{")
            appendLine("  \"format\": \"novadub-glossary-v1\",")
            appendLine("  \"projectId\": ${escape(project?.id.orEmpty())},")
            appendLine("  \"projectTitle\": ${escape(project?.title.orEmpty())},")
            appendLine("  \"entryCount\": ${ordered.size},")
            appendLine("  \"entries\": [")
            ordered.forEachIndexed { idx, e ->
                appendLine("    {")
                appendLine("      \"id\": ${escape(e.id)},")
                appendLine("      \"sourceTerm\": ${escape(e.sourceTerm)},")
                appendLine("      \"targetTerm\": ${escape(e.targetTerm)},")
                appendLine("      \"category\": ${escape(e.category.name)},")
                appendLine("      \"isUserApproved\": ${e.isUserApproved},")
                appendLine("      \"notes\": ${escape(e.notes)}")
                append("    }")
                if (idx < ordered.lastIndex) append(",")
                appendLine()
            }
            appendLine("  ]")
            appendLine("}")
        }
    }

    private fun escape(value: String): String = buildString {
        append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) append("\\u%04x".format(ch.code)) else append(ch)
            }
        }
        append('"')
    }
}
