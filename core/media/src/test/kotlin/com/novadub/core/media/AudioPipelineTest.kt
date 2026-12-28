package com.novadub.core.media

import com.novadub.core.media.audio.AudioChunk
import com.novadub.core.media.audio.AudioResampler
import com.novadub.core.media.audio.WavChunkReader
import com.novadub.core.media.audio.WavFileWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class AudioPipelineTest {

    @Test
    fun resampler_48kStereoTo16kMono_preservesDurationAndContinuity() {
        val resampler = AudioResampler(sourceSampleRate = 48_000, sourceChannels = 2, targetSampleRate = 16_000)
        // Generate 1 second of 440 Hz stereo sine wave split across 4 buffers.
        val framesPerBuffer = 12_000
        var totalOut = 0
        var peakAbs = 0

        repeat(4) { bufIdx ->
            val stereo = ShortArray(framesPerBuffer * 2)
            for (i in 0 until framesPerBuffer) {
                val frame = bufIdx * framesPerBuffer + i
                val s = (sin(2.0 * PI * 440.0 * frame / 48_000.0) * 16_000.0).toInt().toShort()
                stereo[i * 2] = s
                stereo[i * 2 + 1] = s
            }
            val converted = resampler.processPcm16(stereo, framesPerBuffer)
            totalOut += converted.size
            for (sample in converted) {
                peakAbs = maxOf(peakAbs, abs(sample.toInt()))
            }
        }

        // Expect ~16,000 mono samples for 1 second of audio.
        assertTrue("Expected ~16000 samples, got $totalOut", totalOut in 15_950..16_050)
        assertTrue("Expected healthy signal amplitude, got peak $peakAbs", peakAbs in 12_000..18_000)
    }

    @Test
    fun resampler_44kFloatSurroundTo16kMono_handlesMultiChannelInput() {
        val resampler = AudioResampler(sourceSampleRate = 44_100, sourceChannels = 6, targetSampleRate = 16_000)
        val frames = 44_100
        val surround = FloatArray(frames * 6) { 0.25f }
        val out = resampler.processPcmFloat(surround, frames)
        assertTrue("Expected ~16000 samples, got ${out.size}", out.size in 15_950..16_050)
        // Average of six channels at 0.25 should be ~0.25 * 32767 = 8191
        assertTrue("Expected ~8191 level, got ${out[1000]}", out[1000] in 7_900..8_500)
    }

    @Test
    fun wavWriterAndChunkReader_roundTripsHeaderAndOverlappingChunks() {
        val tempWav = File.createTempFile("novadub_test_", ".wav")
        try {
            val totalSeconds = 5
            val samples = ShortArray(16_000) { idx -> ((idx % 100) * 100).toShort() }
            WavFileWriter(tempWav, sampleRateHz = 16_000, channels = 1, bitsPerSample = 16).use { writer ->
                repeat(totalSeconds) { writer.writeSamples(samples) }
                assertEquals(5_000L, writer.durationMs)
            }

            val reader = WavChunkReader(tempWav)
            val meta = reader.readMetadata()
            assertEquals(16_000, meta.sampleRateHz)
            assertEquals(1, meta.channels)
            assertEquals(16, meta.bitsPerSample)
            assertEquals(5_000L, meta.durationMs)
            assertEquals(16_000L * totalSeconds * 2L, meta.dataSizeBytes)

            val chunks = mutableListOf<AudioChunk>()
            reader.forEachChunk(chunkDurationMs = 3_000L, overlapMs = 1_000L) { chunk ->
                chunks.add(chunk)
            }

            // 5s audio with 3s window & 1s overlap (step 2s) => [0..3s], [2..5s]
            assertEquals(2, chunks.size)
            assertEquals(0L, chunks[0].startMs)
            assertEquals(3_000L, chunks[0].endMs)
            assertEquals(2_000L, chunks[1].startMs)
            assertEquals(5_000L, chunks[1].endMs)
            assertEquals(2, chunks[0].totalChunks)
            assertEquals(48_000, chunks[0].samples.size)
            assertTrue(chunks[0].samples.all { it in -1f..1f })
        } finally {
            tempWav.delete()
        }
    }
}
