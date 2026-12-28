package com.novadub.core.ai.translation

import com.novadub.core.model.LanguageRegister
import com.novadub.core.model.ModuleAvailability
import com.novadub.core.model.SourceLanguage
import com.novadub.core.model.StudioErrorCode
import com.novadub.core.model.StudioResult
import com.novadub.core.model.TargetLanguage

data class TranslationRequest(
    val segments: List<Pair<String, String>>, // segmentId to English text
    val sourceLanguage: SourceLanguage = SourceLanguage.ENGLISH_US,
    val targetLanguage: TargetLanguage = TargetLanguage.TELUGU_IN,
    val register: LanguageRegister = LanguageRegister.CINEMATIC,
    val preserveLineLength: Boolean = true
)

data class TranslatedLine(
    val segmentId: String,
    val sourceText: String,
    val teluguText: String
)

interface Translator {
    val engineName: String
    val availability: ModuleAvailability
    suspend fun translate(request: TranslationRequest): StudioResult<List<TranslatedLine>>
}

/**
 * Phase 1 adapter stub for AI4Bharat IndicTrans2 (English -> Telugu open-source NMT).
 */
class IndicTrans2TranslatorAdapter : Translator {
    override val engineName: String = "AI4Bharat IndicTrans2 (Planned)"
    override val availability: ModuleAvailability = ModuleAvailability.PLANNED_PHASE_2

    override suspend fun translate(request: TranslationRequest): StudioResult<List<TranslatedLine>> =
        StudioResult.Error(
            message = "Automated English-to-Telugu translation via AI4Bharat IndicTrans2 is planned for Phase 2. Manual Telugu translation editing works now.",
            code = StudioErrorCode.FEATURE_PLANNED
        )
}
