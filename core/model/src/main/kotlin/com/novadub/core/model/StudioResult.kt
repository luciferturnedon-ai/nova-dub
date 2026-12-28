package com.novadub.core.model

/**
 * Explicit typed result used across repositories, SAF importers, and AI adapters.
 */
sealed interface StudioResult<out T> {
    data class Success<T>(val data: T) : StudioResult<T>
    data class Error(
        val message: String,
        val code: StudioErrorCode = StudioErrorCode.UNKNOWN,
        val cause: Throwable? = null
    ) : StudioResult<Nothing>
}

enum class StudioErrorCode {
    VALIDATION_ERROR,
    NOT_FOUND,
    PERMISSION_DENIED,
    FILE_UNAVAILABLE,
    UNSUPPORTED_MEDIA,
    DATABASE_ERROR,
    CONSENT_REQUIRED,
    FEATURE_PLANNED,
    UNKNOWN
}

/**
 * Standard SRT formatter for real local export of manual or future AI-generated transcripts.
 */
object SrtFormatter {
    fun format(segments: List<TranscriptSegment>, useTeluguTarget: Boolean): String {
        val ordered = segments.sortedWith(compareBy({ it.startMs }, { it.orderIndex }))
        if (ordered.isEmpty()) return ""
        return buildString {
            ordered.forEachIndexed { index, segment ->
                val text = when {
                    useTeluguTarget && segment.targetText.isNotBlank() -> segment.targetText.trim()
                    segment.sourceText.isNotBlank() -> segment.sourceText.trim()
                    else -> segment.targetText.trim()
                }
                appendLine(index + 1)
                appendLine("${formatSrtTimestamp(segment.startMs)} --> ${formatSrtTimestamp(segment.endMs)}")
                if (segment.speakerLabel.isNotBlank()) {
                    appendLine("[${segment.speakerLabel}] $text")
                } else {
                    appendLine(text)
                }
                appendLine()
            }
        }
    }
}
