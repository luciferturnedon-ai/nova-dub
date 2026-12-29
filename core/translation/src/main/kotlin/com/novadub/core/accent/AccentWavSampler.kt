package com.novadub.core.accent

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class SampledWavWindow(
    val index: Int,
    val startMs: Long,
    val endMs: Long,
    val samples: FloatArray
)

data class SampledWavInfo(
    val sampleRateHz: Int,
    val channels: Int,
    val bitsPerSample: Int,
    val durationMs: Long,
    val dataOffsetBytes: Long,
    val dataSizeBytes: Long
)

/**
 * Memory-bounded random-access sampler for 16 kHz mono 16-bit PCM WAV files.
 *
 * Instead of loading a 2-hour movie WAV into RAM, it seeks directly to up to
 * [maxSegments] evenly spaced windows (default 12 × 4 s = 48 s sampled).
 */
object AccentWavSampler {

    fun readInfo(wavFile: File): SampledWavInfo {
        RandomAccessFile(wavFile, "r").use { raf ->
            if (raf.length() < 44L) {
                throw IllegalArgumentException("WAV file is too small (${raf.length()} bytes).")
            }
            val header = ByteArray(12)
            raf.readFully(header)
            val riff = String(header, 0, 4, Charsets.US_ASCII)
            val wave = String(header, 8, 4, Charsets.US_ASCII)
            if (riff != "RIFF" || wave != "WAVE") {
                throw IllegalArgumentException("Unsupported audio container (expected RIFF/WAVE PCM).")
            }

            var sampleRateHz = 0
            var channels = 0
            var bitsPerSample = 0
            var dataOffset = -1L
            var dataSize = 0L

            var pos = 12L
            val chunkHeader = ByteArray(8)
            while (pos + 8L <= raf.length()) {
                raf.seek(pos)
                raf.readFully(chunkHeader)
                val id = String(chunkHeader, 0, 4, Charsets.US_ASCII)
                val size = ByteBuffer.wrap(chunkHeader, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFF_FFFFL
                val payloadPos = pos + 8L

                when (id) {
                    "fmt " -> {
                        val fmtLen = size.coerceAtMost(64L).toInt()
                        val fmt = ByteArray(fmtLen)
                        raf.readFully(fmt)
                        val bb = ByteBuffer.wrap(fmt).order(ByteOrder.LITTLE_ENDIAN)
                        val audioFormat = bb.short.toInt() and 0xFFFF
                        if (audioFormat != 1) {
                            throw IllegalArgumentException("Unsupported WAV encoding format $audioFormat (expected uncompressed PCM = 1).")
                        }
                        channels = bb.short.toInt() and 0xFFFF
                        sampleRateHz = bb.int
                        bb.int // byteRate
                        bb.short // blockAlign
                        bitsPerSample = bb.short.toInt() and 0xFFFF
                    }
                    "data" -> {
                        dataOffset = payloadPos
                        dataSize = size.coerceAtMost((raf.length() - payloadPos).coerceAtLeast(0L))
                        break
                    }
                }
                pos = payloadPos + size + (size and 1L)
            }

            if (sampleRateHz <= 0 || channels <= 0 || bitsPerSample != 16 || dataOffset < 0L) {
                throw IllegalArgumentException("WAV must be 16-bit PCM (got ${sampleRateHz} Hz, ${channels} ch, ${bitsPerSample}-bit).")
            }

            val bytesPerSec = sampleRateHz.toLong() * channels.toLong() * (bitsPerSample / 8).toLong()
            val durationMs = if (bytesPerSec > 0L) (dataSize * 1000L) / bytesPerSec else 0L

            return SampledWavInfo(
                sampleRateHz = sampleRateHz,
                channels = channels,
                bitsPerSample = bitsPerSample,
                durationMs = durationMs,
                dataOffsetBytes = dataOffset,
                dataSizeBytes = dataSize
            )
        }
    }

    fun sampleWindows(
        wavFile: File,
        maxSegments: Int = 12,
        segmentDurationMs: Long = 4_000L
    ): Pair<SampledWavInfo, List<SampledWavWindow>> {
        val info = readInfo(wavFile)
        val bytesPerFrame = info.channels * 2
        val totalFrames = (info.dataSizeBytes / bytesPerFrame.toLong()).toInt().coerceAtLeast(0)
        if (totalFrames == 0) return info to emptyList()

        val windowFrames = ((segmentDurationMs * info.sampleRateHz.toLong()) / 1000L).toInt().coerceAtLeast(1)
        val windows = ArrayList<SampledWavWindow>()

        val startPositions: List<Int> = if (totalFrames <= windowFrames) {
            listOf(0)
        } else {
            val count = maxSegments.coerceAtLeast(1).coerceAtMost((totalFrames + windowFrames - 1) / windowFrames)
            if (count == 1) {
                listOf((totalFrames - windowFrames) / 2)
            } else {
                val maxStart = (totalFrames - windowFrames).coerceAtLeast(0)
                List(count) { idx ->
                    ((maxStart.toLong() * idx.toLong()) / (count - 1).toLong()).toInt()
                }
            }
        }

        RandomAccessFile(wavFile, "r").use { raf ->
            startPositions.forEachIndexed { idx, startFrame ->
                val actualFrames = minOf(windowFrames, totalFrames - startFrame)
                val byteLen = actualFrames * bytesPerFrame
                val raw = ByteArray(byteLen)
                raf.seek(info.dataOffsetBytes + startFrame.toLong() * bytesPerFrame.toLong())
                raf.readFully(raw)

                val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
                val mono = FloatArray(actualFrames)
                for (f in 0 until actualFrames) {
                    var sum = 0f
                    for (c in 0 until info.channels) {
                        sum += bb.short.toFloat() / 32768f
                    }
                    mono[f] = (sum / info.channels.toFloat()).coerceIn(-1f, 1f)
                }

                val startMs = (startFrame.toLong() * 1000L) / info.sampleRateHz.toLong()
                val endMs = ((startFrame + actualFrames).toLong() * 1000L) / info.sampleRateHz.toLong()
                windows.add(SampledWavWindow(idx, startMs, endMs, mono))
            }
        }

        return info to windows
    }
}
