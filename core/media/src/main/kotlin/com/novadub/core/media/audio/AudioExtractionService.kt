package com.novadub.core.media.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.StatFs
import com.novadub.core.ai.audio.AudioExtractionOutput
import com.novadub.core.ai.audio.AudioExtractionRequest
import com.novadub.core.ai.audio.AudioExtractor
import com.novadub.core.model.ExtractedAudioAsset
import com.novadub.core.model.ModuleAvailability
import com.novadub.core.model.StudioErrorCode
import com.novadub.core.model.StudioResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteOrder

/**
 * Real Android MediaExtractor + MediaCodec implementation of [AudioExtractor].
 *
 * - Reads the first audio track from SAF content:// URIs (MP4/MKV/MOV/WebM/3GP when supported by device codecs).
 * - Converts any sample rate & channel count into 16 kHz, mono, signed 16-bit PCM WAV for whisper.cpp.
 * - Streams directly to a temp file in app-private storage, never buffering full movie audio in RAM.
 * - Never modifies the original source video.
 * - Cleans up partial temp files on cancellation or failure.
 */
class AudioExtractionService(
    private val context: Context
) : AudioExtractor {

    override val engineName: String = "Android MediaExtractor + MediaCodec (16 kHz Mono PCM WAV)"
    override val availability: ModuleAvailability = ModuleAvailability.ACTIVE_PHASE_1

    fun outputDir(): File = File(context.applicationContext.filesDir, "extracted_audio").apply { mkdirs() }

    fun defaultOutputFileForProject(projectId: String): File = File(outputDir(), "${projectId}.wav")

    override suspend fun extractAudio(request: AudioExtractionRequest): StudioResult<AudioExtractionOutput> =
        when (
            val result = extractToWav(
                projectId = request.projectId,
                sourceVideoUri = request.sourceVideoUri,
                outputFile = File(request.outputWavPath),
                targetSampleRateHz = request.sampleRateHz,
                onProgress = { _, _ -> }
            )
        ) {
            is StudioResult.Success -> StudioResult.Success(
                AudioExtractionOutput(
                    outputPath = result.data.filePath,
                    sampleRateHz = result.data.sampleRateHz,
                    channels = result.data.channels,
                    durationMs = result.data.durationMs
                )
            )
            is StudioResult.Error -> result
        }

    suspend fun extractToWav(
        projectId: String,
        sourceVideoUri: String,
        outputFile: File = defaultOutputFileForProject(projectId),
        targetSampleRateHz: Int = WHISPER_SAMPLE_RATE_HZ,
        onProgress: (fraction: Float, message: String) -> Unit
    ): StudioResult<ExtractedAudioAsset> = withContext(Dispatchers.IO) {
        val tempFile = File(outputFile.parentFile ?: outputDir(), "${outputFile.nameWithoutExtension}.tmp.wav")
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var writer: WavFileWriter? = null

        try {
            onProgress(0.02f, "Opening source video track...")
            val uri = Uri.parse(sourceVideoUri)
            extractor.setDataSource(context.applicationContext, uri, null)

            val audioTrackIndex = findAudioTrackIndex(extractor)
            if (audioTrackIndex < 0) {
                return@withContext StudioResult.Error(
                    message = "No audio track was found in this video file.",
                    code = StudioErrorCode.UNSUPPORTED_MEDIA
                )
            }

            extractor.selectTrack(audioTrackIndex)
            val inputFormat = extractor.getTrackFormat(audioTrackIndex)
            val mimeType = inputFormat.getString(MediaFormat.KEY_MIME)
                ?: return@withContext StudioResult.Error(
                    message = "Audio track MIME type is missing or unsupported.",
                    code = StudioErrorCode.UNSUPPORTED_MEDIA
                )

            val durationUs = if (inputFormat.containsKey(MediaFormat.KEY_DURATION)) {
                inputFormat.getLong(MediaFormat.KEY_DURATION)
            } else {
                0L
            }

            // Conservative disk check: 16 kHz * 2 bytes/sample = 32,000 bytes/sec + 50 MB buffer.
            if (durationUs > 0L) {
                val estimatedBytes = ((durationUs / 1_000_000L) * targetSampleRateHz * 2L) + SAFETY_MARGIN_BYTES
                val availableBytes = StatFs(outputDir().path).availableBytes
                if (availableBytes < estimatedBytes) {
                    return@withContext StudioResult.Error(
                        message = "Insufficient storage to extract audio. Free up at least ${(estimatedBytes / (1024 * 1024))} MB and retry.",
                        code = StudioErrorCode.FILE_UNAVAILABLE
                    )
                }
            }

            var currentSampleRate = inputFormat.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, 48_000)
            var currentChannels = inputFormat.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, 2)
            var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
            var resampler = AudioResampler(currentSampleRate, currentChannels, targetSampleRateHz)

            codec = try {
                MediaCodec.createDecoderByType(mimeType)
            } catch (ex: Exception) {
                return@withContext StudioResult.Error(
                    message = "This Android tablet does not have a decoder for audio format '$mimeType'.",
                    code = StudioErrorCode.UNSUPPORTED_MEDIA,
                    cause = ex
                )
            }

            codec.configure(inputFormat, null, null, 0)
            codec.start()

            if (tempFile.exists()) tempFile.delete()
            writer = WavFileWriter(tempFile, sampleRateHz = targetSampleRateHz, channels = 1, bitsPerSample = 16)

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var lastReportedPct = -1

            onProgress(0.05f, "Decoding audio stream ($mimeType, $currentSampleRate Hz, $currentChannels ch)...")

            while (!outputDone) {
                currentCoroutineContext().ensureActive()

                if (!inputDone) {
                    val inputIndex = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (inputIndex >= 0) {
                        val inputBuffer = codec.getInputBuffer(inputIndex)
                        if (inputBuffer != null) {
                            val sampleSize = extractor.readSampleData(inputBuffer, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(
                                    inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(
                                    inputIndex, 0, sampleSize, extractor.sampleTime.coerceAtLeast(0L), 0
                                )
                                extractor.advance()
                            }
                        }
                    }
                }

                val outputIndex = codec.dequeueOutputBuffer(bufferInfo, TIMEOUT_US)
                when {
                    outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFormat = codec.outputFormat
                        currentSampleRate = outFormat.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, currentSampleRate)
                        currentChannels = outFormat.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, currentChannels)
                        pcmEncoding = if (outFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            outFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        } else {
                            AudioFormat.ENCODING_PCM_16BIT
                        }
                        resampler = AudioResampler(currentSampleRate, currentChannels, targetSampleRateHz)
                    }
                    outputIndex >= 0 -> {
                        val outputBuffer = codec.getOutputBuffer(outputIndex)
                        if (outputBuffer != null && bufferInfo.size > 0) {
                            outputBuffer.position(bufferInfo.offset)
                            outputBuffer.limit(bufferInfo.offset + bufferInfo.size)
                            val chunk = outputBuffer.slice().order(ByteOrder.LITTLE_ENDIAN)

                            val converted: ShortArray = if (pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT) {
                                val floatCount = bufferInfo.size / 4
                                val frameCount = floatCount / currentChannels.coerceAtLeast(1)
                                val floats = FloatArray(floatCount)
                                chunk.asFloatBuffer().get(floats)
                                resampler.processPcmFloat(floats, frameCount)
                            } else {
                                val shortCount = bufferInfo.size / 2
                                val frameCount = shortCount / currentChannels.coerceAtLeast(1)
                                val shorts = ShortArray(shortCount)
                                chunk.asShortBuffer().get(shorts)
                                resampler.processPcm16(shorts, frameCount)
                            }
                            if (converted.isNotEmpty()) {
                                writer.writeSamples(converted)
                            }
                        }

                        if (durationUs > 0L && bufferInfo.presentationTimeUs > 0L) {
                            val pct = ((bufferInfo.presentationTimeUs.toDouble() / durationUs.toDouble()) * 95.0)
                                .toInt().coerceIn(5, 99)
                            if (pct != lastReportedPct) {
                                lastReportedPct = pct
                                onProgress(
                                    pct / 100f,
                                    "Extracting audio… $pct% (${currentSampleRate / 1000} kHz → 16 kHz mono)"
                                )
                            }
                        }

                        codec.releaseOutputBuffer(outputIndex, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }

            writer.close()
            writer = null

            val finalDurationMs = (WavChunkReader(tempFile).readMetadata()).durationMs
            if (finalDurationMs <= 0L) {
                tempFile.delete()
                return@withContext StudioResult.Error(
                    message = "Extracted audio file is empty. Check that the video contains spoken audio.",
                    code = StudioErrorCode.UNSUPPORTED_MEDIA
                )
            }

            if (outputFile.exists()) outputFile.delete()
            if (!tempFile.renameTo(outputFile)) {
                tempFile.copyTo(outputFile, overwrite = true)
                tempFile.delete()
            }

            onProgress(1f, "Audio extracted successfully (${finalDurationMs / 1000}s, 16 kHz mono PCM WAV).")

            StudioResult.Success(
                ExtractedAudioAsset(
                    filePath = outputFile.absolutePath,
                    sourceVideoUri = sourceVideoUri,
                    sampleRateHz = targetSampleRateHz,
                    channels = 1,
                    bitsPerSample = 16,
                    durationMs = finalDurationMs,
                    fileSizeBytes = outputFile.length(),
                    createdAtEpochMs = System.currentTimeMillis()
                )
            )
        } catch (ce: CancellationException) {
            runCatching { writer?.close() }
            runCatching { tempFile.delete() }
            throw ce
        } catch (ex: SecurityException) {
            runCatching { writer?.close() }
            runCatching { tempFile.delete() }
            StudioResult.Error(
                message = "Read permission expired for the source video. Relink the file via SAF and retry.",
                code = StudioErrorCode.PERMISSION_DENIED,
                cause = ex
            )
        } catch (ex: Exception) {
            runCatching { writer?.close() }
            runCatching { tempFile.delete() }
            StudioResult.Error(
                message = ex.message ?: "Audio extraction failed. The container or audio codec may be unsupported.",
                code = StudioErrorCode.UNSUPPORTED_MEDIA,
                cause = ex
            )
        } finally {
            runCatching { writer?.close() }
            runCatching {
                codec?.stop()
                codec?.release()
            }
            runCatching { extractor.release() }
        }
    }

    private fun findAudioTrackIndex(extractor: MediaExtractor): Int {
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) return i
        }
        return -1
    }

    private fun MediaFormat.getIntegerOrDefault(key: String, defaultValue: Int): Int =
        if (containsKey(key)) getInteger(key) else defaultValue

    companion object {
        const val WHISPER_SAMPLE_RATE_HZ = 16_000
        private const val TIMEOUT_US = 10_000L
        private const val SAFETY_MARGIN_BYTES = 50L * 1024L * 1024L
    }
}
