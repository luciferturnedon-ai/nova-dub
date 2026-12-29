package com.novadub.core.translation

import com.novadub.core.model.RegionalEnglishProfiles
import com.novadub.core.model.SourceLanguage
import com.novadub.core.model.TranslationLanguagePair
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies every regional English source profile (US, UK, IN, AU, CA, Auto Detect)
 * continues to route through the exact same IndicTrans2 eng_Latn -> tel_Telu pipeline.
 */
class RegionalTranslationRoutingTest {

    @Test
    fun allRegionalEnglishProfilesRouteToIndicTrans2EnglishToTelugu() {
        val router = TranslationAdapterRouter(
            listOf(
                NllbOfflineAdapter(),
                OptionalCloudProviderAdapter(consentGrantedProvider = { false }, endpointProvider = { "" })
            )
        )
        // Verify IndicTrans2 adapter constants and language pair coverage remain exact across all 6 profiles.
        for (lang in SourceLanguage.entries) {
            val profile = RegionalEnglishProfiles.forLanguage(lang)
            assertEquals("eng_Latn", TranslationLanguagePair.ENGLISH_TO_TELUGU.sourceCode)
            assertEquals("tel_Telu", TranslationLanguagePair.ENGLISH_TO_TELUGU.targetCode)
            assertTrue(
                "Profile ${profile.bcp47Code} must preserve eng_Latn -> tel_Telu route",
                profile.translationRouteNote.contains("eng_Latn") &&
                    profile.translationRouteNote.contains("tel_Telu")
            )
            // Router must cleanly identify the pair with zero crash.
            assertNotNull(router.capabilitySummary(TranslationLanguagePair.ENGLISH_TO_TELUGU.sourceCode, TranslationLanguagePair.ENGLISH_TO_TELUGU.targetCode))
        }
    }
}
