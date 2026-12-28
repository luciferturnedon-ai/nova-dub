package com.novadub.core.ai.ffmpeg

import com.novadub.core.model.ExportSettings
import com.novadub.core.model.ExportVideoCodec
import com.novadub.core.model.FfmpegLicenseProfile
import com.novadub.core.model.SubtitleMode

/**
 * Builds deterministic, inspectable FFmpeg command previews with explicit LGPL/GPL compliance checks.
 * No FFmpeg native binary is executed in Phase 1; this prepares and validates the Phase 2 render pipeline.
 */
object FfmpegCommandBuilder {

    fun isCodecAllowedForProfile(
        codec: ExportVideoCodec,
        profile: FfmpegLicenseProfile
    ): Boolean = when (profile) {
        FfmpegLicenseProfile.LGPL_COMPLIANT -> codec == ExportVideoCodec.H264_OPENH264
        FfmpegLicenseProfile.GPL_OPTIONAL -> true
    }

    fun effectiveVideoCodec(
        requested: ExportVideoCodec,
        profile: FfmpegLicenseProfile
    ): ExportVideoCodec = if (isCodecAllowedForProfile(requested, profile)) {
        requested
    } else {
        ExportVideoCodec.H264_OPENH264
    }

    fun buildAudioExtractionCommand(
        inputPath: String,
        outputWavPath: String,
        sampleRateHz: Int = 16_000
    ): String = listOf(
        "ffmpeg",
        "-y",
        "-i", quote(inputPath),
        "-vn",
        "-acodec", "pcm_s16le",
        "-ar", sampleRateHz.toString(),
        "-ac", "1",
        quote(outputWavPath)
    ).joinToString(" ")

    fun buildRenderCommand(
        inputVideoPath: String,
        teluguAudioPath: String,
        subtitleSrtPath: String?,
        outputPath: String,
        settings: ExportSettings,
        licenseProfile: FfmpegLicenseProfile
    ): String {
        val codec = effectiveVideoCodec(settings.videoCodec, licenseProfile)
        val origVol = (settings.originalAudioMixPercent / 100f).coerceIn(0f, 1.5f)
        val dubVol = (settings.teluguVoiceMixPercent / 100f).coerceIn(0f, 1.5f)
        val resolution = settings.resolution

        val args = mutableListOf(
            "ffmpeg",
            "-y",
            "-i", quote(inputVideoPath),
            "-i", quote(teluguAudioPath)
        )

        val includeSoftSub = subtitleSrtPath != null && settings.subtitleMode == SubtitleMode.SOFT_EMBEDDED
        if (includeSoftSub) {
            args.addAll(listOf("-i", quote(subtitleSrtPath!!)))
        }

        val filterParts = mutableListOf(
            "[0:a]volume=${"%.2f".format(origVol)}[orig]",
            "[1:a]volume=${"%.2f".format(dubVol)}[dub]",
            "[orig][dub]amix=inputs=2:duration=first:dropout_transition=2[aout]"
        )

        val videoFilter = if (subtitleSrtPath != null && settings.subtitleMode == SubtitleMode.BURN_IN) {
            "scale=${resolution.width}:${resolution.height}:force_original_aspect_ratio=decrease,subtitles='${escapeFilterPath(subtitleSrtPath)}'"
        } else {
            "scale=${resolution.width}:${resolution.height}:force_original_aspect_ratio=decrease"
        }

        args.addAll(
            listOf(
                "-filter_complex", quote(filterParts.joinToString(";")),
                "-map", "0:v:0",
                "-map", "[aout]"
            )
        )

        if (includeSoftSub) {
            args.addAll(
                listOf(
                    "-map", "2:s:0",
                    "-c:s", "mov_text",
                    "-metadata:s:s:0", "language=tel"
                )
            )
        }

        args.addAll(
            listOf(
                "-vf", quote(videoFilter),
                "-c:v", codec.ffmpegCodec,
                "-b:v", "${settings.bitrateMbps}M",
                "-r", settings.targetFrameRate.toString(),
                "-c:a", settings.audioCodec.ffmpegCodec,
                "-ar", "48000",
                "-metadata:s:a:0", "language=tel",
                "-movflags", "+faststart",
                quote(outputPath)
            )
        )

        return args.joinToString(" ")
    }

    private fun quote(value: String): String = "\"${value.replace("\"", "\\\"")}\""
    private fun escapeFilterPath(path: String): String = path.replace(":", "\\:").replace("'", "\\'")
}
