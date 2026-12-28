package com.novadub.core.model

/**
 * Per-segment English-to-Telugu translation lifecycle state persisted in Room.
 */
enum class TranslationStatus(val label: String) {
    PENDING("Pending"),
    TRANSLATED("Translated"),
    MANUAL("Edited"),
    FAILED("Failed"),
    SKIPPED("Skipped")
}

/**
 * Batch translation selection policy.
 */
enum class TranslationBatchMode(val displayName: String) {
    PENDING_AND_FAILED("Pending & Failed"),
    RETRY_FAILED_ONLY("Retry Failed Only"),
    FORCE_ALL("Re-translate All")
}

/**
 * FLORES-200 / IndicTrans2 language pair configuration.
 * Phase 3A locks the initial pair to English (eng_Latn) -> Telugu (tel_Telu).
 */
data class TranslationLanguagePair(
    val sourceCode: String = INDIC_ENGLISH_LATN,
    val targetCode: String = INDIC_TELUGU_TELU,
    val sourceDisplayName: String = "English (eng_Latn)",
    val targetDisplayName: String = "Telugu (tel_Telu · తెలుగు)"
) {
    companion object {
        const val INDIC_ENGLISH_LATN = "eng_Latn"
        const val INDIC_TELUGU_TELU = "tel_Telu"
        val ENGLISH_TO_TELUGU = TranslationLanguagePair()
    }
}

/**
 * Single downloadable artifact inside a multi-file IndicTrans2 ONNX bundle.
 */
data class ModelArtifactFile(
    val relativePath: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val sha256: String? = null
)

/**
 * Specification describing an IndicTrans2 translation model bundle stored outside the APK.
 */
data class TranslationModelSpec(
    val id: String,
    val displayName: String,
    val variant: String,
    val baseModel: String,
    val sourceRepoUrl: String,
    val license: String,
    val totalSizeBytes: Long,
    val recommendedFreeStorageBytes: Long,
    val minRamGb: Int,
    val recommendedRamGb: Int,
    val isGated: Boolean,
    val isAndroidOnnxReady: Boolean,
    val files: List<ModelArtifactFile>,
    val notes: String
) {
    val formattedSize: String
        get() = formatByteSize(totalSizeBytes)

    val formattedRequiredStorage: String
        get() = formatByteSize(recommendedFreeStorageBytes)
}

/**
 * Live local installation and download status of a translation model bundle.
 */
data class TranslationModelStatus(
    val spec: TranslationModelSpec,
    val isDownloaded: Boolean = false,
    val isVerified: Boolean = false,
    val isSelected: Boolean = false,
    val isLoadedInMemory: Boolean = false,
    val tokenizerReady: Boolean = false,
    val localDirPath: String? = null,
    val downloadedSizeBytes: Long = 0L,
    val isDownloading: Boolean = false,
    val downloadProgress: Float = 0f,
    val currentFileLabel: String = "",
    val errorMessage: String? = null
)
