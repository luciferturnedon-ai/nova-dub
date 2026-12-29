package com.novadub.core.multiengine

import com.novadub.core.database.vosk.VoskComparisonDao
import com.novadub.core.database.vosk.VoskComparisonEntity
import com.novadub.core.model.StudioResult
import com.novadub.core.model.TranscriptSegment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

enum class VoskComparisonStatus {
    SUCCEEDED,
    FAILED,
    CANCELLED;

    companion object {
        fun fromStored(value: String): VoskComparisonStatus =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: FAILED
    }
}

/**
 * Immutable snapshot of a single transcript segment stored inside a comparison record.
 * Used purely for side-by-side display — never written back to the Whisper transcript table.
 */
data class AsrSegmentSnapshot(
    val id: String,
    val orderIndex: Int,
    val startMs: Long,
    val endMs: Long,
    val sourceText: String
)

/**
 * Domain model representing a persisted Whisper.cpp vs Vosk offline comparison run.
 */
data class VoskComparisonRecord(
    val id: String,
    val projectId: String,
    val wavPath: String,
    val voskModelId: String,
    val voskLanguageCode: String,
    val whisperLanguageCode: String,
    val whisperSegments: List<AsrSegmentSnapshot>,
    val whisperTranscriptText: String,
    val voskSegments: List<AsrSegmentSnapshot>,
    val voskTranscriptText: String,
    val voskProcessingTimeMs: Long,
    val whisperProcessingTimeMs: Long? = null,
    val status: VoskComparisonStatus,
    val errorMessage: String? = null,
    val createdAtEpochMs: Long
) {
    val whisperSegmentCount: Int get() = whisperSegments.size
    val voskSegmentCount: Int get() = voskSegments.size
}

/**
 * Input request for executing a single non-destructive Whisper vs Vosk comparison.
 */
data class VoskComparisonRequest(
    val projectId: String,
    val wavFile: File,
    val voskModelId: String,
    val whisperLanguageCode: String,
    val whisperSegmentsSnapshot: List<AsrSegmentSnapshot>,
    val whisperProcessingTimeMs: Long? = null,
    val recordId: String = "vosk_cmp_${UUID.randomUUID()}"
)

/**
 * Pure Kotlin JSON codec for [AsrSegmentSnapshot] lists so JVM unit tests run
 * without Android `org.json` stubs or additional dependencies.
 */
object AsrSnapshotCodec {
    fun fromTranscriptSegments(segments: List<TranscriptSegment>): List<AsrSegmentSnapshot> =
        segments.sortedWith(compareBy({ it.startMs }, { it.orderIndex }))
            .mapIndexed { idx, seg ->
                AsrSegmentSnapshot(
                    id = seg.id,
                    orderIndex = idx,
                    startMs = seg.startMs,
                    endMs = seg.endMs,
                    sourceText = seg.sourceText
                )
            }

    fun joinText(segments: List<AsrSegmentSnapshot>): String =
        segments.map { it.sourceText.trim() }.filter { it.isNotEmpty() }.joinToString(" ")

    fun encode(segments: List<AsrSegmentSnapshot>): String = buildString {
        append('[')
        segments.forEachIndexed { idx, seg ->
            if (idx > 0) append(',')
            append("{\"id\":")
            append(escape(seg.id))
            append(",\"orderIndex\":")
            append(seg.orderIndex)
            append(",\"startMs\":")
            append(seg.startMs)
            append(",\"endMs\":")
            append(seg.endMs)
            append(",\"sourceText\":")
            append(escape(seg.sourceText))
            append('}')
        }
        append(']')
    }

    fun decode(json: String): List<AsrSegmentSnapshot> {
        val trimmed = json.trim()
        if (trimmed.isEmpty() || trimmed == "[]") return emptyList()
        val parser = JsonReader(trimmed)
        return runCatching { parser.readSnapshotArray() }.getOrDefault(emptyList())
    }

    private fun escape(value: String): String = buildString {
        append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                else -> if (ch.code < 0x20) {
                    append("\\u%04x".format(ch.code))
                } else {
                    append(ch)
                }
            }
        }
        append('"')
    }

    private class JsonReader(private val s: String) {
        private var pos = 0

        fun readSnapshotArray(): List<AsrSegmentSnapshot> {
            val out = mutableListOf<AsrSegmentSnapshot>()
            skipWs()
            if (!consume('[')) return emptyList()
            skipWs()
            if (peek() == ']') {
                pos++
                return out
            }
            while (pos < s.length) {
                skipWs()
                readObject()?.let { out.add(it) }
                skipWs()
                if (consume(',')) continue
                consume(']')
                break
            }
            return out
        }

        private fun readObject(): AsrSegmentSnapshot? {
            if (!consume('{')) return null
            var id = ""
            var orderIndex = 0
            var startMs = 0L
            var endMs = 0L
            var sourceText = ""
            skipWs()
            if (consume('}')) return AsrSegmentSnapshot(id, orderIndex, startMs, endMs, sourceText)
            while (pos < s.length) {
                skipWs()
                val key = readString()
                skipWs()
                consume(':')
                skipWs()
                when (key) {
                    "id" -> id = readString()
                    "sourceText" -> sourceText = readString()
                    "orderIndex" -> orderIndex = readLong().toInt()
                    "startMs" -> startMs = readLong()
                    "endMs" -> endMs = readLong()
                    else -> skipValue()
                }
                skipWs()
                if (consume(',')) continue
                consume('}')
                break
            }
            return AsrSegmentSnapshot(id, orderIndex, startMs, endMs, sourceText)
        }

        private fun readString(): String {
            if (!consume('"')) return ""
            val sb = StringBuilder()
            while (pos < s.length) {
                val ch = s[pos++]
                if (ch == '"') break
                if (ch == '\\' && pos < s.length) {
                    when (val esc = s[pos++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> if (pos + 4 <= s.length) {
                            val hex = s.substring(pos, pos + 4)
                            pos += 4
                            hex.toIntOrNull(16)?.let { sb.append(it.toChar()) }
                        }
                        else -> sb.append(esc)
                    }
                } else {
                    sb.append(ch)
                }
            }
            return sb.toString()
        }

        private fun readLong(): Long {
            val start = pos
            if (pos < s.length && (s[pos] == '-' || s[pos] == '+')) pos++
            while (pos < s.length && s[pos].isDigit()) pos++
            return s.substring(start, pos).toLongOrNull() ?: 0L
        }

        private fun skipValue() {
            skipWs()
            when (peek()) {
                '"' -> readString()
                '-', '+', in '0'..'9' -> readLong()
                't' -> pos = (pos + 4).coerceAtMost(s.length)
                'f' -> pos = (pos + 5).coerceAtMost(s.length)
                'n' -> pos = (pos + 4).coerceAtMost(s.length)
                else -> pos++
            }
        }

        private fun skipWs() {
            while (pos < s.length && s[pos].isWhitespace()) pos++
        }

        private fun peek(): Char? = s.getOrNull(pos)

        private fun consume(expected: Char): Boolean {
            if (peek() == expected) {
                pos++
                return true
            }
            return false
        }
    }
}

/**
 * Abstraction over Vosk offline transcription so [VoskComparisonExecutor] is cleanly unit-testable
 * on the JVM without requiring native `libvosk.so` binaries.
 */
interface VoskTranscriptionRunner {
    fun isModelInstalled(modelId: String): Boolean
    fun resolveLanguageCode(modelId: String): String
    fun cancel()
    suspend fun transcribeWav(
        projectId: String,
        wavFile: File,
        modelId: String,
        onProgress: (Float, String) -> Unit
    ): StudioResult<List<TranscriptSegment>>
}

class RealVoskTranscriptionRunner(
    private val adapter: VoskOfflineAsrAdapter
) : VoskTranscriptionRunner {
    override fun isModelInstalled(modelId: String): Boolean {
        val spec = VoskOfflineAsrAdapter.VOSK_CATALOG.firstOrNull { it.id == modelId } ?: return false
        return adapter.isSpecDownloaded(spec)
    }

    override fun resolveLanguageCode(modelId: String): String =
        VoskOfflineAsrAdapter.VOSK_CATALOG.firstOrNull { it.id == modelId }?.languageCode ?: "unknown"

    override fun cancel() {
        adapter.cancelActiveJob()
    }

    override suspend fun transcribeWav(
        projectId: String,
        wavFile: File,
        modelId: String,
        onProgress: (Float, String) -> Unit
    ): StudioResult<List<TranscriptSegment>> =
        adapter.transcribeWav(projectId, wavFile, modelId, onProgress)
}

/**
 * Storage contract for persisting non-destructive Vosk comparison runs.
 */
interface VoskComparisonStore {
    suspend fun save(record: VoskComparisonRecord)
    suspend fun getLatestForProject(projectId: String): VoskComparisonRecord?
    suspend fun deleteById(recordId: String)
}

class RoomVoskComparisonStore(
    private val dao: VoskComparisonDao
) : VoskComparisonStore {
    fun observeForProject(projectId: String): Flow<List<VoskComparisonRecord>> =
        dao.observeForProject(projectId).map { list -> list.map { it.toDomain() } }

    override suspend fun save(record: VoskComparisonRecord) {
        dao.insert(record.toEntity())
    }

    override suspend fun getLatestForProject(projectId: String): VoskComparisonRecord? =
        dao.getLatestForProject(projectId)?.toDomain()

    override suspend fun deleteById(recordId: String) {
        dao.deleteById(recordId)
    }
}

fun VoskComparisonRecord.toEntity(): VoskComparisonEntity = VoskComparisonEntity(
    id = id,
    projectId = projectId,
    wavPath = wavPath,
    voskModelId = voskModelId,
    voskLanguageCode = voskLanguageCode,
    whisperLanguageCode = whisperLanguageCode,
    whisperSegmentCount = whisperSegments.size,
    whisperTranscriptText = whisperTranscriptText,
    whisperSegmentsJson = AsrSnapshotCodec.encode(whisperSegments),
    voskSegmentCount = voskSegments.size,
    voskTranscriptText = voskTranscriptText,
    voskSegmentsJson = AsrSnapshotCodec.encode(voskSegments),
    voskProcessingTimeMs = voskProcessingTimeMs,
    whisperProcessingTimeMs = whisperProcessingTimeMs,
    status = status.name,
    errorMessage = errorMessage,
    createdAtEpochMs = createdAtEpochMs
)

fun VoskComparisonEntity.toDomain(): VoskComparisonRecord = VoskComparisonRecord(
    id = id,
    projectId = projectId,
    wavPath = wavPath,
    voskModelId = voskModelId,
    voskLanguageCode = voskLanguageCode,
    whisperLanguageCode = whisperLanguageCode,
    whisperSegments = AsrSnapshotCodec.decode(whisperSegmentsJson),
    whisperTranscriptText = whisperTranscriptText,
    voskSegments = AsrSnapshotCodec.decode(voskSegmentsJson),
    voskTranscriptText = voskTranscriptText,
    voskProcessingTimeMs = voskProcessingTimeMs,
    whisperProcessingTimeMs = whisperProcessingTimeMs,
    status = VoskComparisonStatus.fromStored(status),
    errorMessage = errorMessage,
    createdAtEpochMs = createdAtEpochMs
)

/**
 * Executes a non-destructive offline comparison between an existing Whisper.cpp transcript
 * snapshot and a secondary Vosk run over the same 16 kHz mono WAV audio file.
 *
 * Strictly read-only with respect to the Whisper transcript: never modifies, overwrites,
 * or deletes existing transcript segments.
 */
class VoskComparisonExecutor(
    private val runner: VoskTranscriptionRunner,
    private val store: VoskComparisonStore,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    suspend fun execute(
        request: VoskComparisonRequest,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): VoskComparisonRecord {
        val whisperText = AsrSnapshotCodec.joinText(request.whisperSegmentsSnapshot)
        val voskLanguage = runner.resolveLanguageCode(request.voskModelId)

        if (!request.wavFile.exists() || request.wavFile.length() < 44L) {
            return persistResult(
                request = request,
                whisperText = whisperText,
                voskLanguage = voskLanguage,
                voskSegments = emptyList(),
                elapsedMs = 0L,
                status = VoskComparisonStatus.FAILED,
                errorMessage = "Extracted 16 kHz mono WAV file not found. Extract audio before comparing with Vosk."
            )
        }

        if (!runner.isModelInstalled(request.voskModelId)) {
            return persistResult(
                request = request,
                whisperText = whisperText,
                voskLanguage = voskLanguage,
                voskSegments = emptyList(),
                elapsedMs = 0L,
                status = VoskComparisonStatus.FAILED,
                errorMessage = "Vosk model '${request.voskModelId}' is not downloaded yet. Download it in Settings → Vosk Offline Models."
            )
        }

        val startMs = clockMs()
        onProgress(0.02f, "Starting offline Vosk comparison (${request.voskModelId})…")

        return try {
            when (val res = runner.transcribeWav(request.projectId, request.wavFile, request.voskModelId, onProgress)) {
                is StudioResult.Success -> {
                    val elapsedMs = (clockMs() - startMs).coerceAtLeast(0L)
                    val voskSnapshot = AsrSnapshotCodec.fromTranscriptSegments(res.data)
                    persistResult(
                        request = request,
                        whisperText = whisperText,
                        voskLanguage = voskLanguage,
                        voskSegments = voskSnapshot,
                        elapsedMs = elapsedMs,
                        status = VoskComparisonStatus.SUCCEEDED,
                        errorMessage = null
                    )
                }
                is StudioResult.Error -> {
                    val elapsedMs = (clockMs() - startMs).coerceAtLeast(0L)
                    persistResult(
                        request = request,
                        whisperText = whisperText,
                        voskLanguage = voskLanguage,
                        voskSegments = emptyList(),
                        elapsedMs = elapsedMs,
                        status = VoskComparisonStatus.FAILED,
                        errorMessage = res.message
                    )
                }
            }
        } catch (ce: CancellationException) {
            runner.cancel()
            val elapsedMs = (clockMs() - startMs).coerceAtLeast(0L)
            withContext(NonCancellable) {
                persistResult(
                    request = request,
                    whisperText = whisperText,
                    voskLanguage = voskLanguage,
                    voskSegments = emptyList(),
                    elapsedMs = elapsedMs,
                    status = VoskComparisonStatus.CANCELLED,
                    errorMessage = "Vosk comparison cancelled."
                )
            }
            throw ce
        } catch (ex: Exception) {
            val elapsedMs = (clockMs() - startMs).coerceAtLeast(0L)
            persistResult(
                request = request,
                whisperText = whisperText,
                voskLanguage = voskLanguage,
                voskSegments = emptyList(),
                elapsedMs = elapsedMs,
                status = VoskComparisonStatus.FAILED,
                errorMessage = ex.message ?: "Vosk comparison failed unexpectedly."
            )
        }
    }

    private suspend fun persistResult(
        request: VoskComparisonRequest,
        whisperText: String,
        voskLanguage: String,
        voskSegments: List<AsrSegmentSnapshot>,
        elapsedMs: Long,
        status: VoskComparisonStatus,
        errorMessage: String?
    ): VoskComparisonRecord {
        val record = VoskComparisonRecord(
            id = request.recordId,
            projectId = request.projectId,
            wavPath = request.wavFile.absolutePath,
            voskModelId = request.voskModelId,
            voskLanguageCode = voskLanguage,
            whisperLanguageCode = request.whisperLanguageCode,
            whisperSegments = request.whisperSegmentsSnapshot,
            whisperTranscriptText = whisperText,
            voskSegments = voskSegments,
            voskTranscriptText = AsrSnapshotCodec.joinText(voskSegments),
            voskProcessingTimeMs = elapsedMs,
            whisperProcessingTimeMs = request.whisperProcessingTimeMs,
            status = status,
            errorMessage = errorMessage,
            createdAtEpochMs = clockMs()
        )
        store.save(record)
        return record
    }
}
