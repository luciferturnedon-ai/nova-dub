package com.novadub.core.accent

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import com.novadub.core.ai.accent.EnglishAccentDetector
import com.novadub.core.ai.accent.EnglishLanguageVerifier
import com.novadub.core.model.AccentConfidenceTier
import com.novadub.core.model.AccentDetectionConfig
import com.novadub.core.model.AccentDetectionResult
import com.novadub.core.model.AccentDetectionStatus
import com.novadub.core.model.AccentModelSpec
import com.novadub.core.model.AccentSegmentPrediction
import com.novadub.core.model.AudioQualityAssessment
import com.novadub.core.model.EnglishVerificationResult
import com.novadub.core.model.ModuleAvailability
import com.novadub.core.model.SourceLanguage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight pre-gate verifying audio is English before accent detection runs.
 *
 * Uses existing Whisper transcript text (when already available) or the explicit
 * English-only project configuration, without claiming to run a separate multilingual
 * spoken-language-ID neural model when none is installed.
 */
class DefaultEnglishLanguageVerifier : EnglishLanguageVerifier {

    private val commonEnglishStopwords = setOf(
        "the", "and", "to", "of", "in", "is", "it", "you", "that", "for",
        "on", "with", "as", "are", "be", "this", "have", "from", "not", "but",
        "we", "he", "she", "they", "what", "when", "where", "who", "how", "will",
        "my", "your", "our", "all", "can", "was", "were", "do", "did", "go"
    )

    override suspend fun verifyEnglish(
        wavPath: String,
        existingTranscriptText: String?,
        selectedLanguageHint: String
    ): EnglishVerificationResult {
        val cleanText = existingTranscriptText?.trim().orEmpty()
        if (cleanText.isNotEmpty()) {
            val latinCount = cleanText.count { it in 'a'..'z' || it in 'A'..'Z' }
            val alphaCount = cleanText.count { it.isLetter() }
            if (alphaCount > 0) {
                val latinRatio = latinCount.toFloat() / alphaCount.toFloat()
                val words = cleanText.lowercase().split(Regex("""[^a-z']+""")).filter { it.isNotEmpty() }
                val stopHits = words.count { it in commonEnglishStopwords }
                val looksEnglish = latinRatio >= 0.85f && (words.size < 4 || stopHits >= 1)
                return EnglishVerificationResult(
                    isEnglish = looksEnglish,
                    detectedLanguageCode = if (looksEnglish) "en" else "unknown",
                    confidence = if (looksEnglish) latinRatio.coerceIn(0f, 1f) else (1f - latinRatio).coerceIn(0f, 1f),
                    method = "transcript_lexical_check",
                    reason = if (looksEnglish) {
                        "Verified English dialogue from transcript text (${(latinRatio * 100).toInt()}% Latin script)."
                    } else {
                        "Transcript text does not appear to be English (${(latinRatio * 100).toInt()}% Latin script)."
                    }
                )
            }
        }

        // No transcript yet: accept explicit English/auto hint so pre-transcription accent detection can run.
        val normalizedHint = selectedLanguageHint.trim().lowercase()
        val isEnglishHint = normalizedHint == "en" || normalizedHint.startsWith("en-") || normalizedHint == "auto"
        return EnglishVerificationResult(
            isEnglish = isEnglishHint,
            detectedLanguageCode = if (isEnglishHint) "en" else normalizedHint.ifEmpty { "unknown" },
            confidence = null,
            method = "project_language_gate",
            reason = if (isEnglishHint) {
                "Proceeding under project English configuration (dedicated spoken-LID model not installed)."
            } else {
                "Project source language '$selectedLanguageHint' is not English."
            }
        )
    }
}

/**
 * Offline ONNX Runtime Android implementation of [EnglishAccentDetector] (Phase 3D).
 *
 * Supports two verified open-source model families when imported locally as `.onnx`:
 * 1. SpeechBrain CommonAccent ECAPA-TDNN (`[1, T, 80]` or `[1, 80, T]` log-mel Fbank, 16 labels).
 * 2. HuggingFace Wav2Vec2 sequence classifier (`[1, N]` normalized 16 kHz PCM, 5 labels).
 *
 * When NO `.onnx` model is installed yet, this engine STILL runs real PCM acoustic
 * quality / VAD / SNR / music analysis via [AudioFeatureAnalyzer] and honestly returns
 * [AccentDetectionStatus.MODEL_NOT_INSTALLED] with `recommendedSourceLanguage = ENGLISH_AUTO`.
 * It NEVER fabricates accent predictions.
 */
class OnnxEnglishAccentDetector(
    private val modelManager: AccentModelManager
) : EnglishAccentDetector {

    override val engineName: String = "Offline ONNX English Accent Detector (Phase 3D)"
    override val availability: ModuleAvailability
        get() = if (isModelInstalled()) ModuleAvailability.ACTIVE_PHASE_1 else ModuleAvailability.PLANNED_PHASE_2

    private val sessionLock = Any()
    private val cancelRequested = AtomicBoolean(false)

    private var ortEnv: OrtEnvironment? = null
    private var activeSession: OrtSession? = null
    private var loadedModelPath: String? = null
    private var loadedSpec: AccentModelSpec? = null

    override fun isModelInstalled(): Boolean = modelManager.getAnyInstalledModel() != null

    override fun installedModelId(): String? = modelManager.getAnyInstalledModel()?.first?.id

    override fun cancel() {
        cancelRequested.set(true)
    }

    override fun release() {
        synchronized(sessionLock) {
            runCatching { activeSession?.close() }
            activeSession = null
            loadedModelPath = null
            loadedSpec = null
        }
    }

    override suspend fun detectAccent(
        wavPath: String,
        config: AccentDetectionConfig,
        englishVerified: Boolean,
        onProgress: (fraction: Float, message: String) -> Unit
    ): AccentDetectionResult = withContext(Dispatchers.Default) {
        cancelRequested.set(false)
        val cfg = config.sanitized()

        if (!englishVerified) {
            return@withContext AccentDecisionEngine.decide(
                segmentPredictions = emptyList(),
                config = cfg,
                englishVerified = false,
                modelId = installedModelId()
            )
        }

        val wavFile = File(wavPath)
        if (!wavFile.exists() || wavFile.length() < 44L) {
            return@withContext AccentDetectionResult(
                status = AccentDetectionStatus.ERROR,
                confidenceTier = AccentConfidenceTier.UNCERTAIN,
                detectedAccent = null,
                recommendedSourceLanguage = SourceLanguage.ENGLISH_AUTO,
                confidence = 0f,
                reason = "Extracted 16 kHz mono WAV file not found. Run Extract Audio first."
            )
        }

        val installed = modelManager.getAnyInstalledModel()
        val activeModelId = installed?.first?.id

        try {
            onProgress(0.05f, "Sampling audio windows for acoustic analysis…")
            val (wavInfo, windows) = AccentWavSampler.sampleWindows(
                wavFile = wavFile,
                maxSegments = cfg.maxAnalyzedSegments,
                segmentDurationMs = cfg.segmentDurationMs
            )
            if (wavInfo.sampleRateHz != AudioFeatureAnalyzer.SAMPLE_RATE_HZ || wavInfo.channels != 1) {
                return@withContext AccentDetectionResult(
                    status = AccentDetectionStatus.ERROR,
                    confidenceTier = AccentConfidenceTier.UNCERTAIN,
                    detectedAccent = null,
                    recommendedSourceLanguage = SourceLanguage.ENGLISH_AUTO,
                    confidence = 0f,
                    modelId = activeModelId,
                    reason = "Accent detection expects 16 kHz mono PCM WAV (got ${wavInfo.sampleRateHz} Hz, ${wavInfo.channels} ch). Re-run Extract Audio."
                )
            }

            if (windows.isEmpty()) {
                return@withContext AccentDetectionResult(
                    status = AccentDetectionStatus.AUDIO_REJECTED,
                    confidenceTier = AccentConfidenceTier.UNCERTAIN,
                    detectedAccent = null,
                    recommendedSourceLanguage = SourceLanguage.ENGLISH_AUTO,
                    confidence = 0f,
                    modelId = activeModelId,
                    reason = "WAV file contains no audio samples."
                )
            }

            // Analyze acoustic speech suitability on every sampled window BEFORE invoking ONNX.
            onProgress(0.20f, "Checking speech activity, SNR, music & noise across ${windows.size} window(s)…")
            val qualities = windows.map { AudioFeatureAnalyzer.analyze(it.samples, cfg) }
            val aggregateQuality = aggregateQuality(wavInfo.durationMs, qualities)

            // Honest fallback when no ONNX accent model is imported locally.
            if (installed == null) {
                onProgress(1f, "Acoustic check done · offline accent ONNX model not installed.")
                return@withContext AccentDetectionResult(
                    status = AccentDetectionStatus.MODEL_NOT_INSTALLED,
                    confidenceTier = AccentConfidenceTier.UNCERTAIN,
                    detectedAccent = null,
                    recommendedSourceLanguage = SourceLanguage.ENGLISH_AUTO,
                    confidence = 0f,
                    audioQuality = aggregateQuality,
                    englishVerified = true,
                    modelId = null,
                    reason = buildString {
                        append("No offline accent ONNX model is imported yet. ")
                        append("Audio checked (${"%.0f".format(aggregateQuality.speechFrameRatio * 100)}% speech frames, ")
                        append("SNR ${"%.1f".format(aggregateQuality.estimatedSnrDb)} dB). ")
                        append("Import an exported CommonAccent ECAPA-TDNN or Wav2Vec2 ONNX model in Model Manager, or select an accent manually.")
                    }
                )
            }

            val (spec, modelFile) = installed
            if (qualities.none { it.isSpeechSuitable }) {
                return@withContext AccentDecisionEngine.decide(
                    segmentPredictions = emptyList(),
                    config = cfg,
                    aggregateQuality = aggregateQuality,
                    englishVerified = true,
                    modelId = spec.id
                )
            }

            onProgress(0.35f, "Loading offline accent model (${spec.id})…")
            val session = ensureSession(spec, modelFile)
            val inputEntry = session.inputInfo.entries.firstOrNull()
                ?: throw IllegalStateException("Accent ONNX model exposes no input tensor.")
            val inputName = inputEntry.key
            val inputShape = (inputEntry.value.info as? TensorInfo)?.shape ?: LongArray(0)
            val labels = if (spec.id == AccentModelManager.WAV2VEC2_MODEL_ID) {
                AccentModelManager.WAV2VEC2_5_LABELS
            } else {
                AccentModelManager.COMMON_ACCENT_16_LABELS
            }

            val predictions = ArrayList<AccentSegmentPrediction>(windows.size)
            for (idx in windows.indices) {
                currentCoroutineContext().ensureActive()
                if (cancelRequested.get()) {
                    throw CancellationException("Accent detection cancelled.")
                }

                val window = windows[idx]
                val quality = qualities[idx]
                val progress = 0.40f + (0.55f * (idx + 1).toFloat() / windows.size.toFloat())
                onProgress(progress, "Classifying accent window ${idx + 1}/${windows.size}…")

                if (!quality.isSpeechSuitable) {
                    predictions.add(
                        AccentSegmentPrediction(
                            segmentIndex = window.index,
                            startMs = window.startMs,
                            endMs = window.endMs,
                            scores = emptyMap(),
                            outOfSetProbability = 0f,
                            audioQuality = quality
                        )
                    )
                    continue
                }

                val logits = runInference(session, inputName, inputShape, spec, window.samples)
                val probs = AccentDecisionEngine.softmax(logits)
                val (catScores, oos) = AccentDecisionEngine.mapLabelProbabilities(labels, probs)
                predictions.add(
                    AccentSegmentPrediction(
                        segmentIndex = window.index,
                        startMs = window.startMs,
                        endMs = window.endMs,
                        scores = catScores,
                        outOfSetProbability = oos,
                        audioQuality = quality
                    )
                )
            }

            val result = AccentDecisionEngine.decide(
                segmentPredictions = predictions,
                config = cfg,
                aggregateQuality = aggregateQuality,
                englishVerified = true,
                modelId = spec.id
            )
            onProgress(1f, "${result.status.label}${result.detectedAccent?.let { ": ${it.displayName} (${result.confidencePercent}%)" }.orEmpty()}")
            result
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            AccentDetectionResult(
                status = AccentDetectionStatus.ERROR,
                confidenceTier = AccentConfidenceTier.UNCERTAIN,
                detectedAccent = null,
                recommendedSourceLanguage = SourceLanguage.ENGLISH_AUTO,
                confidence = 0f,
                modelId = activeModelId,
                reason = ex.message ?: "Offline accent classification failed."
            )
        } finally {
            // Keep session bounded on low-memory tablets by releasing after batch analysis completes.
            release()
        }
    }

    private fun ensureSession(spec: AccentModelSpec, modelFile: File): OrtSession {
        synchronized(sessionLock) {
            val existing = activeSession
            if (existing != null && loadedModelPath == modelFile.absolutePath) {
                return existing
            }
            runCatching { existing?.close() }
            val env = ortEnv ?: OrtEnvironment.getEnvironment().also { ortEnv = it }
            val cores = Runtime.getRuntime().availableProcessors()
            val threads = (cores - 1).coerceIn(1, 4)
            val session = OrtSession.SessionOptions().use { opts ->
                opts.setIntraOpNumThreads(threads)
                opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                env.createSession(modelFile.absolutePath, opts)
            }
            activeSession = session
            loadedModelPath = modelFile.absolutePath
            loadedSpec = spec
            return session
        }
    }

    private fun runInference(
        session: OrtSession,
        inputName: String,
        inputShape: LongArray,
        spec: AccentModelSpec,
        samples: FloatArray
    ): FloatArray {
        val env = ortEnv ?: OrtEnvironment.getEnvironment().also { ortEnv = it }
        val useFbank = inputShape.size == 3 || (inputShape.size != 2 && spec.inputKind == "fbank_80")

        val tensor: OnnxTensor = if (useFbank) {
            val frames = LogMelFbankExtractor.extract(samples, applySentenceMeanNorm = true)
            if (frames.isEmpty()) throw IllegalArgumentException("Audio window too short for 80-mel Fbank extraction.")
            val tLen = frames.size
            val nMels = LogMelFbankExtractor.NUM_MELS
            // Detect [1, 80, T] vs [1, T, 80] from actual ONNX input metadata.
            val channelFirst = inputShape.size == 3 && inputShape[1] == nMels.toLong()
            val flat = FloatArray(tLen * nMels)
            val shape: LongArray
            if (channelFirst) {
                for (m in 0 until nMels) {
                    for (t in 0 until tLen) {
                        flat[m * tLen + t] = frames[t][m]
                    }
                }
                shape = longArrayOf(1L, nMels.toLong(), tLen.toLong())
            } else {
                for (t in 0 until tLen) {
                    System.arraycopy(frames[t], 0, flat, t * nMels, nMels)
                }
                shape = longArrayOf(1L, tLen.toLong(), nMels.toLong())
            }
            OnnxTensor.createTensor(env, FloatBuffer.wrap(flat), shape)
        } else {
            val norm = LogMelFbankExtractor.normalizeWaveformZeroMeanUnitVar(samples)
            OnnxTensor.createTensor(env, FloatBuffer.wrap(norm), longArrayOf(1L, norm.size.toLong()))
        }

        return tensor.use { inputTensor ->
            session.run(mapOf(inputName to inputTensor)).use { results ->
                val outVal = results[0].value
                extractLogits(outVal)
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun extractLogits(rawValue: Any?): FloatArray = when (rawValue) {
        is FloatArray -> rawValue
        is Array<*> -> {
            val first = rawValue.firstOrNull()
            when (first) {
                is FloatArray -> first
                is Array<*> -> (first.firstOrNull() as? FloatArray)
                    ?: throw IllegalStateException("Unexpected nested ONNX output shape.")
                else -> throw IllegalStateException("Unexpected ONNX output tensor type: ${first?.javaClass?.simpleName}")
            }
        }
        else -> throw IllegalStateException("Unsupported ONNX output type: ${rawValue?.javaClass?.simpleName}")
    }

    private fun aggregateQuality(totalDurationMs: Long, list: List<AudioQualityAssessment>): AudioQualityAssessment {
        if (list.isEmpty()) {
            return AudioQualityAssessment(
                totalDurationMs, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
                isLikelySilence = true, isLikelyMusic = false, isLikelyNoise = false,
                isSpeechSuitable = false, rejectionReason = "No audio windows analyzed."
            )
        }
        val suitableCount = list.count { it.isSpeechSuitable }
        val musicCount = list.count { it.isLikelyMusic }
        val noiseCount = list.count { it.isLikelyNoise }
        val silenceCount = list.count { it.isLikelySilence }
        val avgRms = list.map { it.rmsEnergy }.average()
        val maxPeak = list.maxOf { it.peakAmplitude }
        val avgSpeech = list.map { it.speechFrameRatio }.average()
        val avgSnr = list.map { it.estimatedSnrDb }.average()
        val avgZcr = list.map { it.zeroCrossingRate }.average()
        val avgFlat = list.map { it.spectralFlatness }.average()
        val avgFlux = list.map { it.spectralFlux }.average()
        val isSuitable = suitableCount > 0
        val rejectionReason = if (!isSuitable) {
            list.firstNotNullOfOrNull { it.rejectionReason }
        } else {
            null
        }
        return AudioQualityAssessment(
            durationMs = totalDurationMs,
            rmsEnergy = avgRms,
            peakAmplitude = maxPeak,
            speechFrameRatio = avgSpeech,
            estimatedSnrDb = avgSnr,
            zeroCrossingRate = avgZcr,
            spectralFlatness = avgFlat,
            spectralFlux = avgFlux,
            isLikelySilence = silenceCount == list.size,
            isLikelyMusic = !isSuitable && musicCount >= suitableCount && musicCount >= noiseCount,
            isLikelyNoise = !isSuitable && noiseCount > musicCount,
            isSpeechSuitable = isSuitable,
            rejectionReason = rejectionReason
        )
    }
}
