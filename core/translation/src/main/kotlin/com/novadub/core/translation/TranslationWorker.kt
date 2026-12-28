package com.novadub.core.translation

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.novadub.core.data.repository.RoomProjectRepository
import com.novadub.core.database.NovaDubDatabase
import com.novadub.core.model.TranslationBatchMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext

/**
 * Background WorkManager worker translating a project's transcript segments into Telugu
 * using the modular [TranslationEngine] foundation.
 *
 * - Uses ExistingWorkPolicy.KEEP to prevent duplicate concurrent translation jobs.
 * - Strictly independent from Whisper transcription.
 * - Updates ONLY translation columns in Room (`targetText`, `translationStatus`, `translationError`).
 * - Releases ONNX Runtime native sessions in `finally` to prevent low-memory crashes.
 */
class TranslationWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val projectId = inputData.getString(KEY_PROJECT_ID)
            ?: return Result.failure(workDataOf(KEY_ERROR to "Missing project ID."))
        val modeName = inputData.getString(KEY_BATCH_MODE) ?: TranslationBatchMode.PENDING_AND_FAILED.name
        val mode = runCatching { TranslationBatchMode.valueOf(modeName) }
            .getOrDefault(TranslationBatchMode.PENDING_AND_FAILED)

        val db = NovaDubDatabase.create(applicationContext)
        val repository = RoomProjectRepository(
            projectDao = db.projectDao(),
            transcriptDao = db.transcriptDao(),
            voiceAssignmentDao = db.voiceAssignmentDao()
        )
        val modelManager = IndicTrans2ModelManager(applicationContext)
        val engine: TranslationEngine = OnnxIndicTrans2Engine(modelManager)

        val cancelHook = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                engine.requestCancel()
            }
        }

        return try {
            val activeSegments = repository.getTranscriptSegments(projectId)
            if (activeSegments.isEmpty()) {
                return Result.failure(workDataOf(KEY_ERROR to "No active transcript segments to translate."))
            }

            if (!engine.isModelAvailable()) {
                return Result.failure(
                    workDataOf(
                        KEY_ERROR to "IndicTrans2 200M INT8 ONNX model is not downloaded yet. Open Model Manager to download (~317 MB)."
                    )
                )
            }

            if (!engine.isTokenizerReady) {
                return Result.failure(
                    workDataOf(
                        KEY_ERROR to "IndicTrans2 tokenizer files (tokenizer_src.json / dict.TGT.json) are missing or incomplete. Re-verify the bundle in Model Manager."
                    )
                )
            }

            val batchStart = System.currentTimeMillis()
            val summary = TranslationBatchMapper.translateBatch(
                allSegments = activeSegments,
                engine = engine,
                mode = mode,
                onProgress = { completed, total, message ->
                    val pct = if (total > 0) ((completed * 100) / total).coerceIn(0, 100) else 0
                    setProgressAsync(
                        workDataOf(
                            KEY_PROGRESS_PCT to pct,
                            KEY_COMPLETED_COUNT to completed,
                            KEY_TOTAL_COUNT to total,
                            KEY_MESSAGE to message
                        )
                    )
                },
                onSegmentUpdated = { updated ->
                    repository.updateSegmentTranslation(
                        segmentId = updated.id,
                        targetText = updated.targetText,
                        status = updated.translationStatus,
                        errorMessage = updated.translationError
                    )
                }
            )
            val elapsedMs = (System.currentTimeMillis() - batchStart).coerceAtLeast(0L)
            val avgMs = if (summary.translatedCount > 0) elapsedMs / summary.translatedCount else 0L
            val summaryMsg = if (summary.translatedCount > 0) {
                "Translated ${summary.translatedCount}, skipped ${summary.skippedCount}, failed ${summary.failedCount} (${avgMs} ms/seg avg)."
            } else {
                "Translated ${summary.translatedCount}, skipped ${summary.skippedCount}, failed ${summary.failedCount}."
            }

            Result.success(
                workDataOf(
                    KEY_TRANSLATED_COUNT to summary.translatedCount,
                    KEY_FAILED_COUNT to summary.failedCount,
                    KEY_SKIPPED_COUNT to summary.skippedCount,
                    KEY_MESSAGE to summaryMsg
                )
            )
        } catch (_: CancellationException) {
            engine.requestCancel()
            Result.failure(workDataOf(KEY_ERROR to "Translation cancelled. Already-saved segments were preserved."))
        } catch (ex: Exception) {
            Result.failure(workDataOf(KEY_ERROR to (ex.message ?: "Translation failed.")))
        } finally {
            cancelHook?.dispose()
            engine.release()
        }
    }

    companion object {
        const val KEY_PROJECT_ID = "project_id"
        const val KEY_BATCH_MODE = "batch_mode"
        const val KEY_PROGRESS_PCT = "progress_pct"
        const val KEY_COMPLETED_COUNT = "completed_count"
        const val KEY_TOTAL_COUNT = "total_count"
        const val KEY_TRANSLATED_COUNT = "translated_count"
        const val KEY_FAILED_COUNT = "failed_count"
        const val KEY_SKIPPED_COUNT = "skipped_count"
        const val KEY_MESSAGE = "message"
        const val KEY_ERROR = "error"

        fun uniqueWorkName(projectId: String): String = "novadub_translate_$projectId"

        fun enqueue(
            context: Context,
            projectId: String,
            mode: TranslationBatchMode = TranslationBatchMode.PENDING_AND_FAILED
        ) {
            val request = OneTimeWorkRequestBuilder<TranslationWorker>()
                .setInputData(
                    workDataOf(
                        KEY_PROJECT_ID to projectId,
                        KEY_BATCH_MODE to mode.name
                    )
                )
                .addTag("translation")
                .addTag("project:$projectId")
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                uniqueWorkName(projectId),
                ExistingWorkPolicy.KEEP,
                request
            )
        }

        fun cancel(context: Context, projectId: String) {
            WorkManager.getInstance(context).cancelUniqueWork(uniqueWorkName(projectId))
        }
    }
}
