package com.novadub.core.media.audio

/**
 * Pure Kotlin streaming audio converter that downmixes arbitrary channel counts
 * (mono, stereo, 5.1, 7.1, etc.) to mono and resamples any source sample rate
 * to 16 kHz signed 16-bit PCM suitable for whisper.cpp.
 *
 * Maintains fractional phase continuity across consecutive codec output buffers
 * so chunk boundaries never introduce clicks or drift.
 */
class AudioResampler(
    private val sourceSampleRate: Int,
    private val sourceChannels: Int,
    private val targetSampleRate: Int = 16_000
) {
    private val ratio: Double = sourceSampleRate.toDouble() / targetSampleRate.toDouble()
    private var nextSamplePos: Double = 0.0
    private var carryPrevMonoSample: Float = 0f
    private var hasPrevSample: Boolean = false
    private var sourceFrameOffset: Long = 0L

    init {
        require(sourceSampleRate > 0) { "Source sample rate must be positive, got $sourceSampleRate" }
        require(sourceChannels > 0) { "Source channel count must be positive, got $sourceChannels" }
        require(targetSampleRate > 0) { "Target sample rate must be positive, got $targetSampleRate" }
    }

    /**
     * Converts interleaved 16-bit signed PCM frames to 16 kHz mono signed 16-bit PCM.
     */
    fun processPcm16(interleaved: ShortArray, frameCount: Int): ShortArray {
        if (frameCount <= 0) return ShortArray(0)
        val mono = FloatArray(frameCount)
        val invScale = 1f / 32768f
        val invChannels = 1f / sourceChannels.toFloat()
        for (i in 0 until frameCount) {
            var sum = 0f
            val base = i * sourceChannels
            for (ch in 0 until sourceChannels) {
                sum += interleaved[base + ch] * invScale
            }
            mono[i] = (sum * invChannels).coerceIn(-1f, 1f)
        }
        return resampleMono(mono)
    }

    /**
     * Converts interleaved 32-bit float PCM frames to 16 kHz mono signed 16-bit PCM.
     */
    fun processPcmFloat(interleaved: FloatArray, frameCount: Int): ShortArray {
        if (frameCount <= 0) return ShortArray(0)
        val mono = FloatArray(frameCount)
        val invChannels = 1f / sourceChannels.toFloat()
        for (i in 0 until frameCount) {
            var sum = 0f
            val base = i * sourceChannels
            for (ch in 0 until sourceChannels) {
                sum += interleaved[base + ch]
            }
            mono[i] = (sum * invChannels).coerceIn(-1f, 1f)
        }
        return resampleMono(mono)
    }

    private fun resampleMono(mono: FloatArray): ShortArray {
        if (mono.isEmpty()) return ShortArray(0)
        val chunkStart = sourceFrameOffset.toDouble()
        val chunkEnd = chunkStart + mono.size.toDouble()

        val estimatedOut = ((chunkEnd - nextSamplePos) / ratio).toInt().coerceAtLeast(0) + 4
        val out = ShortArray(estimatedOut)
        var outCount = 0

        while (nextSamplePos < chunkEnd) {
            val localPos = nextSamplePos - chunkStart
            val sampleValue = when {
                localPos < 0.0 -> {
                    val frac = (localPos + 1.0).coerceIn(0.0, 1.0).toFloat()
                    val prev = if (hasPrevSample) carryPrevMonoSample else mono[0]
                    prev + (mono[0] - prev) * frac
                }
                else -> {
                    val idx0 = localPos.toInt()
                    val idx1 = idx0 + 1
                    val frac = (localPos - idx0).toFloat()
                    if (idx1 < mono.size) {
                        mono[idx0] + (mono[idx1] - mono[idx0]) * frac
                    } else {
                        mono[idx0]
                    }
                }
            }
            val pcm = (sampleValue.coerceIn(-1f, 1f) * 32767f).toInt().coerceIn(-32768, 32767).toShort()
            if (outCount == out.size) {
                return out.copyOf(outCount) // unreachable with +4 headroom, defensive guard
            }
            out[outCount++] = pcm
            nextSamplePos += ratio
        }

        carryPrevMonoSample = mono.last()
        hasPrevSample = true
        sourceFrameOffset += mono.size.toLong()

        return if (outCount == out.size) out else out.copyOf(outCount)
    }
}
