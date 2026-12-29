package com.novadub.core.translation

import com.novadub.core.model.TranscriptSegment

/**
 * Bounded dialogue context window surrounding a single target [TranscriptSegment].
 * Never mutates, merges, or deletes any original transcript segment or timestamp.
 */
data class DialogueContextWindow(
    val current: TranscriptSegment,
    val preceding: List<TranscriptSegment>,
    val following: List<TranscriptSegment>,
    val sceneLabel: String?,
    val isSameSpeakerAsPrevious: Boolean,
    val isSameSpeakerAsNext: Boolean,
    val continuesFromPrevious: Boolean,
    val continuesIntoNext: Boolean,
    val activeSpeakersInWindow: List<String>
) {
    val totalContextSegments: Int
        get() = preceding.size + following.size

    /**
     * Compact deterministic fingerprint used by [LocalizationCache] so changing nearby context
     * invalidates stale cached entries without hashing huge movie scripts.
     */
    fun cacheSignature(): String = buildString {
        append(current.speakerLabel)
        append('|').append(sceneLabel.orEmpty())
        append('|').append(if (continuesFromPrevious) '1' else '0')
        append(if (continuesIntoNext) '1' else '0')
        preceding.lastOrNull()?.let { append("|P:").append(it.sourceText.take(40)) }
        following.firstOrNull()?.let { append("|N:").append(it.sourceText.take(40)) }
    }
}

/**
 * Reusable, memory-bounded dialogue context builder for context-aware cinematic localization.
 */
class ContextEngine(
    windowRadius: Int = DEFAULT_WINDOW_RADIUS,
    maxContextChars: Int = DEFAULT_MAX_CONTEXT_CHARS
) {
    val windowRadius: Int = windowRadius.coerceIn(0, MAX_WINDOW_RADIUS)
    val maxContextChars: Int = maxContextChars.coerceIn(120, MAX_CONTEXT_CHARS_CAP)

    fun buildWindow(
        orderedSegments: List<TranscriptSegment>,
        targetIndex: Int
    ): DialogueContextWindow {
        require(targetIndex in orderedSegments.indices) {
            "targetIndex $targetIndex out of bounds (size=${orderedSegments.size})"
        }
        val current = orderedSegments[targetIndex]
        val preceding = ArrayList<TranscriptSegment>(windowRadius)
        val following = ArrayList<TranscriptSegment>(windowRadius)

        var usedChars = current.sourceText.length
        for (offset in 1..windowRadius) {
            val idx = targetIndex - offset
            if (idx < 0) break
            val seg = orderedSegments[idx]
            if (usedChars + seg.sourceText.length > maxContextChars) break
            preceding.add(0, seg)
            usedChars += seg.sourceText.length
        }

        for (offset in 1..windowRadius) {
            val idx = targetIndex + offset
            if (idx >= orderedSegments.size) break
            val seg = orderedSegments[idx]
            if (usedChars + seg.sourceText.length > maxContextChars) break
            following.add(seg)
            usedChars += seg.sourceText.length
        }

        val prev = orderedSegments.getOrNull(targetIndex - 1)
        val next = orderedSegments.getOrNull(targetIndex + 1)

        val samePrev = prev != null && prev.speakerLabel.equals(current.speakerLabel, ignoreCase = true)
        val sameNext = next != null && next.speakerLabel.equals(current.speakerLabel, ignoreCase = true)

        val contFromPrev = prev != null && isIncompleteContinuation(prev, current)
        val contIntoNext = next != null && isIncompleteContinuation(current, next)

        val scene = extractSceneLabel(current.notes)
            ?: preceding.asReversed().firstNotNullOfOrNull { extractSceneLabel(it.notes) }

        val speakers = buildList {
            preceding.forEach { add(it.speakerLabel) }
            add(current.speakerLabel)
            following.forEach { add(it.speakerLabel) }
        }.filter { it.isNotBlank() }.distinct()

        return DialogueContextWindow(
            current = current,
            preceding = preceding,
            following = following,
            sceneLabel = scene,
            isSameSpeakerAsPrevious = samePrev,
            isSameSpeakerAsNext = sameNext,
            continuesFromPrevious = contFromPrev,
            continuesIntoNext = contIntoNext,
            activeSpeakersInWindow = speakers
        )
    }

    fun buildAllWindows(segments: List<TranscriptSegment>): List<DialogueContextWindow> {
        val ordered = segments.sortedWith(compareBy({ it.startMs }, { it.orderIndex })).distinctBy { it.id }
        return ordered.indices.map { idx -> buildWindow(ordered, idx) }
    }

    /**
     * Detects whether [first] appears to be an incomplete sentence continuing into [second]
     * (trailing comma/dash/ellipsis/conjunction or missing terminal punctuation with short gap).
     */
    fun isIncompleteContinuation(first: TranscriptSegment, second: TranscriptSegment): Boolean {
        val a = first.sourceText.trim()
        val b = second.sourceText.trim()
        if (a.isEmpty() || b.isEmpty()) return false
        if (IndicTrans2TextProcessor.isNonVerbalTag(a) || IndicTrans2TextProcessor.isNonVerbalTag(b)) return false

        val gapMs = (second.startMs - first.endMs).coerceAtLeast(0L)
        if (gapMs > MAX_CONTINUATION_GAP_MS) return false

        val lastChar = a.last()
        val trailingOpenPunct = lastChar == ',' || lastChar == '-' || lastChar == '\u2014' ||
            lastChar == ';' || a.endsWith("...")
        if (trailingOpenPunct) return true

        val endsSentence = lastChar == '.' || lastChar == '?' || lastChar == '!'
        if (!endsSentence) {
            val lastWord = a.substringAfterLast(' ').lowercase().trim('"', '\'', '(', ')')
            if (lastWord in CONTINUATION_WORDS) return true
            if (b.first().isLowerCase()) return true
        }
        return false
    }

    private fun extractSceneLabel(notes: String): String? {
        if (notes.isBlank()) return null
        val match = SCENE_REGEX.find(notes) ?: return null
        return match.groupValues[1].trim().ifEmpty { null }
    }

    companion object {
        const val DEFAULT_WINDOW_RADIUS = 2
        const val MAX_WINDOW_RADIUS = 4
        const val DEFAULT_MAX_CONTEXT_CHARS = 900
        const val MAX_CONTEXT_CHARS_CAP = 2_000
        const val MAX_CONTINUATION_GAP_MS = 2_500L

        private val SCENE_REGEX = Regex("(?i)(?:\\[\\s*scene\\s*[:\\-]?\\s*([^\\]]+)\\]|scene\\s*[:\\-]\\s*([^|,;\\n]+))")
        private val CONTINUATION_WORDS = setOf(
            "and", "but", "or", "so", "because", "that", "which", "who", "when", "while",
            "if", "unless", "although", "though", "until", "before", "after", "with", "to", "of", "the", "a", "an"
        )
    }
}
