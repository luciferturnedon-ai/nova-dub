package com.novadub.core.model

/**
 * Metadata for a 16 kHz mono signed 16-bit PCM WAV file extracted from a project's source video.
 * Stored inside app-private storage; the original source video is never modified.
 */
data class ExtractedAudioAsset(
    val filePath: String,
    val sourceVideoUri: String,
    val sampleRateHz: Int = 16_000,
    val channels: Int = 1,
    val bitsPerSample: Int = 16,
    val durationMs: Long,
    val fileSizeBytes: Long,
    val createdAtEpochMs: Long
) {
    val formattedDuration: String
        get() = formatTimestamp(durationMs)

    val formattedSize: String
        get() = formatByteSize(fileSizeBytes)

    val formatSummary: String
        get() = "${sampleRateHz / 1000} kHz · ${if (channels == 1) "Mono" else "$channels ch"} · ${bitsPerSample}-bit PCM WAV"
}

/**
 * Verified open-source GGML Whisper model specification for offline English transcription.
 * Models are downloaded ONLY after explicit user approval and verified via SHA-256.
 */
data class WhisperModelSpec(
    val id: String,
    val displayName: String,
    val filename: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val sha256: String,
    val recommendedRamGb: Int,
    val license: String,
    val sourceAttribution: String,
    val description: String,
    val speedAccuracyNote: String
) {
    val formattedSize: String
        get() = formatByteSize(sizeBytes)
}

/**
 * Local download/verification state of a Whisper model in app-private storage.
 */
data class WhisperModelStatus(
    val spec: WhisperModelSpec,
    val isDownloaded: Boolean = false,
    val isVerified: Boolean = false,
    val isSelected: Boolean = false,
    val localPath: String? = null,
    val actualSizeBytes: Long = 0L,
    val isDownloading: Boolean = false,
    val downloadProgress: Float = 0f,
    val downloadedBytes: Long = 0L,
    val errorMessage: String? = null
)

/**
 * Structured progress update for audio extraction or Whisper transcription jobs.
 */
data class ProcessingProgress(
    val stage: String,
    val projectId: String,
    val fraction: Float,
    val message: String,
    val isCancellable: Boolean = true,
    val currentChunk: Int = 0,
    val totalChunks: Int = 0
)

/**
 * Deterministic JSON exporter for project transcripts (zero extra dependencies).
 */
object TranscriptJsonExporter {
    fun format(
        project: DubProject?,
        segments: List<TranscriptSegment>
    ): String {
        val ordered = segments.sortedWith(compareBy({ it.startMs }, { it.orderIndex }))
        return buildString {
            appendLine("{")
            appendLine("  \"format\": \"novadub-transcript-v1\",")
            appendLine("  \"projectId\": ${jsonString(project?.id.orEmpty())},")
            appendLine("  \"projectTitle\": ${jsonString(project?.title.orEmpty())},")
            appendLine("  \"sourceLanguage\": ${jsonString(project?.sourceLanguage?.code ?: "en-US")},")
            appendLine("  \"targetLanguage\": ${jsonString(project?.targetLanguage?.code ?: "te-IN")},")
            appendLine("  \"segmentCount\": ${ordered.size},")
            appendLine("  \"segments\": [")
            ordered.forEachIndexed { index, seg ->
                appendLine("    {")
                appendLine("      \"id\": ${jsonString(seg.id)},")
                appendLine("      \"orderIndex\": $index,")
                appendLine("      \"startMs\": ${seg.startMs},")
                appendLine("      \"endMs\": ${seg.endMs},")
                appendLine("      \"startTimestamp\": ${jsonString(formatSrtTimestamp(seg.startMs))},")
                appendLine("      \"endTimestamp\": ${jsonString(formatSrtTimestamp(seg.endMs))},")
                appendLine("      \"speakerLabel\": ${jsonString(seg.speakerLabel)},")
                appendLine("      \"sourceText\": ${jsonString(seg.sourceText)},")
                appendLine("      \"targetText\": ${jsonString(seg.targetText)},")
                appendLine("      \"translationStatus\": ${jsonString(seg.translationStatus.name)},")
                appendLine("      \"translationError\": ${seg.translationError?.let { jsonString(it) } ?: "null"},")
                appendLine("      \"localizationStyle\": ${jsonString(seg.localizationStyle.name)},")
                appendLine("      \"localizationQuality\": ${seg.localizationQuality?.let { jsonString(it.name) } ?: "null"},")
                appendLine("      \"qualityIssuesSummary\": ${seg.qualityIssuesSummary?.let { jsonString(it) } ?: "null"},")
                appendLine("      \"originalAsrText\": ${seg.originalAsrText?.let { jsonString(it) } ?: "null"},")
                appendLine("      \"asrCorrectedText\": ${seg.asrCorrectedText?.let { jsonString(it) } ?: "null"},")
                appendLine("      \"notes\": ${jsonString(seg.notes)}")
                append("    }")
                if (index < ordered.lastIndex) append(",")
                appendLine()
            }
            appendLine("  ]")
            appendLine("}")
        }
    }

    private fun jsonString(value: String): String {
        val escaped = buildString {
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
        }
        return "\"$escaped\""
    }
}
