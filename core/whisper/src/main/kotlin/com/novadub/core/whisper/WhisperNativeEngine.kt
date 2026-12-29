package com.novadub.core.whisper

import java.util.concurrent.atomic.AtomicLong

/**
 * Callback invoked from native whisper.cpp during inference with 0..100 progress.
 */
fun interface NativeProgressListener {
    fun onProgress(percent: Int)
}

data class NativeWhisperSegment(
    val text: String,
    val startMs: Long,
    val endMs: Long
)

/**
 * Thin, lifecycle-safe Kotlin bridge to the compiled `libnova_whisper.so` JNI library
 * backed by official ggml-org/whisper.cpp v1.9.6.
 */
class WhisperNativeEngine {

    private val activeHandle = AtomicLong(0L)
    private val handleLock = Any()

    val isAvailable: Boolean
        get() = libraryLoaded

    val loadError: String?
        get() = libraryLoadError

    fun isModelLoaded(): Boolean = activeHandle.get() != 0L

    fun loadModel(modelFilePath: String): Boolean {
        if (!libraryLoaded) return false
        release()
        val handle = nativeInitContext(modelFilePath)
        if (handle != 0L) {
            synchronized(handleLock) {
                activeHandle.set(handle)
            }
            return true
        }
        return false
    }

    /**
     * Runs real whisper.cpp inference on a single normalized mono 16 kHz float chunk.
     * Returns recognized segments relative to chunk start (0 ms), or null if cancelled/failed.
     */
    fun transcribeChunk(
        samples: FloatArray,
        numThreads: Int,
        language: String = "en",
        initialPrompt: String? = null,
        progressListener: NativeProgressListener? = null
    ): ChunkInferenceResult {
        val handle = activeHandle.get()
        if (handle == 0L) {
            return ChunkInferenceResult.Error("Whisper model is not loaded.")
        }
        val cleanPrompt = initialPrompt?.trim()?.takeIf { it.isNotEmpty() }
        val rc = if (cleanPrompt == null) {
            nativeFullTranscribe(handle, numThreads, samples, language, progressListener)
        } else {
            nativeFullTranscribeWithPrompt(handle, numThreads, samples, language, cleanPrompt, progressListener)
        }
        return when (rc) {
            0 -> {
                val count = nativeGetSegmentCount(handle)
                val list = ArrayList<NativeWhisperSegment>(count)
                for (i in 0 until count) {
                    val text = nativeGetSegmentText(handle, i).trim()
                    val t0 = nativeGetSegmentT0Ms(handle, i).coerceAtLeast(0L)
                    val t1 = nativeGetSegmentT1Ms(handle, i).coerceAtLeast(t0 + 100L)
                    if (text.isNotEmpty() && !isBlankNoiseToken(text)) {
                        list.add(NativeWhisperSegment(text = text, startMs = t0, endMs = t1))
                    }
                }
                ChunkInferenceResult.Success(list)
            }
            -99 -> ChunkInferenceResult.Cancelled
            else -> ChunkInferenceResult.Error("whisper_full failed with native code $rc.")
        }
    }

    fun requestAbort() {
        synchronized(handleLock) {
            val handle = activeHandle.get()
            if (handle != 0L && libraryLoaded) {
                nativeRequestAbort(handle)
            }
        }
    }

    fun systemInfo(): String =
        if (libraryLoaded) runCatching { nativeGetSystemInfo() }.getOrDefault("whisper.cpp (native loaded)")
        else "Native library unavailable: ${libraryLoadError ?: "unknown"}"

    fun release() {
        synchronized(handleLock) {
            val handle = activeHandle.getAndSet(0L)
            if (handle != 0L && libraryLoaded) {
                nativeFreeContext(handle)
            }
        }
    }

    private fun isBlankNoiseToken(text: String): Boolean {
        val trimmed = text.trim()
        return trimmed == "[BLANK_AUDIO]" || trimmed == "(blank audio)" || trimmed == "[Silence]"
    }

    private external fun nativeInitContext(modelPath: String): Long
    private external fun nativeRequestAbort(handlePtr: Long)
    private external fun nativeFreeContext(handlePtr: Long)
    private external fun nativeFullTranscribe(
        handlePtr: Long,
        numThreads: Int,
        audioData: FloatArray,
        language: String,
        progressListener: NativeProgressListener?
    ): Int
    private external fun nativeFullTranscribeWithPrompt(
        handlePtr: Long,
        numThreads: Int,
        audioData: FloatArray,
        language: String,
        initialPrompt: String,
        progressListener: NativeProgressListener?
    ): Int
    private external fun nativeGetSegmentCount(handlePtr: Long): Int
    private external fun nativeGetSegmentText(handlePtr: Long, index: Int): String
    private external fun nativeGetSegmentT0Ms(handlePtr: Long, index: Int): Long
    private external fun nativeGetSegmentT1Ms(handlePtr: Long, index: Int): Long
    private external fun nativeGetSystemInfo(): String

    companion object {
        private var libraryLoaded = false
        private var libraryLoadError: String? = null

        init {
            try {
                System.loadLibrary("nova_whisper")
                libraryLoaded = true
            } catch (ex: UnsatisfiedLinkError) {
                libraryLoaded = false
                libraryLoadError = ex.message
            } catch (ex: Throwable) {
                libraryLoaded = false
                libraryLoadError = ex.message
            }
        }
    }
}

sealed interface ChunkInferenceResult {
    data class Success(val segments: List<NativeWhisperSegment>) : ChunkInferenceResult
    data object Cancelled : ChunkInferenceResult
    data class Error(val message: String) : ChunkInferenceResult
}
