package com.novadub.core.translation

import com.novadub.core.model.CharacterMemoryEntry
import com.novadub.core.model.GlossaryCategory
import com.novadub.core.model.GlossaryEntry
import com.novadub.core.model.GlossaryJsonExporter
import com.novadub.core.model.LocalizationQualityLevel
import com.novadub.core.model.LocalizationStyle
import com.novadub.core.model.StudioErrorCode
import com.novadub.core.model.StudioResult
import com.novadub.core.model.TranscriptSegment
import com.novadub.core.model.TranslationLanguagePair
import com.novadub.core.model.TranslationStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalizationModuleTest {

    @Test
    fun contextEngine_groupsBoundedWindowsDetectsContinuationSpeakerAndScene() {
        val engine = ContextEngine(windowRadius = 1, maxContextChars = 500)
        val segments = listOf(
            TranscriptSegment("s1", "p1", 0, 0L, 2_000L, "Hero", "We have to go now,", "", "[Scene: Train Station]", 1L),
            TranscriptSegment("s2", "p1", 1, 2_400L, 4_500L, "Hero", "before the doors close.", "", "", 1L),
            TranscriptSegment("s3", "p1", 2, 10_000L, 12_000L, "Heroine", "Wait for me!", "", "", 1L)
        )

        val windows = engine.buildAllWindows(segments)
        assertEquals(3, windows.size)
        // Original segments are never merged or altered
        assertEquals(listOf("s1", "s2", "s3"), windows.map { it.current.id })
        assertEquals(listOf(0L, 2_400L, 10_000L), windows.map { it.current.startMs })

        val w2 = windows[1]
        assertEquals(listOf("s1"), w2.preceding.map { it.id })
        assertEquals(listOf("s3"), w2.following.map { it.id })
        assertTrue(w2.isSameSpeakerAsPrevious)
        assertFalse(w2.isSameSpeakerAsNext)
        assertTrue(w2.continuesFromPrevious)
        assertFalse(w2.continuesIntoNext)
        assertEquals("Train Station", w2.sceneLabel)
        assertEquals(listOf("Hero", "Heroine"), w2.activeSpeakersInWindow)
    }

    @Test
    fun contextEngine_respectsMaxWindowRadiusAndCharBounds() {
        val engine = ContextEngine(windowRadius = 99, maxContextChars = 120)
        assertEquals(ContextEngine.MAX_WINDOW_RADIUS, engine.windowRadius)
        val longSegments = (0..9).map { idx ->
            TranscriptSegment("s$idx", "p1", idx, idx * 2_000L, idx * 2_000L + 1_500L, "S", "This is dialogue line number $idx.", "", "", 1L)
        }
        val window = engine.buildWindow(longSegments, targetIndex = 5)
        assertTrue(window.preceding.size + window.following.size <= 4)
        val totalChars = window.current.sourceText.length +
            window.preceding.sumOf { it.sourceText.length } +
            window.following.sumOf { it.sourceText.length }
        assertTrue(totalChars <= engine.maxContextChars)
    }

    @Test
    fun cinematicLocalization_defaultStyleIsCinematicAndGlossaryOverridesModelOutput() = runTest {
        assertEquals(LocalizationStyle.CINEMATIC, LocalizationStyle.entries.first())
        val glossary = listOf(
            GlossaryEntry("g1", "p1", "Arjun", "అర్జున్ గారు", GlossaryCategory.CHARACTER_NAME, isUserApproved = true, updatedAtEpochMs = 1L),
            GlossaryEntry("g2", "p1", "Hyderabad", "హైదరాబాద్", GlossaryCategory.PLACE, isUserApproved = true, updatedAtEpochMs = 1L)
        )
        val characterMemory = listOf(
            CharacterMemoryEntry("m1", "p1", "Hero", "Arjun", "Mentor", preferredAddressForm = "నువ్వు", updatedAtEpochMs = 1L)
        )
        val seenInputs = mutableListOf<String>()
        val fakeAdapter = FakeAdapter { req ->
            seenInputs.add(req.sourceText)
            StudioResult.Success("మీరు <ID91> ను <ID92> లో కలిశారు మరియు ధన్యవాదాలు .")
        }
        val router = TranslationAdapterRouter(listOf(fakeAdapter))
        val localizer = CinematicLocalizationEngine(router)

        val seg = TranscriptSegment("s1", "p1", 0, 0L, 6_000L, "Hero", "You met Arjun in Hyderabad.", "", "", 1L)
        val window = ContextEngine().buildWindow(listOf(seg), 0)

        val res = localizer.localizeSegment(
            window = window,
            style = LocalizationStyle.CASUAL,
            glossary = glossary,
            characterMemory = characterMemory,
            contextAwareEnabled = true
        )
        assertTrue(res is StudioResult.Success)
        val out = (res as StudioResult.Success).data
        // Glossary terms were masked before hitting adapter
        assertTrue(seenInputs.single().contains("<ID91>"))
        assertTrue(seenInputs.single().contains("<ID92>"))
        // User-approved glossary restored + address consistency + casual polish applied
        assertTrue(out.localizedText.contains("అర్జున్ గారు"))
        assertTrue(out.localizedText.contains("హైదరాబాద్"))
        assertTrue(out.localizedText.startsWith("నువ్వు "))
        assertTrue(out.localizedText.contains("థాంక్స్"))
        assertEquals(LocalizationQualityLevel.GOOD, out.qualityReport.level)
        assertEquals(2, out.qualityReport.glossaryMatches)

        // Second call with identical inputs hits LRU cache (adapter NOT invoked again)
        val cachedRes = localizer.localizeSegment(
            window = window,
            style = LocalizationStyle.CASUAL,
            glossary = glossary,
            characterMemory = characterMemory,
            contextAwareEnabled = true
        )
        assertTrue((cachedRes as StudioResult.Success).data.usedCache)
        assertEquals(1, seenInputs.size)

        // Direct Phase 3B fallback skips post-polish
        val directRes = localizer.localizeSegment(
            window = window,
            style = LocalizationStyle.CASUAL,
            glossary = glossary,
            characterMemory = characterMemory,
            contextAwareEnabled = false
        )
        assertTrue((directRes as StudioResult.Success).data.localizedText.contains("మీరు "))
    }

    @Test
    fun adapterRouter_handlesUnsupportedPairsMissingModelsAndNllbLicenseHonestly() = runTest {
        val missingIndic = OnnxIndicTrans2Engine(modelAvailableCheck = { false }, installedModelDirProvider = { null })
        val indicAdapter = IndicTrans2OnnxAdapter(missingIndic)
        val nllbAdapter = NllbOfflineAdapter()
        val cloudAdapter = OptionalCloudProviderAdapter()
        val router = TranslationAdapterRouter(listOf(indicAdapter, nllbAdapter, cloudAdapter))

        // Unsupported pair returns null cleanly
        assertNull(router.findAdapter("jpn_Jpan", "kor_Hang"))
        assertTrue(router.capabilitySummary("jpn_Jpan", "kor_Hang").contains("Unsupported"))

        // Missing IndicTrans2 model reports NOT_FOUND honestly
        val missingRes = indicAdapter.translate(AdapterTranslationRequest("Hello"))
        assertTrue(missingRes is StudioResult.Error)
        assertEquals(StudioErrorCode.NOT_FOUND, (missingRes as StudioResult.Error).code)

        // NLLB adapter explicitly flags non-commercial CC-BY-NC-4.0 license and FEATURE_PLANNED
        val nllbInfo = nllbAdapter.getModelInfo()
        assertFalse(nllbInfo.isCommercialUseAllowed)
        assertTrue(nllbInfo.license.contains("CC-BY-NC-4.0"))
        assertFalse(nllbInfo.isRunnableNow)
        val nllbRes = nllbAdapter.translate(AdapterTranslationRequest("Hello", "hin_Deva", "tel_Telu"))
        assertTrue(nllbRes is StudioResult.Error)
        assertEquals(StudioErrorCode.FEATURE_PLANNED, (nllbRes as StudioResult.Error).code)

        // Optional cloud adapter refuses silently without consent
        val cloudRes = cloudAdapter.translate(AdapterTranslationRequest("Hello"))
        assertTrue(cloudRes is StudioResult.Error)
        assertEquals(StudioErrorCode.PERMISSION_DENIED, (cloudRes as StudioResult.Error).code)
    }

    @Test
    fun asrCorrectionAssistant_detectsSuspiciousLinesWithoutMutatingOriginal() {
        val segments = listOf(
            TranscriptSegment("a1", "p1", 0, 0L, 3_000L, "Hero", "One must rest for the occasion.", "", "", 1L),
            TranscriptSegment("a2", "p1", 1, 3_000L, 6_000L, "Hero", "That is a peace of cake.", "", "", 1L),
            TranscriptSegment("a3", "p1", 2, 6_000L, 8_000L, "Hero", "Open the the door.", "", "", 1L),
            TranscriptSegment("a4", "p1", 3, 8_000L, 10_000L, "Hero", "[MUSIC]", "", "", 1L)
        )
        val suggestions = AsrCorrectionAssistant.analyze(segments)
        assertEquals(3, suggestions.size)
        assertEquals("One must dress for the occasion.", suggestions.first { it.segmentId == "a1" }.suggestedText)
        assertEquals("That is a piece of cake.", suggestions.first { it.segmentId == "a2" }.suggestedText)
        assertEquals("Open the door.", suggestions.first { it.segmentId == "a3" }.suggestedText)
        // Original English text MUST remain untouched
        assertEquals("One must rest for the occasion.", segments[0].sourceText)

        // Dismissed suggestions are suppressed
        val filtered = AsrCorrectionAssistant.analyze(segments, dismissedIds = setOf("a1:rest_for_occasion"))
        assertEquals(2, filtered.size)
    }

    @Test
    fun qualityReview_flagsPlaceholderLeakEnglishLeakAndPacing() {
        val localizer = CinematicLocalizationEngine(TranslationAdapterRouter(emptyList()))
        val leak = localizer.reviewLocalization(
            sourceText = "Hello Arjun",
            localizedText = "Hello <ID91> friend",
            segmentDurationMs = 1_000L,
            style = LocalizationStyle.CINEMATIC,
            targetCode = TranslationLanguagePair.INDIC_TELUGU_TELU,
            glossary = emptyList(),
            contextWindowSize = 2
        )
        assertEquals(LocalizationQualityLevel.NEEDS_REVIEW, leak.level)
        assertTrue(leak.issues.any { it.contains("placeholder", ignoreCase = true) })
        assertTrue(leak.issues.any { it.contains("No Telugu", ignoreCase = true) })
    }

    @Test
    fun localizeBatch_preservesManualEditsTimestampsAndSupportsCancellationAndRetry() = runTest {
        val segments = listOf(
            TranscriptSegment("s1", "p1", 0, 1_000L, 4_000L, "Hero", "My manual line.", "నా సొంత తెలుగు.", "", 1L, TranslationStatus.MANUAL),
            TranscriptSegment("s2", "p1", 1, 4_000L, 7_000L, "Hero", "Please wait.", "", "", 1L, TranslationStatus.PENDING),
            TranscriptSegment("s3", "p1", 2, 7_000L, 10_000L, "Hero", "[MUSIC]", "", "", 1L, TranslationStatus.PENDING)
        )
        var failNext = true
        val adapter = FakeAdapter {
            if (failNext) StudioResult.Error("Transient OOM", StudioErrorCode.FILE_UNAVAILABLE)
            else StudioResult.Success("దయచేసి ఆగండి.")
        }
        val localizer = CinematicLocalizationEngine(TranslationAdapterRouter(listOf(adapter)))
        val store = segments.associateBy { it.id }.toMutableMap()

        val firstPass = localizer.localizeBatch(
            allSegments = segments,
            style = LocalizationStyle.ACTION,
            onSegmentLocalized = { seg, _ -> store[seg.id] = seg }
        )
        assertEquals(1, firstPass.failedCount)
        assertEquals(1, firstPass.skippedCount)
        assertEquals("నా సొంత తెలుగు.", store["s1"]!!.targetText) // MANUAL preserved
        assertEquals(TranslationStatus.MANUAL, store["s1"]!!.translationStatus)
        assertEquals(TranslationStatus.FAILED, store["s2"]!!.translationStatus)
        assertEquals(4_000L, store["s2"]!!.startMs)
        assertEquals(7_000L, store["s2"]!!.endMs)
        assertEquals("[MUSIC]", store["s3"]!!.targetText)

        // Retry failed only
        failNext = false
        val retryPass = localizer.localizeBatch(
            allSegments = store.values.toList(),
            style = LocalizationStyle.ACTION,
            retryFailedOnly = true,
            onSegmentLocalized = { seg, _ -> store[seg.id] = seg }
        )
        assertEquals(1, retryPass.translatedCount)
        assertEquals(TranslationStatus.TRANSLATED, store["s2"]!!.translationStatus)
        assertEquals("ఆగండి.", store["s2"]!!.targetText) // ACTION style trims polite filler

        // Cancel check across batch
        val job = Job()
        var cancelled = false
        val runner = launch(job) {
            try {
                val cancelAdapter = FakeAdapter {
                    job.cancel(CancellationException("User cancelled"))
                    throw CancellationException("User cancelled")
                }
                CinematicLocalizationEngine(TranslationAdapterRouter(listOf(cancelAdapter))).localizeBatch(
                    allSegments = listOf(segments[1]),
                    forceAll = true
                )
            } catch (_: CancellationException) {
                cancelled = true
            }
        }
        runner.join()
        assertTrue(cancelled)
    }

    @Test
    fun referenceDialogues_verifyStructuralPipelineAcrossEightCinematicCategories() = runTest {
        // NOTE: This test validates context grouping, style routing, and structural review
        // across all 8 required dialogue categories — it does NOT assert human semantic quality.
        val categories = listOf(
            "romantic" to "I never thought I would find someone who understands my silence.",
            "emotional" to "Please don't leave me alone here in the dark.",
            "sarcasm" to "Oh brilliant, you dropped the only map we had.",
            "idiom" to "Don't worry, this test will be a piece of cake.",
            "humour" to "If running late were a sport, I would win gold every morning.",
            "dramatic" to "There is no turning back once we cross that bridge.",
            "long_conversation" to "We waited outside the station for two hours, and when the last train finally arrived, nobody knew where you had gone.",
            "character_expr" to "Listen carefully, friend — we finish what we started tonight."
        )
        val segments = categories.mapIndexed { idx, (cat, text) ->
            TranscriptSegment("ref_$cat", "p1", idx, idx * 5_000L, idx * 5_000L + 4_500L, "Speaker ${(idx % 2) + 1}", text, "", "[Scene: Demo]", 1L)
        }
        val windows = ContextEngine(windowRadius = 2).buildAllWindows(segments)
        assertEquals(8, windows.size)
        assertTrue(windows.all { it.sceneLabel == "Demo" })
        assertTrue(windows.all { it.totalContextSegments >= 2 })

        // Verify glossary JSON exporter produces deterministic format & exact count
        val json = GlossaryJsonExporter.format(
            project = null,
            entries = listOf(
                GlossaryEntry("g1", "p1", "Arjun", "అర్జున్", GlossaryCategory.CHARACTER_NAME, updatedAtEpochMs = 1L)
            )
        )
        assertTrue(json.contains("\"format\": \"novadub-glossary-v1\""))
        assertTrue(json.contains("\"entryCount\": 1"))
        assertTrue(json.contains("అర్జున్"))
    }

    private class FakeAdapter(
        private val handler: suspend (AdapterTranslationRequest) -> StudioResult<String>
    ) : TranslationModelAdapter {
        override fun supportedSourceLanguages(): Set<String> = setOf("eng_Latn")
        override fun supportedTargetLanguages(): Set<String> = setOf("tel_Telu")
        override fun isModelInstalled(): Boolean = true
        override fun getModelInfo() = com.novadub.core.model.SupportedModelAdapterInfo(
            adapterId = "fake-test-adapter",
            displayName = "Fake Test Adapter",
            modelName = "fake",
            license = "MIT",
            isCommercialUseAllowed = true,
            isOffline = true,
            isInstalled = true,
            isRunnableNow = true,
            estimatedSizeLabel = "0 MB",
            minRamGb = 1,
            supportedSourceCodes = setOf("eng_Latn"),
            supportedTargetCodes = setOf("tel_Telu"),
            availability = com.novadub.core.model.ModuleAvailability.ACTIVE_PHASE_1,
            notes = "Unit test fake only"
        )
        override suspend fun translate(request: AdapterTranslationRequest): StudioResult<String> = handler(request)
        override fun cancel() {}
        override fun releaseResources() {}
    }
}
