package com.novadub.core.translation

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.novadub.core.ai.translation.TranslatedLine
import com.novadub.core.ai.translation.TranslationRequest
import com.novadub.core.ai.translation.Translator
import com.novadub.core.model.ModuleAvailability
import com.novadub.core.model.StudioErrorCode
import com.novadub.core.model.StudioResult
import com.novadub.core.model.TranslationLanguagePair
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Local ONNX Runtime Android implementation of [TranslationEngine] and [Translator]
 * for AI4Bharat IndicTrans2 Distilled 200M (`eng_Latn` -> `tel_Telu`).
 *
 * Phase 3A guarantees:
 * - Loads encoder, decoder, and decoder_with_past ONNX sessions ONCE and caches them.
 * - Handles low-memory (`OutOfMemoryError`) gracefully by releasing sessions.
 * - Never calls any online translation API and NEVER fabricates Telugu text.
 * - Clearly reports `FEATURE_PLANNED` until the Phase 3B native SentencePiece tokenizer adapter
 *   is bound to [tokenizer].
 */
class OnnxIndicTrans2Engine(
    private val modelAvailableCheck: () -> Boolean,
    private val installedModelDirProvider: () -> File?,
    private val tokenizer: IndicTrans2Tokenizer? = null,
    override val languagePair: TranslationLanguagePair = TranslationLanguagePair.ENGLISH_TO_TELUGU
) : TranslationEngine, Translator {

    constructor(
        modelManager: IndicTrans2ModelManager,
        tokenizer: IndicTrans2Tokenizer? = null,
        languagePair: TranslationLanguagePair = TranslationLanguagePair.ENGLISH_TO_TELUGU
    ) : this(
        modelAvailableCheck = { modelManager.isModelComplete() },
        installedModelDirProvider = { modelManager.getInstalledModelDir() },
        tokenizer = tokenizer,
        languagePair = languagePair
    )

    override val engineName: String = "AI4Bharat IndicTrans2 200M (ONNX Runtime Android · eng_Latn → tel_Telu)"
    override val availability: ModuleAvailability
        get() = if (isModelAvailable() && isTokenizerReady) ModuleAvailability.ACTIVE_PHASE_1
        else ModuleAvailability.PLANNED_PHASE_2

    private val sessionLock = Any()
    private val cancelRequested = AtomicBoolean(false)

    private var ortEnv: OrtEnvironment? = null
    private var encoderSession: OrtSession? = null
    private var decoderSession: OrtSession? = null
    private var decoderPastSession: OrtSession? = null
    private var loadedModelDir: String? = null

    override val isInitialized: Boolean
        get() = synchronized(sessionLock) {
            encoderSession != null && decoderSession != null && decoderPastSession != null
        }

    override val isTokenizerReady: Boolean
        get() = tokenizer?.isReady == true

    override fun isModelAvailable(): Boolean = modelAvailableCheck()

    override suspend fun initialize(modelDirPath: String): StudioResult<Unit> = withContext(Dispatchers.Default) {
        synchronized(sessionLock) {
            if (isInitialized && loadedModelDir == modelDirPath) {
                return@withContext StudioResult.Success(Unit)
            }
            releaseInternal()

            val dir = File(modelDirPath)
            val encFile = File(dir, "encoder_model.onnx")
            val decFile = File(dir, "decoder_model.onnx")
            val decPastFile = File(dir, "decoder_with_past_model.onnx")

            if (!encFile.exists() || !decFile.exists() || !decPastFile.exists()) {
                return@withContext StudioResult.Error(
                    message = "IndicTrans2 ONNX graph files are incomplete in ${dir.name}. Download the bundle in Model Manager.",
                    code = StudioErrorCode.NOT_FOUND
                )
            }

            try {
                val env = OrtEnvironment.getEnvironment()
                val opts = OrtSession.SessionOptions().apply {
                    setIntraOpNumThreads(optimalThreadCount())
                    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
                }
                ortEnv = env
                encoderSession = env.createSession(encFile.absolutePath, opts)
                decoderSession = env.createSession(decFile.absolutePath, opts)
                decoderPastSession = env.createSession(decPastFile.absolutePath, opts)
                loadedModelDir = modelDirPath
                opts.close()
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
        val formatted = IndicTrans2TextProcessor.formatInput(englishText, languagePair)
        if (formatted.isEmpty()) {
            return@withContext StudioResult.Error(
                message = "Cannot translate empty English text.",
                code = StudioErrorCode.VALIDATION_ERROR
            )
        }

        if (!isModelAvailable()) {
            return@withContext StudioResult.Error(
                message = "IndicTrans2 200M INT8 ONNX bundle is not downloaded yet. Open Model Manager to download (~310 MB).",
                code = StudioErrorCode.NOT_FOUND
            )
        }

        val activeTokenizer = tokenizer
        if (activeTokenizer == null || !activeTokenizer.isReady) {
            return@withContext StudioResult.Error(
                message = "Phase 3A foundation ready (ONNX Runtime Android wired; model verified if downloaded). Native SentencePiece tokenization (model.SRC/model.TGT) and IndicProcessor parity arrive in Phase 3B. No translation was fabricated.",
                code = StudioErrorCode.FEATURE_PLANNED
            )
        }

        val modelDir = installedModelDirProvider()
            ?: return@withContext StudioResult.Error(
                message = "IndicTrans2 model directory missing.",
                code = StudioErrorCode.NOT_FOUND
            )

        if (!isInitialized) {
            val initResult = initialize(modelDir.absolutePath)
            if (initResult is StudioResult.Error) return@withContext initResult
        }

        if (cancelRequested.get()) {
            return@withContext StudioResult.Error("Translation cancelled.", StudioErrorCode.UNKNOWN)
        }

        // Phase 3B attaches the verified SentencePiece tokenizer + greedy KV-cache decoder loop here.
        StudioResult.Error(
            message = "Phase 3B autoregressive ONNX KV-cache loop activates once native SentencePiece tokenizer is bound.",
            code = StudioErrorCode.FEATURE_PLANNED
        )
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
        loadedModelDir = null
        // Note: OrtEnvironment is process-scoped singleton; do not close the global instance.
    }

    private fun optimalThreadCount(): Int {
        val cores = Runtime.getRuntime().availableProcessors()
        return (cores - 1).coerceIn(2, 4)
    }
}
