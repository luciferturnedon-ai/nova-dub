package com.novadub.core.multiengine

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.novadub.core.database.NovaDubDatabase
import com.novadub.core.database.vosk.VoskComparisonDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import java.io.File

/**
 * Separate, opt-in WorkManager job named `"CompareWithVosk"` that runs offline Vosk ASR
 * against the same extracted 16 kHz mono PCM WAV used by Whisper.cpp.
 *
 * Strict preservation guarantees:
 * - READ-ONLY access to `NovaDubDatabase.transcriptDao().getSegments(projectId)`.
 * - NEVER modifies, replaces, or overwrites Whisper.cpp segments.
 * - Writes comparison results strictly to isolated `VoskComparisonDatabase` (`novadub_vosk_comparisons.db`).
 * - NEVER enqueued automatically during normal dubbing, extraction, or Whisper transcription.
 * - Uses `ExistingWorkPolicy.KEEP` under unique name `"CompareWithVosk"` so only one Kaldi model
 *   runs in memory at a time.
 */
class CompareWithVoskWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val projectId = inputData.getString(KEY_PROJECT_ID)
            ?: return Result.failure(workDataOf(KEY_ERROR to "Missing project ID."))
        val wavPath = inputData.getString(KEY_WAV_PATH)
            ?: return Result.failure(workDataOf(KEY_ERROR to "Missing extracted WAV audio path."))
        val voskModelId = inputData.getString(KEY_VOSK_MODEL_ID)
            ?: DEFAULT_VOSK_MODEL_ID
        val whisperLanguageCode = inputData.getString(KEY_WHISPER_LANGUAGE_CODE) ?: "en"

        val voskAdapter = VoskOfflineAsrAdapter(applicationContext)
        val comparisonStore = RoomVoskComparisonStore(
            VoskComparisonDatabase.create(applicationContext).comparisonDao()
        )
        val executor = VoskComparisonExecutor(
            runner = RealVoskTranscriptionRunner(voskAdapter),
            store = comparisonStore
        )

        val cancelHook = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                voskAdapter.cancelActiveJob()
            }
        }

        return try {
            // Read-only snapshot of current active Whisper segments — never mutated.
            val whisperEntities = NovaDubDatabase.create(applicationContext)
                .transcriptDao()
                .getSegments(projectId)
            val whisperSnapshot = whisperEntities
                .sortedWith(compareBy({ it.startMs }, { it.orderIndex }))
                .mapIndexed { idx, entity ->
                    AsrSegmentSnapshot(
                        id = entity.id,
                        orderIndex = idx,
                        startMs = entity.startMs,
                        endMs = entity.endMs,
                        sourceText = entity.sourceText
                    )
                }

            var lastPct = -1
            val record = executor.execute(
                request = VoskComparisonRequest(
                    projectId = projectId,
                    wavFile = File(wavPath),
                    voskModelId = voskModelId,
                    whisperLanguageCode = whisperLanguageCode,
                    whisperSegmentsSnapshot = whisperSnapshot,
                    whisperProcessingTimeMs = null // Do not fabricate unmeasured Whisper elapsed time
                ),
                onProgress = { fraction, message ->
                    if (isStopped) {
                        voskAdapter.cancelActiveJob()
                    }
                    val pct = (fraction * 100f).toInt().coerceIn(0, 100)
                    if (pct != lastPct || fraction >= 1f) {
                        lastPct = pct
                        setProgressAsync(
                            workDataOf(
                                KEY_PROGRESS_PCT to pct,
                                KEY_MESSAGE to message,
                                KEY_PROJECT_ID to projectId,
                                KEY_VOSK_MODEL_ID to voskModelId
                            )
                        )
                    }
                }
            )

            when (record.status) {
                VoskComparisonStatus.SUCCEEDED -> Result.success(
                    workDataOf(
                        KEY_RECORD_ID to record.id,
                        KEY_PROJECT_ID to projectId,
                        KEY_VOSK_MODEL_ID to voskModelId,
                        KEY_VOSK_SEGMENT_COUNT to record.voskSegmentCount,
                        KEY_VOSK_LATENCY_MS to record.voskProcessingTimeMs,
                        KEY_MESSAGE to "Vosk comparison complete: ${record.voskSegmentCount} segment(s) in ${record.voskProcessingTimeMs} ms."
                    )
                )
                VoskComparisonStatus.CANCELLED -> Result.failure(
                    workDataOf(
                        KEY_RECORD_ID to record.id,
                        KEY_ERROR to (record.errorMessage ?: "Vosk comparison cancelled.")
                    )
                )
                VoskComparisonStatus.FAILED -> Result.failure(
                    workDataOf(
                        KEY_RECORD_ID to record.id,
                        KEY_ERROR to (record.errorMessage ?: "Vosk comparison failed.")
                    )
                )
            }
        } catch (_: CancellationException) {
            voskAdapter.cancelActiveJob()
            Result.failure(workDataOf(KEY_ERROR to "Vosk comparison cancelled."))
        } catch (ex: Exception) {
            Result.failure(workDataOf(KEY_ERROR to (ex.message ?: "CompareWithVosk worker error.")))
        } finally {
            cancelHook?.dispose()
            voskAdapter.releaseResources()
        }
    }

    companion object {
        const val UNIQUE_WORK_NAME = "CompareWithVosk"
        const val WORK_TAG = "CompareWithVosk"
        const val DEFAULT_VOSK_MODEL_ID = "vosk-model-small-en-us-0.15"

        const val KEY_PROJECT_ID = "project_id"
        const val KEY_WAV_PATH = "wav_path"
        const val KEY_VOSK_MODEL_ID = "vosk_model_id"
        const val KEY_WHISPER_LANGUAGE_CODE = "whisper_language_code"
        const val KEY_PROGRESS_PCT = "progress_pct"
        const val KEY_MESSAGE = "message"
        const val KEY_ERROR = "error"
        const val KEY_RECORD_ID = "record_id"
        const val KEY_VOSK_SEGMENT_COUNT = "vosk_segment_count"
        const val KEY_VOSK_LATENCY_MS = "vosk_latency_ms"

        fun defaultModelIdForLanguage(languageCode: String): String = when {
            languageCode.equals("en-IN", ignoreCase = true) -> "vosk-model-small-en-in-0.4"
            languageCode.startsWith("te", ignoreCase = true) -> "vosk-model-small-te-0.42"
            else -> DEFAULT_VOSK_MODEL_ID
        }

        fun enqueue(
            context: Context,
            projectId: String,
            wavPath: String,
            voskModelId: String,
            whisperLanguageCode: String
        ) {
            val request = OneTimeWorkRequestBuilder<CompareWithVoskWorker>()
                .setInputData(
                    workDataOf(
                        KEY_PROJECT_ID to projectId,
                        KEY_WAV_PATH to wavPath,
                        KEY_VOSK_MODEL_ID to voskModelId,
                        KEY_WHISPER_LANGUAGE_CODE to whisperLanguageCode
                    )
                )
                .addTag(WORK_TAG)
                .addTag("project:$projectId")
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                ExistingWorkPolicy.KEEP,
                request
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_WORK_NAME)
        }
    }
}
