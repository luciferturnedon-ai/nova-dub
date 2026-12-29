package com.novadub.core.translation

import com.novadub.core.model.LocalizationStyle
import com.novadub.core.model.ModuleAvailability
import com.novadub.core.model.StudioErrorCode
import com.novadub.core.model.StudioResult
import com.novadub.core.model.SupportedModelAdapterInfo
import com.novadub.core.model.TranslationLanguagePair

/**
 * Request envelope passed to any [TranslationModelAdapter].
 */
data class AdapterTranslationRequest(
    val sourceText: String,
    val sourceLanguageCode: String = TranslationLanguagePair.INDIC_ENGLISH_LATN,
    val targetLanguageCode: String = TranslationLanguagePair.INDIC_TELUGU_TELU,
    val style: LocalizationStyle = LocalizationStyle.CINEMATIC,
    val maxNewTokens: Int = TranslationEngine.DEFAULT_MAX_NEW_TOKENS
)

/**
 * Common multilingual translation adapter interface allowing NOVA DUB to route language pairs
 * across IndicTrans2 ONNX (active), future offline NLLB models, and optional opt-in providers
 * without locking the app to one model or requiring paid APIs.
 */
interface TranslationModelAdapter {
    fun supportedSourceLanguages(): Set<String>
    fun supportedTargetLanguages(): Set<String>
    fun isModelInstalled(): Boolean
    fun getModelInfo(): SupportedModelAdapterInfo
    suspend fun translate(request: AdapterTranslationRequest): StudioResult<String>
    fun cancel()
    fun releaseResources()

    fun supportsPair(sourceCode: String, targetCode: String): Boolean =
        sourceCode in supportedSourceLanguages() && targetCode in supportedTargetLanguages()
}

/**
 * Adapter A (ACTIVE): Wraps the existing verified Phase 3B offline IndicTrans2 200M INT8 ONNX engine.
 * Honestly declares ONLY `eng_Latn` -> `tel_Telu` as currently wired and verified.
 */
class IndicTrans2OnnxAdapter(
    private val engine: TranslationEngine
) : TranslationModelAdapter {

    override fun supportedSourceLanguages(): Set<String> =
        setOf(TranslationLanguagePair.INDIC_ENGLISH_LATN)

    override fun supportedTargetLanguages(): Set<String> =
        setOf(TranslationLanguagePair.INDIC_TELUGU_TELU)

    override fun isModelInstalled(): Boolean = engine.isModelAvailable()

    override fun getModelInfo(): SupportedModelAdapterInfo = SupportedModelAdapterInfo(
        adapterId = ADAPTER_ID,
        displayName = "IndicTrans2 Distilled 200M (ONNX INT8)",
        modelName = "ai4bharat/indictrans2-en-indic-dist-200M",
        license = "MIT License",
        isCommercialUseAllowed = true,
        isOffline = true,
        isInstalled = isModelInstalled(),
        isRunnableNow = isModelInstalled() && engine.isTokenizerReady,
        estimatedSizeLabel = "317.4 MB",
        minRamGb = 4,
        supportedSourceCodes = supportedSourceLanguages(),
        supportedTargetCodes = supportedTargetLanguages(),
        availability = ModuleAvailability.ACTIVE_PHASE_1,
        notes = "Verified offline English → Telugu pipeline (Phase 3B ONNX Runtime Android + pure-Kotlin BPE tokenizer)."
    )

    override suspend fun translate(request: AdapterTranslationRequest): StudioResult<String> {
        if (!supportsPair(request.sourceLanguageCode, request.targetLanguageCode)) {
            return StudioResult.Error(
                message = "IndicTrans2 adapter does not currently support ${request.sourceLanguageCode} → ${request.targetLanguageCode}.",
                code = StudioErrorCode.UNSUPPORTED_MEDIA
            )
        }
        if (!isModelInstalled()) {
            return StudioResult.Error(
                message = "IndicTrans2 200M INT8 ONNX model is not downloaded yet. Open Model Manager (~317 MB).",
                code = StudioErrorCode.NOT_FOUND
            )
        }
        return engine.translateText(request.sourceText, request.maxNewTokens)
    }

    override fun cancel() = engine.requestCancel()

    override fun releaseResources() = engine.release()

    companion object {
        const val ADAPTER_ID = "indictrans2-en-indic-200m-int8"
    }
}

/**
 * Adapter B (PLANNED): Future multilingual offline NLLB-200 Distilled 600M ONNX adapter.
 *
 * Explicitly documents the **CC-BY-NC-4.0 (Non-Commercial)** license restriction on Meta NLLB-200
 * weights and never fabricates translations or claims the model is installed before verification.
 */
class NllbOfflineAdapter : TranslationModelAdapter {

    override fun supportedSourceLanguages(): Set<String> = PLANNED_SOURCES
    override fun supportedTargetLanguages(): Set<String> = PLANNED_TARGETS
    override fun isModelInstalled(): Boolean = false

    override fun getModelInfo(): SupportedModelAdapterInfo = SupportedModelAdapterInfo(
        adapterId = ADAPTER_ID,
        displayName = "NLLB-200 Distilled 600M (Planned Offline)",
        modelName = "facebook/nllb-200-distilled-600M",
        license = "CC-BY-NC-4.0 (Non-Commercial research license — verify before shipping)",
        isCommercialUseAllowed = false,
        isOffline = true,
        isInstalled = false,
        isRunnableNow = false,
        estimatedSizeLabel = "~600–900 MB (INT8 ONNX, unverified)",
        minRamGb = 6,
        supportedSourceCodes = supportedSourceLanguages(),
        supportedTargetCodes = supportedTargetLanguages(),
        availability = ModuleAvailability.PLANNED_PHASE_2,
        notes = "Extensible routing slot for future non-commercial multilingual offline pairs. Not downloaded or executed in Phase 3C."
    )

    override suspend fun translate(request: AdapterTranslationRequest): StudioResult<String> {
        if (!supportsPair(request.sourceLanguageCode, request.targetLanguageCode)) {
            return StudioResult.Error(
                message = "Language pair ${request.sourceLanguageCode} → ${request.targetLanguageCode} is not in the planned NLLB adapter subset.",
                code = StudioErrorCode.UNSUPPORTED_MEDIA
            )
        }
        return StudioResult.Error(
            message = "NLLB-200 offline adapter is planned only (requires CC-BY-NC-4.0 review, ONNX bundle verification, and 6 GB+ RAM).",
            code = StudioErrorCode.FEATURE_PLANNED
        )
    }

    override fun cancel() {}
    override fun releaseResources() {}

    companion object {
        const val ADAPTER_ID = "nllb-200-distilled-600m-planned"
        val PLANNED_SOURCES = setOf("eng_Latn", "hin_Deva", "tam_Taml", "kan_Knda", "mal_Mlym", "spa_Latn", "fra_Latn")
        val PLANNED_TARGETS = setOf("tel_Telu", "hin_Deva", "tam_Taml", "kan_Knda", "mal_Mlym", "eng_Latn")
    }
}

/**
 * Adapter C (OPTIONAL OPT-IN): Placeholder contract for a user-supplied self-hosted endpoint.
 * Zero hardcoded URLs, zero API keys, OFF by default, and never called silently.
 */
class OptionalCloudProviderAdapter(
    private val endpointProvider: () -> String = { "" },
    private val consentGrantedProvider: () -> Boolean = { false }
) : TranslationModelAdapter {

    override fun supportedSourceLanguages(): Set<String> = emptySet()
    override fun supportedTargetLanguages(): Set<String> = emptySet()
    override fun isModelInstalled(): Boolean = false

    override fun getModelInfo(): SupportedModelAdapterInfo = SupportedModelAdapterInfo(
        adapterId = ADAPTER_ID,
        displayName = "Optional User Cloud Provider (Opt-In Only)",
        modelName = "User-configured HTTPS endpoint (none configured)",
        license = "User-supplied provider terms",
        isCommercialUseAllowed = true,
        isOffline = false,
        isInstalled = endpointProvider().isNotBlank(),
        isRunnableNow = false,
        estimatedSizeLabel = "0 MB local (requires consent & network)",
        minRamGb = 2,
        supportedSourceCodes = emptySet(),
        supportedTargetCodes = emptySet(),
        availability = ModuleAvailability.OPTIONAL_FUTURE,
        notes = "Optional future extension. Never uploads dialogue without explicit per-project consent and a configured endpoint."
    )

    override suspend fun translate(request: AdapterTranslationRequest): StudioResult<String> {
        if (!consentGrantedProvider()) {
            return StudioResult.Error(
                message = "Cloud translation disabled: explicit user consent has not been granted.",
                code = StudioErrorCode.PERMISSION_DENIED
            )
        }
        if (endpointProvider().isBlank()) {
            return StudioResult.Error(
                message = "No optional cloud endpoint is configured. NOVA DUB remains 100% offline.",
                code = StudioErrorCode.FEATURE_PLANNED
            )
        }
        return StudioResult.Error(
            message = "Optional cloud translation provider protocol is reserved for future opt-in configuration.",
            code = StudioErrorCode.FEATURE_PLANNED
        )
    }

    override fun cancel() {}
    override fun releaseResources() {}

    companion object {
        const val ADAPTER_ID = "optional-cloud-provider"
    }
}

/**
 * Routes translation requests to the best compatible, runnable [TranslationModelAdapter].
 * Never claims unsupported language pairs are available.
 */
class TranslationAdapterRouter(
    private val adapters: List<TranslationModelAdapter>
) {
    fun listAdapterInfos(): List<SupportedModelAdapterInfo> = adapters.map { it.getModelInfo() }

    fun findAdapter(
        sourceCode: String,
        targetCode: String,
        requireInstalled: Boolean = false
    ): TranslationModelAdapter? {
        val matching = adapters.filter { it.supportsPair(sourceCode, targetCode) }
        if (matching.isEmpty()) return null
        return matching.firstOrNull { it.isModelInstalled() && it.getModelInfo().isRunnableNow }
            ?: matching.firstOrNull { !requireInstalled && it.isModelInstalled() }
            ?: if (!requireInstalled) matching.firstOrNull() else null
    }

    fun capabilitySummary(sourceCode: String, targetCode: String): String {
        val runnable = findAdapter(sourceCode, targetCode, requireInstalled = true)
        if (runnable != null) {
            return "${runnable.getModelInfo().displayName} · Offline Ready"
        }
        val planned = findAdapter(sourceCode, targetCode, requireInstalled = false)
        return when {
            planned != null && planned.getModelInfo().availability == ModuleAvailability.ACTIVE_PHASE_1 ->
                "${planned.getModelInfo().displayName} · Model Not Downloaded"
            planned != null ->
                "${planned.getModelInfo().displayName} · Planned (Not Runnable)"
            else ->
                "Unsupported pair ($sourceCode → $targetCode)"
        }
    }

    fun releaseAll() {
        adapters.forEach { runCatching { it.releaseResources() } }
    }
}
