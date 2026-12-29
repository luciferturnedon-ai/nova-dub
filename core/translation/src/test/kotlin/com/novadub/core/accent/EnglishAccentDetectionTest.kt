package com.novadub.core.accent

import com.novadub.core.model.AccentCategory
import com.novadub.core.model.AccentConfidenceTier
import com.novadub.core.model.AccentDetectionConfig
import com.novadub.core.model.AccentDetectionStatus
import com.novadub.core.model.AccentSegmentPrediction
import com.novadub.core.model.AudioQualityAssessment
import com.novadub.core.model.RegionalEnglishProfiles
import com.novadub.core.model.SourceLanguage
import com.novadub.core.model.TranslationLanguagePair
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Automated JVM tests for Phase 3D Automatic English Accent Detection.
 *
 * Covers decision policy for all 5 accents (US, UK, IN, AU, CA), mixed-accent dialogue,
 * out-of-set rejection, uncertain/low-confidence fallback, real FFT audio-quality gates
 * (silence, broadband noise, steady music), English verification gate, 80-mel Fbank
 * extraction, bounded WAV window sampling, and English→Telugu translation routing.
 *
 * NOTE: Policy tests use synthetic probability distributions and synthetic PCM signals.
 * They do NOT claim real-world multi-speaker neural accuracy benchmarks.
 */
class EnglishAccentDetectionTest {

    private fun suitableQuality(durationMs: Long = 4_000L, speechRatio: Double = 0.72, snrDb: Double = 18.0) =
        AudioQualityAssessment(
            durationMs = durationMs,
            rmsEnergy = 0.08,
            peakAmplitude = 0.45,
            speechFrameRatio = speechRatio,
            estimatedSnrDb = snrDb,
            zeroCrossingRate = 0.09,
            spectralFlatness = 0.14,
            spectralFlux = 2.4,
            isLikelySilence = false,
            isLikelyMusic = false,
            isLikelyNoise = false,
            isSpeechSuitable = true
        )

    private fun segmentFor(
        idx: Int,
        dominant: AccentCategory,
        dominantScore: Float,
        runnerUp: AccentCategory? = null,
        runnerUpScore: Float = 0f,
        outOfSet: Float = 0f,
        quality: AudioQualityAssessment = suitableQuality()
    ): AccentSegmentPrediction {
        val remaining = (1f - dominantScore - runnerUpScore - outOfSet).coerceAtLeast(0f)
        val others = AccentCategory.entries.filter { it != dominant && it != runnerUp }
        val share = if (others.isNotEmpty()) remaining / others.size.toFloat() else 0f
        val map = AccentCategory.entries.associateWith { cat ->
            when (cat) {
                dominant -> dominantScore
                runnerUp -> runnerUpScore
                else -> share
            }
        }
        return AccentSegmentPrediction(
            segmentIndex = idx,
            startMs = idx * 4_000L,
            endMs = (idx + 1) * 4_000L,
            scores = map,
            outOfSetProbability = outOfSet,
            audioQuality = quality
        )
    }

    @Test
    fun allFiveAccentsAutoSelectAtHighConfidence() {
        val cases = listOf(
            AccentCategory.US to SourceLanguage.ENGLISH_US,
            AccentCategory.GB to SourceLanguage.ENGLISH_GB,
            AccentCategory.IN to SourceLanguage.ENGLISH_IN,
            AccentCategory.AU to SourceLanguage.ENGLISH_AU,
            AccentCategory.CA to SourceLanguage.ENGLISH_CA
        )
        for ((accent, expectedLang) in cases) {
            val segments = (0 until 3).map { segmentFor(it, accent, 0.91f) }
            val result = AccentDecisionEngine.decide(segments, AccentDetectionConfig(), modelId = "test-model")
            assertEquals("Status mismatch for $accent", AccentDetectionStatus.AUTO_SELECTED, result.status)
            assertEquals(AccentConfidenceTier.HIGH, result.confidenceTier)
            assertEquals(accent, result.detectedAccent)
            assertEquals(expectedLang, result.recommendedSourceLanguage)
            assertEquals(91, result.confidencePercent)
        }
    }

    @Test
    fun mediumConfidenceAndNarrowMarginRequestTopTwoConfirmation() {
        // Moderate top score (0.62) -> CONFIRMATION_REQUIRED with top 2 candidates
        val moderate = listOf(
            segmentFor(0, AccentCategory.GB, 0.62f, AccentCategory.AU, 0.25f),
            segmentFor(1, AccentCategory.GB, 0.60f, AccentCategory.AU, 0.27f)
        )
        val r1 = AccentDecisionEngine.decide(moderate)
        assertEquals(AccentDetectionStatus.CONFIRMATION_REQUIRED, r1.status)
        assertEquals(AccentConfidenceTier.MEDIUM, r1.confidenceTier)
        assertEquals(SourceLanguage.ENGLISH_AUTO, r1.recommendedSourceLanguage)
        assertEquals(listOf(AccentCategory.GB, AccentCategory.AU), r1.topTwoCandidates.map { it.first })

        // Narrow US vs CA margin even with high threshold overridden lower
        val narrow = listOf(
            segmentFor(0, AccentCategory.US, 0.51f, AccentCategory.CA, 0.45f),
            segmentFor(1, AccentCategory.US, 0.50f, AccentCategory.CA, 0.46f)
        )
        val customCfg = AccentDetectionConfig(highConfidenceThreshold = 0.50f, mediumConfidenceThreshold = 0.40f, minMarginForAutoSelect = 0.15f)
        val r2 = AccentDecisionEngine.decide(narrow, config = customCfg)
        assertEquals(AccentDetectionStatus.CONFIRMATION_REQUIRED, r2.status)
        assertEquals(SourceLanguage.ENGLISH_AUTO, r2.recommendedSourceLanguage)
    }

    @Test
    fun lowConfidenceFallsBackToGeneralAutoDetectWithoutForcing() {
        val low = listOf(
            segmentFor(0, AccentCategory.AU, 0.30f, AccentCategory.GB, 0.24f),
            segmentFor(1, AccentCategory.AU, 0.28f, AccentCategory.GB, 0.25f)
        )
        val result = AccentDecisionEngine.decide(low)
        assertEquals(AccentDetectionStatus.LOW_CONFIDENCE_FALLBACK, result.status)
        assertEquals(AccentConfidenceTier.LOW, result.confidenceTier)
        assertNull(result.detectedAccent)
        assertEquals(SourceLanguage.ENGLISH_AUTO, result.recommendedSourceLanguage)
    }

    @Test
    fun outOfSetAccentProbabilityRejectsForcedMapping() {
        // Simulates Scottish / Irish / Singaporean English in 16-class CommonAccent model.
        val probs = FloatArray(AccentModelManager.COMMON_ACCENT_16_LABELS.size) { 0.01f }
        probs[5] = 0.72f // 'scotland'
        probs[0] = 0.14f // 'england'
        val (scores, oos) = AccentDecisionEngine.mapLabelProbabilities(
            AccentModelManager.COMMON_ACCENT_16_LABELS,
            probs
        )
        assertTrue("Expected high out-of-set probability, got $oos", oos > 0.70f)

        val seg = AccentSegmentPrediction(0, 0L, 4_000L, scores, oos, suitableQuality())
        val decision = AccentDecisionEngine.decide(listOf(seg))
        assertEquals(AccentDetectionStatus.LOW_CONFIDENCE_FALLBACK, decision.status)
        assertEquals(AccentConfidenceTier.UNCERTAIN, decision.confidenceTier)
        assertNull(decision.detectedAccent)
        assertEquals(SourceLanguage.ENGLISH_AUTO, decision.recommendedSourceLanguage)
    }

    @Test
    fun mixedAccentDialogueIsFlaggedAndNotForcedToSingleAccent() {
        val mixed = listOf(
            segmentFor(0, AccentCategory.US, 0.88f),
            segmentFor(1, AccentCategory.US, 0.85f),
            segmentFor(2, AccentCategory.GB, 0.87f),
            segmentFor(3, AccentCategory.GB, 0.84f)
        )
        val result = AccentDecisionEngine.decide(mixed)
        assertEquals(AccentDetectionStatus.MIXED_ACCENT_DETECTED, result.status)
        assertEquals(AccentConfidenceTier.MIXED_ACCENT, result.confidenceTier)
        assertNull(result.detectedAccent)
        assertEquals(SourceLanguage.ENGLISH_AUTO, result.recommendedSourceLanguage)
        assertEquals(2, result.topTwoCandidates.size)
    }

    @Test
    fun audioQualityGateRejectsSilenceNoiseAndSteadyMusic() {
        val n = AudioFeatureAnalyzer.SAMPLE_RATE_HZ * 3 // 3 seconds

        // 1. Silence
        val silence = FloatArray(n) { 0f }
        val qSilence = AudioFeatureAnalyzer.analyze(silence)
        assertTrue(qSilence.isLikelySilence)
        assertFalse(qSilence.isSpeechSuitable)

        // 2. Broadband white noise (high spectral flatness, low SNR)
        val rng = Random(42L)
        val noise = FloatArray(n) { ((rng.nextFloat() * 2f) - 1f) * 0.25f }
        val qNoise = AudioFeatureAnalyzer.analyze(noise)
        assertTrue("Expected noise rejection, got $qNoise", qNoise.isLikelyNoise)
        assertFalse(qNoise.isSpeechSuitable)

        // 3. Steady low-frequency bass/music drone (outside speech band, low flux)
        val music = FloatArray(n) { i ->
            val t = i.toDouble() / AudioFeatureAnalyzer.SAMPLE_RATE_HZ.toDouble()
            (0.25 * sin(2.0 * PI * 110.0 * t) + 0.15 * sin(2.0 * PI * 165.0 * t)).toFloat()
        }
        val qMusic = AudioFeatureAnalyzer.analyze(music)
        assertTrue("Expected music rejection, got $qMusic", qMusic.isLikelyMusic)
        assertFalse(qMusic.isSpeechSuitable)

        // 4. Modulated speech-band formant signal with pauses should pass quality gate
        val speechLike = FloatArray(n) { i ->
            val t = i.toDouble() / AudioFeatureAnalyzer.SAMPLE_RATE_HZ.toDouble()
            val env = if (((t * 3.0) % 1.0) < 0.6) 1.0 else 0.03
            val f = 0.22 * sin(2.0 * PI * 500.0 * t) + 0.14 * sin(2.0 * PI * 1250.0 * t) +
                0.08 * sin(2.0 * PI * 2400.0 * t) + ((rng.nextFloat() * 2f) - 1f) * 0.02
            (env * f).toFloat()
        }
        val qSpeech = AudioFeatureAnalyzer.analyze(speechLike)
        assertTrue("Expected speech-like audio to pass quality gate, got $qSpeech", qSpeech.isSpeechSuitable)
        assertFalse(qSpeech.isLikelyMusic)
        assertFalse(qSpeech.isLikelyNoise)

        // Decision engine must reject unsuitable audio cleanly.
        val rejected = AccentDecisionEngine.decide(emptyList(), aggregateQuality = qMusic)
        assertEquals(AccentDetectionStatus.AUDIO_REJECTED, rejected.status)
        assertEquals(SourceLanguage.ENGLISH_AUTO, rejected.recommendedSourceLanguage)
    }

    @Test
    fun englishVerificationGatePreventsFalseClassificationOnNonEnglish() = runTest {
        val verifier = DefaultEnglishLanguageVerifier()
        val nonEnglish = verifier.verifyEnglish(
            wavPath = "/nonexistent.wav",
            existingTranscriptText = "హలో మీరు ఎలా ఉన్నారు",
            selectedLanguageHint = "te-IN"
        )
        assertFalse(nonEnglish.isEnglish)

        val decision = AccentDecisionEngine.decide(
            segmentPredictions = listOf(segmentFor(0, AccentCategory.IN, 0.95f)),
            englishVerified = nonEnglish.isEnglish
        )
        assertEquals(AccentDetectionStatus.NON_ENGLISH_OR_UNVERIFIED, decision.status)
        assertEquals(SourceLanguage.ENGLISH_AUTO, decision.recommendedSourceLanguage)
        assertNull(decision.detectedAccent)

        val english = verifier.verifyEnglish(
            wavPath = "/nonexistent.wav",
            existingTranscriptText = "We are going to the theater this evening.",
            selectedLanguageHint = "en-US"
        )
        assertTrue(english.isEnglish)
    }

    @Test
    fun logMelAndWaveformNormalizationProduceFiniteExpectedShapes() {
        val n = AudioFeatureAnalyzer.SAMPLE_RATE_HZ * 2
        val samples = FloatArray(n) { i ->
            val t = i.toDouble() / AudioFeatureAnalyzer.SAMPLE_RATE_HZ.toDouble()
            (0.2 * sin(2.0 * PI * 440.0 * t)).toFloat()
        }

        val fbank = LogMelFbankExtractor.extract(samples, applySentenceMeanNorm = true)
        assertTrue("Expected non-empty Fbank frames", fbank.size > 150)
        assertEquals(80, fbank[0].size)
        for (m in 0 until 80) {
            val mean = fbank.map { it[m].toDouble() }.average()
            assertTrue("Expected near-zero mean for mel bin $m, got $mean", abs(mean) < 1e-3)
        }

        val normWave = LogMelFbankExtractor.normalizeWaveformZeroMeanUnitVar(samples)
        assertEquals(samples.size, normWave.size)
        val wMean = normWave.map { it.toDouble() }.average()
        val wVar = normWave.map { (it.toDouble() - wMean) * (it.toDouble() - wMean) }.average()
        assertTrue("Expected zero-mean waveform, got $wMean", abs(wMean) < 1e-3)
        assertTrue("Expected unit-variance waveform, got std=${sqrt(wVar)}", abs(sqrt(wVar) - 1.0) < 0.05)
    }

    @Test
    fun wavSamplerExtractsBoundedWindowsFromLongAudio() {
        val tempWav = File.createTempFile("novadub_accent_test_", ".wav")
        try {
            // Write 10 seconds of 16 kHz mono 16-bit PCM WAV.
            writeSyntheticPcmWav(tempWav, sampleRate = 16_000, durationSeconds = 10)
            val (info, windows) = AccentWavSampler.sampleWindows(
                wavFile = tempWav,
                maxSegments = 3,
                segmentDurationMs = 2_000L
            )
            assertEquals(16_000, info.sampleRateHz)
            assertEquals(1, info.channels)
            assertEquals(10_000L, info.durationMs)
            assertEquals(3, windows.size)
            assertEquals(0L, windows[0].startMs)
            assertEquals(8_000L, windows[2].startMs)
            assertEquals(32_000, windows[0].samples.size)
        } finally {
            tempWav.delete()
        }
    }

    @Test
    fun configSanitizationAndWav2Vec2LabelMappingAndTranslationRegression() {
        // Invalid inverted thresholds get sanitized safely.
        val bad = AccentDetectionConfig(highConfidenceThreshold = 0.40f, mediumConfidenceThreshold = 0.70f).sanitized()
        assertTrue(bad.highConfidenceThreshold > bad.mediumConfidenceThreshold)

        // Wav2Vec2 5-class mapping covers all 5 exact accents with 0 out-of-set mass.
        val logits = floatArrayOf(0.1f, 0.2f, 4.5f, 0.3f, 0.1f) // index 2 = 'indian'
        val probs = AccentDecisionEngine.softmax(logits)
        val (scores, oos) = AccentDecisionEngine.mapLabelProbabilities(AccentModelManager.WAV2VEC2_5_LABELS, probs)
        assertEquals(0f, oos, 0.0001f)
        assertEquals(AccentCategory.IN, scores.maxByOrNull { it.value }?.key)

        // All 5 accent categories preserve English->Telugu IndicTrans2 translation routing.
        assertEquals("eng_Latn", TranslationLanguagePair.ENGLISH_TO_TELUGU.sourceCode)
        assertEquals("tel_Telu", TranslationLanguagePair.ENGLISH_TO_TELUGU.targetCode)
        for (cat in AccentCategory.entries) {
            val profile = RegionalEnglishProfiles.forLanguage(cat.sourceLanguage)
            assertEquals(cat.bcp47Code, profile.bcp47Code)
            assertTrue(profile.translationRouteNote.contains("eng_Latn"))
            assertTrue(profile.translationRouteNote.contains("tel_Telu"))
        }
    }

    private fun writeSyntheticPcmWav(file: File, sampleRate: Int, durationSeconds: Int) {
        val totalSamples = sampleRate * durationSeconds
        val dataBytes = totalSamples * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + dataBytes)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1) // PCM
            putShort(1) // mono
            putInt(sampleRate)
            putInt(sampleRate * 2)
            putShort(2) // blockAlign
            putShort(16) // bitsPerSample
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataBytes)
        }.array()
        FileOutputStream(file).use { out ->
            out.write(header)
            val buf = ByteBuffer.allocate(2048).order(ByteOrder.LITTLE_ENDIAN)
            var written = 0
            while (written < totalSamples) {
                buf.clear()
                val batch = minOf(1024, totalSamples - written)
                for (i in 0 until batch) {
                    val t = (written + i).toDouble() / sampleRate.toDouble()
                    val s = (sin(2.0 * PI * 300.0 * t) * 10_000.0).toInt().toShort()
                    buf.putShort(s)
                }
                out.write(buf.array(), 0, batch * 2)
                written += batch
            }
        }
    }
}
