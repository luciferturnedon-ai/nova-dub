package com.novadub.core.multiengine

import com.novadub.core.ai.multiengine.ProviderTranslationRequest
import com.novadub.core.ai.multiengine.ProviderTranslationResponse
import com.novadub.core.ai.multiengine.TranslationProvider
import com.novadub.core.model.ProviderConfig
import com.novadub.core.model.ProviderHealthResult
import com.novadub.core.model.StudioErrorCode
import com.novadub.core.model.StudioResult
import com.novadub.core.model.TranslationLanguagePair
import com.novadub.core.model.TranslationProviderId
import com.novadub.core.translation.OnnxIndicTrans2Engine

/**
 * Thin read-only adapter wrapping the untouched Phase 3B [OnnxIndicTrans2Engine].
 * Zero modifications to IndicTrans2 tokenizer, encoder, decoder, or KV cache.
 */
class IndicTrans2ProviderAdapter(
    private val engine: OnnxIndicTrans2Engine
) : TranslationProvider {

    override val providerId: TranslationProviderId = TranslationProviderId.INDICTRANS2_OFFLINE
    override val supportsOffline: Boolean = true
    override val supportsLanguagePairs: Boolean = false // eng_Latn -> tel_Telu offline bundle

    override fun isConfigured(config: ProviderConfig): Boolean = engine.isModelAvailable()

    override suspend fun healthCheck(config: ProviderConfig): ProviderHealthResult {
        val available = engine.isModelAvailable()
        return ProviderHealthResult(
            providerId = providerId,
            isAvailable = available,
            latencyMs = 0L,
            message = if (available) {
                "Offline IndicTrans2 200M INT8 ONNX bundle verified on device."
            } else {
                "IndicTrans2 200M INT8 ONNX model not downloaded yet (Model Manager)."
            }
        )
    }

    override suspend fun translate(request: ProviderTranslationRequest): StudioResult<ProviderTranslationResponse> {
        val isEnTe = request.sourceLanguageCode.startsWith("en") && request.targetLanguageCode.startsWith("te")
        if (!isEnTe &&
            !(request.sourceLanguageCode == TranslationLanguagePair.INDIC_ENGLISH_LATN &&
                request.targetLanguageCode == TranslationLanguagePair.INDIC_TELUGU_TELU)
        ) {
            return StudioResult.Error(
                message = "Offline IndicTrans2 bundle currently supports English (eng_Latn) → Telugu (tel_Telu) only.",
                code = StudioErrorCode.UNSUPPORTED_MEDIA
            )
        }
        val started = System.currentTimeMillis()
        return when (val res = engine.translateText(request.sourceText)) {
            is StudioResult.Success -> StudioResult.Success(
                ProviderTranslationResponse(
                    providerId = providerId,
                    translatedText = res.data,
                    latencyMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
                    modelUsed = providerId.defaultModelName
                )
            )
            is StudioResult.Error -> res
        }
    }

    override fun cancel() {
        engine.requestCancel()
    }

    override fun releaseResources() {
        engine.release()
    }
}
