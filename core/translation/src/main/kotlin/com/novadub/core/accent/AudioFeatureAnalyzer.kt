package com.novadub.core.accent

import com.novadub.core.model.AccentDetectionConfig
import com.novadub.core.model.AudioQualityAssessment
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin acoustic quality & speech-activity analyzer for 16 kHz mono PCM.
 *
 * Uses a 25 ms Hamming window, 10 ms hop, and real in-place radix-2 FFT (size 512)
 * to separate usable speech from silence, broadband noise, and steady harmonic music
 * BEFORE running any accent classifier.
 */
object AudioFeatureAnalyzer {

    const val SAMPLE_RATE_HZ = 16_000
    const val FRAME_LENGTH = 400 // 25 ms @ 16 kHz
    const val HOP_LENGTH = 160   // 10 ms @ 16 kHz
    const val FFT_SIZE = 512

    private val HAMMING_WINDOW = FloatArray(FRAME_LENGTH) { n ->
        (0.54 - 0.46 * cos(2.0 * PI * n / (FRAME_LENGTH - 1))).toFloat()
    }

    // Speech band bins (300 Hz – 3,400 Hz) out of FFT_SIZE/2 + 1 = 257 bins.
    private val SPEECH_BIN_START = (300 * FFT_SIZE) / SAMPLE_RATE_HZ   // bin 9
    private val SPEECH_BIN_END = (3400 * FFT_SIZE) / SAMPLE_RATE_HZ    // bin 108

    fun analyze(
        samples: FloatArray,
        config: AccentDetectionConfig = AccentDetectionConfig()
    ): AudioQualityAssessment {
        val cfg = config.sanitized()
        val durationMs = ((samples.size.toLong() * 1000L) / SAMPLE_RATE_HZ.toLong()).coerceAtLeast(0L)

        if (samples.isEmpty() || durationMs < cfg.minAudioDurationMs) {
            return AudioQualityAssessment(
                durationMs = durationMs,
                rmsEnergy = 0.0,
                peakAmplitude = 0.0,
                speechFrameRatio = 0.0,
                estimatedSnrDb = 0.0,
                zeroCrossingRate = 0.0,
                spectralFlatness = 0.0,
                spectralFlux = 0.0,
                isLikelySilence = true,
                isLikelyMusic = false,
                isLikelyNoise = false,
                isSpeechSuitable = false,
                rejectionReason = "Audio segment too short (${durationMs} ms < ${cfg.minAudioDurationMs} ms minimum)."
            )
        }

        // Global RMS, peak, and zero-crossing rate.
        var sumSq = 0.0
        var peak = 0.0
        var zeroCrossings = 0
        for (i in samples.indices) {
            val v = samples[i].toDouble()
            sumSq += v * v
            val av = abs(v)
            if (av > peak) peak = av
            if (i > 0 && ((samples[i] >= 0f) != (samples[i - 1] >= 0f))) {
                zeroCrossings++
            }
        }
        val rms = sqrt(sumSq / samples.size.toDouble())
        val zcr = if (samples.size > 1) zeroCrossings.toDouble() / (samples.size - 1).toDouble() else 0.0

        // Short-time frame energy & spectral analysis.
        val numBins = FFT_SIZE / 2 + 1
        val real = DoubleArray(FFT_SIZE)
        val imag = DoubleArray(FFT_SIZE)
        val prevMag = DoubleArray(numBins)
        val frameEnergies = ArrayList<Double>()
        val flatnessValues = ArrayList<Double>()
        val speechBandRatios = ArrayList<Double>()
        val fluxValues = ArrayList<Double>()
        var hasPrevFrame = false

        var offset = 0
        while (offset + FRAME_LENGTH <= samples.size) {
            var frameSumSq = 0.0
            for (i in 0 until FFT_SIZE) {
                if (i < FRAME_LENGTH) {
                    val windowed = samples[offset + i] * HAMMING_WINDOW[i]
                    real[i] = windowed.toDouble()
                    frameSumSq += (samples[offset + i] * samples[offset + i]).toDouble()
                } else {
                    real[i] = 0.0
                }
                imag[i] = 0.0
            }
            val frameRms = sqrt(frameSumSq / FRAME_LENGTH.toDouble())
            frameEnergies.add(frameRms)

            if (frameRms > 0.005) {
                fft(real, imag)
                var logSum = 0.0
                var linSum = 0.0
                var speechPower = 0.0
                var totalPower = 0.0
                var flux = 0.0

                for (k in 1 until numBins) {
                    val pwr = real[k] * real[k] + imag[k] * imag[k] + 1e-12
                    val mag = sqrt(pwr)
                    logSum += ln(pwr)
                    linSum += pwr
                    totalPower += pwr
                    if (k in SPEECH_BIN_START..SPEECH_BIN_END) {
                        speechPower += pwr
                    }
                    if (hasPrevFrame) {
                        val diff = mag - prevMag[k]
                        if (diff > 0.0) flux += diff
                    }
                    prevMag[k] = mag
                }
                val binCount = (numBins - 1).toDouble()
                val geomMean = exp(logSum / binCount)
                val arithMean = linSum / binCount
                val flatness = if (arithMean > 0.0) (geomMean / arithMean).coerceIn(0.0, 1.0) else 0.0
                flatnessValues.add(flatness)
                speechBandRatios.add(if (totalPower > 0.0) speechPower / totalPower else 0.0)
                if (hasPrevFrame) {
                    fluxValues.add(flux / binCount)
                }
                hasPrevFrame = true
            }
            offset += HOP_LENGTH
        }

        if (frameEnergies.isEmpty()) {
            return AudioQualityAssessment(
                durationMs, rms, peak, 0.0, 0.0, zcr, 0.0, 0.0,
                isLikelySilence = true, isLikelyMusic = false, isLikelyNoise = false,
                isSpeechSuitable = false, rejectionReason = "No valid audio frames found."
            )
        }

        // Estimate noise floor from 10th percentile RMS and active speech from 85th percentile.
        val sortedEnergy = frameEnergies.sorted()
        val noiseFloor = sortedEnergy[(sortedEnergy.size * 0.10).toInt().coerceIn(0, sortedEnergy.lastIndex)]
            .coerceAtLeast(1e-5)
        val signalPeakRms = sortedEnergy[(sortedEnergy.size * 0.85).toInt().coerceIn(0, sortedEnergy.lastIndex)]
            .coerceAtLeast(noiseFloor)
        val snrDb = 20.0 * log10(signalPeakRms / noiseFloor)

        val avgFlatness = if (flatnessValues.isNotEmpty()) flatnessValues.average() else 0.0
        val avgFlux = if (fluxValues.isNotEmpty()) fluxValues.average() else 0.0
        val avgSpeechBandRatio = if (speechBandRatios.isNotEmpty()) speechBandRatios.average() else 0.0

        val energyGate = maxOf(0.015, noiseFloor * 2.2)
        val activeFrames = frameEnergies.count { it >= energyGate }
        val speechFrameRatio = activeFrames.toDouble() / frameEnergies.size.toDouble()

        val isLikelySilence = rms < 0.008 || peak < 0.02
        // Steady music / sustained tones exhibit low spectral flatness combined with either
        // low speech-band energy ratio (< 45% in 300–3,400 Hz) or low dynamic range (SNR < minSnrDb).
        // Checking speech-band ratio prevents false-rejecting clean voiced speech on tablets.
        val isLikelyMusic = !isLikelySilence && (
            (avgFlatness < 0.15 && avgSpeechBandRatio < 0.45) ||
                (avgFlatness < 0.025 && snrDb < cfg.minSnrDb)
            )
        // Broadband white/pink noise shows high spectral flatness and low SNR.
        val isLikelyNoise = !isLikelySilence && !isLikelyMusic && (
            (avgFlatness > cfg.maxMusicFlatnessRatio && snrDb < cfg.minSnrDb + 4.0) ||
                snrDb < cfg.minSnrDb
            )

        val isSpeechSuitable = !isLikelySilence && !isLikelyNoise && !isLikelyMusic &&
            speechFrameRatio >= cfg.minSpeechRatio

        val rejectionReason = when {
            isLikelySilence -> "Audio appears silent or too quiet (RMS ${"%.4f".format(rms)})."
            isLikelyNoise -> "High background noise / low SNR (${"%.1f".format(snrDb)} dB, flatness ${"%.2f".format(avgFlatness)})."
            isLikelyMusic -> "Audio appears dominated by music or sustained tones (speech-band ${"%.0f".format(avgSpeechBandRatio * 100)}%, flux ${"%.2f".format(avgFlux)})."
            speechFrameRatio < cfg.minSpeechRatio -> "Insufficient active speech (${"%.0f".format(speechFrameRatio * 100)}% < ${"%.0f".format(cfg.minSpeechRatio * 100)}%)."
            else -> null
        }

        return AudioQualityAssessment(
            durationMs = durationMs,
            rmsEnergy = rms,
            peakAmplitude = peak,
            speechFrameRatio = speechFrameRatio,
            estimatedSnrDb = snrDb,
            zeroCrossingRate = zcr,
            spectralFlatness = avgFlatness,
            spectralFlux = avgFlux,
            isLikelySilence = isLikelySilence,
            isLikelyMusic = isLikelyMusic,
            isLikelyNoise = isLikelyNoise,
            isSpeechSuitable = isSpeechSuitable,
            rejectionReason = rejectionReason
        )
    }

    /**
     * Standard iterative Cooley-Tukey radix-2 FFT.
     * `real.size` must be a power of 2 (512 in this pipeline).
     */
    internal fun fft(real: DoubleArray, imag: DoubleArray) {
        val n = real.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = real[i]; real[i] = real[j]; real[j] = tr
                val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
            }
        }

        var len = 2
        while (len <= n) {
            val angle = -2.0 * PI / len.toDouble()
            val wLenR = cos(angle)
            val wLenI = sin(angle)
            var i = 0
            while (i < n) {
                var wR = 1.0
                var wI = 0.0
                val half = len shr 1
                for (k in 0 until half) {
                    val uR = real[i + k]
                    val uI = imag[i + k]
                    val vR = real[i + k + half] * wR - imag[i + k + half] * wI
                    val vI = real[i + k + half] * wI + imag[i + k + half] * wR
                    real[i + k] = uR + vR
                    imag[i + k] = uI + vI
                    real[i + k + half] = uR - vR
                    imag[i + k + half] = uI - vI
                    val nextWR = wR * wLenR - wI * wLenI
                    wI = wR * wLenI + wI * wLenR
                    wR = nextWR
                }
                i += len
            }
            len = len shl 1
        }
    }
}
