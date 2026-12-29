package com.novadub.core.model

/**
 * High-level project classification guiding recommended chunking and export defaults.
 */
enum class ContentType(val displayName: String, val description: String) {
    SHORT_VIDEO("Short Video", "Clips, reels, trailers, or scenes under 15 minutes"),
    FULL_LENGTH_MOVIE("Full-Length Movie", "Feature films or long episodes designed for segmented processing")
}

/**
 * Honest lifecycle states for a NOVA DUB project.
 * AI inference states are reserved for Phase 2+ and are never simulated in Phase 1.
 */
enum class ProjectStatus(val displayName: String, val isAttentionRequired: Boolean = false) {
    DRAFT("Draft"),
    MEDIA_IMPORTED("Media Imported"),
    READY_FOR_PIPELINE("Ready for Phase 2 AI"),
    EXPORT_CONFIGURED("Export Configured"),
    NEEDS_RECOVERY("Needs Recovery", isAttentionRequired = true),
    ERROR("Error", isAttentionRequired = true)
}

/**
 * Processing execution mode.
 * Local on-device processing is always available and selected by default.
 */
enum class ProcessingMode(val displayName: String, val description: String) {
    ON_DEVICE_LOCAL(
        "On-Device (Local)",
        "100% private processing on your tablet using open-source models. No video uploads."
    ),
    HYBRID_OPT_IN(
        "Hybrid (Optional Cloud)",
        "Local-first with optional user-configured cloud compute. Requires explicit consent before any upload."
    )
}

enum class SourceLanguage(
    val code: String,
    val displayName: String,
    val whisperLanguageCode: String = "en",
    val isAutoDetect: Boolean = false
) {
    ENGLISH_US("en-US", "English (United States)", "en"),
    ENGLISH_GB("en-GB", "English (United Kingdom)", "en"),
    ENGLISH_IN("en-IN", "English (India)", "en"),
    ENGLISH_AU("en-AU", "English (Australia)", "en"),
    ENGLISH_CA("en-CA", "English (Canada)", "en"),
    ENGLISH_AUTO("auto", "English (General / Auto Detect)", "auto", isAutoDetect = true)
}

enum class TargetLanguage(val code: String, val displayName: String, val nativeName: String) {
    TELUGU_IN("te-IN", "Telugu (India)", "తెలుగు")
}

enum class LanguageRegister(val displayName: String, val description: String) {
    CONVERSATIONAL("Conversational", "Natural everyday spoken Telugu for vlogs, shorts, and casual dialogue"),
    CINEMATIC("Cinematic / Dramatic", "Expressive film-dubbing phrasing suitable for movies and trailers"),
    FORMAL("Formal / Neutral", "Clear broadcast-style Telugu for documentaries and educational videos")
}

enum class ExportResolution(val label: String, val width: Int, val height: Int, val recommendedBitrateMbps: Int) {
    FULL_HD_1080P("1080p Full HD", 1920, 1080, 12),
    ULTRA_HD_4K("4K Ultra HD", 3840, 2160, 35)
}

enum class ExportContainer(val extension: String, val displayName: String, val mimeType: String) {
    MP4("mp4", "MP4 (MPEG-4)", "video/mp4"),
    MKV("mkv", "MKV (Matroska)", "video/x-matroska")
}

enum class ExportVideoCodec(val ffmpegCodec: String, val displayName: String, val licenseNote: String) {
    H264_OPENH264("libopenh264", "H.264 (OpenH264 / LGPL)", "LGPL-friendly default"),
    H264_X264("libx264", "H.264 (x264 / GPL)", "Requires GPL-compliant FFmpeg build"),
    H265_X265("libx265", "H.265 / HEVC (x265 / GPL)", "Requires GPL-compliant FFmpeg build")
}

enum class ExportAudioCodec(val ffmpegCodec: String, val displayName: String) {
    AAC("aac", "AAC (48 kHz Stereo)"),
    OPUS("libopus", "Opus (48 kHz Stereo)")
}

enum class SubtitleMode(val displayName: String) {
    SOFT_EMBEDDED("Soft Subtitles (Embedded Track)"),
    SIDE_CAR_SRT("Sidecar .SRT File"),
    BURN_IN("Burned-In Subtitles"),
    NONE("No Subtitles")
}

enum class FfmpegLicenseProfile(val displayName: String, val description: String) {
    LGPL_COMPLIANT(
        "LGPL Compliant (Recommended)",
        "Uses only LGPL FFmpeg components so NOVA DUB can remain cleanly modular."
    ),
    GPL_OPTIONAL(
        "GPL Optional Build",
        "Unlocks libx264/libx265 encoders if distributed under GPL-compatible terms."
    )
}

enum class ModuleAvailability(val label: String) {
    ACTIVE_PHASE_1("Active"),
    PLANNED_PHASE_2("Planned"),
    OPTIONAL_FUTURE("Optional")
}
