package com.novadub.core.whisper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WhisperModuleTest {

    @Test
    fun chunkMerger_sortsChronologicallyAndDeduplicatesBoundaryOverlap() {
        val chunk1 = 0L to listOf(
            NativeWhisperSegment("Hello everyone, welcome to the film.", 500L, 3_200L),
            NativeWhisperSegment("Today we explore the mountains", 58_000L, 60_000L)
        )
        val chunk2 = 58_000L to listOf(
            NativeWhisperSegment("Today we explore the mountains of India.", 0L, 3_500L),
            NativeWhisperSegment("Let's begin the journey.", 4_000L, 6_500L)
        )

        val merged = SegmentChunkMerger.merge("proj-1", listOf(chunk2, chunk1), nowEpochMs = 1_000L)
        assertEquals(3, merged.size)
        assertEquals("Hello everyone, welcome to the film.", merged[0].sourceText)
        assertEquals(500L, merged[0].startMs)
        // Keeps the longer/more complete phrasing across the overlap boundary
        assertEquals("Today we explore the mountains of India.", merged[1].sourceText)
        assertEquals(58_000L, merged[1].startMs)
        assertEquals(61_500L, merged[1].endMs)
        assertEquals("Let's begin the journey.", merged[2].sourceText)
        assertEquals(62_000L, merged[2].startMs)
    }

    @Test
    fun modelCatalog_containsVerifiedEnglishModelsWithValidChecksums() {
        val ids = WhisperModelManager.CATALOG.map { it.id }
        assertTrue(ids.contains("tiny.en"))
        assertTrue(ids.contains("base.en"))

        for (spec in WhisperModelManager.CATALOG) {
            assertTrue("Expected HTTPS URL for ${spec.id}", spec.downloadUrl.startsWith("https://huggingface.co/"))
            assertTrue("Expected 64-char SHA-256 for ${spec.id}", spec.sha256.matches(Regex("^[0-9a-f]{64}$")))
            assertTrue("Expected positive byte size for ${spec.id}", spec.sizeBytes > 10_000_000L)
            assertTrue("Expected MIT license attribution for ${spec.id}", spec.license.contains("MIT"))
        }
    }

    @Test
    fun chunkMerger_preservesExactMillisecondOffsetsAndDropsExactDuplicates() {
        val chunkA = 0L to listOf(
            NativeWhisperSegment("Good morning everyone.", 1_150L, 3_420L),
            NativeWhisperSegment("Welcome back to the channel.", 58_200L, 60_000L)
        )
        val chunkB = 58_000L to listOf(
            NativeWhisperSegment("Welcome back to the channel.", 200L, 2_000L),
            NativeWhisperSegment("Let us dive right in.", 2_450L, 4_780L)
        )
        val merged = SegmentChunkMerger.merge("p-audit", listOf(chunkA, chunkB), nowEpochMs = 1L)
        assertEquals(3, merged.size)
        assertEquals(1_150L, merged[0].startMs)
        assertEquals(3_420L, merged[0].endMs)
        assertEquals(58_200L, merged[1].startMs)
        assertEquals(60_000L, merged[1].endMs)
        assertEquals(60_450L, merged[2].startMs)
        assertEquals(62_780L, merged[2].endMs)
    }
}
