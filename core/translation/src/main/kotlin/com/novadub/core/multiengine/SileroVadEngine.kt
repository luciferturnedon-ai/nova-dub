package com.novadub.core.multiengine

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.net.Uri
import com.novadub.core.accent.AccentWavSampler
import com.novadub.core.ai.multiengine.VoiceActivityDetector
import com.novadub.core.model.ModuleAvailability
import com.novadub.core.model.StudioErrorCode
import com.novadub.core.model.StudioResult
import com.novadub.core.model.VadSpeechSegment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure-Kotlin hysteresis segmenter turning frame-level Silero VAD speech probabilities
 * into merged timestamped [VadSpeechSegment] intervals.
 */
object SileroVadSegmenter {
    fun segment(
        frameProbabilities: List<Float>,
        frameDurationMs: Long = 32L,
        speechThreshold: Float = 0.50f,
        minSpeechMs: Long = 250L,
        minSilenceMs: Long = 400L,
        speechPadMs: Long = 120L,
        totalDurationMs: Long = frameProbabilities.size * frameDurationMs
    ): List<VadSpeechSegment> {
        if (frameProbabilities.isEmpty()) return emptyList()
        val raw = mutableListOf<Triple<Long, Long, Float>>()
        var inSpeech = false
        var startIdx = 0
        var silenceAccumMs = 0L
        var probSum = 0.0
        var probCount = 0

        for (i in frameProbabilities.indices) {
            val p = frameProbabilities[i]
            if (p >= speechThreshold) {
                if (!inSpeech) {
                    inSpeech = true
                    startIdx = i
                    probSum = 0.0
                    probCount = 0
                }
                silenceAccumMs = 0L
                probSum += p.toDouble()
                probCount++
            } else if (inSpeech) {
                silenceAccumMs += frameDurationMs
                if (silenceAccumMs >= minSilenceMs) {
                    val endIdx = (i - (silenceAccumMs / frameDurationMs).toInt() + 1).coerceAtLeast(startIdx + 1)
                    val sMs = (startIdx * frameDurationMs - speechPadMs).coerceAtLeast(0L)
                    val eMs = (endIdx * frameDurationMs + speechPadMs).coerceAtMost(totalDurationMs)
                    if (eMs - sMs >= minSpeechMs) {
                        val mean = if (probCount > 0) (probSum / probCount).toFloat() else 0f
                        raw.add(Triple(sMs, eMs, mean))
                    }
                    inSpeech = false
                    silenceAccumMs = 0L
                }
            }
        }
        if (inSpeech) {
            val sMs = (startIdx * frameDurationMs - speechPadMs).coerceAtLeast(0L)
            val eMs = totalDurationMs.coerceAtLeast(sMs + frameDurationMs)
            if (eMs - sMs >= minSpeechMs) {
                val mean = if (probCount > 0) (probSum / probCount).toFloat() else 0f
                raw.add(Triple(sMs, eMs, mean))
            }
        }
        // Merge any overlapping padded intervals.
        val merged = mutableListOf<VadSpeechSegment>()
        for ((s, e, m) in raw) {
            val prev = merged.lastOrNull()
            if (prev != null && s <= prev.endMs) {
                merged[merged.lastIndex] = VadSpeechSegment(prev.startMs, maxOf(prev.endMs, e), (prev.meanSpeechProbability + m) / 2f)
            } else {
                merged.add(VadSpeechSegment(s, e, m))
            }
        }
        return merged
    }
}

/**
 * Offline Silero VAD v6.3 implementation running on the EXISTING
 * `com.microsoft.onnxruntime:onnxruntime-android:1.20.0` runtime (zero duplicate ORT libs!).
 *
 * Verified live tensor contract (`snakers4/silero-vad@v6.3`):
 * - `silero_vad_16k_op15.onnx` (1,250,932 B, MIT, sha256: `59892301...`)
 * - `silero_vad.onnx` (2,204,103 B, MIT, sha256: `f6f4407b...`)
 * - Inputs:  `input` `[1, 512]` float32, `state` `[2, 1, 128]` float32, `sr` `[]` scalar int64 (`16000L`)
 * - Outputs: `output` `[1, 1]` float32, `stateN` `[2, 1, 128]` float32
 */
class SileroVadEngine(context: Context) : VoiceActivityDetector {

    private val appContext = context.applicationContext
    private val vadDir = File(appContext.filesDir, "silero_vad").apply { mkdirs() }
    private val modelFile = File(vadDir, MODEL_FILENAME)

    private val sessionLock = Any()
    private val cancelRequested = AtomicBoolean(false)
    private var ortEnv: OrtEnvironment? = null
    private var session: OrtSession? = null

    override val engineName: String = "Silero VAD v6.3 (ONNX Runtime 1.20.0 · MIT)"
    override val availability: ModuleAvailability
        get() = if (isModelInstalled()) ModuleAvailability.ACTIVE_PHASE_1 else ModuleAvailability.PLANNED_PHASE_2

    override fun isModelInstalled(): Boolean = modelFile.exists() && modelFile.length() > 500_000L

    fun modelFilePath(): String? = modelFile.absolutePath.takeIf { isModelInstalled() }

    suspend fun importLocalOnnx(uri: Uri): StudioResult<String> = withContext(Dispatchers.IO) {
        val tmp = File(vadDir, "$MODEL_FILENAME.tmp")
        try {
            val stream = appContext.contentResolver.openInputStream(uri)
                ?: return@withContext StudioResult.Error("Cannot open selected Silero VAD ONNX file.", StudioErrorCode.FILE_UNAVAILABLE)
            val digest = MessageDigest.getInstance("SHA-256")
            var bytes = 0L
            stream.use { src ->
                FileOutputStream(tmp).use { dst ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = src.read(buf)
                        if (n <= 0) break
                        dst.write(buf, 0, n)
                        digest.update(buf, 0, n)
                        bytes += n
                    }
                    dst.flush()
                }
            }
            if (bytes < 500_000L) {
                tmp.delete()
                return@withContext StudioResult.Error("File too small ($bytes bytes) for Silero VAD ONNX.", StudioErrorCode.VALIDATION_ERROR)
            }
            release()
            if (modelFile.exists()) modelFile.delete()
            if (!tmp.renameTo(modelFile)) {
                tmp.copyTo(modelFile, overwrite = true)
                tmp.delete()
            }
            val sha = digest.digest().joinToString("") { "%02x".format(it) }
            StudioResult.Success(sha)
        } catch (ex: Exception) {
            tmp.delete()
            StudioResult.Error(ex.message ?: "Failed to import Silero VAD ONNX.", StudioErrorCode.UNKNOWN, ex)
        }
    }

    fun deleteModel(): Boolean {
        release()
        return !modelFile.exists() || modelFile.delete()
    }

    override suspend fun detectSpeechSegments(
        wavPath: String,
        speechThreshold: Float,
        minSpeechMs: Long,
        minSilenceMs: Long,
        onProgress: (Float, String) -> Unit
    ): StudioResult<List<VadSpeechSegment>> = withContext(Dispatchers.Default) {
        cancelRequested.set(false)
        if (!isModelInstalled()) {
            return@withContext StudioResult.Error(
                "Silero VAD model ($MODEL_FILENAME, ~1.25 MB MIT) is not installed yet. Import it in Model Manager.",
                StudioErrorCode.NOT_FOUND
            )
        }
        val wavFile = File(wavPath)
        if (!wavFile.exists() || wavFile.length() < 44L) {
            return@withContext StudioResult.Error("WAV file not found.", StudioErrorCode.FILE_UNAVAILABLE)
        }

        try {
            val wavInfo = AccentWavSampler.readInfo(wavFile)
            if (wavInfo.sampleRateHz != SAMPLE_RATE_HZ || wavInfo.channels != 1) {
                return@withContext StudioResult.Error(
                    "Silero VAD requires 16 kHz mono 16-bit PCM WAV (got ${wavInfo.sampleRateHz} Hz, ${wavInfo.channels} ch).",
                    StudioErrorCode.UNSUPPORTED_MEDIA
                )
            }

            val env = ortEnv ?: OrtEnvironment.getEnvironment().also { ortEnv = it }
            val active = ensureSession(env)

            val totalSamples = (wavInfo.dataSizeBytes / 2L).toInt().coerceAtLeast(0)
            val totalFrames = totalSamples / WINDOW_SAMPLES
            val probs = ArrayList<Float>(totalFrames)
            var stateArray = FloatArray(2 * 1 * 128) // [2, 1, 128]
            val frameFloats = FloatArray(WINDOW_SAMPLES)
            val rawFrame = ByteArray(WINDOW_SAMPLES * 2)

            val srBuf = java.nio.LongBuffer.wrap(longArrayOf(SAMPLE_RATE_HZ.toLong()))
            OnnxTensor.createTensor(env, srBuf, longArrayOf()).use { srTensor ->
                RandomAccessFile(wavFile, "r").use { raf ->
                    raf.seek(wavInfo.dataOffsetBytes)
                    for (frameIdx in 0 until totalFrames) {
                        currentCoroutineContext().ensureActive()
                        if (cancelRequested.get()) throw CancellationException("VAD cancelled.")
                        raf.readFully(rawFrame)
                        val bb = ByteBuffer.wrap(rawFrame).order(ByteOrder.LITTLE_ENDIAN)
                        for (i in 0 until WINDOW_SAMPLES) {
                            frameFloats[i] = (bb.short.toFloat() / 32768f).coerceIn(-1f, 1f)
                        }
                        OnnxTensor.createTensor(env, FloatBuffer.wrap(frameFloats), longArrayOf(1L, WINDOW_SAMPLES.toLong())).use { inputTensor ->
                            OnnxTensor.createTensor(env, FloatBuffer.wrap(stateArray), longArrayOf(2L, 1L, 128L)).use { stateTensor ->
                                active.run(
                                    mapOf(
                                        "input" to inputTensor,
                                        "state" to stateTensor,
                                        "sr" to srTensor
                                    )
                                ).use { result ->
                                    val outArr = result[0].value as Array<*>
                                    val p = (outArr[0] as FloatArray)[0]
                                    probs.add(p)
                                    val nextState = result[1].value as Array<*>
                                    stateArray = flattenState(nextState)
                                }
                            }
                        }
                        if (frameIdx % 250 == 0 && totalFrames > 0) {
                            onProgress(frameIdx.toFloat() / totalFrames.toFloat(), "Silero VAD scanning audio (${(frameIdx * 100) / totalFrames}%)…")
                        }
                    }
                }
            }

            val segments = SileroVadSegmenter.segment(
                frameProbabilities = probs,
                frameDurationMs = 32L,
                speechThreshold = speechThreshold,
                minSpeechMs = minSpeechMs,
                minSilenceMs = minSilenceMs,
                totalDurationMs = wavInfo.durationMs
            )
            onProgress(1f, "Silero VAD found ${segments.size} speech segment(s).")
            StudioResult.Success(segments)
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            StudioResult.Error(ex.message ?: "Silero VAD inference failed.", StudioErrorCode.UNKNOWN, ex)
        } finally {
            release()
        }
    }

    private fun ensureSession(env: OrtEnvironment): OrtSession = synchronized(sessionLock) {
        session?.let { return@synchronized it }
        val created = OrtSession.SessionOptions().use { opts ->
            opts.setIntraOpNumThreads(1)
            opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
            env.createSession(modelFile.absolutePath, opts)
        }
        session = created
        created
    }

    @Suppress("UNCHECKED_CAST")
    private fun flattenState(nested: Array<*>): FloatArray {
        val flat = FloatArray(2 * 1 * 128)
        var pos = 0
        for (layer in nested) {
            val batches = layer as Array<*>
            for (batch in batches) {
                val values = batch as FloatArray
                System.arraycopy(values, 0, flat, pos, values.size.coerceAtMost(flat.size - pos))
                pos += values.size
            }
        }
        return flat
    }

    override fun cancel() {
        cancelRequested.set(true)
    }

    override fun release() {
        synchronized(sessionLock) {
            runCatching { session?.close() }
            session = null
        }
    }

    companion object {
        const val SAMPLE_RATE_HZ = 16_000
        const val WINDOW_SAMPLES = 512 // 32 ms @ 16 kHz
        const val MODEL_FILENAME = "silero_vad_16k_op15.onnx"
        const val VERIFIED_OP15_URL = "https://raw.githubusercontent.com/snakers4/silero-vad/v6.3/src/silero_vad/data/silero_vad_16k_op15.onnx"
        const val VERIFIED_OP15_SIZE_BYTES = 1_250_932L
        const val VERIFIED_OP15_SHA256 = "59892301a48e373121ff29ef512598b4e5ff7ebba1a461e05d490fb3c21b354b"
        const val VERIFIED_FULL_SIZE_BYTES = 2_204_103L
        const val VERIFIED_FULL_SHA256 = "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31"
    }
}
