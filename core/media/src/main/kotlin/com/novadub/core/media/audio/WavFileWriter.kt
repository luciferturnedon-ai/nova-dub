package com.novadub.core.media.audio

import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Streaming RIFF/WAVE writer for signed 16-bit little-endian PCM audio.
 * Writes directly to disk in small buffers so full-length movies never fill RAM.
 */
class WavFileWriter(
    private val outputFile: File,
    private val sampleRateHz: Int = 16_000,
    private val channels: Int = 1,
    private val bitsPerSample: Int = 16
) : Closeable {

    private val outputStream: BufferedOutputStream
    private var dataBytesWritten: Long = 0L
    private var isClosed: Boolean = false
    private var byteScratch = ByteArray(8192)

    init {
        outputFile.parentFile?.mkdirs()
        outputStream = BufferedOutputStream(FileOutputStream(outputFile), 64 * 1024)
        // Reserve 44-byte canonical PCM WAV header; patched on close().
        outputStream.write(buildHeader(0L))
    }

    fun writeSamples(samples: ShortArray, count: Int = samples.size) {
        if (count <= 0) return
        val byteCount = count * 2
        if (byteScratch.size < byteCount) {
            byteScratch = ByteArray(byteCount)
        }
        val bb = ByteBuffer.wrap(byteScratch, 0, byteCount).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until count) {
            bb.putShort(samples[i])
        }
        outputStream.write(byteScratch, 0, byteCount)
        dataBytesWritten += byteCount.toLong()
    }

    val totalSamplesWritten: Long
        get() = dataBytesWritten / (channels * (bitsPerSample / 8))

    val durationMs: Long
        get() = (totalSamplesWritten * 1000L) / sampleRateHz.toLong()

    val bytesWritten: Long
        get() = HEADER_SIZE + dataBytesWritten

    override fun close() {
        if (isClosed) return
        isClosed = true
        outputStream.flush()
        outputStream.close()

        // Patch final RIFF and data chunk sizes.
        RandomAccessFile(outputFile, "rw").use { raf ->
            raf.seek(0L)
            raf.write(buildHeader(dataBytesWritten))
        }
    }

    private fun buildHeader(dataSize: Long): ByteArray {
        val safeDataSize = dataSize.coerceAtMost(0xFFFFFFFFL - 36L)
        val riffChunkSize = safeDataSize + 36L
        val byteRate = sampleRateHz.toLong() * channels.toLong() * (bitsPerSample / 8).toLong()
        val blockAlign = (channels * (bitsPerSample / 8)).toShort()

        val buffer = ByteBuffer.allocate(HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("RIFF".toByteArray(Charsets.US_ASCII))
        buffer.putInt(riffChunkSize.toInt())
        buffer.put("WAVE".toByteArray(Charsets.US_ASCII))
        buffer.put("fmt ".toByteArray(Charsets.US_ASCII))
        buffer.putInt(16) // PCM fmt subchunk size
        buffer.putShort(1) // AudioFormat = 1 (PCM)
        buffer.putShort(channels.toShort())
        buffer.putInt(sampleRateHz)
        buffer.putInt(byteRate.toInt())
        buffer.putShort(blockAlign)
        buffer.putShort(bitsPerSample.toShort())
        buffer.put("data".toByteArray(Charsets.US_ASCII))
        buffer.putInt(safeDataSize.toInt())
        return buffer.array()
    }

    companion object {
        const val HEADER_SIZE = 44
    }
}
