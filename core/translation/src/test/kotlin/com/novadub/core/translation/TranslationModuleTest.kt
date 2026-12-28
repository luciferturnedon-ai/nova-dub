package com.novadub.core.translation

import com.novadub.core.model.StudioErrorCode
import com.novadub.core.model.StudioResult
import com.novadub.core.model.TranscriptSegment
import com.novadub.core.model.TranslationBatchMode
import com.novadub.core.model.TranslationLanguagePair
import com.novadub.core.model.TranslationStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationModuleTest {

    @Test
    fun languagePair_defaultsToEnglishLatnToTeluguTelu() {
        val pair = TranslationLanguagePair.ENGLISH_TO_TELUGU
        assertEquals("eng_Latn", pair.sourceCode)
        assertEquals("tel_Telu", pair.targetCode)
        assertEquals(
            "eng_Latn tel_Telu \"Hello, welcome home!\"",
            IndicTrans2TextProcessor.formatInput("  \u201CHello,\u00A0 welcome home!\u201D  ", pair)
        )
    }

    @Test
    fun textProcessor_normalizesQuotesWhitespaceAndBlankInput() {
        assertEquals("", IndicTrans2TextProcessor.formatInput("   \n\t  "))
        assertEquals(
            "eng_Latn tel_Telu It's \"great\" today.",
            IndicTrans2TextProcessor.formatInput("  It\u2019s \u201Cgreat\u201D   today. ")
        )
        assertTrue(IndicTrans2TextProcessor.isNonVerbalTag("[MUSIC]"))
        assertTrue(IndicTrans2TextProcessor.isNonVerbalTag(" [APPLAUSE] "))
        assertFalse(IndicTrans2TextProcessor.isNonVerbalTag("Hello [MUSIC]"))
    }

    @Test
    fun textProcessor_transliteratesDevanagariRangeToTeluguAndPreservesAscii() {
        // Devanagari नमस्ते -> Telugu నమస్తే (code points + 0x0300), danda -> period
        val devanagari = "\u0928\u092E\u0938\u094D\u0924\u0947\u0964 123"
        val expected = "\u0C28\u0C2E\u0C38\u0C4D\u0C24\u0C47. 123"
        assertEquals(expected, IndicTrans2TextProcessor.transliterateDevanagariToTelugu(devanagari))
        // Existing Telugu text stays unchanged
        assertEquals("నమస్కారం!", IndicTrans2TextProcessor.transliterateDevanagariToTelugu("నమస్కారం!"))
    }

    @Test
    fun batchMapper_preservesIdsTimestampsSpeakersOrderAndEnglishText() = runTest {
        val segments = listOf(
            TranscriptSegment("s2", "p1", 1, 5_000L, 9_000L, "Heroine", "How are you?", "", "note2", 100L),
            TranscriptSegment("s1", "p1", 0, 1_000L, 4_000L, "Hero", "Hello friend.", "", "note1", 100L),
            TranscriptSegment("s1", "p1", 0, 1_000L, 4_000L, "Hero", "Hello friend.", "", "note1", 100L) // duplicate
        )
        val fakeEngine = FakeTranslationEngine { text ->
            when (text) {
                "Hello friend." -> StudioResult.Success("హలో మిత్రమా.")
                "How are you?" -> StudioResult.Success("మీరు ఎలా ఉన్నారు?")
                else -> StudioResult.Error("Unexpected: $text", StudioErrorCode.UNKNOWN)
            }
        }

        val persisted = mutableListOf<TranscriptSegment>()
        val summary = TranslationBatchMapper.translateBatch(
            allSegments = segments,
            engine = fakeEngine,
            mode = TranslationBatchMode.PENDING_AND_FAILED,
            nowProvider = { 999L },
            onSegmentUpdated = { persisted.add(it) }
        )

        // Duplicate input ID prevented and chronological order preserved
        assertEquals(2, summary.totalTargeted)
        assertEquals(2, summary.translatedCount)
        assertEquals(0, summary.failedCount)
        assertEquals(0, summary.skippedCount)
        assertEquals(listOf("s1", "s2"), persisted.map { it.id })

        val first = persisted[0]
        assertEquals("p1", first.projectId)
        assertEquals(0, first.orderIndex)
        assertEquals(1_000L, first.startMs)
        assertEquals(4_000L, first.endMs)
        assertEquals("Hero", first.speakerLabel)
        assertEquals("Hello friend.", first.sourceText)
        assertEquals("హలో మిత్రమా.", first.targetText)
        assertEquals("note1", first.notes)
        assertEquals(TranslationStatus.TRANSLATED, first.translationStatus)
        assertNull(first.translationError)
        assertEquals(999L, first.updatedAtEpochMs)

        val second = persisted[1]
        assertEquals(5_000L, second.startMs)
        assertEquals(9_000L, second.endMs)
        assertEquals("Heroine", second.speakerLabel)
        assertEquals("How are you?", second.sourceText)
        assertEquals("మీరు ఎలా ఉన్నారు?", second.targetText)
    }

    @Test
    fun batchMapper_handlesEmptyInputAndNonVerbalTagsAndPreservesManualEdits() = runTest {
        val segments = listOf(
            TranscriptSegment("s1", "p1", 0, 0L, 1_000L, "S", "   ", "", "", 10L, TranslationStatus.PENDING),
            TranscriptSegment("s2", "p1", 1, 1_000L, 2_000L, "S", "[MUSIC]", "", "", 10L, TranslationStatus.PENDING),
            TranscriptSegment("s3", "p1", 2, 2_000L, 3_000L, "S", "Wait here.", "ఇక్కడే ఆగు.", "", 10L, TranslationStatus.MANUAL),
            TranscriptSegment("s4", "p1", 3, 3_000L, 4_000L, "S", "Come now.", "", "", 10L, TranslationStatus.PENDING)
        )
        val calledInputs = mutableListOf<String>()
        val fakeEngine = FakeTranslationEngine { text ->
            calledInputs.add(text)
            StudioResult.Success("ఇప్పుడు రా.")
        }

        val updated = mutableListOf<TranscriptSegment>()
        val summary = TranslationBatchMapper.translateBatch(
            allSegments = segments,
            engine = fakeEngine,
            mode = TranslationBatchMode.PENDING_AND_FAILED,
            onSegmentUpdated = { updated.add(it) }
        )

        assertEquals(listOf("Come now."), calledInputs)
        assertEquals(3, summary.totalTargeted)
        assertEquals(1, summary.translatedCount)
        assertEquals(2, summary.skippedCount)
        assertEquals(0, summary.failedCount)

        val byId = updated.associateBy { it.id }
        assertEquals(TranslationStatus.SKIPPED, byId["s1"]!!.translationStatus)
        assertEquals("", byId["s1"]!!.targetText)
        assertEquals(TranslationStatus.SKIPPED, byId["s2"]!!.translationStatus)
        assertEquals("[MUSIC]", byId["s2"]!!.targetText)
        assertFalse(byId.containsKey("s3")) // MANUAL preserved untouched
        assertEquals(TranslationStatus.TRANSLATED, byId["s4"]!!.translationStatus)
        assertEquals("ఇప్పుడు రా.", byId["s4"]!!.targetText)
    }

    @Test
    fun batchMapper_recordsFailuresAndRetriesOnlyFailedWithoutDuplicates() = runTest {
        val initial = listOf(
            TranscriptSegment("s1", "p1", 0, 0L, 2_000L, "Hero", "First line.", "మొదటి వాక్యం.", "", 1L, TranslationStatus.TRANSLATED),
            TranscriptSegment("s2", "p1", 1, 2_000L, 4_000L, "Hero", "Second line.", "", "", 1L, TranslationStatus.PENDING),
            TranscriptSegment("s3", "p1", 2, 4_000L, 6_000L, "Hero", "Third line.", "", "", 1L, TranslationStatus.PENDING)
        )

        // First run fails s2 and succeeds s3
        val pass1Engine = FakeTranslationEngine { text ->
            if (text == "Second line.") StudioResult.Error("Simulated OOM", StudioErrorCode.FILE_UNAVAILABLE)
            else StudioResult.Success("మూడవ వాక్యం.")
        }
        val afterPass1 = initial.associateBy { it.id }.toMutableMap()
        val summary1 = TranslationBatchMapper.translateBatch(
            allSegments = initial,
            engine = pass1Engine,
            mode = TranslationBatchMode.PENDING_AND_FAILED,
            onSegmentUpdated = { afterPass1[it.id] = it }
        )
        assertEquals(1, summary1.translatedCount)
        assertEquals(1, summary1.failedCount)
        assertEquals(TranslationStatus.FAILED, afterPass1["s2"]!!.translationStatus)
        assertEquals("Simulated OOM", afterPass1["s2"]!!.translationError)
        assertEquals("Second line.", afterPass1["s2"]!!.sourceText)

        // Retry failed only -> must touch ONLY s2 and never duplicate IDs
        val retryCalls = mutableListOf<String>()
        val pass2Engine = FakeTranslationEngine { text ->
            retryCalls.add(text)
            StudioResult.Success("రెండవ వాక్యం.")
        }
        val summary2 = TranslationBatchMapper.translateBatch(
            allSegments = afterPass1.values.toList(),
            engine = pass2Engine,
            mode = TranslationBatchMode.RETRY_FAILED_ONLY,
            onSegmentUpdated = { afterPass1[it.id] = it }
        )
        assertEquals(listOf("Second line."), retryCalls)
        assertEquals(1, summary2.totalTargeted)
        assertEquals(1, summary2.translatedCount)
        assertEquals(0, summary2.failedCount)
        assertEquals(3, afterPass1.size)
        assertEquals(TranslationStatus.TRANSLATED, afterPass1["s2"]!!.translationStatus)
        assertEquals("రెండవ వాక్యం.", afterPass1["s2"]!!.targetText)
        assertNull(afterPass1["s2"]!!.translationError)
        assertEquals("మొదటి వాక్యం.", afterPass1["s1"]!!.targetText)
    }

    @Test
    fun batchMapper_cancellationPropagatesAndKeepsAlreadyPersistedSegments() = runTest {
        val segments = listOf(
            TranscriptSegment("s1", "p1", 0, 0L, 1_000L, "S", "One", "", "", 1L),
            TranscriptSegment("s2", "p1", 1, 1_000L, 2_000L, "S", "Two", "", "", 1L),
            TranscriptSegment("s3", "p1", 2, 2_000L, 3_000L, "S", "Three", "", "", 1L)
        )
        val persisted = mutableListOf<TranscriptSegment>()
        var cancelledCaught = false

        val parentJob = Job()
        val job = launch(parentJob) {
            try {
                val engine = FakeTranslationEngine { text ->
                    if (text == "Two") {
                        parentJob.cancel(CancellationException("User cancelled"))
                        throw CancellationException("User cancelled")
                    }
                    StudioResult.Success("ఒకటి")
                }
                TranslationBatchMapper.translateBatch(
                    allSegments = segments,
                    engine = engine,
                    onSegmentUpdated = { persisted.add(it) }
                )
            } catch (_: CancellationException) {
                cancelledCaught = true
            }
        }
        job.join()

        assertTrue(cancelledCaught)
        assertEquals(listOf("s1"), persisted.map { it.id })
        assertEquals("ఒకటి", persisted[0].targetText)
    }

    @Test
    fun batchMapper_treatsBlankEngineOutputAsFailureNotSuccess() = runTest {
        val seg = TranscriptSegment("s1", "p1", 0, 0L, 1_000L, "S", "Hello", "", "", 1L)
        val engine = FakeTranslationEngine { StudioResult.Success("   ") }
        val updated = mutableListOf<TranscriptSegment>()
        val summary = TranslationBatchMapper.translateBatch(listOf(seg), engine, onSegmentUpdated = { updated.add(it) })

        assertEquals(0, summary.translatedCount)
        assertEquals(1, summary.failedCount)
        assertEquals(TranslationStatus.FAILED, updated.single().translationStatus)
        assertNotNull(updated.single().translationError)
        assertEquals("", updated.single().targetText)
    }

    @Test
    fun applyResult_rejectsMismatchedSegmentId() {
        val seg = TranscriptSegment("s1", "p1", 0, 0L, 1_000L, "S", "Hello", "", "", 1L)
        val wrong = SegmentTranslationResult("s2", "Hello", "హలో", TranslationStatus.TRANSLATED)
        var threw = false
        try {
            TranslationBatchMapper.applyResult(seg, wrong)
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)
    }

    @Test
    fun modelCatalog_hasAllFifteenPinnedSha256ChecksumsAndGatedReference() {
        val catalog = IndicTrans2ModelManager.CATALOG
        assertEquals(2, catalog.size)

        val onnx = catalog.first { it.id == IndicTrans2ModelManager.DEFAULT_ONNX_MODEL_ID }
        assertFalse(onnx.isGated)
        assertTrue(onnx.isAndroidOnnxReady)
        assertTrue(onnx.license.contains("MIT", ignoreCase = true))
        assertTrue(onnx.recommendedFreeStorageBytes > onnx.totalSizeBytes)
        assertEquals(15, onnx.files.size)
        onnx.files.forEach { file ->
            assertTrue("Expected HTTPS URL for ${file.relativePath}", file.downloadUrl.startsWith("https://huggingface.co/"))
            assertTrue("Expected positive size for ${file.relativePath}", file.sizeBytes > 0L)
            assertNotNull("Expected pinned SHA-256 for ${file.relativePath}", file.sha256)
            assertEquals("Invalid SHA-256 length for ${file.relativePath}", 64, file.sha256!!.length)
            assertTrue(file.sha256!!.matches(Regex("^[0-9a-f]{64}$")))
        }
        val names = onnx.files.map { it.relativePath }.toSet()
        assertTrue(names.containsAll(setOf("encoder_model.onnx", "decoder_model.onnx", "decoder_with_past_model.onnx", "tokenizer_src.json", "dict.TGT.json", "model.SRC", "model.TGT")))

        val pytorch = catalog.first { it.id.contains("pytorch") }
        assertTrue(pytorch.isGated)
        assertFalse(pytorch.isAndroidOnnxReady)
        assertTrue(pytorch.files.isEmpty())
    }

    @Test
    fun onnxEngine_reportsMissingModelOrTokenizerWithoutFabricatingOutput() = runTest {
        val noModelEngine = OnnxIndicTrans2Engine(
            modelAvailableCheck = { false },
            installedModelDirProvider = { null }
        )
        val blankRes = noModelEngine.translateText("   ")
        assertTrue(blankRes is StudioResult.Error)
        assertEquals(StudioErrorCode.VALIDATION_ERROR, (blankRes as StudioResult.Error).code)

        val missingRes = noModelEngine.translateText("Hello world")
        assertTrue(missingRes is StudioResult.Error)
        assertEquals(StudioErrorCode.NOT_FOUND, (missingRes as StudioResult.Error).code)

        // Model flagged available but missing directory / tokenizer files must report NOT_FOUND
        val missingDirEngine = OnnxIndicTrans2Engine(
            modelAvailableCheck = { true },
            installedModelDirProvider = { null }
        )
        assertFalse(missingDirEngine.isTokenizerReady)
        val dirRes = missingDirEngine.translateText("Hello world")
        assertTrue(dirRes is StudioResult.Error)
        assertEquals(StudioErrorCode.NOT_FOUND, (dirRes as StudioResult.Error).code)

        // Cancel & release must be safe even before initialization
        missingDirEngine.requestCancel()
        missingDirEngine.release()
        assertFalse(missingDirEngine.isInitialized)
    }

    @Test
    fun bpeTokenizer_encodesLanguageTagsMergesMaskPaddingTruncationAndTeluguDecode() {
        val tmpDir = createTempDir(prefix = "it2_tok_test")
        try {
            // Minimal tokenizer_src.json mirroring HuggingFace schema (includes large skipped normalizer field)
            java.io.File(tmpDir, "tokenizer_src.json").writeText(
                """
                {
                  "normalizer": { "type": "Sequence", "normalizers": [ { "type": "Precompiled", "precompiled_charsmap": "IGNORED_BLOB" } ] },
                  "added_tokens": [
                    { "id": 0, "content": "<s>", "special": true },
                    { "id": 1, "content": "<pad>", "special": true },
                    { "id": 2, "content": "</s>", "special": true },
                    { "id": 3, "content": "<unk>", "special": true },
                    { "id": 4, "content": "eng_Latn", "rstrip": true, "special": false },
                    { "id": 21, "content": "tel_Telu", "rstrip": true, "special": false }
                  ],
                  "model": {
                    "type": "BPE",
                    "unk_token": "<unk>",
                    "vocab": {
                      "<s>": 0, "<pad>": 1, "</s>": 2, "<unk>": 3,
                      "eng_Latn": 4, "tel_Telu": 21,
                      "▁": 10, "h": 11, "i": 12, "▁h": 13, "▁hi": 14,
                      "▁!": 15, "▁ok": 16, "o": 17, "k": 18, "▁o": 19,
                      "!": 20, "overflow": 40000
                    },
                    "merges": [
                      ["▁", "h"],
                      ["▁h", "i"],
                      ["▁", "!"],
                      ["▁", "o"],
                      ["▁o", "k"]
                    ]
                  }
                }
                """.trimIndent(),
                Charsets.UTF_8
            )
            // Target dict using unified Devanagari pieces (decoded then transliterated to Telugu)
            java.io.File(tmpDir, "dict.TGT.json").writeText(
                """
                { "<s>": 0, "<pad>": 1, "</s>": 2, "<unk>": 3, "▁नम": 4, "स्ते": 5, "▁!": 6 }
                """.trimIndent(),
                Charsets.UTF_8
            )
            java.io.File(tmpDir, "tokenizer_meta.json").writeText(
                """{ "src_dict_size": 32322, "tgt_dict_size": 122672, "unk_id": 3 }""",
                Charsets.UTF_8
            )
            java.io.File(tmpDir, "generation_config.json").writeText(
                """{ "bos_token_id": 0, "pad_token_id": 1, "eos_token_id": 2, "decoder_start_token_id": 2 }""",
                Charsets.UTF_8
            )
            java.io.File(tmpDir, "config.json").writeText(
                """{ "max_source_positions": 8, "max_target_positions": 16 }""",
                Charsets.UTF_8
            )

            val tok = IndicTrans2BpeTokenizer.loadFromDirectory(tmpDir)
            assertTrue(tok.isReady)

            // Standard encode appends EOS=2 and consumes rstrip spaces after eng_Latn / tel_Telu
            val seq = tok.encodeWithMask("eng_Latn tel_Telu hi !")
            assertEquals(listOf(4L, 21L, 14L, 15L, 2L), seq.inputIds.toList())
            assertEquals(listOf(1L, 1L, 1L, 1L, 1L), seq.attentionMask.toList())

            // Padding fills tail with PAD=1 and attention_mask=0
            val padded = tok.encodeWithMask("eng_Latn tel_Telu hi", padToLength = 6)
            assertEquals(listOf(4L, 21L, 14L, 2L, 1L, 1L), padded.inputIds.toList())
            assertEquals(listOf(1L, 1L, 1L, 1L, 0L, 0L), padded.attentionMask.toList())

            // fuse_unk collapses adjacent unknown characters ("xyz") into a single UNK=3 after '▁' (10)
            val unkSeq = tok.encodeWithMask("eng_Latn tel_Telu xyz")
            assertEquals(listOf(4L, 21L, 10L, 3L, 2L), unkSeq.inputIds.toList())

            // Truncation respects max_source_positions=8 with trailing EOS=2
            val longSeq = tok.encodeWithMask("eng_Latn tel_Telu hi ok hi ok hi ok hi ok")
            assertEquals(8, longSeq.inputIds.size)
            assertEquals(2L, longSeq.inputIds.last())

            // Decode skips BOS/PAD/EOS and preserves Indic characters before post-processing
            val decoded = tok.decode(longArrayOf(2L, 4L, 5L, 6L, 2L, 1L))
            assertEquals("नमस्ते !", decoded)
            assertEquals("నమస్తే!", IndicTrans2TextProcessor.postprocess(decoded))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun textProcessor_preprocessAndPostprocess_handlesMosesPunctNumbersQuotesEntitiesAndTeluguConjuncts() {
        // Moses punctuation, contractions, digit commas, colons, quotes
        val p1 = IndicTrans2TextProcessor.preprocess("\"Wait!\" Don't buy 1,250 items.")
        assertEquals("eng_Latn tel_Telu \" Wait ! \" Don 't buy 1,250 items .", p1.formattedText)

        // Email placeholder wrapped and restored across Indic failure case
        val p2 = IndicTrans2TextProcessor.preprocess("Send it to team@novadub.app please.")
        assertTrue(p2.formattedText.contains("<ID1>"))
        assertEquals("team@novadub.app", p2.placeholderMap["<ID1>"])
        val restored = IndicTrans2TextProcessor.postprocess("कृपया इसे आईडी1 पर भेजें .", p2.placeholderMap)
        assertTrue(restored.contains("team@novadub.app"))
        assertTrue(restored.endsWith("."))

        // Telugu Unicode digits normalized to ASCII
        val p3 = IndicTrans2TextProcessor.preprocess("అతను ౨౫ పుస్తకాలు కొన్నాడు")
        assertTrue(p3.formattedText.contains("25"))

        // Indic detokenize handles numbers, dates, alternating quotes, and Telugu virama conjuncts
        val detok = IndicTrans2TextProcessor.postprocess(
            "\" आगंडि ! \" नमस्ते , 6 : 30 घंटे को ।"
        )
        assertTrue(detok.contains("\"ఆగండి!\"") || detok.contains("ఆగండి!"))
        assertTrue(detok.contains("6:30"))
        assertTrue(detok.contains("నమస్తే"))
        assertTrue(detok.contains("\u0C4D")) // Telugu virama/conjunct intact

        // Long paragraph chunking keeps every sentence within maxChars
        val para = "Sentence one is fairly short. Sentence two adds more dramatic context for dubbing. Sentence three concludes the scene clearly!"
        val chunks = IndicTrans2TextProcessor.splitIntoChunks(para, maxChars = 60)
        assertTrue(chunks.size >= 2)
        assertTrue(chunks.all { it.length <= 60 })
        assertEquals(para, chunks.joinToString(" "))
    }

    private class FakeTranslationEngine(
        private val handler: suspend (String) -> StudioResult<String>
    ) : TranslationEngine {
        override val engineName: String = "FakeTestEngine"
        override val languagePair: TranslationLanguagePair = TranslationLanguagePair.ENGLISH_TO_TELUGU
        override val isInitialized: Boolean = true
        override val isTokenizerReady: Boolean = true
        override fun isModelAvailable(): Boolean = true
        override suspend fun initialize(modelDirPath: String): StudioResult<Unit> = StudioResult.Success(Unit)
        override suspend fun translateText(englishText: String, maxNewTokens: Int): StudioResult<String> =
            handler(englishText)
        override fun requestCancel() {}
        override fun release() {}
    }
}
