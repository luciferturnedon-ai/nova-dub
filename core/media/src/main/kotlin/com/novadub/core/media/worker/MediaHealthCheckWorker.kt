package com.novadub.core.media.worker

import android.content.Context
import android.net.Uri
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf

/**
 * Real WorkManager task used in Phase 1 to verify persisted SAF video URI accessibility
 * in the background (project health check / recovery detection).
 *
 * Phase 2 AI pipeline workers (Audio Extraction, Whisper.cpp, IndicTrans2, TTS, FFmpeg Render)
 * will be registered beside this worker once models are verified and approved.
 */
class MediaHealthCheckWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val uriString = inputData.getString(KEY_VIDEO_URI) ?: return Result.failure(
            workDataOf(KEY_RESULT_MESSAGE to "Missing source video URI.")
        )
        return try {
            val readable = applicationContext.contentResolver
                .openAssetFileDescriptor(Uri.parse(uriString), "r")
                ?.use { true } ?: false
            if (readable) {
                Result.success(workDataOf(KEY_RESULT_MESSAGE to "Source video URI is accessible."))
            } else {
                Result.failure(workDataOf(KEY_RESULT_MESSAGE to "Source video URI is no longer readable."))
            }
        } catch (ex: Exception) {
            Result.failure(
                workDataOf(KEY_RESULT_MESSAGE to (ex.message ?: "Unable to verify video URI."))
            )
        }
    }

    companion object {
        const val KEY_VIDEO_URI = "video_uri"
        const val KEY_RESULT_MESSAGE = "result_message"
        private const val UNIQUE_WORK_PREFIX = "novadub_health_check_"

        fun enqueue(context: Context, projectId: String, videoUri: String) {
            val request = OneTimeWorkRequestBuilder<MediaHealthCheckWorker>()
                .setInputData(workDataOf(KEY_VIDEO_URI to videoUri))
                .addTag("project:$projectId")
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                "$UNIQUE_WORK_PREFIX$projectId",
                ExistingWorkPolicy.REPLACE,
                request
            )
        }
    }
}
