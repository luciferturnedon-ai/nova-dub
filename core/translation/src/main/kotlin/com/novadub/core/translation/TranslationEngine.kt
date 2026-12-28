package com.novadub.core.translation

import com.novadub.core.model.StudioResult
import com.novadub.core.model.TranslationLanguagePair
import com.novadub.core.model.TranslationStatus

data class SegmentTranslationResult(
    val segmentId: String,
    val sourceText: String,
    val targetText: String,
    val status: TranslationStatus,
    val errorMessage: String? = null
)

/**
 * Contract for SentencePiece + IndicProcessor tokenization required by IndicTrans2.
 *
 * Official ai4bharat/indictrans2-en-indic-dist-200M uses a SentencePiece source tokenizer
 * (`model.SRC` / `tokenizer_src.json`) and a Devanagari-unified SentencePiece target tokenizer
 * (`model.TGT` / `tokenizer_tgt.json`). Native Android SentencePiece binding arrives in Phase 3B.
 */
interface IndicTrans2Tokenizer {
    val isReady: Boolean
    val engineName: String
    fun encode(formattedSourceText: String): LongArray
    fun decode(tokenIds: LongArray): String
}

/**
 * Modular local-first translation engine interface.
 * Kept strictly independent from Whisper speech recognition and future TTS/lip-sync engines.
 */
interface TranslationEngine {
    val engineName: String
    val languagePair: TranslationLanguagePair
    val isInitialized: Boolean
    val isTokenizerReady: Boolean

    fun isModelAvailable(): Boolean

    suspend fun initialize(modelDirPath: String): StudioResult<Unit>

    suspend fun translateText(
        englishText: String,
        maxNewTokens: Int = DEFAULT_MAX_NEW_TOKENS
    ): StudioResult<String>

    fun requestCancel()

    fun release()

    companion object {
        const val DEFAULT_MAX_NEW_TOKENS = 128
    }
}
