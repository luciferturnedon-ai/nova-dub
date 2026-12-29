package com.novadub.core.whisper

import com.novadub.core.ai.stt.SpeechRecognitionRequest
import com.novadub.core.ai.stt.SpeechRecognizer
import com.novadub.core.media.audio.WavChunkReader
import com.novadub.core.model.ModuleAvailability
import com.novadub.core.model.RegionalEnglishProfiles
import com.novadub.core.model.StudioErrorCode
import com.novadub.core.model.StudioResult
import com.novadub.core.model.TranscriptSegment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Real offline speech recognition engine backed by ggml-org/whisper.cpp v1.9.6 via JNI.
 *
 * - Processes long movies in bounded 60-second overlapping chunks (low constant RAM).
 * - Preserves chronological order and exact timestamps relative to original video.
 * - Supports live progress reporting and immediate native abort on cancellation.
 * - Always releases native whisper_context memory in a finally block.
 */
class WhisperTranscriptionService(
    private val modelManager: WhisperModelManager,
    private val nativeEngine: WhisperNativeEngine = WhisperNativeEngine()
) : SpeechRecognizer {

    override val engineName: String = "whisper.cpp v1.9.6 (Offline NDK / JNI)"
    override val availability: ModuleAvailability
        get() = if (nativeEngine.isAvailable) ModuleAvailability.ACTIVE_PHASE_1 else ModuleAvailability.PLANNED_PHASE_2

    private val cancelRequested = AtomicBoolean(false)

    fun cancelActiveJob() {
        cancelRequested.set(true)
        nativeEngine.requestAbort()
    }

    override suspend fun transcribe(request: SpeechRecognitionRequest): StudioResult<List<TranscriptSegment>> {
        val profile = RegionalEnglishProfiles.forLanguage(request.sourceLanguage)
        return transcribeWav(
            projectId = request.projectId,
            wavFile = File(request.audioWavPath),
            modelId = request.modelId,
            languageCode = profile.effectiveWhisperLanguage(request.modelId),
            initialPrompt = profile.effectiveInitialPrompt(),
            onProgress = { _, _, _, _ -> }
        )
    }

    suspend fun transcribeWav(
        projectId: String,
        wavFile: File,
        modelId: String = modelManager.getSelectedModelId(),
        languageCode: String = "en",
        initialPrompt: String? = null,
        chunkDurationMs: Long = DEFAULT_CHUNK_DURATION_MS,
        overlapMs: Long = DEFAULT_OVERLAP_MS,
        onProgress: (fraction: Float, message: String, currentChunk: Int, totalChunks: Int) -> Unit
    ): StudioResult<List<TranscriptSegment>> = withContext(Dispatchers.Default) {
        cancelRequested.set(false)

        if (!nativeEngine.isAvailable) {
            return@withContext StudioResult.Error(
                message = "Native whisper.cpp library failed to load (${nativeEngine.loadError ?: "unknown"}).",
                code = StudioErrorCode.UNKNOWN
            )
        }

        if (!wavFile.exists() || wavFile.length() < 44L) {
            return@withContext StudioResult.Error(
                message = "Extracted PCM WAV audio file was not found. Run Extract Audio first.",
                code = StudioErrorCode.FILE_UNAVAILABLE
            )
        }

        val modelFile = modelManager.getVerifiedModelFile(modelId)
            ?: return@withContext StudioResult.Error(
                message = "Whisper model '$modelId' is not downloaded yet. Download it from Model Manager first.",
                code = StudioErrorCode.NOT_FOUND
            )

        // English-only `.en` GGML models do not support multilingual "auto" detection.
        val effectiveLanguage = if (modelId.trim().lowercase().endsWith(".en") && languageCode == "auto") {
            "en"
        } else {
            languageCode.ifBlank { "en" }
        }
        val cleanPrompt = initialPrompt?.trim()?.takeIf { it.isNotEmpty() }

        val numThreads = optimalThreadCount()
        val chunkResults = mutableListOf<Pair<Long, List<NativeWhisperSegment>>>()

        try {
            onProgress(0.02f, "Loading Whisper model ($modelId)…", 0, 1)
            val loaded = nativeEngine.loadModel(modelFile.absolutePath)
            if (!loaded) {
                return@withContext StudioResult.Error(
                    message = "Failed to initialize whisper.cpp context with ${modelFile.name}. Verify the model checksum in Model Manager.",
                    code = StudioErrorCode.DATABASE_ERROR
                )
            }

            val reader = WavChunkReader(wavFile)
            val metadata = reader.readMetadata()
            if (metadata.sampleRateHz != 16_000 || metadata.channels != 1) {
                return@withContext StudioResult.Error(
                    message = "WAV audio must be 16 kHz mono 16-bit PCM (got ${metadata.sampleRateHz} Hz, ${metadata.channels} ch). Re-run Extract Audio.",
                    code = StudioErrorCode.UNSUPPORTED_MEDIA
                )
            }

            reader.forEachChunk(chunkDurationMs = chunkDurationMs, overlapMs = overlapMs) { chunk ->
                if (cancelRequested.get()) {
                    throw CancellationException("Transcription cancelled by user.")
                }

                val chunkBaseFraction = chunk.index.toFloat() / chunk.totalChunks.coerceAtLeast(1).toFloat()
                val chunkSpan = 1f / chunk.totalChunks.coerceAtLeast(1).toFloat()

                onProgress(
                    chunkBaseFraction.coerceIn(0.03f, 0.99f),
                    "Transcribing chunk ${chunk.index + 1}/${chunk.totalChunks} ($modelId, $effectiveLanguage, $numThreads threads)…",
                    chunk.index + 1,
                    chunk.totalChunks
                )

                val result = nativeEngine.transcribeChunk(
                    samples = chunk.samples,
                    numThreads = numThreads,
                    language = effectiveLanguage,
                    initialPrompt = cleanPrompt,
                    progressListener = { pct ->
                        val overall = (chunkBaseFraction + (pct / 100f) * chunkSpan).coerceIn(0.03f, 0.99f)
                        onProgress(
                            overall,
                            "Transcribing chunk ${chunk.index + 1}/${chunk.totalChunks} · $pct%",
                            chunk.index + 1,
                            chunk.totalChunks
                        )
                    }
                )

                when (result) {
                    is ChunkInferenceResult.Success -> {
                        chunkResults.add(chunk.startMs to result.segments)
                    }
                    is ChunkInferenceResult.Cancelled -> {
                        throw CancellationException("Transcription cancelled by user.")
                    }
                    is ChunkInferenceResult.Error -> {
                        throw IllegalStateException(result.message)
                    }
                }
            }

            currentCoroutineContext().ensureActive()
            val merged = SegmentChunkMerger.merge(projectId, chunkResults)
            onProgress(1f, "Transcription complete: ${merged.size} English segment(s) recognized.", chunkResults.size, chunkResults.size)
            StudioResult.Success(merged)
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            StudioResult.Error(
                message = ex.message ?: "Offline Whisper transcription failed.",
                code = StudioErrorCode.UNKNOWN,
                cause = ex
            )
        } finally {
            // Always release native C++ whisper_context memory to prevent tablet OOM.
            nativeEngine.release()
        }
    }

    private fun optimalThreadCount(): Int {
        val cores = Runtime.getRuntime().availableProcessors()
        return (cores - 1).coerceIn(2, 6)
    }

    companion object {
        const val DEFAULT_CHUNK_DURATION_MS = 60_000L
        const val DEFAULT_OVERLAP_MS = 2_000L
    }
}
