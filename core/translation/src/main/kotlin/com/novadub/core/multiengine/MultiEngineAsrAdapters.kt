package com.novadub.core.multiengine

import android.content.Context
import com.novadub.core.accent.AccentWavSampler
import com.novadub.core.ai.multiengine.MultiEngineAsrAdapter
import com.novadub.core.ai.multiengine.MultiEngineCatalog
import com.novadub.core.ai.stt.SpeechRecognitionRequest
import com.novadub.core.ai.stt.SpeechRecognizer
import com.novadub.core.model.AsrEngineId
import com.novadub.core.model.EngineCapabilityMetadata
import com.novadub.core.model.ModuleAvailability
import com.novadub.core.model.StudioErrorCode
import com.novadub.core.model.StudioResult
import com.novadub.core.model.TranscriptSegment
import com.novadub.core.model.VoskModelSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipInputStream

/**
 * Thin read-only wrapper exposing the existing untouched Whisper.cpp engine
 * inside the multi-engine [AsrEngineRegistry].
 */
class WhisperCppMultiEngineAdapter(
    private val delegate: SpeechRecognizer
) : MultiEngineAsrAdapter {
    override val engineId: AsrEngineId = AsrEngineId.WHISPER_CPP
    override val capability: EngineCapabilityMetadata = EngineCapabilityMetadata(
        engineId = AsrEngineId.WHISPER_CPP,
        supportedLanguageCodes = setOf("en", "en-US", "en-GB", "en-IN", "en-AU", "en-CA"),
        supportsStreaming = false,
        supportsWordTimestamps = false,
        requiresDownloadableModel = true,
        recommendedRamGb = 4,
        notes = "Preserved Phase 2/3D whisper.cpp v1.9.6 NDK/JNI engine (MIT). Active default."
    )
    override val recognizer: SpeechRecognizer = delegate
    override fun isModelAvailable(languageCode: String): Boolean = true
    override fun releaseResources() {}
}

/**
 * Evaluated contract adapter for Sherpa-ONNX (DISABLED per approved safeguard).
 * Avoids bundling a duplicate `libonnxruntime.so` alongside `onnxruntime-android:1.20.0`.
 */
class SherpaOnnxContractAdapter : MultiEngineAsrAdapter {
    override val engineId: AsrEngineId = AsrEngineId.SHERPA_ONNX
    override val capability: EngineCapabilityMetadata = EngineCapabilityMetadata(
        engineId = AsrEngineId.SHERPA_ONNX,
        supportedLanguageCodes = emptySet(),
        supportsStreaming = true,
        supportsWordTimestamps = true,
        requiresDownloadableModel = true,
        recommendedRamGb = 4,
        notes = MultiEngineCatalog.SHERPA_ONNX_EVALUATION_NOTE
    )
    override val recognizer: SpeechRecognizer? = null
    override fun isModelAvailable(languageCode: String): Boolean = false
    override fun releaseResources() {}
}

/**
 * Real offline Kaldi-based Vosk ASR adapter using `com.alphacephei:vosk-android:0.3.75` (Apache-2.0).
 *
 * - Verified: `vosk-android:0.3.75` ships `libvosk.so` (arm64-v8a, armeabi-v7a, x86, x86_64)
 *   and does NOT bundle `libonnxruntime.so` or `libc++_shared.so`.
 * - Supports verified downloadable Apache-2.0 English US, Indian English, and Telugu models.
 * - Never modifies or overwrites existing Whisper.cpp transcripts automatically.
 */
class VoskOfflineAsrAdapter(
    context: Context
) : MultiEngineAsrAdapter, SpeechRecognizer {

    private val appContext = context.applicationContext
    private val modelsRoot = File(appContext.filesDir, "vosk_models").apply { mkdirs() }
    private val cancelRequested = AtomicBoolean(false)

    @Volatile
    private var activeModel: Model? = null
    @Volatile
    private var activeModelId: String? = null

    override val engineId: AsrEngineId = AsrEngineId.VOSK
    override val engineName: String = "Vosk Offline ASR (Kaldi 0.3.75 · Apache-2.0)"
    override val availability: ModuleAvailability = ModuleAvailability.ACTIVE_PHASE_1
    override val recognizer: SpeechRecognizer = this

    override val capability: EngineCapabilityMetadata = EngineCapabilityMetadata(
        engineId = AsrEngineId.VOSK,
        supportedLanguageCodes = setOf("en", "en-US", "en-IN", "te", "te-IN"),
        supportsStreaming = true,
        supportsWordTimestamps = true,
        requiresDownloadableModel = true,
        recommendedRamGb = 3,
        notes = "Lightweight offline Kaldi fallback (Apache-2.0). Separate Indian English model (vosk-model-small-en-in-0.4, 36 MB) and Telugu model (58 MB) verified."
    )

    fun modelDir(modelId: String): File = File(modelsRoot, modelId)

    override fun isModelAvailable(languageCode: String): Boolean {
        val spec = pickSpecForLanguage(languageCode) ?: return false
        return isSpecDownloaded(spec)
    }

    fun isSpecDownloaded(spec: VoskModelSpec): Boolean {
        val dir = modelDir(spec.id)
        return dir.isDirectory && File(dir, "am/final.mdl").exists()
    }

    fun installedModelIds(): List<String> =
        VOSK_CATALOG.filter { isSpecDownloaded(it) }.map { it.id }

    suspend fun downloadModel(
        spec: VoskModelSpec,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): StudioResult<File> = withContext(Dispatchers.IO) {
        val zipFile = File(modelsRoot, "${spec.id}.zip")
        val targetDir = modelDir(spec.id)
        var conn: HttpURLConnection? = null
        try {
            onProgress(0.02f, "Downloading ${spec.displayName}…")
            conn = (URL(spec.zipUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 60_000
            }
            val total = conn.contentLengthLong.takeIf { it > 0L } ?: spec.zipSizeBytes
            var downloaded = 0L
            BufferedInputStream(conn.inputStream).use { input ->
                FileOutputStream(zipFile).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        downloaded += n
                        val frac = (downloaded.toFloat() / total.coerceAtLeast(1L).toFloat()).coerceIn(0f, 0.85f)
                        onProgress(frac, "Downloading ${spec.displayName} (${(downloaded / 1_048_576L)} MB)…")
                    }
                    out.flush()
                }
            }
            onProgress(0.90f, "Extracting ${spec.displayName}…")
            if (targetDir.exists()) targetDir.deleteRecursively()
            targetDir.mkdirs()
            unzipStripRoot(zipFile, targetDir)
            zipFile.delete()
            if (!isSpecDownloaded(spec)) {
                return@withContext StudioResult.Error("Extracted Vosk archive is missing am/final.mdl.", StudioErrorCode.VALIDATION_ERROR)
            }
            onProgress(1f, "Ready: ${spec.displayName}")
            StudioResult.Success(targetDir)
        } catch (ce: CancellationException) {
            zipFile.delete()
            throw ce
        } catch (ex: Exception) {
            zipFile.delete()
            StudioResult.Error(ex.message ?: "Failed to download Vosk model.", StudioErrorCode.UNKNOWN, ex)
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    fun deleteModel(modelId: String): Boolean {
        if (activeModelId == modelId) releaseResources()
        return modelDir(modelId).deleteRecursively()
    }

    fun cancelActiveJob() {
        cancelRequested.set(true)
    }

    override suspend fun transcribe(request: SpeechRecognitionRequest): StudioResult<List<TranscriptSegment>> {
        val spec = VOSK_CATALOG.firstOrNull { it.id == request.modelId }
            ?: pickSpecForLanguage(request.sourceLanguage.code)
            ?: return StudioResult.Error("No compatible Vosk model for ${request.sourceLanguage.code}.", StudioErrorCode.NOT_FOUND)
        return transcribeWav(request.projectId, File(request.audioWavPath), spec.id)
    }

    suspend fun transcribeWav(
        projectId: String,
        wavFile: File,
        modelId: String,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): StudioResult<List<TranscriptSegment>> = withContext(Dispatchers.Default) {
        cancelRequested.set(false)
        val spec = VOSK_CATALOG.firstOrNull { it.id == modelId }
            ?: return@withContext StudioResult.Error("Unknown Vosk model: $modelId", StudioErrorCode.NOT_FOUND)
        if (!isSpecDownloaded(spec)) {
            return@withContext StudioResult.Error("Vosk model '${spec.displayName}' is not downloaded yet.", StudioErrorCode.NOT_FOUND)
        }
        if (!wavFile.exists() || wavFile.length() < 44L) {
            return@withContext StudioResult.Error("WAV file not found.", StudioErrorCode.FILE_UNAVAILABLE)
        }

        try {
            val info = AccentWavSampler.readInfo(wavFile)
            if (info.sampleRateHz != 16_000 || info.channels != 1) {
                return@withContext StudioResult.Error("Vosk requires 16 kHz mono 16-bit PCM WAV.", StudioErrorCode.UNSUPPORTED_MEDIA)
            }
            val model = ensureModel(spec)
            val segments = mutableListOf<TranscriptSegment>()
            val rec = Recognizer(model, 16_000f)
            try {
                rec.setWords(true)
                RandomAccessFile(wavFile, "r").use { raf ->
                    raf.seek(info.dataOffsetBytes)
                    val buffer = ByteArray(16_000) // 0.5 s chunk @ 16 kHz 16-bit mono
                    var readTotal = 0L
                    while (readTotal < info.dataSizeBytes) {
                        currentCoroutineContext().ensureActive()
                        if (cancelRequested.get()) throw CancellationException("Vosk transcription cancelled.")
                        val toRead = minOf(buffer.size.toLong(), info.dataSizeBytes - readTotal).toInt()
                        val n = raf.read(buffer, 0, toRead)
                        if (n <= 0) break
                        readTotal += n
                        if (rec.acceptWaveForm(buffer, n)) {
                            parseVoskSegment(projectId, segments.size, rec.result)?.let { segments.add(it) }
                        }
                        val pct = (readTotal.toFloat() / info.dataSizeBytes.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
                        onProgress(pct, "Vosk transcribing ${(pct * 100).toInt()}%…")
                    }
                    parseVoskSegment(projectId, segments.size, rec.finalResult)?.let { segments.add(it) }
                }
            } finally {
                runCatching { rec.close() }
            }
            onProgress(1f, "Vosk complete: ${segments.size} segment(s).")
            StudioResult.Success(segments)
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: UnsatisfiedLinkError) {
            StudioResult.Error("Vosk native library unavailable: ${ex.message}", StudioErrorCode.UNKNOWN, ex)
        } catch (ex: Exception) {
            StudioResult.Error(ex.message ?: "Vosk offline transcription failed.", StudioErrorCode.UNKNOWN, ex)
        } finally {
            releaseResources()
        }
    }

    private fun parseVoskSegment(projectId: String, orderIndex: Int, jsonStr: String): TranscriptSegment? = runCatching {
        val obj = JSONObject(jsonStr)
        val text = obj.optString("text", "").trim()
        if (text.isEmpty()) return@runCatching null
        val words = obj.optJSONArray("result")
        val startMs = if (words != null && words.length() > 0) (words.getJSONObject(0).optDouble("start", 0.0) * 1000.0).toLong() else orderIndex * 3_000L
        val endMs = if (words != null && words.length() > 0) (words.getJSONObject(words.length() - 1).optDouble("end", 0.0) * 1000.0).toLong().coerceAtLeast(startMs + 250L) else startMs + 2_500L
        TranscriptSegment(
            id = "vosk_${UUID.randomUUID()}",
            projectId = projectId,
            orderIndex = orderIndex,
            startMs = startMs.coerceAtLeast(0L),
            endMs = endMs,
            speakerLabel = "Speaker 1",
            sourceText = text,
            updatedAtEpochMs = System.currentTimeMillis()
        )
    }.getOrNull()

    private fun ensureModel(spec: VoskModelSpec): Model {
        val current = activeModel
        if (current != null && activeModelId == spec.id) return current
        releaseResources()
        val created = Model(modelDir(spec.id).absolutePath)
        activeModel = created
        activeModelId = spec.id
        return created
    }

    override fun releaseResources() {
        runCatching { activeModel?.close() }
        activeModel = null
        activeModelId = null
    }

    private fun pickSpecForLanguage(code: String): VoskModelSpec? = when {
        code.equals("en-IN", ignoreCase = true) -> VOSK_CATALOG.firstOrNull { it.id == "vosk-model-small-en-in-0.4" }
        code.startsWith("te", ignoreCase = true) -> VOSK_CATALOG.firstOrNull { it.id == "vosk-model-small-te-0.42" }
        code.startsWith("en", ignoreCase = true) || code.equals("auto", ignoreCase = true) -> VOSK_CATALOG.firstOrNull { it.id == "vosk-model-small-en-us-0.15" }
        else -> null
    }

    private fun unzipStripRoot(zipFile: File, targetDir: File) {
        val canonicalTarget = targetDir.canonicalFile
        ZipInputStream(BufferedInputStream(zipFile.inputStream())).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val stripped = entry.name.substringAfter('/', missingDelimiterValue = "")
                if (stripped.isNotEmpty()) {
                    val dest = File(targetDir, stripped).canonicalFile
                    if (!dest.path.startsWith(canonicalTarget.path + File.separator)) {
                        throw SecurityException("Blocked unsafe ZIP path traversal: ${entry.name}")
                    }
                    if (entry.isDirectory) {
                        dest.mkdirs()
                    } else {
                        dest.parentFile?.mkdirs()
                        FileOutputStream(dest).use { out -> zis.copyTo(out) }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
    }

    companion object {
        val VOSK_CATALOG: List<VoskModelSpec> = listOf(
            VoskModelSpec(
                id = "vosk-model-small-en-us-0.15",
                displayName = "Vosk Small English (US)",
                languageCode = "en-US",
                accentHint = "General / US English",
                zipUrl = "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip",
                zipSizeBytes = 41_205_931L,
                license = "Apache-2.0",
                notes = "Lightweight offline Kaldi streaming fallback (40 MB zip)."
            ),
            VoskModelSpec(
                id = "vosk-model-small-en-in-0.4",
                displayName = "Vosk Small English (India)",
                languageCode = "en-IN",
                accentHint = "Dedicated Indian English acoustic model",
                zipUrl = "https://alphacephei.com/vosk/models/vosk-model-small-en-in-0.4.zip",
                zipSizeBytes = 37_573_330L,
                license = "Apache-2.0",
                notes = "Separate Indian English acoustic model (36 MB zip)."
            ),
            VoskModelSpec(
                id = "vosk-model-small-te-0.42",
                displayName = "Vosk Small Telugu (India)",
                languageCode = "te-IN",
                accentHint = "Telugu speech recognition",
                zipUrl = "https://alphacephei.com/vosk/models/vosk-model-small-te-0.42.zip",
                zipSizeBytes = 60_544_249L,
                license = "Apache-2.0",
                notes = "Lightweight offline Telugu model (58 MB zip)."
            )
        )
    }
}
