package com.novadub.core.ai.cloud

import com.novadub.core.model.ModuleAvailability
import com.novadub.core.model.StudioErrorCode
import com.novadub.core.model.StudioResult

data class CloudJobRequest(
    val projectId: String,
    val stageName: String,
    val endpointUrl: String,
    val userConsentGranted: Boolean,
    val globalConsentGranted: Boolean
)

/**
 * Optional hybrid cloud adapter.
 * Local processing must always remain available; uploads are strictly forbidden without explicit consent.
 */
interface CloudProcessingGateway {
    val providerName: String
    val availability: ModuleAvailability
    fun canUpload(globalConsent: Boolean, projectConsent: Boolean, endpointUrl: String): Boolean
    suspend fun submitJob(request: CloudJobRequest): StudioResult<String>
}

class DisabledCloudProcessingGateway : CloudProcessingGateway {
    override val providerName: String = "Optional Self-Hosted / Free-Tier Cloud Gateway (Disabled in Phase 1)"
    override val availability: ModuleAvailability = ModuleAvailability.OPTIONAL_FUTURE

    override fun canUpload(
        globalConsent: Boolean,
        projectConsent: Boolean,
        endpointUrl: String
    ): Boolean = globalConsent && projectConsent && endpointUrl.trim().startsWith("https://")

    override suspend fun submitJob(request: CloudJobRequest): StudioResult<String> {
        if (!request.globalConsentGranted || !request.userConsentGranted) {
            return StudioResult.Error(
                message = "Cloud upload blocked: explicit global and per-project user consent are both required.",
                code = StudioErrorCode.CONSENT_REQUIRED
            )
        }
        return StudioResult.Error(
            message = "Cloud processing is optional and intentionally disabled in Phase 1. No data was uploaded.",
            code = StudioErrorCode.FEATURE_PLANNED
        )
    }
}
