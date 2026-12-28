package com.novadub.core.translation

import android.content.Context
import android.os.StatFs
import com.novadub.core.model.ModelArtifactFile
import com.novadub.core.model.StudioErrorCode
import com.novadub.core.model.StudioResult
import com.novadub.core.model.TranslationModelSpec
import com.novadub.core.model.TranslationModelStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Manages app-private IndicTrans2 200M translation bundles stored outside the APK.
 *
 * - Never bundles large model files inside the debug/release APK.
 * - Downloads ONLY after explicit user confirmation.
 * - Enforces free-storage guard (`bundleSize + 300 MB` buffer).
 * - Verifies SHA-256 digests on every LFS binary that publishes a checksum.
 * - Supports cancellation, partial-file cleanup, and deletion.
 */
class IndicTrans2ModelManager(
    context: Context,
    private val onBeforeDelete: ((String) -> Unit)? = null
) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val modelsRoot = File(appContext.filesDir, "translation_models").apply { mkdirs() }
    @Volatile
    private var activeDownloadModelId: String? = null

    private val _modelStatuses = MutableStateFlow(buildStatuses())
    val modelStatuses: StateFlow<List<TranslationModelStatus>> = _modelStatuses.asStateFlow()

    fun availableStorageBytes(): Long = runCatching {
        StatFs(modelsRoot.path).availableBytes
    }.getOrDefault(0L)

    fun modelDirectory(spec: TranslationModelSpec): File = File(modelsRoot, spec.id)

    fun getSelectedModelId(): String =
        prefs.getString(KEY_SELECTED_MODEL, null) ?: DEFAULT_ONNX_MODEL_ID

    fun getSpec(modelId: String): TranslationModelSpec? =
        CATALOG.firstOrNull { it.id == modelId }

    fun isModelComplete(modelId: String = getSelectedModelId()): Boolean {
        val spec = getSpec(modelId) ?: return false
        if (!spec.isAndroidOnnxReady || spec.files.isEmpty()) return false
        val dir = modelDirectory(spec)
        return spec.files.all { artifact ->
            val file = File(dir, artifact.relativePath)
            file.exists() && file.length() > 0L && (artifact.sizeBytes <= 0L || file.length() == artifact.sizeBytes)
        }
    }

    fun getInstalledModelDir(modelId: String = getSelectedModelId()): File? {
        val spec = getSpec(modelId) ?: return null
        return if (isModelComplete(modelId)) modelDirectory(spec) else null
    }

    fun selectModel(modelId: String) {
        val spec = getSpec(modelId) ?: return
        if (!spec.isAndroidOnnxReady) return
        prefs.edit().putString(KEY_SELECTED_MODEL, modelId).apply()
        refresh()
    }

    fun refresh(isLoadedModelId: String? = null, tokenizerReady: Boolean = false) {
        val previous = _modelStatuses.value.associateBy { it.spec.id }
        val selected = getSelectedModelId()
        _modelStatuses.value = CATALOG.map { spec ->
            val prev = previous[spec.id]
            val dir = modelDirectory(spec)
            val downloadedBytes = if (dir.exists()) {
                spec.files.sumOf { File(dir, it.relativePath).takeIf { f -> f.exists() }?.length() ?: 0L }
            } else 0L
            val complete = isModelComplete(spec.id)
            TranslationModelStatus(
                spec = spec,
                isDownloaded = complete,
                isVerified = complete && prefs.getBoolean(verifiedKey(spec.id), false),
                isSelected = spec.id == selected,
                isLoadedInMemory = isLoadedModelId == spec.id,
                tokenizerReady = tokenizerReady,
                localDirPath = if (complete) dir.absolutePath else null,
                downloadedSizeBytes = if (prev?.isDownloading == true) prev.downloadedSizeBytes else downloadedBytes,
                isDownloading = prev?.isDownloading == true,
                downloadProgress = if (prev?.isDownloading == true) prev.downloadProgress else if (complete) 1f else 0f,
                currentFileLabel = prev?.currentFileLabel.orEmpty(),
                errorMessage = if (complete) null else prev?.errorMessage
            )
        }
    }

    suspend fun downloadModelBundle(
        modelId: String = DEFAULT_ONNX_MODEL_ID,
        onProgress: (fraction: Float, downloadedBytes: Long, totalBytes: Long, currentFile: String) -> Unit = { _, _, _, _ -> }
    ): StudioResult<File> = withContext(Dispatchers.IO) {
        val spec = getSpec(modelId)
            ?: return@withContext StudioResult.Error("Unknown translation model: $modelId", StudioErrorCode.NOT_FOUND)
        if (!spec.isAndroidOnnxReady) {
            return@withContext StudioResult.Error(
                "This PyTorch reference checkpoint is gated and cannot run directly on Android. Select the ONNX INT8 bundle instead.",
                StudioErrorCode.UNSUPPORTED_MEDIA
            )
        }

        val freeBytes = availableStorageBytes()
        if (freeBytes < spec.recommendedFreeStorageBytes) {
            val needMb = spec.recommendedFreeStorageBytes / (1024 * 1024)
            val freeMb = freeBytes / (1024 * 1024)
            val msg = "Insufficient storage: IndicTrans2 ONNX INT8 requires at least ${needMb} MB free (${freeMb} MB available)."
            updateStatus(modelId) { it.copy(errorMessage = msg, isDownloading = false) }
            return@withContext StudioResult.Error(msg, StudioErrorCode.FILE_UNAVAILABLE)
        }

        val targetDir = modelDirectory(spec).apply { mkdirs() }
        val totalExpectedBytes = spec.files.sumOf { it.sizeBytes }.coerceAtLeast(spec.totalSizeBytes)
        var cumulativeDownloaded = 0L

        activeDownloadModelId = modelId
        updateStatus(modelId) {
            it.copy(isDownloading = true, downloadProgress = 0f, downloadedSizeBytes = 0L, errorMessage = null, currentFileLabel = "Preparing…")
        }

        try {
            for (artifact in spec.files) {
                currentCoroutineContext().ensureActive()
                val dest = File(targetDir, artifact.relativePath)
                dest.parentFile?.mkdirs()

                if (dest.exists() && artifact.sizeBytes > 0L && dest.length() == artifact.sizeBytes) {
                    cumulativeDownloaded += dest.length()
                    continue
                }

                val part = File(targetDir, "${artifact.relativePath}.part")
                if (part.exists()) part.delete()

                var connection: HttpURLConnection? = null
                try {
                    connection = openFollowingRedirects(artifact.downloadUrl)
                    val code = connection.responseCode
                    if (code !in 200..299) {
                        throw IllegalStateException("HTTP $code while downloading ${artifact.relativePath}.")
                    }

                    val digest = if (!artifact.sha256.isNullOrBlank()) MessageDigest.getInstance("SHA-256") else null
                    var fileBytes = 0L
                    var lastPct = -1

                    BufferedInputStream(connection.inputStream, 64 * 1024).use { input ->
                        FileOutputStream(part).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                digest?.update(buffer, 0, read)
                                fileBytes += read

                                val totalNow = cumulativeDownloaded + fileBytes
                                val pct = ((totalNow.toDouble() / totalExpectedBytes.toDouble()) * 100.0).toInt().coerceIn(0, 100)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    val frac = (totalNow.toFloat() / totalExpectedBytes.toFloat()).coerceIn(0f, 1f)
                                    updateStatus(modelId) {
                                        it.copy(
                                            isDownloading = true,
                                            downloadProgress = frac,
                                            downloadedSizeBytes = totalNow,
                                            currentFileLabel = artifact.relativePath
                                        )
                                    }
                                    onProgress(frac, totalNow, totalExpectedBytes, artifact.relativePath)
                                }
                            }
                            output.fd.sync()
                        }
                    }

                    if (digest != null) {
                        val actual = digest.digest().joinToString("") { "%02x".format(it) }
                        if (!actual.equals(artifact.sha256, ignoreCase = true)) {
                            part.delete()
                            throw IllegalStateException(
                                "SHA-256 mismatch for ${artifact.relativePath}. Expected ${artifact.sha256!!.take(12)}…, got ${actual.take(12)}…."
                            )
                        }
                    }

                    if (dest.exists()) dest.delete()
                    if (!part.renameTo(dest)) {
                        part.copyTo(dest, overwrite = true)
                        part.delete()
                    }
                    cumulativeDownloaded += dest.length()
                } finally {
                    connection?.disconnect()
                }
            }

            prefs.edit()
                .putBoolean(verifiedKey(modelId), true)
                .putString(KEY_SELECTED_MODEL, modelId)
                .apply()

            updateStatus(modelId) {
                it.copy(
                    isDownloading = false,
                    isDownloaded = true,
                    isVerified = true,
                    isSelected = true,
                    localDirPath = targetDir.absolutePath,
                    downloadedSizeBytes = cumulativeDownloaded,
                    downloadProgress = 1f,
                    currentFileLabel = "Verified",
                    errorMessage = null
                )
            }
            refresh()
            StudioResult.Success(targetDir)
        } catch (ce: CancellationException) {
            cleanupPartFiles(targetDir)
            updateStatus(modelId) {
                it.copy(isDownloading = false, downloadProgress = 0f, currentFileLabel = "", errorMessage = "Download cancelled.")
            }
            throw ce
        } catch (ex: Exception) {
            cleanupPartFiles(targetDir)
            val msg = ex.message ?: "IndicTrans2 model download failed."
            updateStatus(modelId) { it.copy(isDownloading = false, errorMessage = msg, currentFileLabel = "") }
            StudioResult.Error(msg, StudioErrorCode.UNKNOWN, ex)
        } finally {
            if (activeDownloadModelId == modelId) {
                activeDownloadModelId = null
            }
        }
    }

    fun deleteModel(modelId: String): StudioResult<Unit> {
        val spec = getSpec(modelId)
            ?: return StudioResult.Error("Unknown translation model: $modelId", StudioErrorCode.NOT_FOUND)
        if (activeDownloadModelId == modelId) {
            return StudioResult.Error("Cancel the active download before deleting this bundle.", StudioErrorCode.VALIDATION_ERROR)
        }
        onBeforeDelete?.invoke(modelId)
        val dir = modelDirectory(spec)
        if (dir.exists() && !dir.deleteRecursively()) {
            return StudioResult.Error("Could not delete translation model directory.", StudioErrorCode.FILE_UNAVAILABLE)
        }
        prefs.edit().putBoolean(verifiedKey(modelId), false).apply()
        refresh()
        return StudioResult.Success(Unit)
    }

    private fun cleanupPartFiles(dir: File) {
        dir.walkTopDown().filter { it.isFile && it.name.endsWith(".part") }.forEach { it.delete() }
    }

    private fun openFollowingRedirects(urlString: String, maxRedirects: Int = 5): HttpURLConnection {
        var current = urlString
        repeat(maxRedirects) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 20_000
                readTimeout = 45_000
                setRequestProperty("User-Agent", "NovaDub-Android/0.3.0")
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) throw IllegalStateException("Redirect missing Location header.")
                current = location
            } else {
                return conn
            }
        }
        throw IllegalStateException("Too many HTTP redirects while downloading IndicTrans2 bundle.")
    }

    private fun buildStatuses(): List<TranslationModelStatus> {
        val selected = getSelectedModelId()
        return CATALOG.map { spec ->
            val dir = modelDirectory(spec)
            val complete = isModelComplete(spec.id)
            val bytes = if (dir.exists()) {
                spec.files.sumOf { File(dir, it.relativePath).takeIf { f -> f.exists() }?.length() ?: 0L }
            } else 0L
            TranslationModelStatus(
                spec = spec,
                isDownloaded = complete,
                isVerified = complete && prefs.getBoolean(verifiedKey(spec.id), false),
                isSelected = spec.id == selected,
                localDirPath = if (complete) dir.absolutePath else null,
                downloadedSizeBytes = bytes,
                downloadProgress = if (complete) 1f else 0f
            )
        }
    }

    private fun updateStatus(modelId: String, transform: (TranslationModelStatus) -> TranslationModelStatus) {
        _modelStatuses.update { list -> list.map { if (it.spec.id == modelId) transform(it) else it } }
    }

    private fun verifiedKey(modelId: String) = "verified_translation_$modelId"

    companion object {
        private const val PREFS_NAME = "novadub_translation_models"
        private const val KEY_SELECTED_MODEL = "selected_translation_model_id"
        const val DEFAULT_ONNX_MODEL_ID = "indictrans2-en-indic-dist-200M-int8"
        private const val ONNX_BASE_URL = "https://huggingface.co/hari31416/indictrans2-en-indic-dist-200M-ONNX-int8/resolve/main"

        /**
         * Exact verified artifact manifest from huggingface.co/hari31416/indictrans2-en-indic-dist-200M-ONNX-int8
         * (MIT License, public un-gated, derived from official ai4bharat/indictrans2-en-indic-dist-200M).
         */
        val ONNX_INT8_FILES: List<ModelArtifactFile> = listOf(
            ModelArtifactFile("config.json", "$ONNX_BASE_URL/config.json", 1_371L, "1429519f3b36f8bab631ed632b328a3422c19c4225c825dcde27c545746f475e"),
            ModelArtifactFile("generation_config.json", "$ONNX_BASE_URL/generation_config.json", 163L, "6c8b29ae72e680d5a2d9e849567f6f556d3f4e9bbd42434964a646f49b556972"),
            ModelArtifactFile("tokenizer_meta.json", "$ONNX_BASE_URL/tokenizer_meta.json", 70L, "9f18574a040d815695f98ac53e7d8ca18ae38b90a339eb59301690fccfc62437"),
            ModelArtifactFile("special_tokens_map.json", "$ONNX_BASE_URL/special_tokens_map.json", 96L, "9046da57c270c8e74d0f38832b4adce269c9d914ef21d2a0925e7772152dd793"),
            ModelArtifactFile("dict.SRC.json", "$ONNX_BASE_URL/dict.SRC.json", 645_314L, "c6f65113581422c8777991d3770123c63447fe63dc5f3e8f4187eeff7553a689"),
            ModelArtifactFile("dict.TGT.json", "$ONNX_BASE_URL/dict.TGT.json", 3_390_440L, "f7817850c9e4b99c59fad57d0611c7720f1921f215e6f247cf25d52eff7f1146"),
            ModelArtifactFile("model.SRC", "$ONNX_BASE_URL/model.SRC", 759_425L, "3cedc5cbcc740369b76201942a0f096fec7287fee039b55bdb956f301235b914"),
            ModelArtifactFile("model.TGT", "$ONNX_BASE_URL/model.TGT", 3_256_903L, "ac9257c8e76b8b607705b959cc3d075656ea33032f7a974e467b8941df6e98d4"),
            ModelArtifactFile("tokenizer_src.json", "$ONNX_BASE_URL/tokenizer_src.json", 3_906_621L, "ac1930c411028ba3a7929f35bc7f62d2e5e837ca24150b661de4f4606469eeca"),
            ModelArtifactFile("tokenizer_tgt.json", "$ONNX_BASE_URL/tokenizer_tgt.json", 23_869_629L, "51b05cd37636765e158146534d54452be558df32c6ab06ba4caeecdd0266a580"),
            ModelArtifactFile("encoder_model.onnx", "$ONNX_BASE_URL/encoder_model.onnx", 831_399L, "87c3d6c6fbc48d9d7081927f3bd59915d5443a06cb63460e0d3705bae74de5a9"),
            ModelArtifactFile("encoder_model.onnx.data", "$ONNX_BASE_URL/encoder_model.onnx.data", 73_791_488L, "71a4d119514411a3cb3f9d76d2d88d5c4eac7c8e907397d62d5b29e2468a0c16"),
            ModelArtifactFile("decoder_model.onnx", "$ONNX_BASE_URL/decoder_model.onnx", 2_037_502L, "58c0fafb7ba0f343acba8643a386fab08143d49ef24472cefaecc87080f44e75"),
            ModelArtifactFile("decoder_with_past_model.onnx", "$ONNX_BASE_URL/decoder_with_past_model.onnx", 1_850_479L, "a2e9a87ff7563f5fc87fe8102188be37fb66771cf30970e649ca67be7f895497"),
            ModelArtifactFile("decoder_shared.onnx.data", "$ONNX_BASE_URL/decoder_shared.onnx.data", 203_048_944L, "902314746ac629ae2ff584709c03eecdb0b3f7be4fb70ce0ff1bfbe66f14e574")
        )

        val CATALOG: List<TranslationModelSpec> = listOf(
            TranslationModelSpec(
                id = DEFAULT_ONNX_MODEL_ID,
                displayName = "IndicTrans2 Distilled 200M (ONNX INT8)",
                variant = "INT8 Dynamic Quantization · ONNX Runtime Android",
                baseModel = "ai4bharat/indictrans2-en-indic-dist-200M",
                sourceRepoUrl = "https://huggingface.co/hari31416/indictrans2-en-indic-dist-200M-ONNX-int8",
                license = "MIT License (public un-gated community ONNX export)",
                totalSizeBytes = ONNX_INT8_FILES.sumOf { it.sizeBytes },
                recommendedFreeStorageBytes = ONNX_INT8_FILES.sumOf { it.sizeBytes } + 300L * 1024L * 1024L,
                minRamGb = 4,
                recommendedRamGb = 6,
                isGated = false,
                isAndroidOnnxReady = true,
                files = ONNX_INT8_FILES,
                notes = "18-layer encoder + 18-layer decoder KV-cache ONNX graphs with pure-Kotlin BPE tokenization (tokenizer_src.json + dict.TGT.json). Runs 100% offline on Android; all 15 files are SHA-256 verified."
            ),
            TranslationModelSpec(
                id = "indictrans2-en-indic-dist-200M-pytorch",
                displayName = "IndicTrans2 Distilled 200M (Official PyTorch Reference)",
                variant = "PyTorch / Safetensors (Not directly runnable on Android)",
                baseModel = "ai4bharat/indictrans2-en-indic-dist-200M",
                sourceRepoUrl = "https://huggingface.co/ai4bharat/indictrans2-en-indic-dist-200M",
                license = "MIT License (Hugging Face gated access)",
                totalSizeBytes = 850_000_000L,
                recommendedFreeStorageBytes = 1_500_000_000L,
                minRamGb = 8,
                recommendedRamGb = 12,
                isGated = true,
                isAndroidOnnxReady = false,
                files = emptyList(),
                notes = "Requires Python + PyTorch + IndicTransToolkit and Hugging Face click-through acceptance. Listed for architectural reference only; use the INT8 ONNX bundle on Android."
            )
        )
    }
}
