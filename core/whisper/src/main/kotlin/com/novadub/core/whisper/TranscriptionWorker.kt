package com.novadub.core.whisper

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.novadub.core.database.NovaDubDatabase
import com.novadub.core.database.mapper.toEntity
import com.novadub.core.model.StudioResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import java.io.File

/**
 * Background WorkManager worker executing offline whisper.cpp transcription for a project.
 *
 * - Uses ExistingWorkPolicy.KEEP to prevent duplicate transcription jobs for the same project.
 * - Reports live progress via WorkInfo.progress using thread-safe setProgressAsync().
 * - Hooks coroutine cancellation directly into native ggml abort_callback.
 * - Writes completed English transcript segments directly into Room so results survive backgrounding.
 */
class TranscriptionWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val projectId = inputData.getString(KEY_PROJECT_ID)
            ?: return Result.failure(workDataOf(KEY_ERROR to "Missing project ID."))
        val wavPath = inputData.getString(KEY_WAV_PATH)
            ?: return Result.failure(workDataOf(KEY_ERROR to "Missing extracted WAV audio path."))
        val modelId = inputData.getString(KEY_MODEL_ID) ?: WhisperModelManager.DEFAULT_MODEL_ID
        val replaceExisting = inputData.getBoolean(KEY_REPLACE_EXISTING, true)
        val languageCode = inputData.getString(KEY_LANGUAGE_CODE) ?: "en"
        val initialPrompt = inputData.getString(KEY_INITIAL_PROMPT)?.takeIf { it.isNotBlank() }

        val modelManager = WhisperModelManager(applicationContext)
        val service = WhisperTranscriptionService(modelManager)

        // Hook WorkManager cancellation straight into native whisper.cpp abort flag.
        val cancelHook = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                service.cancelActiveJob()
            }
        }

        return try {
            var lastPct = -1
            val result = service.transcribeWav(
                projectId = projectId,
                wavFile = File(wavPath),
                modelId = modelId,
                languageCode = languageCode,
                initialPrompt = initialPrompt,
                onProgress = { fraction, message, currentChunk, totalChunks ->
                    if (isStopped) {
                        service.cancelActiveJob()
                    }
                    val pct = (fraction * 100f).toInt().coerceIn(0, 100)
                    if (pct != lastPct || fraction >= 1f) {
                        lastPct = pct
                        setProgressAsync(
                            workDataOf(
                                KEY_PROGRESS_PCT to pct,
                                KEY_MESSAGE to message,
                                KEY_CURRENT_CHUNK to currentChunk,
                                KEY_TOTAL_CHUNKS to totalChunks
                            )
                        )
                    }
                }
            )

            when (result) {
                is StudioResult.Success -> {
                    val db = NovaDubDatabase.create(applicationContext)
                    val transcriptDao = db.transcriptDao()
                    val entities = result.data.map { it.toEntity() }
                    if (replaceExisting) {
                        transcriptDao.replaceSegmentsForProject(projectId, entities)
                    } else {
                        transcriptDao.upsertSegments(entities)
                    }
                    Result.success(
                        workDataOf(
                            KEY_SEGMENT_COUNT to result.data.size,
                            KEY_MESSAGE to "Saved ${result.data.size} English segment(s) to transcript."
                        )
                    )
                }
                is StudioResult.Error -> {
                    Result.failure(workDataOf(KEY_ERROR to result.message))
                }
            }
        } catch (_: CancellationException) {
            service.cancelActiveJob()
            Result.failure(workDataOf(KEY_ERROR to "Transcription cancelled."))
        } catch (ex: Exception) {
            Result.failure(workDataOf(KEY_ERROR to (ex.message ?: "Transcription worker error.")))
        } finally {
            cancelHook?.dispose()
            service.cancelActiveJob()
        }
    }

    companion object {
        const val KEY_PROJECT_ID = "project_id"
        const val KEY_WAV_PATH = "wav_path"
        const val KEY_MODEL_ID = "model_id"
        const val KEY_REPLACE_EXISTING = "replace_existing"
        const val KEY_LANGUAGE_CODE = "language_code"
        const val KEY_INITIAL_PROMPT = "initial_prompt"
        const val KEY_PROGRESS_PCT = "progress_pct"
        const val KEY_MESSAGE = "message"
        const val KEY_ERROR = "error"
        const val KEY_SEGMENT_COUNT = "segment_count"
        const val KEY_CURRENT_CHUNK = "current_chunk"
        const val KEY_TOTAL_CHUNKS = "total_chunks"

        fun uniqueWorkName(projectId: String): String = "novadub_transcribe_$projectId"

        fun enqueue(
            context: Context,
            projectId: String,
            wavPath: String,
            modelId: String,
            replaceExisting: Boolean = true,
            languageCode: String = "en",
            initialPrompt: String? = null
        ) {
            val request = OneTimeWorkRequestBuilder<TranscriptionWorker>()
                .setInputData(
                    workDataOf(
                        KEY_PROJECT_ID to projectId,
                        KEY_WAV_PATH to wavPath,
                        KEY_MODEL_ID to modelId,
                        KEY_REPLACE_EXISTING to replaceExisting,
                        KEY_LANGUAGE_CODE to languageCode,
                        KEY_INITIAL_PROMPT to initialPrompt.orEmpty()
                    )
                )
                .addTag("transcription")
                .addTag("project:$projectId")
                .build()

            // KEEP prevents duplicate concurrent transcription jobs for the same project.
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
