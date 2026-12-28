package com.novadub.core.whisper

import android.content.Context
import android.os.StatFs
import com.novadub.core.model.StudioErrorCode
import com.novadub.core.model.StudioResult
import com.novadub.core.model.WhisperModelSpec
import com.novadub.core.model.WhisperModelStatus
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
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * App-private model manager for official OpenAI/ggml-org Whisper English GGML models.
 *
 * - Never bundles large model files inside the APK.
 * - Downloads ONLY after explicit user confirmation.
 * - Checks free device storage before downloading.
 * - Verifies downloaded weights using exact published SHA-256 checksums.
 * - Supports selecting, deleting, and re-verifying models.
 */
class WhisperModelManager(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val modelsDir = File(appContext.filesDir, "whisper_models").apply { mkdirs() }

    private val _modelStatuses = MutableStateFlow(buildInitialStatuses())
    val modelStatuses: StateFlow<List<WhisperModelStatus>> = _modelStatuses.asStateFlow()

    fun refresh() {
        val currentMap = _modelStatuses.value.associateBy { it.spec.id }
        val selectedId = getSelectedModelId()
        _modelStatuses.value = CATALOG.map { spec ->
            val prev = currentMap[spec.id]
            val file = modelFile(spec)
            val exists = file.exists() && file.length() > 0L
            val verifiedFlag = exists && (prefs.getBoolean(verifiedKey(spec.id), false) || file.length() == spec.sizeBytes)
            WhisperModelStatus(
                spec = spec,
                isDownloaded = exists,
                isVerified = verifiedFlag && exists && prefs.getBoolean(verifiedKey(spec.id), false),
                isSelected = selectedId == spec.id,
                localPath = if (exists) file.absolutePath else null,
                actualSizeBytes = if (exists) file.length() else 0L,
                isDownloading = prev?.isDownloading == true,
                downloadProgress = if (prev?.isDownloading == true) prev.downloadProgress else if (exists) 1f else 0f,
                downloadedBytes = if (prev?.isDownloading == true) prev.downloadedBytes else if (exists) file.length() else 0L,
                errorMessage = if (exists) null else prev?.errorMessage
            )
        }
    }

    fun availableStorageBytes(): Long = runCatching {
        StatFs(modelsDir.path).availableBytes
    }.getOrDefault(0L)

    fun modelFile(spec: WhisperModelSpec): File = File(modelsDir, spec.filename)

    fun getSelectedModelId(): String =
        prefs.getString(KEY_SELECTED_MODEL, null) ?: DEFAULT_MODEL_ID

    fun getSelectedModelStatus(): WhisperModelStatus? {
        refresh()
        return _modelStatuses.value.firstOrNull { it.spec.id == getSelectedModelId() }
    }

    fun getModelSpec(modelId: String): WhisperModelSpec? =
        CATALOG.firstOrNull { it.id == modelId }

    fun getVerifiedModelFile(modelId: String = getSelectedModelId()): File? {
        val spec = getModelSpec(modelId) ?: return null
        val file = modelFile(spec)
        return if (file.exists() && file.length() == spec.sizeBytes) file else null
    }

    fun selectModel(modelId: String) {
        if (CATALOG.none { it.id == modelId }) return
        prefs.edit().putString(KEY_SELECTED_MODEL, modelId).apply()
        refresh()
    }

    suspend fun downloadModel(
        modelId: String,
        onProgress: (fraction: Float, downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _, _ -> }
    ): StudioResult<File> = withContext(Dispatchers.IO) {
        val spec = getModelSpec(modelId)
            ?: return@withContext StudioResult.Error("Unknown Whisper model: $modelId", StudioErrorCode.NOT_FOUND)

        val requiredBytes = spec.sizeBytes + STORAGE_MARGIN_BYTES
        val freeBytes = availableStorageBytes()
        if (freeBytes < requiredBytes) {
            val needMb = requiredBytes / (1024 * 1024)
            val freeMb = freeBytes / (1024 * 1024)
            val msg = "Insufficient storage: need at least ${needMb} MB free, but only ${freeMb} MB is available."
            updateStatus(modelId) { it.copy(errorMessage = msg, isDownloading = false) }
            return@withContext StudioResult.Error(msg, StudioErrorCode.FILE_UNAVAILABLE)
        }

        val targetFile = modelFile(spec)
        val partFile = File(modelsDir, "${spec.filename}.part")
        if (partFile.exists()) partFile.delete()

        updateStatus(modelId) {
            it.copy(isDownloading = true, downloadProgress = 0f, downloadedBytes = 0L, errorMessage = null)
        }

        var connection: HttpURLConnection? = null
        try {
            connection = openFollowingRedirects(spec.downloadUrl)
            val responseCode = connection.responseCode
            if (responseCode !in 200..299) {
                throw IllegalStateException("Download server returned HTTP $responseCode.")
            }

            val totalBytes = connection.contentLengthLong.takeIf { it > 0L } ?: spec.sizeBytes
            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L
            var lastReportedPct = -1

            BufferedInputStream(connection.inputStream, 64 * 1024).use { input ->
                FileOutputStream(partFile).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        downloaded += read

                        val pct = ((downloaded.toDouble() / totalBytes.toDouble()) * 100.0).toInt().coerceIn(0, 100)
                        if (pct != lastReportedPct) {
                            lastReportedPct = pct
                            val frac = (downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                            updateStatus(modelId) {
                                it.copy(isDownloading = true, downloadProgress = frac, downloadedBytes = downloaded)
                            }
                            onProgress(frac, downloaded, totalBytes)
                        }
                    }
                    output.fd.sync()
                }
            }

            // Verify exact published SHA-256 checksum before marking model ready.
            val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
            if (!actualHash.equals(spec.sha256, ignoreCase = true)) {
                partFile.delete()
                val msg = "Checksum mismatch for ${spec.filename}. Expected ${spec.sha256.take(12)}…, got ${actualHash.take(12)}…. Corrupt download was removed."
                updateStatus(modelId) { it.copy(isDownloading = false, downloadProgress = 0f, errorMessage = msg) }
                return@withContext StudioResult.Error(msg, StudioErrorCode.VALIDATION_ERROR)
            }

            if (targetFile.exists()) targetFile.delete()
            if (!partFile.renameTo(targetFile)) {
                partFile.copyTo(targetFile, overwrite = true)
                partFile.delete()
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
                    localPath = targetFile.absolutePath,
                    actualSizeBytes = targetFile.length(),
                    downloadProgress = 1f,
                    downloadedBytes = targetFile.length(),
                    errorMessage = null
                )
            }
            refresh()
            StudioResult.Success(targetFile)
        } catch (ce: CancellationException) {
            partFile.delete()
            updateStatus(modelId) {
                it.copy(isDownloading = false, downloadProgress = 0f, downloadedBytes = 0L, errorMessage = "Download cancelled.")
            }
            throw ce
        } catch (ex: Exception) {
            partFile.delete()
            val msg = ex.message ?: "Model download failed."
            updateStatus(modelId) { it.copy(isDownloading = false, downloadProgress = 0f, errorMessage = msg) }
            StudioResult.Error(msg, StudioErrorCode.UNKNOWN, ex)
        } finally {
            connection?.disconnect()
        }
    }

    suspend fun verifyModelChecksum(modelId: String): StudioResult<Boolean> = withContext(Dispatchers.IO) {
        val spec = getModelSpec(modelId)
            ?: return@withContext StudioResult.Error("Unknown model: $modelId", StudioErrorCode.NOT_FOUND)
        val file = modelFile(spec)
        if (!file.exists()) {
            return@withContext StudioResult.Error("Model file is not downloaded yet.", StudioErrorCode.NOT_FOUND)
        }
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read == -1) break
                    digest.update(buffer, 0, read)
                }
            }
            val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
            val match = actualHash.equals(spec.sha256, ignoreCase = true)
            prefs.edit().putBoolean(verifiedKey(modelId), match).apply()
            refresh()
            if (match) {
                StudioResult.Success(true)
            } else {
                StudioResult.Error(
                    "SHA-256 verification failed for ${spec.filename}. Delete and re-download the model.",
                    StudioErrorCode.VALIDATION_ERROR
                )
            }
        } catch (ex: Exception) {
            StudioResult.Error(ex.message ?: "Checksum verification failed.", StudioErrorCode.UNKNOWN, ex)
        }
    }

    fun deleteModel(modelId: String): StudioResult<Unit> {
        val spec = getModelSpec(modelId)
            ?: return StudioResult.Error("Unknown model: $modelId", StudioErrorCode.NOT_FOUND)
        val file = modelFile(spec)
        val part = File(modelsDir, "${spec.filename}.part")
        if (part.exists()) part.delete()
        if (file.exists() && !file.delete()) {
            return StudioResult.Error("Could not delete ${spec.filename}.", StudioErrorCode.FILE_UNAVAILABLE)
        }
        prefs.edit().putBoolean(verifiedKey(modelId), false).apply()
        refresh()
        return StudioResult.Success(Unit)
    }

    private fun openFollowingRedirects(urlString: String, maxRedirects: Int = 5): HttpURLConnection {
        var current = urlString
        repeat(maxRedirects) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 20_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "NovaDub-Android/0.2.0")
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
        throw IllegalStateException("Too many HTTP redirects while downloading model.")
    }

    private fun buildInitialStatuses(): List<WhisperModelStatus> {
        val selectedId = getSelectedModelId()
        return CATALOG.map { spec ->
            val file = modelFile(spec)
            val exists = file.exists() && file.length() > 0L
            WhisperModelStatus(
                spec = spec,
                isDownloaded = exists,
                isVerified = exists && prefs.getBoolean(verifiedKey(spec.id), false),
                isSelected = selectedId == spec.id,
                localPath = if (exists) file.absolutePath else null,
                actualSizeBytes = if (exists) file.length() else 0L
            )
        }
    }

    private fun updateStatus(modelId: String, transform: (WhisperModelStatus) -> WhisperModelStatus) {
        _modelStatuses.update { list ->
            list.map { if (it.spec.id == modelId) transform(it) else it }
        }
    }

    private fun verifiedKey(modelId: String) = "verified_$modelId"

    companion object {
        private const val PREFS_NAME = "novadub_whisper_models"
        private const val KEY_SELECTED_MODEL = "selected_model_id"
        private const val STORAGE_MARGIN_BYTES = 50L * 1024L * 1024L
        const val DEFAULT_MODEL_ID = "tiny.en"

        /**
         * Verified official GGML models published by ggml-org / OpenAI Whisper (MIT License).
         * Exact file sizes and SHA-256 digests sourced from huggingface.co/ggerganov/whisper.cpp.
         */
        val CATALOG: List<WhisperModelSpec> = listOf(
            WhisperModelSpec(
                id = "tiny.en",
                displayName = "Tiny English (tiny.en)",
                filename = "ggml-tiny.en.bin",
                downloadUrl = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-tiny.en.bin",
                sizeBytes = 77_704_715L,
                sha256 = "921e4cf8686fdd993dcd081a5da5b6c365bfde1162e72b08d75ac75289920b1f",
                recommendedRamGb = 2,
                license = "MIT License (OpenAI Whisper weights)",
                sourceAttribution = "huggingface.co/ggerganov/whisper.cpp",
                description = "Fastest offline English speech recognition model. Great for quick tablet testing and short videos.",
                speedAccuracyNote = "Very fast on ARM64 CPUs · Good clarity on clean English speech"
            ),
            WhisperModelSpec(
                id = "base.en",
                displayName = "Base English (base.en)",
                filename = "ggml-base.en.bin",
                downloadUrl = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base.en.bin",
                sizeBytes = 147_964_211L,
                sha256 = "a03779c86df3323075f5e796cb2ce5029f00ec8869eee3fdfb897afe36c6d002",
                recommendedRamGb = 4,
                license = "MIT License (OpenAI Whisper weights)",
                sourceAttribution = "huggingface.co/ggerganov/whisper.cpp",
                description = "Balanced offline English model with noticeably better punctuation and dialogue accuracy than tiny.en.",
                speedAccuracyNote = "Recommended for movies and multi-speaker scenes on 4 GB+ tablets"
            )
        )
    }
}
