package com.novadub.core.translation

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.novadub.core.ai.translation.TranslatedLine
import com.novadub.core.ai.translation.TranslationRequest
import com.novadub.core.ai.translation.Translator
import com.novadub.core.model.ModuleAvailability
import com.novadub.core.model.StudioErrorCode
import com.novadub.core.model.StudioResult
import com.novadub.core.model.TranslationLanguagePair
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Runtime diagnostics captured for each real ONNX translation call.
 */
data class TranslationMetrics(
    val inputTokens: Int,
    val outputTokens: Int,
    val encodeMs: Long,
    val decodeMs: Long,
    val totalMs: Long,
    val hitEos: Boolean
)

/**
 * Fully offline ONNX Runtime Android implementation of [TranslationEngine] and [Translator]
 * for AI4Bharat IndicTrans2 Distilled 200M (`eng_Latn` -> `tel_Telu`).
 *
 * Implements the exact verified 3-graph pipeline from `hari31416/indictrans2-en-indic-dist-200M-ONNX-int8`:
 * 1. `encoder_model.onnx`: `(input_ids, attention_mask)` -> `last_hidden_state` (`[1, L, 512]`).
 * 2. `decoder_model.onnx`: `(input_ids, encoder_hidden_states, encoder_attention_mask)` ->
 *    `logits` (`[1, 1, 122672]`) + `72` `present.{0..17}.{decoder,encoder}.{key,value}` tensors.
 * 3. `decoder_with_past_model.onnx`: `(input_ids, encoder_attention_mask, 72 past_key_values.*)` ->
 *    `logits` (`[1, 1, 122672]`) + updated `present.*` tensors.
 *
 * Optimization & safety guarantees:
 * - Reuses the 36 immutable encoder KV `OnnxTensor` handles across all decoding steps (avoids
 *   redundant allocation/copies of cross-attention state).
 * - Immediately closes replaced decoder KV tensors, `logits`, and `OrtSession.Result` objects on
 *   every step to prevent native memory leaks on Android tablets.
 * - Argmax runs directly over `FloatBuffer` without copying the 122,672-element logits tensor.
 * - Handles `OutOfMemoryError` and cancellation gracefully and closes `SessionOptions` in `.use {}`.
 * - Never calls any online translation API and NEVER fabricates Telugu text.
 */
class OnnxIndicTrans2Engine(
    private val modelAvailableCheck: () -> Boolean,
    private val installedModelDirProvider: () -> File?,
    private val injectedTokenizer: IndicTrans2Tokenizer? = null,
    override val languagePair: TranslationLanguagePair = TranslationLanguagePair.ENGLISH_TO_TELUGU,
    private val threadCountProvider: () -> Int = ::defaultOptimalThreadCount
) : TranslationEngine, Translator {

    constructor(
        modelManager: IndicTrans2ModelManager,
        tokenizer: IndicTrans2Tokenizer? = null,
        languagePair: TranslationLanguagePair = TranslationLanguagePair.ENGLISH_TO_TELUGU,
        threadCountProvider: () -> Int = ::defaultOptimalThreadCount
    ) : this(
        modelAvailableCheck = { modelManager.isModelComplete() },
        installedModelDirProvider = { modelManager.getInstalledModelDir() },
        injectedTokenizer = tokenizer,
        languagePair = languagePair,
        threadCountProvider = threadCountProvider
    )

    override val engineName: String = "AI4Bharat IndicTrans2 200M INT8 (Offline ONNX Runtime Android · eng_Latn → tel_Telu)"
    override val availability: ModuleAvailability
        get() = if (isModelAvailable()) ModuleAvailability.ACTIVE_PHASE_1
        else ModuleAvailability.PLANNED_PHASE_2

    private val sessionLock = Any()
    private val cancelRequested = AtomicBoolean(false)

    private var ortEnv: OrtEnvironment? = null
    private var encoderSession: OrtSession? = null
    private var decoderSession: OrtSession? = null
    private var decoderPastSession: OrtSession? = null
    private var cachedTokenizer: IndicTrans2Tokenizer? = injectedTokenizer
    private var numLayers: Int = DEFAULT_NUM_LAYERS
    private var decoderStartId: Long = DEFAULT_DECODER_START_ID
    private var eosId: Long = DEFAULT_EOS_ID
    private var maxSourcePositions: Int = IndicTrans2BpeTokenizer.DEFAULT_MAX_SOURCE_POSITIONS
    private var maxTargetPositions: Int = IndicTrans2BpeTokenizer.DEFAULT_MAX_TARGET_POSITIONS
    private var loadedModelDir: String? = null

    @Volatile
    var lastLoadDurationMs: Long = 0L
        private set

    @Volatile
    var lastTranslationMetrics: TranslationMetrics? = null
        private set

    override val isInitialized: Boolean
        get() = synchronized(sessionLock) {
            encoderSession != null && decoderSession != null && decoderPastSession != null &&
                cachedTokenizer?.isReady == true
        }

    override val isTokenizerReady: Boolean
        get() = synchronized(sessionLock) {
            cachedTokenizer?.isReady == true ||
                installedModelDirProvider()?.let { hasTokenizerFiles(it) } == true
        }

    override fun isModelAvailable(): Boolean = modelAvailableCheck()

    override suspend fun initialize(modelDirPath: String): StudioResult<Unit> = withContext(Dispatchers.Default) {
        synchronized(sessionLock) {
            if (isInitialized && loadedModelDir == modelDirPath) {
                return@withContext StudioResult.Success(Unit)
            }
            releaseInternal()

            val dir = File(modelDirPath)
            val encFile = File(dir, ENCODER_MODEL_FILE)
            val decFile = File(dir, DECODER_MODEL_FILE)
            val decPastFile = File(dir, DECODER_PAST_MODEL_FILE)

            if (!encFile.exists() || !decFile.exists() || !decPastFile.exists()) {
                return@withContext StudioResult.Error(
                    message = "IndicTrans2 ONNX graph files are incomplete in ${dir.name}. Download the bundle in Model Manager.",
                    code = StudioErrorCode.NOT_FOUND
                )
            }

            if (injectedTokenizer == null && !hasTokenizerFiles(dir)) {
                return@withContext StudioResult.Error(
                    message = "IndicTrans2 tokenizer files (tokenizer_src.json / dict.TGT.json) are missing. Re-download the bundle in Model Manager.",
                    code = StudioErrorCode.NOT_FOUND
                )
            }

            val startMs = System.currentTimeMillis()
            try {
                // Load tokenizer first (fast pure-Kotlin streaming JSON, ~4–8 MB heap).
                val tok = injectedTokenizer ?: IndicTrans2BpeTokenizer.loadFromDirectory(dir)
                if (tok is IndicTrans2BpeTokenizer) {
                    decoderStartId = tok.decoderStartTokenId.toLong()
                    eosId = tok.eosTokenId.toLong()
                    maxSourcePositions = tok.maxSourcePositions
                    maxTargetPositions = tok.maxTargetPositions
                }

                val env = OrtEnvironment.getEnvironment()
                val threads = threadCountProvider().coerceIn(1, 8)
                OrtSession.SessionOptions().use { opts ->
                    opts.setIntraOpNumThreads(threads)
                    opts.setInterOpNumThreads(1)
                    opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
                    opts.setMemoryPatternOptimization(true)

                    val enc = env.createSession(encFile.absolutePath, opts)
                    val dec = env.createSession(decFile.absolutePath, opts)
                    val decPast = env.createSession(decPastFile.absolutePath, opts)

                    ortEnv = env
                    encoderSession = enc
                    decoderSession = dec
                    decoderPastSession = decPast
                    cachedTokenizer = tok
                    loadedModelDir = modelDirPath

                    // Infer transformer layer count directly from decoder outputs:
                    // logits (1) + 4 KV tensors per layer (decoder.k, decoder.v, encoder.k, encoder.v).
                    val inferredLayers = (dec.outputNames.size - 1) / 4
                    numLayers = if (inferredLayers > 0) inferredLayers else DEFAULT_NUM_LAYERS
                }

                lastLoadDurationMs = (System.currentTimeMillis() - startMs).coerceAtLeast(0L)
                StudioResult.Success(Unit)
            } catch (oom: OutOfMemoryError) {
                releaseInternal()
                StudioResult.Error(
                    message = "Low device memory: could not load IndicTrans2 200M ONNX sessions. Close other apps or use a tablet with 6 GB+ RAM.",
                    code = StudioErrorCode.FILE_UNAVAILABLE,
                    cause = oom
                )
            } catch (ex: Exception) {
                releaseInternal()
                StudioResult.Error(
                    message = ex.message ?: "Failed to initialize ONNX Runtime sessions for IndicTrans2.",
                    code = StudioErrorCode.UNKNOWN,
                    cause = ex
                )
            }
        }
    }

    override suspend fun translateText(
        englishText: String,
        maxNewTokens: Int
    ): StudioResult<String> = withContext(Dispatchers.Default) {
        cancelRequested.set(false)
        val trimmed = englishText.trim()
        if (trimmed.isEmpty()) {
            return@withContext StudioResult.Error(
                message = "Cannot translate empty English text.",
                code = StudioErrorCode.VALIDATION_ERROR
            )
        }

        if (!isModelAvailable()) {
            return@withContext StudioResult.Error(
                message = "IndicTrans2 200M INT8 ONNX bundle is not downloaded yet. Open Model Manager to download (~317 MB).",
                code = StudioErrorCode.NOT_FOUND
            )
        }

        val modelDir = installedModelDirProvider()
            ?: return@withContext StudioResult.Error(
                message = "IndicTrans2 model directory missing.",
                code = StudioErrorCode.NOT_FOUND
            )

        if (!isInitialized || loadedModelDir != modelDir.absolutePath) {
            val initResult = initialize(modelDir.absolutePath)
            if (initResult is StudioResult.Error) return@withContext initResult
        }

        if (cancelRequested.get()) {
            throw CancellationException("Translation cancelled.")
        }

        val chunks = IndicTrans2TextProcessor.splitIntoChunks(trimmed, maxChars = 380)
        val translatedParts = ArrayList<String>(chunks.size)
        var totalIn = 0
        var totalOut = 0
        var totalEncMs = 0L
        var totalDecMs = 0L
        var allHitEos = true
        val overallStart = System.currentTimeMillis()

        for (chunk in chunks) {
            currentCoroutineContext().ensureActive()
            if (cancelRequested.get()) {
                throw CancellationException("Translation cancelled.")
            }
            when (val res = translateSingleChunk(chunk, maxNewTokens)) {
                is StudioResult.Success -> {
                    translatedParts.add(res.data.text)
                    totalIn += res.data.metrics.inputTokens
                    totalOut += res.data.metrics.outputTokens
                    totalEncMs += res.data.metrics.encodeMs
                    totalDecMs += res.data.metrics.decodeMs
                    allHitEos = allHitEos && res.data.metrics.hitEos
                }
                is StudioResult.Error -> return@withContext res
            }
        }

        lastTranslationMetrics = TranslationMetrics(
            inputTokens = totalIn,
            outputTokens = totalOut,
            encodeMs = totalEncMs,
            decodeMs = totalDecMs,
            totalMs = (System.currentTimeMillis() - overallStart).coerceAtLeast(0L),
            hitEos = allHitEos
        )

        val joined = translatedParts.joinToString(" ").trim()
        if (joined.isEmpty()) {
            StudioResult.Error(
                message = "IndicTrans2 produced an empty translation output.",
                code = StudioErrorCode.UNKNOWN
            )
        } else {
            StudioResult.Success(joined)
        }
    }

    private data class ChunkResult(val text: String, val metrics: TranslationMetrics)

    private suspend fun translateSingleChunk(
        chunk: String,
        maxNewTokens: Int
    ): StudioResult<ChunkResult> = withContext(Dispatchers.Default) {
        val preprocessed = IndicTrans2TextProcessor.preprocess(chunk, languagePair)
        if (preprocessed.formattedText.isEmpty()) {
            return@withContext StudioResult.Error(
                message = "Cannot translate empty English text.",
                code = StudioErrorCode.VALIDATION_ERROR
            )
        }

        val tok: IndicTrans2Tokenizer
        val env: OrtEnvironment
        val enc: OrtSession
        val dec: OrtSession
        val decPast: OrtSession
        val layers: Int
        synchronized(sessionLock) {
            tok = cachedTokenizer ?: return@withContext StudioResult.Error(
                message = "IndicTrans2 tokenizer not initialized.",
                code = StudioErrorCode.NOT_FOUND
            )
            env = ortEnv ?: return@withContext StudioResult.Error(
                message = "ONNX Runtime environment not initialized.",
                code = StudioErrorCode.NOT_FOUND
            )
            enc = encoderSession ?: return@withContext StudioResult.Error(
                message = "Encoder session not initialized.",
                code = StudioErrorCode.NOT_FOUND
            )
            dec = decoderSession ?: return@withContext StudioResult.Error(
                message = "Decoder session not initialized.",
                code = StudioErrorCode.NOT_FOUND
            )
            decPast = decoderPastSession ?: return@withContext StudioResult.Error(
                message = "Decoder-with-past session not initialized.",
                code = StudioErrorCode.NOT_FOUND
            )
            layers = numLayers
        }

        val encoded = if (tok is IndicTrans2BpeTokenizer) {
            tok.encodeWithMask(preprocessed.formattedText)
        } else {
            val ids = tok.encode(preprocessed.formattedText)
            EncodedSequence(ids, LongArray(ids.size) { 1L })
        }

        val seqLen = encoded.inputIds.size
        if (seqLen == 0) {
            return@withContext StudioResult.Error(
                message = "Tokenizer returned zero tokens for input.",
                code = StudioErrorCode.VALIDATION_ERROR
            )
        }

        val clampedMaxNewTokens = maxNewTokens.coerceIn(1, (maxTargetPositions - 1).coerceAtLeast(1))
        val overallStart = System.currentTimeMillis()
        var encodeMs = 0L
        var decodeMs = 0L
        var hitEos = false
        val generatedIds = ArrayList<Long>(minOf(clampedMaxNewTokens + 1, 96))
        generatedIds.add(decoderStartId)

        // All native tensor handles tracked carefully for leak-free disposal.
        var inputIdsTensor: OnnxTensor? = null
        var attnMaskTensor: OnnxTensor? = null
        var encoderResult: OrtSession.Result? = null
        var currentDecoderResult: OrtSession.Result? = null
        val encoderKvTensors = ArrayList<OnnxTensor>(layers * 2)
        val decoderKvTensors = ArrayList<OnnxTensor>(layers * 2)

        try {
            val encStart = System.currentTimeMillis()
            inputIdsTensor = OnnxTensor.createTensor(
                env,
                LongBuffer.wrap(encoded.inputIds),
                longArrayOf(1L, seqLen.toLong())
            )
            attnMaskTensor = OnnxTensor.createTensor(
                env,
                LongBuffer.wrap(encoded.attentionMask),
                longArrayOf(1L, seqLen.toLong())
            )

            encoderResult = enc.run(
                mapOf(
                    "input_ids" to inputIdsTensor,
                    "attention_mask" to attnMaskTensor
                ),
                setOf("last_hidden_state")
            )
            val encoderHiddenStates = encoderResult.get("last_hidden_state")
                .orElseThrow { IllegalStateException("Encoder did not return 'last_hidden_state'.") } as OnnxTensor
            encodeMs = (System.currentTimeMillis() - encStart).coerceAtLeast(0L)

            val decStart = System.currentTimeMillis()
            var nextInputToken = decoderStartId

            for (step in 0 until clampedMaxNewTokens) {
                currentCoroutineContext().ensureActive()
                if (cancelRequested.get()) {
                    throw CancellationException("Translation cancelled.")
                }

                val decInputTensor = OnnxTensor.createTensor(
                    env,
                    LongBuffer.wrap(longArrayOf(nextInputToken)),
                    longArrayOf(1L, 1L)
                )

                val stepResult: OrtSession.Result
                try {
                    if (step == 0) {
                        stepResult = dec.run(
                            mapOf(
                                "input_ids" to decInputTensor,
                                "encoder_hidden_states" to encoderHiddenStates,
                                "encoder_attention_mask" to attnMaskTensor
                            )
                        )
                    } else {
                        val feed = HashMap<String, OnnxTensor>(2 + layers * 4)
                        feed["input_ids"] = decInputTensor
                        feed["encoder_attention_mask"] = attnMaskTensor
                        for (layer in 0 until layers) {
                            val decBase = layer * 2
                            feed["past_key_values.$layer.decoder.key"] = decoderKvTensors[decBase]
                            feed["past_key_values.$layer.decoder.value"] = decoderKvTensors[decBase + 1]
                            feed["past_key_values.$layer.encoder.key"] = encoderKvTensors[decBase]
                            feed["past_key_values.$layer.encoder.value"] = encoderKvTensors[decBase + 1]
                        }
                        stepResult = decPast.run(feed)
                    }
                } finally {
                    decInputTensor.close()
                }

                // Read logits argmax directly from the native FloatBuffer (zero giant array copies).
                val nextTokenId = argmaxLastLogit(stepResult.get("logits").get() as OnnxTensor).toLong()
                generatedIds.add(nextTokenId)

                // Promote KV cache tensors cleanly before closing the previous step's result.
                val prevResult = currentDecoderResult
                val newDecoderKvs = ArrayList<OnnxTensor>(layers * 2)
                for (layer in 0 until layers) {
                    val dKey = stepResult.get("present.$layer.decoder.key")
                        .orElseThrow { IllegalStateException("Missing present.$layer.decoder.key") } as OnnxTensor
                    val dVal = stepResult.get("present.$layer.decoder.value")
                        .orElseThrow { IllegalStateException("Missing present.$layer.decoder.value") } as OnnxTensor
                    newDecoderKvs.add(dKey)
                    newDecoderKvs.add(dVal)

                    if (step == 0) {
                        val eKey = stepResult.get("present.$layer.encoder.key")
                            .orElseThrow { IllegalStateException("Missing present.$layer.encoder.key") } as OnnxTensor
                        val eVal = stepResult.get("present.$layer.encoder.value")
                            .orElseThrow { IllegalStateException("Missing present.$layer.encoder.value") } as OnnxTensor
                        encoderKvTensors.add(eKey)
                        encoderKvTensors.add(eVal)
                    }
                }

                if (step == 0) {
                    // Keep step-0 Result alive for immutable encoder KV tensors until chunk finishes.
                    // We close encoderResult now since encoder_hidden_states is no longer needed!
                    encoderResult?.close()
                    encoderResult = null
                    currentDecoderResult = stepResult
                    decoderKvTensors.clear()
                    decoderKvTensors.addAll(newDecoderKvs)
                } else {
                    // Note: do NOT close step-0 Result yet (holds encoder KV buffers).
                    // Close only previous decoder_with_past Result (step >= 1).
                    if (step > 1) {
                        prevResult?.close()
                    } else {
                        // Step 1 finished; step-0 result is held separately below via encoderResult.
                        encoderResult = prevResult
                    }
                    currentDecoderResult = stepResult
                    decoderKvTensors.clear()
                    decoderKvTensors.addAll(newDecoderKvs)
                }

                if (nextTokenId == eosId) {
                    hitEos = true
                    break
                }
                nextInputToken = nextTokenId
            }

            decodeMs = (System.currentTimeMillis() - decStart).coerceAtLeast(0L)
            val totalMs = (System.currentTimeMillis() - overallStart).coerceAtLeast(0L)

            val rawDevanagari = tok.decode(generatedIds.toLongArray())
            val teluguText = IndicTrans2TextProcessor.postprocess(rawDevanagari, preprocessed.placeholderMap)

            StudioResult.Success(
                ChunkResult(
                    text = teluguText,
                    metrics = TranslationMetrics(
                        inputTokens = seqLen,
                        outputTokens = generatedIds.size,
                        encodeMs = encodeMs,
                        decodeMs = decodeMs,
                        totalMs = totalMs,
                        hitEos = hitEos
                    )
                )
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (oom: OutOfMemoryError) {
            release()
            StudioResult.Error(
                message = "Out of memory during ONNX Telugu decoding. Sessions were released; retry with shorter segments or close background apps.",
                code = StudioErrorCode.FILE_UNAVAILABLE,
                cause = oom
            )
        } catch (ex: Exception) {
            StudioResult.Error(
                message = ex.message ?: "IndicTrans2 ONNX inference failed.",
                code = StudioErrorCode.UNKNOWN,
                cause = ex
            )
        } finally {
            runCatching { currentDecoderResult?.close() }
            runCatching { encoderResult?.close() }
            runCatching { attnMaskTensor?.close() }
            runCatching { inputIdsTensor?.close() }
            encoderKvTensors.clear()
            decoderKvTensors.clear()
        }
    }

    override suspend fun translate(request: TranslationRequest): StudioResult<List<TranslatedLine>> {
        val out = mutableListOf<TranslatedLine>()
        for ((segId, english) in request.segments) {
            when (val res = translateText(english)) {
                is StudioResult.Success -> out.add(TranslatedLine(segId, english, res.data))
                is StudioResult.Error -> return res
            }
        }
        return StudioResult.Success(out)
    }

    override fun requestCancel() {
        cancelRequested.set(true)
    }

    override fun release() {
        synchronized(sessionLock) {
            releaseInternal()
        }
    }

    private fun releaseInternal() {
        runCatching { encoderSession?.close() }
        runCatching { decoderSession?.close() }
        runCatching { decoderPastSession?.close() }
        encoderSession = null
        decoderSession = null
        decoderPastSession = null
        if (injectedTokenizer == null) {
            cachedTokenizer = null
        }
        loadedModelDir = null
        // OrtEnvironment is process-scoped singleton; never close it.
    }

    companion object {
        const val ENCODER_MODEL_FILE = "encoder_model.onnx"
        const val DECODER_MODEL_FILE = "decoder_model.onnx"
        const val DECODER_PAST_MODEL_FILE = "decoder_with_past_model.onnx"
        const val DEFAULT_NUM_LAYERS = 18
        const val DEFAULT_DECODER_START_ID = 2L
        const val DEFAULT_EOS_ID = 2L

        /**
         * Selects greedy argmax over the final sequence position `[batch=0, seq=last, vocab=:]`
         * directly from the native `FloatBuffer`, avoiding allocating a 122k-float JVM array per step.
         */
        internal fun argmaxLastLogit(logitsTensor: OnnxTensor): Int {
            val shape = logitsTensor.info.shape
            val vocabSize = shape.last().toInt()
            val seqDim = if (shape.size >= 2) shape[shape.size - 2].toInt() else 1
            val offset = (seqDim - 1).coerceAtLeast(0) * vocabSize
            val buf: FloatBuffer = logitsTensor.floatBuffer
            var bestIdx = 0
            var bestVal = Float.NEGATIVE_INFINITY
            for (i in 0 until vocabSize) {
                val v = buf.get(offset + i)
                if (v > bestVal) {
                    bestVal = v
                    bestIdx = i
                }
            }
            return bestIdx
        }

        internal fun hasTokenizerFiles(dir: File): Boolean =
            File(dir, "tokenizer_src.json").exists() && File(dir, "dict.TGT.json").exists()

        fun defaultOptimalThreadCount(): Int {
            val cores = Runtime.getRuntime().availableProcessors()
            return (cores - 1).coerceIn(2, 4)
        }
    }
}
