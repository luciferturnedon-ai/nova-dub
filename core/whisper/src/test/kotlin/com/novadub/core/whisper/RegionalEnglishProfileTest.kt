package com.novadub.core.whisper

import com.novadub.core.model.RegionalEnglishProfiles
import com.novadub.core.model.RegionalTextNormalizer
import com.novadub.core.model.SourceLanguage
import com.novadub.core.model.TranscriptSegment
import com.novadub.core.model.TranslationLanguagePair
import com.novadub.core.model.WerCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests and text-normalization fixture evaluations for all 6 supported
 * English regional source profiles (en-US, en-GB, en-IN, en-AU, en-CA, auto).
 *
 * IMPORTANT: The WER metrics computed below measure deterministic text-normalization
 * distance between regional text fixtures and standardized English targets — they do
 * NOT represent real acoustic speech-to-text WER on physical tablet audio recordings.
 */
class RegionalEnglishProfileTest {

    private data class RegionalFixture(
        val language: SourceLanguage,
        val pairs: List<Pair<String, String>> // (standardizedReference, regionalSourceFixture)
    )

    private val fixtures = listOf(
        RegionalFixture(
            language = SourceLanguage.ENGLISH_US,
            pairs = listOf(
                "My favorite color is blue." to "My favorite color is blue.",
                "Meet me at the movie theater downtown." to "Meet me at the movie theater downtown.",
                "We parked near the apartment center." to "We parked near the apartment center.",
                "She didn't realize how late it was." to "She didn't realize how late it was."
            )
        ),
        RegionalFixture(
            language = SourceLanguage.ENGLISH_GB,
            pairs = listOf(
                "My favorite color is blue." to "My favourite colour is blue.",
                "The truck stopped outside my apartment." to "The lorry stopped outside my flat.",
                "We waited in line at the theater." to "We waited in queue at the theatre.",
                "Do you need gas before your vacation?" to "Do you need petrol before your holiday?",
                "She didn't realize our neighbor called." to "She didn't realise our neighbour called."
            )
        ),
        RegionalFixture(
            language = SourceLanguage.ENGLISH_IN,
            pairs = listOf(
                "They rescheduled earlier the meeting by two hours." to "They preponed the meeting by two hours.",
                "Please reply when you are back." to "Please revert back when you are back.",
                "He is out of town for a wedding." to "He is out of station for a wedding.",
                "The budget crossed ten million rupees." to "The budget crossed crore rupees.",
                "Please take the necessary action at the center." to "Please do the needful at the centre."
            )
        ),
        RegionalFixture(
            language = SourceLanguage.ENGLISH_AU,
            pairs = listOf(
                "See you this afternoon after breakfast." to "See you this arvo after brekkie.",
                "Stop at the gas station for gas." to "Stop at the servo for petrol.",
                "I think we have a lot of time." to "I reckon we have heaps of time.",
                "Bring cookies to the barbecue near the center." to "Bring biscuits to the barbie near the centre.",
                "She painted her favorite color." to "She painted her favourite colour."
            )
        ),
        RegionalFixture(
            language = SourceLanguage.ENGLISH_CA,
            pairs = listOf(
                "Wear your beanie near the theater." to "Wear your toque near the theatre.",
                "The restroom is inside the parking garage." to "The washroom is inside the parkade.",
                "My favorite color is gray." to "My favourite colour is grey.",
                "I left my sneakers near the center." to "I left my runners near the centre.",
                "Did you pay the electricity bill?" to "Did you pay the hydro bill?"
            )
        )
    )

    @Test
    fun allSixProfilesExistWithHonestSharedModelDisclaimers() {
        val all = RegionalEnglishProfiles.allProfiles()
        assertEquals(6, all.size)

        val expected = listOf(
            SourceLanguage.ENGLISH_US,
            SourceLanguage.ENGLISH_GB,
            SourceLanguage.ENGLISH_IN,
            SourceLanguage.ENGLISH_AU,
            SourceLanguage.ENGLISH_CA,
            SourceLanguage.ENGLISH_AUTO
        )
        assertEquals(expected, all.map { it.sourceLanguage })

        for (profile in all) {
            assertTrue(
                "Profile ${profile.bcp47Code} must honestly state it uses the single general English Whisper model",
                profile.modelLimitationNote.contains("not a separate regional acoustic model", ignoreCase = true)
            )
            assertTrue(
                "Profile ${profile.bcp47Code} must document IndicTrans2 English→Telugu routing",
                profile.translationRouteNote.contains("eng_Latn") &&
                    profile.translationRouteNote.contains("tel_Telu")
            )
        }
    }

    @Test
    fun autoDetectStaysAvailableAndResolvesSafelyOnEnglishOnlyModels() {
        val autoProfile = RegionalEnglishProfiles.forLanguage(SourceLanguage.ENGLISH_AUTO)
        assertTrue(autoProfile.sourceLanguage.isAutoDetect)
        assertEquals("auto", autoProfile.whisperLanguageArg)
        assertNull(autoProfile.effectiveInitialPrompt())

        // English-only .en GGML models (tiny.en / base.en) must safely receive "en" instead of "auto".
        assertEquals("en", autoProfile.effectiveWhisperLanguage("tiny.en"))
        assertEquals("en", autoProfile.effectiveWhisperLanguage("base.en"))
        // Hypothetical multilingual model keeps "auto".
        assertEquals("auto", autoProfile.effectiveWhisperLanguage("small"))

        // Explicit regional profiles carry concise non-empty initial_prompt hints.
        listOf(
            SourceLanguage.ENGLISH_US,
            SourceLanguage.ENGLISH_GB,
            SourceLanguage.ENGLISH_IN,
            SourceLanguage.ENGLISH_AU,
            SourceLanguage.ENGLISH_CA
        ).forEach { lang ->
            val p = RegionalEnglishProfiles.forLanguage(lang)
            assertEquals("en", p.effectiveWhisperLanguage("tiny.en"))
            assertFalse("Prompt should not be blank for $lang", p.effectiveInitialPrompt().isNullOrBlank())
        }
    }

    @Test
    fun normalizationIsNonDestructivePreservesMetadataAndSkipsTags() {
        val ukProfile = RegionalEnglishProfiles.forLanguage(SourceLanguage.ENGLISH_GB)
        val segments = listOf(
            TranscriptSegment(
                id = "seg-1",
                projectId = "proj-1",
                orderIndex = 0,
                startMs = 1_250L,
                endMs = 4_800L,
                speakerLabel = "Speaker 2",
                sourceText = "The Colour of my flat is grey.",
                updatedAtEpochMs = 1_000L
            ),
            TranscriptSegment(
                id = "seg-2",
                projectId = "proj-1",
                orderIndex = 1,
                startMs = 5_000L,
                endMs = 7_500L,
                speakerLabel = "Narrator",
                sourceText = "[MUSIC]",
                updatedAtEpochMs = 1_000L
            )
        )

        val suggestions = RegionalTextNormalizer.toAsrSuggestions(segments, ukProfile)
        assertEquals(1, suggestions.size)

        val sug = suggestions.first()
        assertEquals("seg-1", sug.segmentId)
        assertEquals("The Colour of my flat is grey.", sug.originalText)
        assertEquals("The Color of my apartment is gray.", sug.suggestedText)

        // Original segment object and all metadata remain untouched.
        assertEquals("The Colour of my flat is grey.", segments[0].sourceText)
        assertEquals(1_250L, segments[0].startMs)
        assertEquals(4_800L, segments[0].endMs)
        assertEquals("Speaker 2", segments[0].speakerLabel)
        assertEquals(0, segments[0].orderIndex)
        assertEquals("[MUSIC]", segments[1].sourceText)

        // Dismissed suggestions are suppressed cleanly.
        assertTrue(RegionalTextNormalizer.toAsrSuggestions(segments, ukProfile, dismissedIds = setOf(sug.id)).isEmpty())
    }

    @Test
    fun werCalculatorMatchesExactLevenshteinDefinitions() {
        val identical = WerCalculator.compute("Hello, world!", "hello world")
        assertEquals(0.0, identical.werPercent, 0.001)
        assertEquals(0, identical.totalErrors)

        val sub = WerCalculator.compute("the quick brown fox", "the fast brown fox")
        assertEquals(4, sub.referenceWordCount)
        assertEquals(1, sub.substitutions)
        assertEquals(0, sub.deletions)
        assertEquals(0, sub.insertions)
        assertEquals(25.0, sub.werPercent, 0.001)

        val delIns = WerCalculator.compute("one two three four", "one three four five")
        assertEquals(0, delIns.substitutions)
        assertEquals(1, delIns.deletions)
        assertEquals(1, delIns.insertions)
        assertEquals(50.0, delIns.werPercent, 0.001)
    }

    @Test
    fun regionalTextFixtureWerImprovesOrStaysZeroAfterNormalization() {
        for (fixture in fixtures) {
            val profile = RegionalEnglishProfiles.forLanguage(fixture.language)
            val rawWer = WerCalculator.computeCorpus(fixture.pairs)
            val normalizedPairs = fixture.pairs.map { (ref, regional) ->
                ref to RegionalTextNormalizer.preview(regional, profile).normalizedText
            }
            val normWer = WerCalculator.computeCorpus(normalizedPairs)

            println(
                "REGIONAL_FIXTURE_WER[${profile.bcp47Code}]: raw=${"%.2f".format(rawWer.werPercent)}% " +
                    "(S=${rawWer.substitutions},D=${rawWer.deletions},I=${rawWer.insertions}/${rawWer.referenceWordCount}) " +
                    "-> normalized=${"%.2f".format(normWer.werPercent)}% " +
                    "(S=${normWer.substitutions},D=${normWer.deletions},I=${normWer.insertions}/${normWer.referenceWordCount})"
            )

            assertTrue(
                "Normalized fixture WER must not worsen raw WER for ${profile.bcp47Code}",
                normWer.werPercent <= rawWer.werPercent
            )
            if (fixture.language != SourceLanguage.ENGLISH_IN) {
                assertEquals(
                    "All ${profile.bcp47Code} fixture entries should normalize cleanly to 0% fixture WER",
                    0.0,
                    normWer.werPercent,
                    0.001
                )
            } else {
                // IN fixture checks both exact normalization and idiom handling ("crore rupees" -> "ten million rupees").
                assertEquals(0.0, normWer.werPercent, 0.001)
            }
        }
    }

    @Test
    fun allSixProfilesKeepEnglishToTeluguTranslationPair() {
        val pair = TranslationLanguagePair.ENGLISH_TO_TELUGU
        assertEquals("eng_Latn", pair.sourceCode)
        assertEquals("tel_Telu", pair.targetCode)
        assertTrue(RegionalEnglishProfiles.allProfiles().all {
            it.translationRouteNote.contains(pair.sourceCode) &&
                it.translationRouteNote.contains(pair.targetCode)
        })
    }
}
