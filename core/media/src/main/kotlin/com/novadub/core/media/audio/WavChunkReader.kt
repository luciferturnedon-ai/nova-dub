package com.novadub.core.media.audio

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class WavMetadata(
    val sampleRateHz: Int,
    val channels: Int,
    val bitsPerSample: Int,
    val dataOffsetBytes: Long,
    val dataSizeBytes: Long
) {
    val totalFrames: Long
        get() = if (channels <= 0 || bitsPerSample <= 0) 0L else dataSizeBytes / (channels * (bitsPerSample / 8))

    val durationMs: Long
        get() = if (sampleRateHz <= 0) 0L else (totalFrames * 1000L) / sampleRateHz.toLong()
}

data class AudioChunk(
    val index: Int,
    val totalChunks: Int,
    val startMs: Long,
    val endMs: Long,
    val samples: FloatArray
)

/**
 * Streaming reader over a 16-bit signed PCM WAV file that reads only ONE chunk at a time
 * (converting Short samples to normalized Float [-1.0, 1.0] for whisper.cpp).
 */
class WavChunkReader(
    private val wavFile: File
) {
    fun readMetadata(): WavMetadata {
        require(wavFile.exists() && wavFile.length() >= 44L) {
            "WAV file is missing or too small: ${wavFile.name}"
        }
        RandomAccessFile(wavFile, "r").use { raf ->
            val header = ByteArray(12)
            raf.readFully(header)
            val riff = String(header, 0, 4, Charsets.US_ASCII)
            val wave = String(header, 8, 4, Charsets.US_ASCII)
            require(riff == "RIFF" && wave == "WAVE") {
                "File is not a valid RIFF/WAVE container."
            }

            var sampleRate = 0
            var channels = 0
            var bitsPerSample = 0
            var audioFormat = 0
            var dataOffset = -1L
            var dataSize = 0L

            val chunkHeader = ByteArray(8)
            while (raf.filePointer + 8L <= raf.length()) {
                raf.readFully(chunkHeader)
                val id = String(chunkHeader, 0, 4, Charsets.US_ASCII)
                val size = ByteBuffer.wrap(chunkHeader, 4, 4)
                    .order(ByteOrder.LITTLE_ENDIAN)
                    .int.toLong() and 0xFFFFFFFFL

                when (id) {
                    "fmt " -> {
                        val fmtBytes = ByteArray(size.toInt().coerceAtLeast(16))
                        raf.readFully(fmtBytes, 0, minOf(fmtBytes.size, size.toInt()))
                        val bb = ByteBuffer.wrap(fmtBytes).order(ByteOrder.LITTLE_ENDIAN)
                        audioFormat = bb.short.toInt() and 0xFFFF
                        channels = bb.short.toInt() and 0xFFFF
                        sampleRate = bb.int
                        bb.int // byteRate
                        bb.short // blockAlign
                        bitsPerSample = bb.short.toInt() and 0xFFFF
                        val remainder = size - minOf(fmtBytes.size, size.toInt())
                        if (remainder > 0) raf.seek(raf.filePointer + remainder)
                    }
                    "data" -> {
                        dataOffset = raf.filePointer
                        dataSize = size.coerceAtMost(raf.length() - dataOffset)
                        break
                    }
                    else -> {
                        raf.seek(raf.filePointer + size)
                    }
                }
                if (size % 2L == 1L && raf.filePointer < raf.length()) {
                    raf.seek(raf.filePointer + 1L)
                }
            }

            require(audioFormat == 1) { "Only uncompressed PCM WAV is supported (got format $audioFormat)." }
            require(bitsPerSample == 16) { "Expected 16-bit PCM WAV (got $bitsPerSample-bit)." }
            require(dataOffset >= 0L) { "WAV file is missing a data chunk." }

            return WavMetadata(
                sampleRateHz = sampleRate,
                channels = channels,
                bitsPerSample = bitsPerSample,
                dataOffsetBytes = dataOffset,
                dataSizeBytes = dataSize
            )
        }
    }

    /**
     * Reads audio in fixed-size overlapping chunks using constant RAM.
     * Defaults: 60s chunks with 2s overlap for full-length movie support.
     */
    fun forEachChunk(
        chunkDurationMs: Long = 60_000L,
        overlapMs: Long = 2_000L,
        onChunk: (AudioChunk) -> Unit
    ) {
        val meta = readMetadata()
        require(meta.channels == 1) { "Whisper requires mono WAV (got ${meta.channels} channels)." }
        if (meta.totalFrames == 0L) return

        val chunkFrames = (meta.sampleRateHz.toLong() * chunkDurationMs) / 1000L
        val overlapFrames = (meta.sampleRateHz.toLong() * overlapMs) / 1000L
        val stepFrames = (chunkFrames - overlapFrames).coerceAtLeast(meta.sampleRateHz.toLong())

        var totalChunks = 0
        var probe = 0L
        while (probe < meta.totalFrames) {
            totalChunks++
            if (probe + chunkFrames >= meta.totalFrames) break
            probe += stepFrames
        }

        RandomAccessFile(wavFile, "r").use { raf ->
            var startFrame = 0L
            var index = 0
            while (startFrame < meta.totalFrames) {
                val endFrame = (startFrame + chunkFrames).coerceAtMost(meta.totalFrames)
                val frameCount = (endFrame - startFrame).toInt()
                val byteOffset = meta.dataOffsetBytes + startFrame * 2L
                val byteCount = frameCount * 2

                raf.seek(byteOffset)
                val raw = ByteArray(byteCount)
                raf.readFully(raw)

                val floatSamples = FloatArray(frameCount)
                val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
                val invScale = 1f / 32768f
                for (i in 0 until frameCount) {
                    floatSamples[i] = bb.short * invScale
                }

                val startMs = (startFrame * 1000L) / meta.sampleRateHz.toLong()
                val endMs = (endFrame * 1000L) / meta.sampleRateHz.toLong()
                onChunk(
                    AudioChunk(
                        index = index,
                        totalChunks = totalChunks,
                        startMs = startMs,
                        endMs = endMs,
                        samples = floatSamples
                    )
                )

                index++
                if (endFrame >= meta.totalFrames) break
                startFrame += stepFrames
            }
        }
    }
}
