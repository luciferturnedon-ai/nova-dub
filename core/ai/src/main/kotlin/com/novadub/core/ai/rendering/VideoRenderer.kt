package com.novadub.core.ai.rendering

import com.novadub.core.model.ExportSettings
import com.novadub.core.model.FfmpegLicenseProfile
import com.novadub.core.model.ModuleAvailability
import com.novadub.core.model.StudioErrorCode
import com.novadub.core.model.StudioResult

data class VideoRenderRequest(
    val projectId: String,
    val sourceVideoUri: String,
    val mixedTeluguAudioPath: String,
    val subtitleSrtPath: String?,
    val exportSettings: ExportSettings,
    val licenseProfile: FfmpegLicenseProfile,
    val outputPath: String
)

interface VideoRenderer {
    val engineName: String
    val availability: ModuleAvailability
    suspend fun render(
        request: VideoRenderRequest,
        onProgress: (Float) -> Unit
    ): StudioResult<String>
}

class FFmpegVideoRendererAdapter : VideoRenderer {
    override val engineName: String = "FFmpeg Video Renderer (1080p / 4K Planned)"
    override val availability: ModuleAvailability = ModuleAvailability.PLANNED_PHASE_2

    override suspend fun render(
        request: VideoRenderRequest,
        onProgress: (Float) -> Unit
    ): StudioResult<String> =
        StudioResult.Error(
            message = "1080p/4K video rendering requires native FFmpeg integration planned for Phase 2. Export presets and FFmpeg command preview are active now.",
            code = StudioErrorCode.FEATURE_PLANNED
        )
}
