package com.novadub.core.translation

import com.novadub.core.model.StudioResult
import com.novadub.core.model.TranscriptSegment
import com.novadub.core.model.TranslationBatchMode
import com.novadub.core.model.TranslationStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

data class TranslationBatchSummary(
    val totalTargeted: Int,
    val translatedCount: Int,
    val skippedCount: Int,
    val failedCount: Int,
    val updatedSegments: List<TranscriptSegment>
)

/**
 * Pure Kotlin batch translator and immutable-metadata mapper.
 *
 * Guarantees:
 * - Never alters segment ID, projectId, orderIndex, startMs, endMs, speakerLabel, sourceText, or notes.
 * - Never duplicates segment IDs.
 * - Preserves manually edited Telugu text (`MANUAL`) unless `FORCE_ALL` is explicitly selected.
 * - Handles blank/empty English lines cleanly as `SKIPPED`.
 * - Supports targeted retry of `FAILED` segments only.
 * - Persists each segment result via [onSegmentUpdated] as soon as it finishes so partial progress survives cancel/failure.
 */
object TranslationBatchMapper {

    fun selectCandidates(
        segments: List<TranscriptSegment>,
        mode: TranslationBatchMode
    ): List<TranscriptSegment> {
        val ordered = segments.sortedWith(compareBy({ it.startMs }, { it.orderIndex }))
        val distinct = ordered.distinctBy { it.id }
        return when (mode) {
            TranslationBatchMode.PENDING_AND_FAILED ->
                distinct.filter {
                    it.translationStatus == TranslationStatus.PENDING ||
                        it.translationStatus == TranslationStatus.FAILED
                }
            TranslationBatchMode.RETRY_FAILED_ONLY ->
                distinct.filter { it.translationStatus == TranslationStatus.FAILED }
            TranslationBatchMode.FORCE_ALL -> distinct
        }
    }

    /**
     * Applies a [SegmentTranslationResult] onto the original [TranscriptSegment] without
     * mutating any structural or timing metadata.
     */
    fun applyResult(
        original: TranscriptSegment,
        result: SegmentTranslationResult,
        nowEpochMs: Long = System.currentTimeMillis()
    ): TranscriptSegment {
        require(original.id == result.segmentId) {
            "Segment ID mismatch: expected ${original.id}, got ${result.segmentId}"
        }
        return original.copy(
            targetText = when (result.status) {
                TranslationStatus.TRANSLATED, TranslationStatus.MANUAL -> result.targetText
                TranslationStatus.FAILED, TranslationStatus.SKIPPED, TranslationStatus.PENDING -> original.targetText
            },
            translationStatus = result.status,
            translationError = result.errorMessage,
            updatedAtEpochMs = nowEpochMs
        )
    }

    suspend fun translateBatch(
        allSegments: List<TranscriptSegment>,
        engine: TranslationEngine,
        mode: TranslationBatchMode = TranslationBatchMode.PENDING_AND_FAILED,
        nowProvider: () -> Long = System::currentTimeMillis,
        onProgress: (completed: Int, total: Int, message: String) -> Unit = { _, _, _ -> },
        onSegmentUpdated: suspend (TranscriptSegment) -> Unit = {}
    ): TranslationBatchSummary {
        val candidates = selectCandidates(allSegments, mode)
        if (candidates.isEmpty()) {
            return TranslationBatchSummary(
                totalTargeted = 0,
                translatedCount = 0,
                skippedCount = 0,
                failedCount = 0,
                updatedSegments = emptyList()
            )
        }

        var translated = 0
        var skipped = 0
        var failed = 0
        val updated = ArrayList<TranscriptSegment>(candidates.size)

        candidates.forEachIndexed { index, segment ->
            currentCoroutineContext().ensureActive()

            val english = segment.sourceText.trim()
            val mappedResult = when {
                english.isEmpty() -> {
                    skipped++
                    SegmentTranslationResult(
                        segmentId = segment.id,
                        sourceText = segment.sourceText,
                        targetText = "",
                        status = TranslationStatus.SKIPPED,
                        errorMessage = null
                    )
                }
                IndicTrans2TextProcessor.isNonVerbalTag(english) -> {
                    // Keep event markers like [MUSIC] unchanged rather than mistranslating them.
                    skipped++
                    SegmentTranslationResult(
                        segmentId = segment.id,
                        sourceText = segment.sourceText,
                        targetText = english,
                        status = TranslationStatus.SKIPPED,
                        errorMessage = null
                    )
                }
                else -> {
                    when (val res = engine.translateText(english)) {
                        is StudioResult.Success -> {
                            val cleanTelugu = res.data.trim()
                            if (cleanTelugu.isEmpty()) {
                                failed++
                                SegmentTranslationResult(
                                    segmentId = segment.id,
                                    sourceText = segment.sourceText,
                                    targetText = "",
                                    status = TranslationStatus.FAILED,
                                    errorMessage = "Translation engine returned an empty result."
                                )
                            } else {
                                translated++
                                SegmentTranslationResult(
                                    segmentId = segment.id,
                                    sourceText = segment.sourceText,
                                    targetText = cleanTelugu,
                                    status = TranslationStatus.TRANSLATED,
                                    errorMessage = null
                                )
                            }
                        }
                        is StudioResult.Error -> {
                            failed++
                            SegmentTranslationResult(
                                segmentId = segment.id,
                                sourceText = segment.sourceText,
                                targetText = "",
                                status = TranslationStatus.FAILED,
                                errorMessage = res.message
                            )
                        }
                    }
                }
            }

            // Preserve non-verbal marker text (e.g. [MUSIC]) while keeping SKIPPED status.
            val patched = if (mappedResult.status == TranslationStatus.SKIPPED && mappedResult.targetText.isNotEmpty()) {
                segment.copy(
                    targetText = mappedResult.targetText,
                    translationStatus = TranslationStatus.SKIPPED,
                    translationError = null,
                    updatedAtEpochMs = nowProvider()
                )
            } else {
                applyResult(segment, mappedResult, nowProvider())
            }

            onSegmentUpdated(patched)
            updated.add(patched)

            onProgress(
                index + 1,
                candidates.size,
                "Processed ${index + 1}/${candidates.size} segment(s) · $translated translated, $failed failed"
            )
        }

        currentCoroutineContext().ensureActive()
        return TranslationBatchSummary(
            totalTargeted = candidates.size,
            translatedCount = translated,
            skippedCount = skipped,
            failedCount = failed,
            updatedSegments = updated
        )
    }
}
