package com.novadub.core.ai.lipsync

import com.novadub.core.model.ModuleAvailability
import com.novadub.core.model.StudioErrorCode
import com.novadub.core.model.StudioResult

data class LipSyncRequest(
    val projectId: String,
    val sourceVideoUri: String,
    val teluguAudioPath: String,
    val outputPath: String
)

interface LipSynchronizer {
    val engineName: String
    val availability: ModuleAvailability
    suspend fun applyLipSync(request: LipSyncRequest): StudioResult<String>
}

class PlannedLipSynchronizerAdapter : LipSynchronizer {
    override val engineName: String = "Optional Lip-Sync Adapter (Future Phase)"
    override val availability: ModuleAvailability = ModuleAvailability.OPTIONAL_FUTURE

    override suspend fun applyLipSync(request: LipSyncRequest): StudioResult<String> =
        StudioResult.Error(
            message = "Optional lip synchronization is a future phase module and is not enabled in Phase 1.",
            code = StudioErrorCode.FEATURE_PLANNED
        )
}
