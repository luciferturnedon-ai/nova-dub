package com.novadub.core.multiengine

import com.novadub.core.model.StudioErrorCode
import com.novadub.core.model.StudioResult
import com.novadub.core.model.TranscriptSegment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class CompareWithVoskTest {

    private class FakeVoskRunner(
        private val installedModels: Set<String> = setOf("vosk-model-small-en-us-0.15"),
        private val languageByModel: Map<String, String> = mapOf(
            "vosk-model-small-en-us-0.15" to "en-US",
            "vosk-model-small-en-in-0.4" to "en-IN",
            "vosk-model-small-te-0.42" to "te-IN"
        ),
        private val behavior: suspend (String, File, String, (Float, String) -> Unit) -> StudioResult<List<TranscriptSegment>>
    ) : VoskTranscriptionRunner {
        var transcribeCalled = false
        var cancelCalled = false

        override fun isModelInstalled(modelId: String): Boolean = modelId in installedModels
        override fun resolveLanguageCode(modelId: String): String = languageByModel[modelId] ?: "unknown"
        override fun cancel() {
            cancelCalled = true
        }

        override suspend fun transcribeWav(
            projectId: String,
            wavFile: File,
            modelId: String,
            onProgress: (Float, String) -> Unit
        ): StudioResult<List<TranscriptSegment>> {
            transcribeCalled = true
            return behavior(projectId, wavFile, modelId, onProgress)
        }
    }

    private class InMemoryComparisonStore : VoskComparisonStore {
        val records = mutableListOf<VoskComparisonRecord>()

        override suspend fun save(record: VoskComparisonRecord) {
            records.removeAll { it.id == record.id }
            records.add(record)
        }

        override suspend fun getLatestForProject(projectId: String): VoskComparisonRecord? =
            records.filter { it.projectId == projectId }.maxByOrNull { it.createdAtEpochMs }

        override suspend fun deleteById(recordId: String) {
            records.removeAll { it.id == recordId }
        }
    }

    private fun createDummyWav(): File {
        val file = File.createTempFile("novadub_test_", ".wav")
        file.deleteOnExit()
        file.writeBytes(ByteArray(128))
        return file
    }

    private fun sampleWhisperSnapshot(): List<AsrSegmentSnapshot> = listOf(
        AsrSegmentSnapshot("w1", 0, 0L, 4_200L, "Hello there, welcome to Hyderabad."),
        AsrSegmentSnapshot("w2", 1, 4_500L, 8_100L, "Let's review the final cut tonight.")
    )

    @Test
    fun `successful comparison stores Vosk output without mutating Whisper snapshot`() = runTest {
        val wav = createDummyWav()
        val whisperSnapshot = sampleWhisperSnapshot()
        val whisperCopy = whisperSnapshot.toList()
        var now = 1_000L
        val clock = {
            val current = now
            now += 750L
            current
        }
        val progressEvents = mutableListOf<Pair<Float, String>>()
        val store = InMemoryComparisonStore()
        val runner = FakeVoskRunner { projectId, _, _, onProgress ->
            onProgress(0.5f, "Vosk transcribing 50%…")
            onProgress(1.0f, "Vosk complete: 2 segment(s).")
            StudioResult.Success(
                listOf(
                    TranscriptSegment("v1", projectId, 0, 0L, 4_100L, "Speaker 1", "hello there welcome to hyderabad", updatedAtEpochMs = 1_000L),
                    TranscriptSegment("v2", projectId, 1, 4_600L, 8_050L, "Speaker 1", "lets review the final cut tonight", updatedAtEpochMs = 1_000L)
                )
            )
        }
        val executor = VoskComparisonExecutor(runner = runner, store = store, clockMs = clock)

        val record = executor.execute(
            request = VoskComparisonRequest(
                projectId = "proj-1",
                wavFile = wav,
                voskModelId = "vosk-model-small-en-us-0.15",
                whisperLanguageCode = "en-US",
                whisperSegmentsSnapshot = whisperSnapshot,
                whisperProcessingTimeMs = null
            ),
            onProgress = { p, msg -> progressEvents.add(p to msg) }
        )

        assertEquals(VoskComparisonStatus.SUCCEEDED, record.status)
        assertNull(record.errorMessage)
        assertEquals("en-US", record.whisperLanguageCode)
        assertEquals("en-US", record.voskLanguageCode)
        assertEquals(2, record.whisperSegmentCount)
        assertEquals(2, record.voskSegmentCount)
        assertEquals(whisperCopy, whisperSnapshot) // Untouched original list
        assertEquals("Hello there, welcome to Hyderabad. Let's review the final cut tonight.", record.whisperTranscriptText)
        assertEquals("hello there welcome to hyderabad lets review the final cut tonight", record.voskTranscriptText)
        assertEquals(750L, record.voskProcessingTimeMs)
        assertNull(record.whisperProcessingTimeMs) // Never fabricated
        assertTrue(progressEvents.isNotEmpty())
        assertEquals(1, store.records.size)
        assertEquals(record.id, store.getLatestForProject("proj-1")?.id)
        wav.delete()
    }

    @Test
    fun `missing Vosk model fails gracefully and persists FAILED record without calling runner`() = runTest {
        val wav = createDummyWav()
        val store = InMemoryComparisonStore()
        val runner = FakeVoskRunner(installedModels = emptySet()) { _, _, _, _ ->
            StudioResult.Success(emptyList())
        }
        val executor = VoskComparisonExecutor(runner = runner, store = store)

        val record = executor.execute(
            VoskComparisonRequest(
                projectId = "proj-missing",
                wavFile = wav,
                voskModelId = "vosk-model-small-en-in-0.4",
                whisperLanguageCode = "en-IN",
                whisperSegmentsSnapshot = sampleWhisperSnapshot()
            )
        )

        assertEquals(VoskComparisonStatus.FAILED, record.status)
        assertFalse(runner.transcribeCalled)
        assertNotNull(record.errorMessage)
        assertTrue(record.errorMessage!!.contains("not downloaded", ignoreCase = true))
        assertEquals(2, record.whisperSegmentCount)
        assertEquals(0, record.voskSegmentCount)
        assertEquals(1, store.records.size)
        wav.delete()
    }

    @Test
    fun `missing WAV file fails gracefully and persists FAILED record`() = runTest {
        val missingWav = File("/tmp/definitely_missing_novadub_${System.nanoTime()}.wav")
        val store = InMemoryComparisonStore()
        val runner = FakeVoskRunner { _, _, _, _ -> StudioResult.Success(emptyList()) }
        val executor = VoskComparisonExecutor(runner = runner, store = store)

        val record = executor.execute(
            VoskComparisonRequest(
                projectId = "proj-nowav",
                wavFile = missingWav,
                voskModelId = "vosk-model-small-en-us-0.15",
                whisperLanguageCode = "en-US",
                whisperSegmentsSnapshot = sampleWhisperSnapshot()
            )
        )

        assertEquals(VoskComparisonStatus.FAILED, record.status)
        assertFalse(runner.transcribeCalled)
        assertTrue(record.errorMessage.orEmpty().contains("WAV", ignoreCase = true))
        assertEquals(2, record.whisperSegmentCount)
        assertEquals(1, store.records.size)
    }

    @Test
    fun `Vosk transcription error persists FAILED record and preserves Whisper snapshot`() = runTest {
        val wav = createDummyWav()
        val store = InMemoryComparisonStore()
        val runner = FakeVoskRunner { _, _, _, _ ->
            StudioResult.Error("Kaldi decoder crashed on corrupt chunk.", StudioErrorCode.UNKNOWN)
        }
        val executor = VoskComparisonExecutor(runner = runner, store = store)

        val record = executor.execute(
            VoskComparisonRequest(
                projectId = "proj-err",
                wavFile = wav,
                voskModelId = "vosk-model-small-en-us-0.15",
                whisperLanguageCode = "en-US",
                whisperSegmentsSnapshot = sampleWhisperSnapshot()
            )
        )

        assertEquals(VoskComparisonStatus.FAILED, record.status)
        assertEquals("Kaldi decoder crashed on corrupt chunk.", record.errorMessage)
        assertEquals(2, record.whisperSegmentCount)
        assertEquals(0, record.voskSegmentCount)
        assertEquals(1, store.records.size)
        wav.delete()
    }

    @Test
    fun `cancellation cancels runner, persists CANCELLED record, and rethrows CancellationException`() = runTest {
        val wav = createDummyWav()
        val store = InMemoryComparisonStore()
        val runner = FakeVoskRunner { _, _, _, _ ->
            throw CancellationException("User cancelled CompareWithVosk")
        }
        val executor = VoskComparisonExecutor(runner = runner, store = store)

        try {
            executor.execute(
                VoskComparisonRequest(
                    projectId = "proj-cancel",
                    wavFile = wav,
                    voskModelId = "vosk-model-small-en-us-0.15",
                    whisperLanguageCode = "en-US",
                    whisperSegmentsSnapshot = sampleWhisperSnapshot()
                )
            )
            fail("Expected CancellationException to be rethrown")
        } catch (_: CancellationException) {
            // Expected
        }

        assertTrue(runner.cancelCalled)
        assertEquals(1, store.records.size)
        assertEquals(VoskComparisonStatus.CANCELLED, store.records.first().status)
        assertEquals(2, store.records.first().whisperSegmentCount)
        wav.delete()
    }

    @Test
    fun `snapshot JSON codec and Room entity mapping preserve quotes, newlines, and Telugu text`() {
        val segments = listOf(
            AsrSegmentSnapshot("s1", 0, 120L, 1_500L, "He said \"hello\\world\"\nnext line"),
            AsrSegmentSnapshot("s2", 1, 2_000L, 3_400L, "నమస్కారం హైదరాబాద్!")
        )
        val encoded = AsrSnapshotCodec.encode(segments)
        val decoded = AsrSnapshotCodec.decode(encoded)
        assertEquals(segments, decoded)

        val record = VoskComparisonRecord(
            id = "cmp-roundtrip",
            projectId = "proj-rt",
            wavPath = "/data/user/0/audio.wav",
            voskModelId = "vosk-model-small-te-0.42",
            voskLanguageCode = "te-IN",
            whisperLanguageCode = "en-IN",
            whisperSegments = segments,
            whisperTranscriptText = AsrSnapshotCodec.joinText(segments),
            voskSegments = segments,
            voskTranscriptText = AsrSnapshotCodec.joinText(segments),
            voskProcessingTimeMs = 1_234L,
            whisperProcessingTimeMs = null,
            status = VoskComparisonStatus.SUCCEEDED,
            errorMessage = null,
            createdAtEpochMs = 99_999L
        )
        val roundTripped = record.toEntity().toDomain()
        assertEquals(record, roundTripped)
    }

    @Test
    fun `CompareWithVoskWorker exposes required job name and language-appropriate defaults`() {
        assertEquals("CompareWithVosk", CompareWithVoskWorker.UNIQUE_WORK_NAME)
        assertEquals("CompareWithVosk", CompareWithVoskWorker.WORK_TAG)
        assertEquals("vosk-model-small-en-in-0.4", CompareWithVoskWorker.defaultModelIdForLanguage("en-IN"))
        assertEquals("vosk-model-small-te-0.42", CompareWithVoskWorker.defaultModelIdForLanguage("te-IN"))
        assertEquals("vosk-model-small-en-us-0.15", CompareWithVoskWorker.defaultModelIdForLanguage("en-US"))
        assertEquals("vosk-model-small-en-us-0.15", CompareWithVoskWorker.defaultModelIdForLanguage("en-GB"))
    }
}
