package com.novadub.core.whisper

import com.novadub.core.model.TranscriptSegment
import java.util.UUID

/**
 * Pure Kotlin utility that merges timestamped segments produced across overlapping audio chunks
 * into a clean, chronologically ordered list without boundary duplicates.
 */
object SegmentChunkMerger {

    fun merge(
        projectId: String,
        chunkResults: List<Pair<Long, List<NativeWhisperSegment>>>,
        nowEpochMs: Long = System.currentTimeMillis()
    ): List<TranscriptSegment> {
        val absolute = mutableListOf<Triple<Long, Long, String>>()
        for ((chunkOffsetMs, segs) in chunkResults) {
            for (seg in segs) {
                val cleanText = seg.text.trim()
                if (cleanText.isEmpty()) continue
                val startMs = (chunkOffsetMs + seg.startMs).coerceAtLeast(0L)
                val endMs = (chunkOffsetMs + seg.endMs).coerceAtLeast(startMs + 250L)
                absolute.add(Triple(startMs, endMs, cleanText))
            }
        }

        val sorted = absolute.sortedWith(compareBy({ it.first }, { it.second }))
        val deduped = mutableListOf<Triple<Long, Long, String>>()

        for (candidate in sorted) {
            val prev = deduped.lastOrNull()
            if (prev != null && isBoundaryDuplicate(prev, candidate)) {
                // Keep the longer/more complete phrasing when overlap clips overlap cleanly.
                if (candidate.third.length > prev.third.length) {
                    deduped[deduped.lastIndex] = candidate
                }
            } else {
                deduped.add(candidate)
            }
        }

        return deduped.mapIndexed { index, (startMs, endMs, text) ->
            TranscriptSegment(
                id = UUID.randomUUID().toString(),
                projectId = projectId,
                orderIndex = index,
                startMs = startMs,
                endMs = endMs,
                speakerLabel = "Speaker 1",
                sourceText = text,
                targetText = "",
                notes = "",
                updatedAtEpochMs = nowEpochMs
            )
        }
    }

    private fun isBoundaryDuplicate(
        a: Triple<Long, Long, String>,
        b: Triple<Long, Long, String>
    ): Boolean {
        val overlaps = b.first < a.second - 200L
        if (!overlaps) return false
        val normA = normalize(a.third)
        val normB = normalize(b.third)
        if (normA.isEmpty() || normB.isEmpty()) return false
        return normA == normB || normA.contains(normB) || normB.contains(normA)
    }

    private fun normalize(text: String): String =
        text.lowercase()
            .replace(Regex("[^a-z0-9\\s]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
}
