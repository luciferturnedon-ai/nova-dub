package com.novadub.core.ai

import com.novadub.core.ai.cloud.CloudJobRequest
import com.novadub.core.ai.cloud.DisabledCloudProcessingGateway
import com.novadub.core.ai.ffmpeg.FfmpegCommandBuilder
import com.novadub.core.ai.registry.PipelineRegistry
import com.novadub.core.ai.stt.SpeechRecognitionRequest
import com.novadub.core.ai.voice.DefaultCharacterVoiceAssigner
import com.novadub.core.model.ExportResolution
import com.novadub.core.model.ExportSettings
import com.novadub.core.model.ExportVideoCodec
import com.novadub.core.model.FfmpegLicenseProfile
import com.novadub.core.model.SourceLanguage
import com.novadub.core.model.SrtFormatter
import com.novadub.core.model.StudioErrorCode
import com.novadub.core.model.StudioResult
import com.novadub.core.model.SubtitleMode
import com.novadub.core.model.TranscriptSegment
import com.novadub.core.model.VoiceAssignment
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiModulesTest {

    @Test
    fun ffmpegCommandBuilder_enforcesLgplFallbackForGplCodecs() {
        val effective = FfmpegCommandBuilder.effectiveVideoCodec(
            requested = ExportVideoCodec.H265_X265,
            profile = FfmpegLicenseProfile.LGPL_COMPLIANT
        )
        assertEquals(ExportVideoCodec.H264_OPENH264, effective)

        val gplAllowed = FfmpegCommandBuilder.effectiveVideoCodec(
            requested = ExportVideoCodec.H265_X265,
            profile = FfmpegLicenseProfile.GPL_OPTIONAL
        )
        assertEquals(ExportVideoCodec.H265_X265, gplAllowed)
    }

    @Test
    fun ffmpegCommandBuilder_builds4kRenderCommandWithTeluguLanguageMetadata() {
        val cmd = FfmpegCommandBuilder.buildRenderCommand(
            inputVideoPath = "film.mp4",
            teluguAudioPath = "dub_te.wav",
            subtitleSrtPath = "subs_te.srt",
            outputPath = "out_4k.mp4",
            settings = ExportSettings(
                resolution = ExportResolution.ULTRA_HD_4K,
                videoCodec = ExportVideoCodec.H264_OPENH264,
                bitrateMbps = 35,
                subtitleMode = SubtitleMode.SOFT_EMBEDDED
            ),
            licenseProfile = FfmpegLicenseProfile.LGPL_COMPLIANT
        )
        assertTrue(cmd.contains("scale=3840:2160"))
        assertTrue(cmd.contains("libopenh264"))
        assertTrue(cmd.contains("language=tel"))
        assertTrue(cmd.contains("-b:v 35M"))
    }

    @Test
    fun cloudGateway_blocksUploadWithoutExplicitDualConsent() = runTest {
        val gateway = DisabledCloudProcessingGateway()
        assertFalse(gateway.canUpload(globalConsent = true, projectConsent = false, endpointUrl = "https://example.com"))
        assertFalse(gateway.canUpload(globalConsent = true, projectConsent = true, endpointUrl = "http://insecure.example.com"))

        val blocked = gateway.submitJob(
            CloudJobRequest("p1", "stt", "https://example.com", userConsentGranted = false, globalConsentGranted = true)
        )
        assertTrue(blocked is StudioResult.Error)
        assertEquals(StudioErrorCode.CONSENT_REQUIRED, (blocked as StudioResult.Error).code)
    }

    @Test
    fun whisperAdapter_returnsFeaturePlannedWithoutFakeOutput() = runTest {
        val registry = PipelineRegistry()
        val result = registry.speechRecognizer.transcribe(
            SpeechRecognitionRequest("p1", "audio.wav", SourceLanguage.ENGLISH_US)
        )
        assertTrue(result is StudioResult.Error)
        assertEquals(StudioErrorCode.FEATURE_PLANNED, (result as StudioResult.Error).code)
        assertFalse(registry.ttsEngine.supportsVoiceCloning)
    }

    @Test
    fun voiceAssigner_preservesLockedAssignmentsAndMapsNewSpeakers() {
        val assigner = DefaultCharacterVoiceAssigner()
        val catalog = PipelineRegistry.plannedTeluguVoiceCatalog()
        val locked = VoiceAssignment(
            id = "locked-1",
            projectId = "p1",
            speakerLabel = "Hero",
            voiceProfileId = catalog.last().id,
            voiceDisplayName = catalog.last().displayName,
            isLocked = true
        )
        val result = assigner.assignDefaultVoices(
            projectId = "p1",
            speakerLabels = listOf("Hero", "Narrator", "hero"),
            availableVoices = catalog,
            existingAssignments = listOf(locked)
        )
        assertEquals(2, result.size)
        assertEquals(locked.voiceProfileId, result.first { it.speakerLabel == "Hero" }.voiceProfileId)
        assertTrue(result.any { it.speakerLabel == "Narrator" })
    }

    @Test
    fun srtFormatter_formatsTeluguTargetAndTimestamps() {
        val srt = SrtFormatter.format(
            listOf(
                TranscriptSegment("1", "p1", 0, 1_500L, 4_250L, "Arjun", "Hello world", "హలో ప్రపంచం", "", 0L)
            ),
            useTeluguTarget = true
        )
        assertTrue(srt.contains("00:00:01,500 --> 00:00:04,250"))
        assertTrue(srt.contains("[Arjun] హలో ప్రపంచం"))
    }

    @Test
    fun jsonExporter_producesValidEscapedTranscriptJson() {
        val json = com.novadub.core.model.TranscriptJsonExporter.format(
            project = null,
            segments = listOf(
                TranscriptSegment("s1", "p1", 0, 1_000L, 3_500L, "Speaker 1", "He said \"hello\"", "", "line 1\nnote", 0L)
            )
        )
        assertTrue(json.contains("\"format\": \"novadub-transcript-v1\""))
        assertTrue(json.contains("\"segmentCount\": 1"))
        assertTrue(json.contains("He said \\\"hello\\\""))
        assertTrue(json.contains("line 1\\nnote"))
        assertTrue(json.contains("\"startTimestamp\": \"00:00:01,000\""))
    }

    @Test
    fun srtAndJsonExporters_matchExactSegmentCountAndFallbackOnBlankSource() {
        val segments = listOf(
            TranscriptSegment("s1", "p1", 0, 0L, 2_000L, "Speaker 1", "First line", "", "", 0L),
            TranscriptSegment("s2", "p1", 1, 2_100L, 4_500L, "Speaker 1", "", "రెండవ లైన్", "", 0L),
            TranscriptSegment("s3", "p1", 2, 5_000L, 7_250L, "Speaker 1", "Third line", "", "", 0L)
        )
        val srt = SrtFormatter.format(segments, useTeluguTarget = false)
        val cueBlocks = srt.trim().split(Regex("\\r?\\n\\r?\\n")).filter { it.isNotBlank() }
        assertEquals(3, cueBlocks.size)
        assertTrue(srt.contains("రెండవ లైన్"))
        assertTrue(srt.contains("00:00:05,000 --> 00:00:07,250"))

        val json = com.novadub.core.model.TranscriptJsonExporter.format(null, segments)
        assertTrue(json.contains("\"segmentCount\": 3"))
        assertEquals(3, Regex("\"id\":").findAll(json).count())
    }
}
