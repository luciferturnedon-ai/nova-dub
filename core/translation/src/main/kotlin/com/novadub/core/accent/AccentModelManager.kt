package com.novadub.core.accent

import android.content.Context
import android.net.Uri
import com.novadub.core.model.AccentCategory
import com.novadub.core.model.AccentConfidenceTier
import com.novadub.core.model.AccentDetectionConfig
import com.novadub.core.model.AccentDetectionResult
import com.novadub.core.model.AccentDetectionStatus
import com.novadub.core.model.AccentModelSpec
import com.novadub.core.model.AccentModelStatus
import com.novadub.core.model.SourceLanguage
import com.novadub.core.model.StudioErrorCode
import com.novadub.core.model.StudioResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * App-private manager for open-source offline English accent classification ONNX models,
 * configurable Phase 3D confidence thresholds, and per-project cached detection results.
 *
 * - Never bundles large model files in the APK.
 * - Never fabricates unhosted download URLs or checksums.
 * - Supports importing a user-supplied/exported `.onnx` model directly into app-private storage.
 * - Caches detection results per `(projectId, wavSize, wavLastModified, modelId, config)` so
 *   long movies are never unnecessarily re-classified.
 */
class AccentModelManager(
    context: Context,
    private val onBeforeDelete: () -> Unit = {}
) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val modelsDir = File(appContext.filesDir, "accent_models").apply { mkdirs() }

    private val _modelStatuses = MutableStateFlow(buildStatuses())
    val modelStatuses: StateFlow<List<AccentModelStatus>> = _modelStatuses.asStateFlow()

    private val _config = MutableStateFlow(loadConfig())
    val config: StateFlow<AccentDetectionConfig> = _config.asStateFlow()

    fun refresh() {
        _modelStatuses.value = buildStatuses()
    }

    fun getSelectedModelId(): String =
        prefs.getString(KEY_SELECTED_MODEL, null) ?: DEFAULT_MODEL_ID

    fun selectModel(modelId: String) {
        if (CATALOG.any { it.id == modelId }) {
            prefs.edit().putString(KEY_SELECTED_MODEL, modelId).apply()
            refresh()
        }
    }

    fun getImportedModelFile(modelId: String = getSelectedModelId()): File? {
        val spec = CATALOG.firstOrNull { it.id == modelId } ?: return null
        val file = File(modelsDir, "${spec.id}.onnx")
        return file.takeIf { it.exists() && it.length() > MIN_ONNX_BYTES }
    }

    fun getAnyInstalledModel(): Pair<AccentModelSpec, File>? {
        val selected = CATALOG.firstOrNull { it.id == getSelectedModelId() }
        if (selected != null) {
            getImportedModelFile(selected.id)?.let { return selected to it }
        }
        for (spec in CATALOG) {
            getImportedModelFile(spec.id)?.let { return spec to it }
        }
        return null
    }

    fun isAutoDetectEnabled(): Boolean =
        prefs.getBoolean(KEY_AUTO_ACCENT_ENABLED, true)

    fun setAutoDetectEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_ACCENT_ENABLED, enabled).apply()
    }

    fun updateConfig(newConfig: AccentDetectionConfig) {
        val clean = newConfig.sanitized()
        prefs.edit()
            .putFloat(KEY_CFG_HIGH, clean.highConfidenceThreshold)
            .putFloat(KEY_CFG_MED, clean.mediumConfidenceThreshold)
            .putFloat(KEY_CFG_MARGIN, clean.minMarginForAutoSelect)
            .putFloat(KEY_CFG_OOS, clean.maxOutOfSetProbability)
            .putFloat(KEY_CFG_MIXED, clean.maxMixedAccentDisagreementRatio)
            .putFloat(KEY_CFG_MIN_SPEECH, clean.minSpeechRatio)
            .putFloat(KEY_CFG_MIN_SNR, clean.minSnrDb.toFloat())
            .apply()
        _config.value = clean
    }

    private fun loadConfig(): AccentDetectionConfig = AccentDetectionConfig(
        highConfidenceThreshold = prefs.getFloat(KEY_CFG_HIGH, 0.78f),
        mediumConfidenceThreshold = prefs.getFloat(KEY_CFG_MED, 0.45f),
        minMarginForAutoSelect = prefs.getFloat(KEY_CFG_MARGIN, 0.15f),
        maxOutOfSetProbability = prefs.getFloat(KEY_CFG_OOS, 0.35f),
        maxMixedAccentDisagreementRatio = prefs.getFloat(KEY_CFG_MIXED, 0.35f),
        minSpeechRatio = prefs.getFloat(KEY_CFG_MIN_SPEECH, 0.25f),
        minSnrDb = prefs.getFloat(KEY_CFG_MIN_SNR, 6.0f).toDouble()
    ).sanitized()

    /**
     * Imports a local `.onnx` accent classifier model chosen by the user via Storage Access Framework.
     * Computes and persists SHA-256 digest in app-private storage.
     */
    suspend fun importLocalOnnxModel(modelId: String, uri: Uri): StudioResult<AccentModelStatus> =
        withContext(Dispatchers.IO) {
            val spec = CATALOG.firstOrNull { it.id == modelId }
                ?: return@withContext StudioResult.Error(
                    message = "Unknown accent model ID: $modelId",
                    code = StudioErrorCode.NOT_FOUND
                )
            val tempFile = File(modelsDir, "${spec.id}.onnx.tmp")
            val targetFile = File(modelsDir, "${spec.id}.onnx")
            try {
                val input = appContext.contentResolver.openInputStream(uri)
                    ?: return@withContext StudioResult.Error(
                        message = "Could not open the selected ONNX file.",
                        code = StudioErrorCode.FILE_UNAVAILABLE
                    )
                val digest = MessageDigest.getInstance("SHA-256")
                var total = 0L
                input.use { src ->
                    FileOutputStream(tempFile).use { dst ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = src.read(buffer)
                            if (read <= 0) break
                            dst.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            total += read
                        }
                        dst.flush()
                    }
                }
                if (total < MIN_ONNX_BYTES) {
                    tempFile.delete()
                    return@withContext StudioResult.Error(
                        message = "Selected file is too small ($total bytes) to be a valid ONNX accent model.",
                        code = StudioErrorCode.VALIDATION_FAILED
                    )
                }
                onBeforeDelete()
                if (targetFile.exists()) targetFile.delete()
                if (!tempFile.renameTo(targetFile)) {
                    tempFile.copyTo(targetFile, overwrite = true)
                    tempFile.delete()
                }
                val sha = digest.digest().joinToString("") { "%02x".format(it) }
                prefs.edit()
                    .putString(shaKey(spec.id), sha)
                    .putString(KEY_SELECTED_MODEL, spec.id)
                    .apply()
                refresh()
                val status = _modelStatuses.value.first { it.spec.id == spec.id }
                StudioResult.Success(status)
            } catch (ex: Exception) {
                tempFile.delete()
                StudioResult.Error(
                    message = ex.message ?: "Failed to import ONNX accent model.",
                    code = StudioErrorCode.UNKNOWN,
                    cause = ex
                )
            }
        }

    fun deleteModel(modelId: String): StudioResult<Unit> {
        val spec = CATALOG.firstOrNull { it.id == modelId }
            ?: return StudioResult.Error("Unknown accent model ID: $modelId", StudioErrorCode.NOT_FOUND)
        return try {
            onBeforeDelete()
            val file = File(modelsDir, "${spec.id}.onnx")
            if (file.exists()) file.delete()
            prefs.edit().remove(shaKey(spec.id)).apply()
            refresh()
            StudioResult.Success(Unit)
        } catch (ex: Exception) {
            StudioResult.Error(ex.message ?: "Failed to delete accent model.", StudioErrorCode.UNKNOWN, ex)
        }
    }

    // --- Per-project cached detection result keyed by WAV + model + thresholds ---

    fun cacheSignature(wavFile: File, modelId: String?, config: AccentDetectionConfig): String {
        val c = config.sanitized()
        return "${wavFile.length()}:${wavFile.lastModified()}:${modelId ?: "none"}:${c.highConfidenceThreshold}:${c.mediumConfidenceThreshold}:${c.minMarginForAutoSelect}"
    }

    fun getCachedResult(projectId: String, wavFile: File, modelId: String?, config: AccentDetectionConfig): AccentDetectionResult? {
        val prefix = "cache_${projectId}_"
        val storedSig = prefs.getString("${prefix}sig", null) ?: return null
        val expectedSig = cacheSignature(wavFile, modelId, config)
        if (storedSig != expectedSig) return null

        val statusName = prefs.getString("${prefix}status", null) ?: return null
        val tierName = prefs.getString("${prefix}tier", null) ?: return null
        val langName = prefs.getString("${prefix}lang", null) ?: return null
        val status = runCatching { AccentDetectionStatus.valueOf(statusName) }.getOrNull() ?: return null
        val tier = runCatching { AccentConfidenceTier.valueOf(tierName) }.getOrNull() ?: return null
        val lang = runCatching { SourceLanguage.valueOf(langName) }.getOrDefault(SourceLanguage.ENGLISH_AUTO)
        val detected = prefs.getString("${prefix}accent", null)?.let { name ->
            runCatching { AccentCategory.valueOf(name) }.getOrNull()
        }
        val confidence = prefs.getFloat("${prefix}conf", 0f)
        val outOfSet = prefs.getFloat("${prefix}oos", 0f)
        val reason = prefs.getString("${prefix}reason", "").orEmpty()
        val scoresRaw = prefs.getString("${prefix}scores", "").orEmpty()
        val scores = parseScores(scoresRaw)
        val topTwo = scores.entries.sortedByDescending { it.value }.take(2).map { it.key to it.value }
        val analyzedAt = prefs.getLong("${prefix}ts", 0L)

        return AccentDetectionResult(
            status = status,
            confidenceTier = tier,
            detectedAccent = detected,
            recommendedSourceLanguage = lang,
            confidence = confidence,
            categoryScores = scores,
            outOfSetProbability = outOfSet,
            topTwoCandidates = topTwo,
            modelId = modelId,
            isCachedResult = true,
            reason = reason,
            analyzedAtEpochMs = analyzedAt
        )
    }

    fun saveCachedResult(projectId: String, wavFile: File, modelId: String?, config: AccentDetectionConfig, result: AccentDetectionResult) {
        val prefix = "cache_${projectId}_"
        val scoresEncoded = result.categoryScores.entries.joinToString(",") { "${it.key.name}:${it.value}" }
        prefs.edit()
            .putString("${prefix}sig", cacheSignature(wavFile, modelId, config))
            .putString("${prefix}status", result.status.name)
            .putString("${prefix}tier", result.confidenceTier.name)
            .putString("${prefix}lang", result.recommendedSourceLanguage.name)
            .putString("${prefix}accent", result.detectedAccent?.name)
            .putFloat("${prefix}conf", result.confidence)
            .putFloat("${prefix}oos", result.outOfSetProbability)
            .putString("${prefix}reason", result.reason)
            .putString("${prefix}scores", scoresEncoded)
            .putLong("${prefix}ts", result.analyzedAtEpochMs)
            .apply()
    }

    fun clearCachedResult(projectId: String) {
        val prefix = "cache_${projectId}_"
        val editor = prefs.edit()
        listOf("sig", "status", "tier", "lang", "accent", "conf", "oos", "reason", "scores", "ts")
            .forEach { editor.remove("$prefix$it") }
        editor.apply()
    }

    private fun parseScores(raw: String): Map<AccentCategory, Float> {
        if (raw.isBlank()) return emptyMap()
        val map = mutableMapOf<AccentCategory, Float>()
        raw.split(",").forEach { pair ->
            val parts = pair.split(":")
            if (parts.size == 2) {
                val cat = runCatching { AccentCategory.valueOf(parts[0]) }.getOrNull()
                val value = parts[1].toFloatOrNull()
                if (cat != null && value != null) map[cat] = value
            }
        }
        return map
    }

    private fun buildStatuses(): List<AccentModelStatus> {
        val selected = getSelectedModelId()
        return CATALOG.map { spec ->
            val file = File(modelsDir, "${spec.id}.onnx")
            val exists = file.exists() && file.length() > MIN_ONNX_BYTES
            AccentModelStatus(
                spec = spec,
                isOnnxImported = exists,
                isSelected = selected == spec.id,
                localPath = if (exists) file.absolutePath else null,
                actualSizeBytes = if (exists) file.length() else 0L,
                sha256Hex = if (exists) prefs.getString(shaKey(spec.id), null) ?: computeSha256(file) else null
            )
        }
    }

    private fun computeSha256(file: File): String? = runCatching {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { fis ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = fis.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()

    private fun shaKey(modelId: String) = "sha256_$modelId"

    companion object {
        private const val PREFS_NAME = "novadub_accent_models"
        private const val KEY_SELECTED_MODEL = "selected_accent_model"
        private const val KEY_AUTO_ACCENT_ENABLED = "auto_accent_enabled"
        private const val KEY_CFG_HIGH = "cfg_high_threshold"
        private const val KEY_CFG_MED = "cfg_med_threshold"
        private const val KEY_CFG_MARGIN = "cfg_margin"
        private const val KEY_CFG_OOS = "cfg_oos_max"
        private const val KEY_CFG_MIXED = "cfg_mixed_max"
        private const val KEY_CFG_MIN_SPEECH = "cfg_min_speech"
        private const val KEY_CFG_MIN_SNR = "cfg_min_snr"
        private const val MIN_ONNX_BYTES = 1024L

        const val DEFAULT_MODEL_ID = "commonaccent-ecapa-en"
        const val WAV2VEC2_MODEL_ID = "wav2vec2-english-accents"

        /** Official 16-class label order from Jzuluaga/accent-id-commonaccent_ecapa/accent_encoder.txt. */
        val COMMON_ACCENT_16_LABELS = listOf(
            "england", "us", "canada", "australia", "indian",
            "scotland", "ireland", "african", "malaysia", "newzealand",
            "southatlandtic", "bermuda", "philippines", "hongkong", "wales", "singapore"
        )

        /** Official 5-class label order from dima806/english_accents_classification/config.json. */
        val WAV2VEC2_5_LABELS = listOf(
            "us", "england", "indian", "australia", "canada"
        )

        val CATALOG: List<AccentModelSpec> = listOf(
            AccentModelSpec(
                id = DEFAULT_MODEL_ID,
                name = "CommonAccent ECAPA-TDNN (English 16-class)",
                architecture = "SpeechBrain ECAPA-TDNN (80-mel Fbank → 192-d embedding → cosine classifier)",
                license = "MIT",
                repoUrl = "https://huggingface.co/Jzuluaga/accent-id-commonaccent_ecapa",
                upstreamCheckpointBytes = 83_326_447L,
                labelCount = 16,
                supportsOutOfSetRejection = true,
                isRecommended = true,
                inputKind = "fbank_80",
                publishedNote = "Includes all 5 target accents (us, england, indian, australia, canada) plus 11 other English accents for out-of-set uncertainty rejection.",
                limitationNote = "Upstream repository publishes PyTorch .ckpt files (not pre-exported ONNX). Export to ONNX and import locally via Model Manager to enable neural inference."
            ),
            AccentModelSpec(
                id = WAV2VEC2_MODEL_ID,
                name = "Wav2Vec2 English Accents (5-class)",
                architecture = "facebook/wav2vec2-base-960h sequence classifier (raw 16 kHz PCM)",
                license = "Apache-2.0",
                repoUrl = "https://huggingface.co/dima806/english_accents_classification",
                upstreamCheckpointBytes = 378_305_396L,
                labelCount = 5,
                supportsOutOfSetRejection = false,
                isRecommended = false,
                inputKind = "waveform_16k",
                publishedNote = "Exact 5-label set (us, england, indian, australia, canada) accepting zero-mean unit-variance 16 kHz mono audio.",
                limitationNote = "Published model card reports 52.2% overall accuracy and severe class imbalance (US recall 1.5%, AU recall 3.8%, England recall 91.2%) plus no pre-exported ONNX. Use only for experimentation."
            )
        )
    }
}
