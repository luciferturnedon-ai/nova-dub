package com.novadub.core.data.repository

import android.content.Context
import android.content.SharedPreferences
import com.novadub.core.model.AppSettings
import com.novadub.core.model.ExportContainer
import com.novadub.core.model.ExportResolution
import com.novadub.core.model.FfmpegLicenseProfile
import com.novadub.core.model.ProcessingMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Local settings repository backed by Android SharedPreferences.
 * Contains zero hardcoded API keys and defaults to 100% local processing with cloud consent OFF.
 */
class SettingsRepository(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    fun update(transform: (AppSettings) -> AppSettings) {
        val next = transform(_settings.value)
        persist(next)
        _settings.value = next
    }

    fun resetToDefaults() {
        val defaults = AppSettings()
        persist(defaults)
        _settings.value = defaults
    }

    private fun loadSettings(): AppSettings = AppSettings(
        defaultProcessingMode = enumOrDefault(
            prefs.getString(KEY_PROCESSING_MODE, null),
            ProcessingMode.ON_DEVICE_LOCAL
        ),
        globalCloudUploadConsent = prefs.getBoolean(KEY_CLOUD_CONSENT, false),
        optionalCloudEndpoint = prefs.getString(KEY_CLOUD_ENDPOINT, "") ?: "",
        defaultExportResolution = enumOrDefault(
            prefs.getString(KEY_EXPORT_RESOLUTION, null),
            ExportResolution.FULL_HD_1080P
        ),
        defaultExportContainer = enumOrDefault(
            prefs.getString(KEY_EXPORT_CONTAINER, null),
            ExportContainer.MP4
        ),
        ffmpegLicenseProfile = enumOrDefault(
            prefs.getString(KEY_FFMPEG_LICENSE, null),
            FfmpegLicenseProfile.LGPL_COMPLIANT
        ),
        autoSaveEnabled = prefs.getBoolean(KEY_AUTO_SAVE, true),
        projectRecoveryPromptEnabled = prefs.getBoolean(KEY_RECOVERY_PROMPT, true),
        highContrastDarkMode = prefs.getBoolean(KEY_HIGH_CONTRAST, false),
        showPhase1Notices = prefs.getBoolean(KEY_SHOW_PHASE1_NOTICES, true)
    )

    private fun persist(value: AppSettings) {
        prefs.edit()
            .putString(KEY_PROCESSING_MODE, value.defaultProcessingMode.name)
            .putBoolean(KEY_CLOUD_CONSENT, value.globalCloudUploadConsent)
            .putString(KEY_CLOUD_ENDPOINT, value.optionalCloudEndpoint.trim())
            .putString(KEY_EXPORT_RESOLUTION, value.defaultExportResolution.name)
            .putString(KEY_EXPORT_CONTAINER, value.defaultExportContainer.name)
            .putString(KEY_FFMPEG_LICENSE, value.ffmpegLicenseProfile.name)
            .putBoolean(KEY_AUTO_SAVE, value.autoSaveEnabled)
            .putBoolean(KEY_RECOVERY_PROMPT, value.projectRecoveryPromptEnabled)
            .putBoolean(KEY_HIGH_CONTRAST, value.highContrastDarkMode)
            .putBoolean(KEY_SHOW_PHASE1_NOTICES, value.showPhase1Notices)
            .apply()
    }

    private inline fun <reified T : Enum<T>> enumOrDefault(raw: String?, fallback: T): T =
        runCatching { enumValueOf<T>(raw.orEmpty()) }.getOrDefault(fallback)

    companion object {
        private const val PREFS_NAME = "novadub_studio_settings"
        private const val KEY_PROCESSING_MODE = "default_processing_mode"
        private const val KEY_CLOUD_CONSENT = "global_cloud_upload_consent"
        private const val KEY_CLOUD_ENDPOINT = "optional_cloud_endpoint"
        private const val KEY_EXPORT_RESOLUTION = "default_export_resolution"
        private const val KEY_EXPORT_CONTAINER = "default_export_container"
        private const val KEY_FFMPEG_LICENSE = "ffmpeg_license_profile"
        private const val KEY_AUTO_SAVE = "auto_save_enabled"
        private const val KEY_RECOVERY_PROMPT = "project_recovery_prompt_enabled"
        private const val KEY_HIGH_CONTRAST = "high_contrast_dark_mode"
        private const val KEY_SHOW_PHASE1_NOTICES = "show_phase1_notices"
    }
}
