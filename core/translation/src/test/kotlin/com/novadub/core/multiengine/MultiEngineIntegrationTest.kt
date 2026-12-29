package com.novadub.core.multiengine

import com.novadub.core.ai.multiengine.MultiEngineAsrAdapter
import com.novadub.core.ai.multiengine.MultiEngineCatalog
import com.novadub.core.ai.multiengine.ProviderTranslationRequest
import com.novadub.core.ai.multiengine.ProviderTranslationResponse
import com.novadub.core.ai.multiengine.TranslationProvider
import com.novadub.core.ai.multiengine.AsrEngineRegistry
import com.novadub.core.ai.stt.SpeechRecognizer
import com.novadub.core.model.AsrEngineId
import com.novadub.core.model.CharacterMemoryEntry
import com.novadub.core.model.EngineCapabilityMetadata
import com.novadub.core.model.GlossaryCategory
import com.novadub.core.model.GlossaryEntry
import com.novadub.core.model.LocalizationStyle
import com.novadub.core.model.ProviderConfig
import com.novadub.core.model.ProviderHealthResult
import com.novadub.core.model.StudioResult
import com.novadub.core.model.TranscriptSegment
import com.novadub.core.model.TranslationProviderId
import com.novadub.core.model.TranslationRoutingMode
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests covering Multi-Engine ASR registry, LID, Recommendation Engine,
 * Contextual Prompt Builder, Comparison Service, Silero VAD segmentation,
 * Sherpa-ONNX disabled safeguard, Phase 4 metadata catalog, and benchmark fixture.
 */
class MultiEngineIntegrationTest {

    @Test
    fun asrRegistryManagesSingleActiveEngineAndKeepsSherpaDisabled() {
        var releasedWhisper = false
        var releasedVosk = false
        val whisper = FakeAsrAdapter(AsrEngineId.WHISPER_CPP, setOf("en", "en-US", "en-IN")) { releasedWhisper = true }
        val vosk = FakeAsrAdapter(AsrEngineId.VOSK, setOf("en", "en-US", "en-IN", "te")) { releasedVosk = true }
        val sherpa = SherpaOnnxContractAdapter()
        val registry = AsrEngineRegistry(listOf(whisper, vosk, sherpa))

        assertTrue(registry.supportsLanguage(AsrEngineId.VOSK, "en-IN"))
        assertTrue(registry.supportsLanguage(AsrEngineId.VOSK, "te-IN"))
        assertFalse(registry.supportsLanguage(AsrEngineId.WHISPER_CPP, "te-IN"))
        assertFalse(registry.supportsLanguage(AsrEngineId.SHERPA_ONNX, "en"))
        assertFalse(sherpa.isModelAvailable("en"))

        registry.releaseInactiveEngines(AsrEngineId.WHISPER_CPP)
        assertFalse(releasedWhisper)
        assertTrue(releasedVosk)
    }

    @Test
    fun lidDetectsMultilingualTimelineWithoutTreatingAccentsAsSeparateLanguages() = runTest {
        val lid = DefaultLanguageIdentificationEngine()

        // Regional English vocabulary stays classified strictly as 'en'
        val enIn = lid.identifyFromText("We need to prepone the meeting at the centre tomorrow.")
        assertEquals("en", enIn.detectedLanguageCode)
        assertFalse(enIn.isMultilingual)

        val te = lid.identifyFromText("మీరు ఈ సాయంత్రం ఖాళీగా ఉన్నారా")
        assertEquals("te", te.detectedLanguageCode)

        val timeline = lid.identifyTimeline(
            listOf(
                TranscriptSegment("1", "p1", 0, 0L, 2_000L, "A", "Hello, we are waiting at the theater.", updatedAtEpochMs = 1L),
                TranscriptSegment("2", "p1", 1, 2_500L, 4_500L, "B", "మేము ఇప్పటికే ఇక్కడ ఉన్నాము", updatedAtEpochMs = 1L)
            )
        )
        assertTrue(timeline.isMultilingual)
        assertEquals(2, timeline.spans.size)
    }

    @Test
    fun recommendationEngineHonorsOfflineDefaultAndNeverSilentlySwitches() {
        val configs = mapOf(
            TranslationProviderId.INDICTRANS2_OFFLINE to ProviderConfig(TranslationProviderId.INDICTRANS2_OFFLINE, enabled = true),
            TranslationProviderId.QWEN to ProviderConfig(
                TranslationProviderId.QWEN, enabled = true, consentGranted = true, hasApiKeyStored = true
            )
        )

        // Default OFFLINE_ONLY stays on IndicTrans2 even when Qwen is configured and online.
        val offline = TranslationRecommendationEngine.recommend(
            "en", "te", TranslationRoutingMode.OFFLINE_ONLY, TranslationProviderId.INDICTRANS2_OFFLINE,
            configs, isOnline = true, indicTrans2Installed = true
        )
        assertEquals(TranslationProviderId.INDICTRANS2_OFFLINE, offline.selectedProvider)

        // AUTOMATIC prefers contextual Qwen when online & configured.
        val autoOnline = TranslationRecommendationEngine.recommend(
            "en", "te", TranslationRoutingMode.AUTOMATIC, TranslationProviderId.INDICTRANS2_OFFLINE,
            configs, isOnline = true, indicTrans2Installed = true
        )
        assertEquals(TranslationProviderId.QWEN, autoOnline.selectedProvider)

        // AUTOMATIC falls back explicitly to IndicTrans2 when offline.
        val autoOffline = TranslationRecommendationEngine.recommend(
            "en", "te", TranslationRoutingMode.AUTOMATIC, TranslationProviderId.INDICTRANS2_OFFLINE,
            configs, isOnline = false, indicTrans2Installed = true
        )
        assertEquals(TranslationProviderId.INDICTRANS2_OFFLINE, autoOffline.selectedProvider)

        // MANUAL never silently switches away from unconfigured DeepSeek.
        val manual = TranslationRecommendationEngine.recommend(
            "en", "te", TranslationRoutingMode.MANUAL, TranslationProviderId.DEEPSEEK,
            configs, isOnline = true, indicTrans2Installed = true
        )
        assertEquals(TranslationProviderId.DEEPSEEK, manual.selectedProvider)
        assertTrue(manual.reason.contains("NOT silently switch"))
    }

    @Test
    fun comparisonServiceUsesOnlyConfiguredProvidersAndContextEngine() = runTest {
        val segs = listOf(
            TranscriptSegment("s1", "p1", 0, 0L, 2_000L, "Arjun", "Please wait outside.", updatedAtEpochMs = 1L),
            TranscriptSegment("s2", "p1", 1, 2_000L, 4_000L, "Maya", "Arjun, don't leave me alone.", updatedAtEpochMs = 1L)
        )
        val glossary = listOf(
            GlossaryEntry("g1", "p1", "Arjun", "అర్జున్", GlossaryCategory.CHARACTER_NAME, updatedAtEpochMs = 1L)
        )
        val memory = listOf(
            CharacterMemoryEntry("c1", "p1", "Maya", "Maya", relationshipNote = "Childhood friend", preferredAddressForm = "నువ్వు", updatedAtEpochMs = 1L)
        )

        var capturedPrompt = ""
        val mockOffline = FakeTranslationProvider(TranslationProviderId.INDICTRANS2_OFFLINE, supportsOffline = true, configured = true) { req ->
            capturedPrompt = ContextualPromptBuilder.buildUserPrompt(req)
            StudioResult.Success(ProviderTranslationResponse(TranslationProviderId.INDICTRANS2_OFFLINE, "అర్జున్, నన్ను ఒంటరిగా వదిలేయకు.", 120L, "it2"))
        }
        val unconfiguredCloud = FakeTranslationProvider(TranslationProviderId.DEEPSEEK, supportsOffline = false, configured = false) {
            StudioResult.Error("Should never be invoked")
        }

        val service = MultiEngineComparisonService(listOf(mockOffline, unconfiguredCloud))
        val results = service.compareSegment(
            targetSegment = segs[1],
            allSegments = segs,
            configs = mapOf(
                TranslationProviderId.INDICTRANS2_OFFLINE to ProviderConfig(TranslationProviderId.INDICTRANS2_OFFLINE),
                TranslationProviderId.DEEPSEEK to ProviderConfig(TranslationProviderId.DEEPSEEK, enabled = false)
            ),
            glossary = glossary,
            characterMemory = memory,
            style = LocalizationStyle.DRAMATIC,
            isOnline = true
        )

        assertEquals(1, results.size)
        assertEquals(TranslationProviderId.INDICTRANS2_OFFLINE, results[0].providerId)
        assertTrue(results[0].succeeded)
        assertTrue(capturedPrompt.contains("Please wait outside."))
        assertTrue(capturedPrompt.contains("Arjun => అర్జున్"))
        assertTrue(results[0].structuralQuality!!.disclaimer.contains("not LLM self-confidence"))
    }

    @Test
    fun sileroVadSegmenterMergesSpeechAndFiltersShortGlitches() {
        // 32 ms frames: silence, short 2-frame glitch (ignored), speech burst, brief pause, second burst
        val probs = mutableListOf<Float>()
        repeat(10) { probs.add(0.05f) }  // silence
        repeat(2) { probs.add(0.85f) }   // 64 ms glitch (< 250 ms)
        repeat(15) { probs.add(0.04f) }  // silence
        repeat(20) { probs.add(0.92f) }  // ~640 ms speech
        repeat(20) { probs.add(0.02f) }  // ~640 ms silence (> 400 ms)
        repeat(15) { probs.add(0.88f) }  // ~480 ms speech
        repeat(10) { probs.add(0.03f) }  // silence

        val segments = SileroVadSegmenter.segment(
            frameProbabilities = probs,
            frameDurationMs = 32L,
            speechThreshold = 0.50f,
            minSpeechMs = 250L,
            minSilenceMs = 400L,
            speechPadMs = 64L
        )
        assertEquals(2, segments.size)
        assertTrue(segments[0].durationMs >= 500L)
        assertTrue(segments[1].durationMs >= 400L)
    }

    @Test
    fun phase4CatalogAndBenchmarkFixtureContainVerifiedMetadataOnly() {
        val catalogIds = MultiEngineCatalog.PHASE_4_FUTURE_CATALOG.map { it.id }.toSet()
        assertTrue("piper-te-padmavathi-medium" in catalogIds)
        assertTrue("piper-te-venkatesh-medium" in catalogIds)
        assertTrue("piper-te-maya-medium" in catalogIds)
        assertTrue("indic-tiny-tts-telugu" in catalogIds)
        assertTrue("demucs-source-separation" in catalogIds)
        assertTrue("ffmpeg-lgpl-profile" in catalogIds)

        val stream = javaClass.classLoader?.getResourceAsStream("benchmarks/en_te_cinematic_benchmark_v1.json")
        assertTrue("Benchmark JSON resource must exist", stream != null)
        val raw = stream!!.bufferedReader().use { it.readText() }
        assertTrue(raw.contains("pending_native_review"))
        assertTrue(raw.contains("idioms"))
        assertTrue(raw.contains("sarcasm"))
        assertTrue(raw.contains("regional_accent"))
    }

    private class FakeAsrAdapter(
        override val engineId: AsrEngineId,
        langs: Set<String>,
        private val onRelease: () -> Unit
    ) : MultiEngineAsrAdapter {
        override val capability = EngineCapabilityMetadata(engineId, langs, true, true, true, 3, "test")
        override val recognizer: SpeechRecognizer? = null
        override fun isModelAvailable(languageCode: String): Boolean = languageCode in capability.supportedLanguageCodes
        override fun releaseResources() = onRelease()
    }

    private class FakeTranslationProvider(
        override val providerId: TranslationProviderId,
        override val supportsOffline: Boolean,
        private val configured: Boolean,
        private val handler: suspend (ProviderTranslationRequest) -> StudioResult<ProviderTranslationResponse>
    ) : TranslationProvider {
        override val supportsLanguagePairs: Boolean = true
        override fun isConfigured(config: ProviderConfig): Boolean = configured
        override suspend fun healthCheck(config: ProviderConfig) = ProviderHealthResult(providerId, configured, 1L, "fake")
        override suspend fun translate(request: ProviderTranslationRequest) = handler(request)
        override fun cancel() {}
        override fun releaseResources() {}
    }
}
