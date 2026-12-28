package com.novadub.core.data.saf

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.novadub.core.model.StudioErrorCode
import com.novadub.core.model.StudioResult
import com.novadub.core.model.VideoAsset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Safely imports video references using Android Storage Access Framework.
 * - Never copies, moves, or modifies the user's source file.
 * - Requests persistable read URI permission so playback survives app restarts.
 * - Extracts real metadata using MediaMetadataRetriever.
 */
class SafVideoImporter(private val context: Context) {

    suspend fun importVideo(uri: Uri): StudioResult<VideoAsset> = withContext(Dispatchers.IO) {
        try {
            // Persist read-only permission whenever the document provider grants it.
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }

            val mimeType = context.contentResolver.getType(uri)
            if (mimeType != null && !mimeType.startsWith("video/") && mimeType != "application/octet-stream") {
                return@withContext StudioResult.Error(
                    message = "Selected file is not a supported video format ($mimeType).",
                    code = StudioErrorCode.UNSUPPORTED_MEDIA
                )
            }

            var displayName = "Imported Video"
            var fileSizeBytes = 0L

            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIndex >= 0 && !cursor.isNull(nameIndex)) {
                        displayName = cursor.getString(nameIndex)
                    }
                    if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                        fileSizeBytes = cursor.getLong(sizeIndex)
                    }
                }
            }

            var durationMs = 0L
            var width = 0
            var height = 0
            var frameRate: Float? = null

            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: 0L
                val rawWidth = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                    ?.toIntOrNull() ?: 0
                val rawHeight = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                    ?.toIntOrNull() ?: 0
                val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                    ?.toIntOrNull() ?: 0

                if (rotation == 90 || rotation == 270) {
                    width = rawHeight
                    height = rawWidth
                } else {
                    width = rawWidth
                    height = rawHeight
                }

                val captureRate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)
                    ?.toFloatOrNull()
                if (captureRate != null && captureRate > 0f) {
                    frameRate = captureRate
                }
            } catch (ex: Exception) {
                return@withContext StudioResult.Error(
                    message = "Unable to read video metadata. The file may be corrupted or unsupported.",
                    code = StudioErrorCode.UNSUPPORTED_MEDIA,
                    cause = ex
                )
            } finally {
                runCatching { retriever.release() }
            }

            StudioResult.Success(
                VideoAsset(
                    uriString = uri.toString(),
                    displayName = displayName,
                    mimeType = mimeType ?: "video/mp4",
                    fileSizeBytes = fileSizeBytes,
                    durationMs = durationMs,
                    width = width,
                    height = height,
                    frameRate = frameRate,
                    isReadable = true
                )
            )
        } catch (ex: SecurityException) {
            StudioResult.Error(
                message = "Read permission was denied for the selected video file.",
                code = StudioErrorCode.PERMISSION_DENIED,
                cause = ex
            )
        } catch (ex: Exception) {
            StudioResult.Error(
                message = ex.message ?: "Failed to import video from storage.",
                code = StudioErrorCode.FILE_UNAVAILABLE,
                cause = ex
            )
        }
    }

    /**
     * Checks whether a persisted SAF URI is still readable (used for project recovery).
     */
    suspend fun isUriReadable(uriString: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val uri = Uri.parse(uriString)
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
        } catch (_: Exception) {
            false
        }
    }
}
