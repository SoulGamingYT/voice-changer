package com.example.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Pure Kotlin real-time-safe audio DSP processor for VoxMod.
 * Implements independent time-scaling, dual-tap Hann-windowed pitch shifting,
 * ring modulation, bitcrushing, soft-clip waveshaping, RBJ biquad EQ filters,
 * feedback echo delay, Schroeder reverb, reversal, and peak normalization.
 */
object VoiceDspEngine {

    fun process(input: AudioBuffer, params: VoiceEffectParams): AudioBuffer {
        if (input.samples.isEmpty() || params.isNeutral) {
            return AudioBuffer(input.samples.copyOf(), input.sampleRate)
        }

        val sr = input.sampleRate
        var data = input.samples.copyOf()

        // 1. Reverse playback
        if (params.reverse) {
            data.reverse()
        }

        // 2. Speed / Tempo adjustment (resampling)
        val speed = params.speedFactor.coerceIn(0.5f, 2.0f)
        if (abs(speed - 1.0f) > 0.01f) {
            data = applySpeedChange(data, speed)
        }

        // 3. Pitch shift (independent of tempo using dual-tap Hann crossfade delay line)
        val semitones = params.pitchSemitones.coerceIn(-12f, 12f)
        if (abs(semitones) > 0.05f) {
            val pitchRatio = 2.0.pow(semitones / 12.0).toFloat()
            data = applyPitchShift(data, sr, pitchRatio)
        }

        // 3b. Vocal-tract formant shaping (positive = brighter feminine resonance, negative = deeper chest)
        val formant = params.formantShift.coerceIn(-1f, 1f)
        if (abs(formant) > 0.02f) {
            applyFormantShift(data, sr, formant)
        }

        // 4. Ring modulation (Robot / Alien metallic carrier)
        if (params.robotFreqHz > 0.5f && params.robotMix > 0.01f) {
            applyRingModulator(data, sr, params.robotFreqHz.coerceIn(1f, 200f), params.robotMix.coerceIn(0f, 1f))
        }

        // 5. Bitcrusher / Lo-Fi sample-rate hold
        if (params.bitcrushAmount > 0.01f) {
            applyBitcrush(data, params.bitcrushAmount.coerceIn(0f, 1f))
        }

        // 6. Soft-clip distortion / overdrive
        if (params.distortionDrive > 0.01f) {
            applyDistortion(data, params.distortionDrive.coerceIn(0f, 1f))
        }

        // 7. RBJ Biquad tone filter (Radio / Telephone / Warm Bass / Bright)
        if (params.toneFilter != ToneFilterMode.NONE) {
            applyToneFilter(data, sr, params.toneFilter)
        }

        // 8. Feedback Echo Delay
        if (params.echoMix > 0.01f) {
            data = applyEcho(
                input = data,
                sampleRate = sr,
                delayMs = params.echoDelayMs.coerceIn(60f, 700f),
                feedback = params.echoFeedback.coerceIn(0f, 0.78f),
                mix = params.echoMix.coerceIn(0f, 0.9f)
            )
        }

        // 9. Schroeder Reverb (4 parallel comb filters + 2 series allpass filters)
        if (params.reverbMix > 0.01f) {
            data = applySchroederReverb(
                input = data,
                sampleRate = sr,
                roomSize = params.reverbRoomSize.coerceIn(0.2f, 0.95f),
                mix = params.reverbMix.coerceIn(0f, 0.9f)
            )
        }

        // 10. Soft limiter & peak normalization for consistent, punchy studio output
        normalizeAndLimit(data)

        return AudioBuffer(data, sr)
    }

    private fun applySpeedChange(input: FloatArray, speed: Float): FloatArray {
        val outLen = max(1, (input.size / speed).roundToInt())
        val out = FloatArray(outLen)
        val last = input.size - 1
        for (i in 0 until outLen) {
            val pos = i * speed
            val idx = pos.toInt()
            val frac = pos - idx
            val s0 = input[min(idx, last)]
            val s1 = input[min(idx + 1, last)]
            out[i] = s0 + (s1 - s0) * frac
        }
        return out
    }

    /**
     * Dual-tap modulated circular-buffer pitch shifter with raised-cosine crossfade.
     * Preserves duration while smoothly shifting pitch up or down up to +/-12 semitones.
     */
    private fun applyPitchShift(input: FloatArray, sampleRate: Int, pitchRatio: Float): FloatArray {
        val windowSize = max(512, (sampleRate * 0.048f).roundToInt()) // ~48ms smooth grain
        val bufferSize = windowSize * 2
        val delayBuf = FloatArray(bufferSize)
        val out = FloatArray(input.size)

        val delta = 1.0f - pitchRatio // rate at which delay changes per sample
        var writeIdx = 0
        var phase = 0.0f // 0..1 sawtooth phase for read tap A

        for (i in input.indices) {
            delayBuf[writeIdx] = input[i]

            // Advance phase in [0, 1)
            phase += delta / windowSize.toFloat()
            if (phase >= 1.0f) phase -= floor(phase)
            if (phase < 0.0f) phase += 1.0f - floor(phase)

            // Two taps 180 degrees out of phase
            val phaseB = (phase + 0.5f).let { if (it >= 1.0f) it - 1.0f else it }

            val delayA = phase * windowSize
            val delayB = phaseB * windowSize

            val sampleA = readCircularLinear(delayBuf, writeIdx, delayA, bufferSize)
            val sampleB = readCircularLinear(delayBuf, writeIdx, delayB, bufferSize)

            // Smooth raised-cosine (Hann) crossfade window ensures zero clicks at wrap
            val weightA = 0.5f * (1.0f - cos(2.0 * PI * phase).toFloat())
            val weightB = 1.0f - weightA

            out[i] = sampleA * weightA + sampleB * weightB

            writeIdx++
            if (writeIdx >= bufferSize) writeIdx = 0
        }
        return out
    }

    private fun readCircularLinear(buf: FloatArray, writeIdx: Int, delay: Float, size: Int): Float {
        var readPos = writeIdx - delay
        while (readPos < 0f) readPos += size
        while (readPos >= size) readPos -= size
        val idx0 = readPos.toInt()
        val idx1 = if (idx0 + 1 >= size) 0 else idx0 + 1
        val frac = readPos - idx0
        return buf[idx0] + (buf[idx1] - buf[idx0]) * frac
    }

    private fun applyRingModulator(data: FloatArray, sampleRate: Int, freqHz: Float, mix: Float) {
        val dry = 1f - mix
        val twoPiFOverSr = (2.0 * PI * freqHz) / sampleRate
        for (i in data.indices) {
            val carrier = sin(i * twoPiFOverSr).toFloat()
            // Subtle mix of classic ring mod + harmonic rectified shimmer
            val mod = data[i] * carrier
            data[i] = data[i] * dry + mod * mix * 1.35f
        }
    }

    private fun applyBitcrush(data: FloatArray, amount: Float) {
        // Reduce bit depth smoothly from 14-bit down to ~3.5-bit and hold samples
        val levels = 2.0.pow(12.0 - amount * 8.5).toFloat().coerceAtLeast(6f)
        val holdFactor = (1 + (amount * 7f).roundToInt()).coerceAtLeast(1)
        var held = 0f
        for (i in data.indices) {
            if (i % holdFactor == 0) {
                held = (data[i] * levels).roundToInt() / levels
            }
            data[i] = held
        }
    }

    private fun applyDistortion(data: FloatArray, drive: Float) {
        val gain = 1f + drive * 9f
        val norm = tanh(gain.toDouble()).toFloat().coerceAtLeast(0.1f)
        val wet = (0.35f + drive * 0.65f).coerceIn(0f, 1f)
        val dry = 1f - wet
        for (i in data.indices) {
            val shaped = tanh((data[i] * gain).toDouble()).toFloat() / norm
            data[i] = data[i] * dry + shaped * wet
        }
    }

    private fun applyFormantShift(data: FloatArray, sampleRate: Int, shift: Float) {
        if (shift > 0f) {
            // Trim lower chest boominess so pitched-up voice sounds naturally feminine instead of heavy
            val hpCutoff = 110f + shift * 145f
            biquadHighPass(data, sampleRate, hpCutoff, 0.707f)
            // Softly attenuate 220 Hz chest resonance
            biquadPeak(data, sampleRate, 220f, 1.0f, -4.5f * shift)
            // Lift F2/F3 vocal tract presence region (2.3–3.2 kHz) and silky air band (~5.4 kHz)
            biquadPeak(data, sampleRate, 2450f + shift * 550f, 1.15f, 5.2f * shift)
            biquadPeak(data, sampleRate, 5200f, 0.85f, 3.6f * shift)
        } else {
            val depth = -shift
            // Boost warm chest resonance and soften sibilance for deeper masculine character
            biquadPeak(data, sampleRate, 170f, 0.9f, 5.8f * depth)
            biquadPeak(data, sampleRate, 2900f, 1.0f, -4.2f * depth)
            biquadLowPass(data, sampleRate, 5800f - depth * 2200f, 0.707f)
        }
    }

    private fun applyToneFilter(data: FloatArray, sampleRate: Int, mode: ToneFilterMode) {
        when (mode) {
            ToneFilterMode.NONE -> return
            ToneFilterMode.RADIO -> {
                // Highpass ~420 Hz + Lowpass ~2900 Hz for authentic AM broadcast character
                biquadHighPass(data, sampleRate, 420f, 0.85f)
                biquadLowPass(data, sampleRate, 2900f, 0.9f)
                biquadPeak(data, sampleRate, 1350f, 1.4f, 4.5f)
            }
            ToneFilterMode.TELEPHONE -> {
                biquadHighPass(data, sampleRate, 560f, 0.75f)
                biquadLowPass(data, sampleRate, 2600f, 0.8f)
            }
            ToneFilterMode.DEEP_WARM -> {
                biquadPeak(data, sampleRate, 180f, 0.8f, 6.0f)
                biquadLowPass(data, sampleRate, 3200f, 0.707f)
            }
            ToneFilterMode.BRIGHT -> {
                biquadHighPass(data, sampleRate, 140f, 0.707f)
                biquadPeak(data, sampleRate, 3600f, 0.9f, 5.5f)
            }
        }
    }

    private fun biquadLowPass(data: FloatArray, sr: Int, cutoffHz: Float, q: Float) {
        val omega = 2.0 * PI * (cutoffHz.coerceIn(40f, sr * 0.45f) / sr)
        val sn = sin(omega)
        val cs = cos(omega)
        val alpha = sn / (2.0 * q)
        val b0 = (1.0 - cs) / 2.0
        val b1 = 1.0 - cs
        val b2 = (1.0 - cs) / 2.0
        val a0 = 1.0 + alpha
        val a1 = -2.0 * cs
        val a2 = 1.0 - alpha
        runBiquad(data, b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
    }

    private fun biquadHighPass(data: FloatArray, sr: Int, cutoffHz: Float, q: Float) {
        val omega = 2.0 * PI * (cutoffHz.coerceIn(20f, sr * 0.45f) / sr)
        val sn = sin(omega)
        val cs = cos(omega)
        val alpha = sn / (2.0 * q)
        val b0 = (1.0 + cs) / 2.0
        val b1 = -(1.0 + cs)
        val b2 = (1.0 + cs) / 2.0
        val a0 = 1.0 + alpha
        val a1 = -2.0 * cs
        val a2 = 1.0 - alpha
        runBiquad(data, b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
    }

    private fun biquadPeak(data: FloatArray, sr: Int, centerHz: Float, q: Float, gainDb: Float) {
        val a = 10.0.pow(gainDb / 40.0)
        val omega = 2.0 * PI * (centerHz.coerceIn(30f, sr * 0.45f) / sr)
        val sn = sin(omega)
        val cs = cos(omega)
        val alpha = sn / (2.0 * q)
        val b0 = 1.0 + alpha * a
        val b1 = -2.0 * cs
        val b2 = 1.0 - alpha * a
        val a0 = 1.0 + alpha / a
        val a1 = -2.0 * cs
        val a2 = 1.0 - alpha / a
        runBiquad(data, b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
    }

    private fun runBiquad(
        data: FloatArray,
        b0: Double,
        b1: Double,
        b2: Double,
        a1: Double,
        a2: Double
    ) {
        var x1 = 0.0
        var x2 = 0.0
        var y1 = 0.0
        var y2 = 0.0
        for (i in data.indices) {
            val x0 = data[i].toDouble()
            val y0 = b0 * x0 + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1
            x1 = x0
            y2 = y1
            y1 = y0
            data[i] = y0.toFloat()
        }
    }

    private fun applyEcho(
        input: FloatArray,
        sampleRate: Int,
        delayMs: Float,
        feedback: Float,
        mix: Float
    ): FloatArray {
        val delaySamples = max(64, ((delayMs / 1000f) * sampleRate).roundToInt())
        // Add a modest tail so echoes ring out cleanly without cutting off
        val tailSamples = min(sampleRate * 2, (delaySamples * (1f + feedback * 2.2f)).roundToInt())
        val out = FloatArray(input.size + tailSamples)
        val delayLine = FloatArray(delaySamples)
        var idx = 0
        val dry = 1f - mix * 0.35f

        for (i in out.indices) {
            val x = if (i < input.size) input[i] else 0f
            val delayed = delayLine[idx]
            out[i] = x * dry + delayed * mix
            // Subtle damping on echo feedback for warm natural repeats
            delayLine[idx] = (x + delayed * feedback * 0.92f).coerceIn(-1.5f, 1.5f)
            idx++
            if (idx >= delaySamples) idx = 0
        }
        return out
    }

    private fun applySchroederReverb(
        input: FloatArray,
        sampleRate: Int,
        roomSize: Float,
        mix: Float
    ): FloatArray {
        val scale = sampleRate / 22050f
        // Prime-ish delay lengths in samples scaled to actual sample rate
        val combDelays = intArrayOf(
            max(100, (779 * scale).roundToInt()),
            max(120, (937 * scale).roundToInt()),
            max(140, (1129 * scale).roundToInt()),
            max(160, (1301 * scale).roundToInt())
        )
        val combGains = FloatArray(combDelays.size) { i ->
            (0.66f + roomSize * 0.24f - i * 0.015f).coerceIn(0.4f, 0.91f)
        }
        val allpassDelays = intArrayOf(
            max(40, (173 * scale).roundToInt()),
            max(50, (251 * scale).roundToInt())
        )

        val tailSamples = min(sampleRate * 2, (sampleRate * (0.4f + roomSize * 1.1f)).roundToInt())
        val out = FloatArray(input.size + tailSamples)

        val combBufs = Array(combDelays.size) { FloatArray(combDelays[it]) }
        val combIdx = IntArray(combDelays.size)
        val combLp = FloatArray(combDelays.size) // damping lowpass state

        val apBufs = Array(allpassDelays.size) { FloatArray(allpassDelays[it]) }
        val apIdx = IntArray(allpassDelays.size)

        val damp = 0.28f
        val apGain = 0.5f
        val dry = 1f - mix * 0.45f

        for (i in out.indices) {
            val x = if (i < input.size) input[i] else 0f
            var wetSum = 0f

            for (c in combBufs.indices) {
                val buf = combBufs[c]
                val p = combIdx[c]
                val y = buf[p]
                combLp[c] = y * (1f - damp) + combLp[c] * damp
                buf[p] = x + combLp[c] * combGains[c]
                combIdx[c] = if (p + 1 >= buf.size) 0 else p + 1
                wetSum += y
            }
            var wet = wetSum * 0.28f

            for (a in apBufs.indices) {
                val buf = apBufs[a]
                val p = apIdx[a]
                val bufOut = buf[p]
                val y = -wet * apGain + bufOut
                buf[p] = wet + bufOut * apGain
                apIdx[a] = if (p + 1 >= buf.size) 0 else p + 1
                wet = y
            }

            out[i] = x * dry + wet * mix
        }
        return out
    }

    private fun normalizeAndLimit(data: FloatArray) {
        var maxAmp = 0.0001f
        for (s in data) {
            val a = abs(s)
            if (a > maxAmp) maxAmp = a
        }
        // Only boost gently if quiet, always bring down peaks > 0.92f
        val target = if (maxAmp > 0.92f) 0.92f else if (maxAmp < 0.55f && maxAmp > 0.02f) 0.85f else 0.90f
        val gain = (target / maxAmp).coerceAtMost(4.0f)
        for (i in data.indices) {
            val v = data[i] * gain
            // Soft knee limiter avoids hard clipping
            data[i] = if (abs(v) > 0.88f) tanh(v.toDouble()).toFloat() else v
        }
    }
}
