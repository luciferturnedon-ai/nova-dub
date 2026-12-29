package com.novadub.core.accent

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Pure-Kotlin 80-bin Log-Mel Filterbank extractor matching SpeechBrain's
 * CommonAccent ECAPA-TDNN preprocessing (`n_mels = 80`, `sample_rate = 16000`,
 * `win_length = 400`, `hop_length = 160`, `n_fft = 512`, sentence mean norm, `std_norm = false`).
 *
 * Also exposes [normalizeWaveformZeroMeanUnitVar] for Wav2Vec2-based ONNX models.
 */
object LogMelFbankExtractor {

    const val SAMPLE_RATE_HZ = 16_000
    const val NUM_MELS = 80
    const val FFT_SIZE = 512
    const val WIN_LENGTH = 400
    const val HOP_LENGTH = 160

    private val HAMMING_WINDOW = FloatArray(WIN_LENGTH) { n ->
        (0.54 - 0.46 * cos(2.0 * PI * n / (WIN_LENGTH - 1))).toFloat()
    }

    private val MEL_FILTERBANK: Array<DoubleArray> by lazy { buildMelFilterbank() }

    /**
     * Extracts shape `[numFrames][80]` log-mel features with per-utterance mean subtraction.
     */
    fun extract(samples: FloatArray, applySentenceMeanNorm: Boolean = true): Array<FloatArray> {
        if (samples.size < WIN_LENGTH) return emptyArray()

        val numBins = FFT_SIZE / 2 + 1
        val real = DoubleArray(FFT_SIZE)
        val imag = DoubleArray(FFT_SIZE)
        val powerSpec = DoubleArray(numBins)
        val frames = ArrayList<FloatArray>()

        var offset = 0
        while (offset + WIN_LENGTH <= samples.size) {
            for (i in 0 until FFT_SIZE) {
                real[i] = if (i < WIN_LENGTH) (samples[offset + i] * HAMMING_WINDOW[i]).toDouble() else 0.0
                imag[i] = 0.0
            }
            AudioFeatureAnalyzer.fft(real, imag)
            for (k in 0 until numBins) {
                powerSpec[k] = real[k] * real[k] + imag[k] * imag[k]
            }

            val melFrame = FloatArray(NUM_MELS)
            for (m in 0 until NUM_MELS) {
                val weights = MEL_FILTERBANK[m]
                var energy = 0.0
                for (k in 0 until numBins) {
                    val w = weights[k]
                    if (w > 0.0) energy += w * powerSpec[k]
                }
                melFrame[m] = ln(max(energy, 1e-10)).toFloat()
            }
            frames.add(melFrame)
            offset += HOP_LENGTH
        }

        val result = frames.toTypedArray()
        if (applySentenceMeanNorm && result.isNotEmpty()) {
            // Matches SpeechBrain InputNormalization(norm_type='sentence', std_norm=False).
            for (m in 0 until NUM_MELS) {
                var sum = 0.0
                for (t in result.indices) sum += result[t][m].toDouble()
                val mean = (sum / result.size.toDouble()).toFloat()
                for (t in result.indices) result[t][m] -= mean
            }
        }
        return result
    }

    /**
     * Zero-mean unit-variance normalization matching HuggingFace `Wav2Vec2FeatureExtractor`.
     */
    fun normalizeWaveformZeroMeanUnitVar(samples: FloatArray): FloatArray {
        if (samples.isEmpty()) return FloatArray(0)
        var sum = 0.0
        for (s in samples) sum += s.toDouble()
        val mean = sum / samples.size.toDouble()
        var sqSum = 0.0
        for (s in samples) {
            val d = s.toDouble() - mean
            sqSum += d * d
        }
        val std = sqrt(sqSum / samples.size.toDouble()).coerceAtLeast(1e-7)
        return FloatArray(samples.size) { i -> ((samples[i].toDouble() - mean) / std).toFloat() }
    }

    private fun hzToMel(hz: Double): Double = 2595.0 * log10(1.0 + hz / 700.0)
    private fun melToHz(mel: Double): Double = 700.0 * (10.0.pow(mel / 2595.0) - 1.0)

    private fun buildMelFilterbank(): Array<DoubleArray> {
        val numBins = FFT_SIZE / 2 + 1
        val lowMel = hzToMel(0.0)
        val highMel = hzToMel(SAMPLE_RATE_HZ / 2.0)
        val melPoints = DoubleArray(NUM_MELS + 2) { i ->
            lowMel + (highMel - lowMel) * i / (NUM_MELS + 1)
        }
        val binFreqs = DoubleArray(numBins) { k ->
            (k.toDouble() * SAMPLE_RATE_HZ.toDouble()) / FFT_SIZE.toDouble()
        }

        val bank = Array(NUM_MELS) { DoubleArray(numBins) }
        for (m in 0 until NUM_MELS) {
            val fLeft = melToHz(melPoints[m])
            val fCenter = melToHz(melPoints[m + 1])
            val fRight = melToHz(melPoints[m + 2])
            for (k in 0 until numBins) {
                val f = binFreqs[k]
                bank[m][k] = when {
                    f >= fLeft && f <= fCenter && fCenter > fLeft -> (f - fLeft) / (fCenter - fLeft)
                    f > fCenter && f <= fRight && fRight > fCenter -> (fRight - f) / (fRight - fCenter)
                    else -> 0.0
                }
            }
        }
        return bank
    }
}
