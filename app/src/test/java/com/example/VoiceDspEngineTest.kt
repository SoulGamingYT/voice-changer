package com.example

import com.example.audio.AudioBuffer
import com.example.audio.VoiceDspEngine
import com.example.audio.VoicePresets
import com.example.live.RealtimeDspProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin

class VoiceDspEngineTest {

    private fun makeHarmonicVoice(freqHz: Float, sampleRate: Int, durationSec: Float): AudioBuffer {
        val count = (sampleRate * durationSec).toInt()
        val samples = FloatArray(count) { i ->
            val t = i.toDouble() / sampleRate
            // Realistic glottal-like harmonic series (F0..F4)
            (0.55 * sin(2 * PI * freqHz * t) +
                0.28 * sin(2 * PI * freqHz * 2 * t) +
                0.15 * sin(2 * PI * freqHz * 3 * t) +
                0.08 * sin(2 * PI * freqHz * 4 * t)).toFloat() * 0.7f
        }
        return AudioBuffer(samples, sampleRate)
    }

    private fun estimatePitchViaAutocorrelation(samples: FloatArray, sr: Int, start: Int, len: Int): Float {
        val minLag = (sr / 450f).toInt() // max 450 Hz
        val maxLag = (sr / 75f).toInt()  // min 75 Hz
        var bestLag = minLag
        var bestCorr = -1.0
        for (lag in minLag..maxLag) {
            var sum = 0.0
            for (i in 0 until len) {
                sum += samples[start + i].toDouble() * samples[start + i + lag].toDouble()
            }
            if (sum > bestCorr) {
                bestCorr = sum
                bestLag = lag
            }
        }
        return sr.toFloat() / bestLag
    }

    @Test
    fun womanPreset_shiftsPitchAccuratelyAndPreservesDuration() {
        val sr = 22050
        val input = makeHarmonicVoice(120f, sr, 1.0f)
        val woman = VoicePresets.findById("female_natural")
        val out = VoiceDspEngine.process(input, woman.params)

        // Duration preserved within 3%
        val durationRatio = out.samples.size.toFloat() / input.samples.size
        assertEquals(1.0f, durationRatio, 0.03f)

        // Zero NaN/Inf and healthy amplitude
        var peak = 0f
        for (s in out.samples) {
            assertTrue("Sample must be finite", s.isFinite())
            if (abs(s) > peak) peak = abs(s)
        }
        assertTrue("Output peak should be strong (> 0.5)", peak > 0.5f)
        assertTrue("Output must not hard-clip (> 1.0)", peak <= 1.0f)

        // Pitch shifted up by +4.2 semitones (~153 Hz)
        val expectedF0 = 120f * 2.0.pow(woman.params.pitchSemitones / 12.0).toFloat()
        val measuredF0 = estimatePitchViaAutocorrelation(out.samples, sr, sr / 4, 2048)
        assertEquals(expectedF0, measuredF0, 12f)
    }

    @Test
    fun realtimeDsp_womanPreset_producesFiniteCleanOutput() {
        val sr = 22050
        val dsp = RealtimeDspProcessor(sr)
        val woman = VoicePresets.findById("female_natural")
        val frame = ShortArray(512)
        var nonZero = 0
        for (block in 0 until 40) {
            for (i in frame.indices) {
                val t = (block * frame.size + i).toDouble() / sr
                val v = 0.5 * sin(2 * PI * 125.0 * t) + 0.25 * sin(2 * PI * 250.0 * t)
                frame[i] = (v * 20000.0).toInt().toShort()
            }
            val rms = dsp.processInPlace(frame, frame.size, woman.params, noiseGateEnabled = false, echoGuardEnabled = false)
            assertTrue("RMS must be finite", rms.isFinite())
            if (block > 10) {
                for (s in frame) if (abs(s.toInt()) > 50) nonZero++
            }
        }
        assertTrue("Live stream should output active audio", nonZero > 500)
    }
}
