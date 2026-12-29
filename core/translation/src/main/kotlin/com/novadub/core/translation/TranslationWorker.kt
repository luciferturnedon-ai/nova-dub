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
import com.novadub.core.model.LocalizationStyle
import com.novadub.core.model.TranslationBatchMode
import com.novadub.core.model.TranslationLanguagePair
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext

/**
 * Background WorkManager worker running Phase 3C context-aware cinematic localization
 * (with Phase 3B direct IndicTrans2 ONNX fallback when `KEY_CONTEXT_AWARE = false`).
 *
 * Guarantees:
 * - ExistingWorkPolicy.KEEP prevents duplicate concurrent translation jobs.
 * - Strictly independent from Whisper transcription.
 * - Never alters segment ID, timestamps, speakerLabel, sourceText, orderIndex, or isDeleted.
 * - Preserves manual (`MANUAL`) translations unless FORCE_ALL is explicitly selected.
 * - Releases ONNX Runtime native sessions in `finally`.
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
        val styleName = inputData.getString(KEY_LOCALIZATION_STYLE) ?: LocalizationStyle.CINEMATIC.name
        val style = runCatching { LocalizationStyle.valueOf(styleName) }
            .getOrDefault(LocalizationStyle.CINEMATIC)
        val contextAware = inputData.getBoolean(KEY_CONTEXT_AWARE, true)
        val sourceCode = inputData.getString(KEY_SOURCE_LANG) ?: TranslationLanguagePair.INDIC_ENGLISH_LATN
        val targetCode = inputData.getString(KEY_TARGET_LANG) ?: TranslationLanguagePair.INDIC_TELUGU_TELU

        val db = NovaDubDatabase.create(applicationContext)
        val repository = RoomProjectRepository(
            projectDao = db.projectDao(),
            transcriptDao = db.transcriptDao(),
            voiceAssignmentDao = db.voiceAssignmentDao(),
            glossaryDao = db.glossaryDao(),
            characterMemoryDao = db.characterMemoryDao()
        )
        val modelManager = IndicTrans2ModelManager(applicationContext)
        val indicEngine = OnnxIndicTrans2Engine(modelManager)
        val router = TranslationAdapterRouter(
            adapters = listOf(
                IndicTrans2OnnxAdapter(indicEngine),
                NllbOfflineAdapter(),
                OptionalCloudProviderAdapter()
            )
        )
        val localizer = CinematicLocalizationEngine(router)

        val cancelHook = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                localizer.cancelAll(sourceCode, targetCode)
            }
        }

        return try {
            val activeSegments = repository.getTranscriptSegments(projectId)
            if (activeSegments.isEmpty()) {
                return Result.failure(workDataOf(KEY_ERROR to "No active transcript segments to translate."))
            }

            val adapter = router.findAdapter(sourceCode, targetCode, requireInstalled = false)
                ?: return Result.failure(
                    workDataOf(KEY_ERROR to "Unsupported language pair: $sourceCode → $targetCode.")
                )
            if (!adapter.getModelInfo().isOffline) {
                return Result.failure(
                    workDataOf(KEY_ERROR to "Cloud translation is opt-in only and disabled in local worker mode.")
                )
            }
            if (!adapter.isModelInstalled()) {
                return Result.failure(
                    workDataOf(
                        KEY_ERROR to "Model for ${adapter.getModelInfo().displayName} is not installed yet. Open Model Manager (~317 MB)."
                    )
                )
            }
            if (!indicEngine.isTokenizerReady && adapter is IndicTrans2OnnxAdapter) {
                return Result.failure(
                    workDataOf(
                        KEY_ERROR to "IndicTrans2 tokenizer files (tokenizer_src.json / dict.TGT.json) are missing or incomplete. Re-verify the bundle in Model Manager."
                    )
                )
            }

            val glossary = if (contextAware) repository.getGlossary(projectId) else emptyList()
            val characterMemory = if (contextAware) repository.getCharacterMemory(projectId) else emptyList()

            val batchStart = System.currentTimeMillis()
            val summary = localizer.localizeBatch(
                allSegments = activeSegments,
                style = style,
                sourceCode = sourceCode,
                targetCode = targetCode,
                glossary = glossary,
                characterMemory = characterMemory,
                contextAwareEnabled = contextAware,
                forceAll = mode == TranslationBatchMode.FORCE_ALL,
                retryFailedOnly = mode == TranslationBatchMode.RETRY_FAILED_ONLY,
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
                onSegmentLocalized = { updated, report ->
                    repository.updateSegmentLocalization(
                        segmentId = updated.id,
                        targetText = updated.targetText,
                        status = updated.translationStatus,
                        errorMessage = updated.translationError,
                        style = updated.localizationStyle,
                        quality = report?.level ?: updated.localizationQuality,
                        qualityIssuesSummary = report?.issues?.joinToString("; ")?.ifBlank { null }
                            ?: updated.qualityIssuesSummary
                    )
                }
            )
            val elapsedMs = (System.currentTimeMillis() - batchStart).coerceAtLeast(0L)
            val avgMs = if (summary.translatedCount > 0) elapsedMs / summary.translatedCount else 0L
            val modeLabel = if (contextAware) "${style.displayName} · Context" else "Direct Phase 3B"
            val summaryMsg = if (summary.translatedCount > 0) {
                "[$modeLabel] Translated ${summary.translatedCount}, skipped ${summary.skippedCount}, failed ${summary.failedCount} (${avgMs} ms/seg avg)."
            } else {
                "[$modeLabel] Translated ${summary.translatedCount}, skipped ${summary.skippedCount}, failed ${summary.failedCount}."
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
            localizer.cancelAll(sourceCode, targetCode)
            Result.failure(workDataOf(KEY_ERROR to "Translation cancelled. Already-saved segments were preserved."))
        } catch (ex: Exception) {
            Result.failure(workDataOf(KEY_ERROR to (ex.message ?: "Translation failed.")))
        } finally {
            cancelHook?.dispose()
            localizer.clearCache()
            router.releaseAll()
        }
    }

    companion object {
        const val KEY_PROJECT_ID = "project_id"
        const val KEY_BATCH_MODE = "batch_mode"
        const val KEY_LOCALIZATION_STYLE = "localization_style"
        const val KEY_CONTEXT_AWARE = "context_aware"
        const val KEY_SOURCE_LANG = "source_lang"
        const val KEY_TARGET_LANG = "target_lang"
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
            mode: TranslationBatchMode = TranslationBatchMode.PENDING_AND_FAILED,
            style: LocalizationStyle = LocalizationStyle.CINEMATIC,
            contextAware: Boolean = true,
            sourceCode: String = TranslationLanguagePair.INDIC_ENGLISH_LATN,
            targetCode: String = TranslationLanguagePair.INDIC_TELUGU_TELU
        ) {
            val request = OneTimeWorkRequestBuilder<TranslationWorker>()
                .setInputData(
                    workDataOf(
                        KEY_PROJECT_ID to projectId,
                        KEY_BATCH_MODE to mode.name,
                        KEY_LOCALIZATION_STYLE to style.name,
                        KEY_CONTEXT_AWARE to contextAware,
                        KEY_SOURCE_LANG to sourceCode,
                        KEY_TARGET_LANG to targetCode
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
