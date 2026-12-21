package com.example.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Pure Kotlin studio audio DSP processor for VoxMod.
 *
 * Uses WSOLA (Waveform Similarity Overlap-Add) phase-aligned time stretching
 * combined with 4-point cubic Catmull-Rom resampling for natural, non-robotic
 * pitch + vocal-tract formant shifting on human speech.
 */
object VoiceDspEngine {

    fun process(input: AudioBuffer, params: VoiceEffectParams): AudioBuffer {
        if (input.samples.isEmpty() || params.isNeutral) {
            return AudioBuffer(input.samples.copyOf(), input.sampleRate)
        }

        val sr = input.sampleRate
        var data = input.samples.copyOf()

        // Remove DC offset so pitch correlation & filters stay clean
        removeDcOffset(data)

        // 1. Reverse playback
        if (params.reverse) {
            data.reverse()
        }

        // 2. Compute natural pitch + speed targets
        val speed = params.speedFactor.coerceIn(0.5f, 2.0f)
        val semitones = params.pitchSemitones.coerceIn(-12f, 12f)
        val pitchRatio = 2.0.pow(semitones / 12.0).toFloat()

        // Total time-stretch factor needed BEFORE resampling by pitchRatio:
        // After stretching by (pitchRatio / speed) and resampling by pitchRatio:
        //   final pitch    = pitchRatio
        //   final duration = input.size * (pitchRatio / speed) / pitchRatio = input.size / speed
        val stretchFactor = (pitchRatio / speed).coerceIn(0.35f, 3.0f)

        if (abs(semitones) > 0.05f || abs(speed - 1.0f) > 0.01f) {
            // Phase-aligned WSOLA stretch preserves glottal pulse phase -> zero robotic buzz!
            if (abs(stretchFactor - 1.0f) > 0.015f) {
                data = wsolaTimeStretch(data, sr, stretchFactor)
            }
            // High-quality 4-point cubic Catmull-Rom resample shifts pitch + formants smoothly
            if (abs(pitchRatio - 1.0f) > 0.005f) {
                data = resampleCubic(data, pitchRatio)
            }
        }

        // 3. Gentle vocal-tract warmth / brightness shaping (no harsh nasal spikes!)
        val formant = params.formantShift.coerceIn(-1f, 1f)
        if (abs(formant) > 0.02f) {
            applyVocalWarmthShape(data, sr, formant)
        }

        // 4. Ring modulator (intentionally synthetic for Robot / Alien / 8-Bit)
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

        // 9. Lush Schroeder Reverb (only when mix is meaningful, tuned to avoid metallic ringing)
        if (params.reverbMix > 0.01f) {
            data = applySchroederReverb(
                input = data,
                sampleRate = sr,
                roomSize = params.reverbRoomSize.coerceIn(0.2f, 0.95f),
                mix = params.reverbMix.coerceIn(0f, 0.9f)
            )
        }

        // 10. Clean soft limiter & natural peak normalization
        normalizeAndLimit(data)

        return AudioBuffer(data, sr)
    }

    private fun removeDcOffset(data: FloatArray) {
        if (data.isEmpty()) return
        var sum = 0.0
        for (s in data) sum += s
        val mean = (sum / data.size).toFloat()
        if (abs(mean) > 0.0005f) {
            for (i in data.indices) data[i] -= mean
        }
    }

    /**
     * WSOLA (Waveform Similarity Overlap-Add) time-stretcher.
     * Aligns each synthesis grain to the highest-correlation point in the input
     * waveform so vocal pitch periods stay coherent — eliminating comb-filtering,
     * phasing, and robotic artifacts when shifting male <-> female voices.
     */
    private fun wsolaTimeStretch(input: FloatArray, sampleRate: Int, stretchFactor: Float): FloatArray {
        if (input.size < 512) return input.copyOf()

        // ~32ms window covers 3–5 vocal pitch periods cleanly without smearing consonants
        val winSize = (max(256, (sampleRate * 0.032f).roundToInt()) / 2) * 2
        val hopOut = winSize / 2
        val seekRadius = max(64, (sampleRate * 0.012f).roundToInt()) // +/-12ms glottal pitch search
        val outLen = max(winSize, (input.size * stretchFactor).roundToInt())
        val out = FloatArray(outLen + winSize)
        val normBuf = FloatArray(outLen + winSize)

        // Precompute Hann analysis/synthesis window
        val window = FloatArray(winSize) { i ->
            0.5f * (1.0f - cos(2.0 * PI * i / (winSize - 1)).toFloat())
        }

        // Seed first grain directly at index 0
        for (i in 0 until min(winSize, input.size)) {
            out[i] = input[i] * window[i]
            normBuf[i] = window[i]
        }

        var prevInputStart = 0
        var outPos = hopOut

        while (outPos + winSize <= out.size) {
            val idealInPos = (outPos / stretchFactor).roundToInt()
            if (idealInPos >= input.size) break

            // Expected natural continuation immediately after previous grain's overlap
            val naturalPos = prevInputStart + hopOut

            val bestInPos = if (naturalPos + hopOut < input.size && idealInPos + winSize < input.size) {
                findBestOverlapOffset(
                    input = input,
                    refStart = naturalPos,
                    searchCenter = idealInPos,
                    searchRadius = seekRadius,
                    overlapLen = hopOut
                )
            } else {
                idealInPos.coerceIn(0, max(0, input.size - winSize))
            }

            val copyLen = min(winSize, input.size - bestInPos)
            for (i in 0 until copyLen) {
                val w = window[i]
                out[outPos + i] += input[bestInPos + i] * w
                normBuf[outPos + i] += w
            }

            prevInputStart = bestInPos
            outPos += hopOut
        }

        // Normalize overlap weights to eliminate amplitude ripple
        val result = FloatArray(outLen)
        for (i in 0 until outLen) {
            val denom = normBuf[i]
            result[i] = if (denom > 0.001f) out[i] / denom else 0f
        }
        return result
    }

    /**
     * Normalized cross-correlation search (sub-sampled by 2 for speed)
     * finding the offset around [searchCenter] that matches the waveform
     * continuity starting at [refStart].
     */
    private fun findBestOverlapOffset(
        input: FloatArray,
        refStart: Int,
        searchCenter: Int,
        searchRadius: Int,
        overlapLen: Int
    ): Int {
        val maxStart = max(0, input.size - overlapLen - 1)
        val minCand = (searchCenter - searchRadius).coerceIn(0, maxStart)
        val maxCand = (searchCenter + searchRadius).coerceIn(0, maxStart)
        if (minCand >= maxCand || refStart + overlapLen >= input.size) {
            return searchCenter.coerceIn(0, maxStart)
        }

        var bestPos = searchCenter.coerceIn(minCand, maxCand)
        var bestScore = -1f
        val step = 2 // 2x decimated correlation is fast & very accurate for voice fundamental

        // Precompute reference energy once
        var refEnergy = 1e-6
        var r = 0
        while (r < overlapLen) {
            val v = input[refStart + r].toDouble()
            refEnergy += v * v
            r += step
        }

        var cand = minCand
        while (cand <= maxCand) {
            var corr = 0.0
            var candEnergy = 1e-6
            var i = 0
            while (i < overlapLen) {
                val a = input[refStart + i].toDouble()
                val b = input[cand + i].toDouble()
                corr += a * b
                candEnergy += b * b
                i += step
            }
            val normalized = (corr / sqrt(refEnergy * candEnergy)).toFloat()
            // Gentle bias toward ideal center prevents runaway drift on silent sections
            val distNorm = abs(cand - searchCenter).toFloat() / max(1, searchRadius)
            val score = normalized - distNorm * 0.04f
            if (score > bestScore) {
                bestScore = score
                bestPos = cand
            }
            cand += step
        }
        return bestPos
    }

    /**
     * 4-point Catmull-Rom cubic interpolation resampler for silky, alias-free pitch shifting.
     */
    private fun resampleCubic(input: FloatArray, speedRatio: Float): FloatArray {
        if (input.size < 4) return input.copyOf()
        val outLen = max(1, (input.size / speedRatio).roundToInt())
        val out = FloatArray(outLen)
        val last = input.size - 1

        for (i in 0 until outLen) {
            val pos = i * speedRatio
            val idx = pos.toInt()
            val t = pos - idx

            val y0 = input[(idx - 1).coerceIn(0, last)]
            val y1 = input[idx.coerceIn(0, last)]
            val y2 = input[(idx + 1).coerceIn(0, last)]
            val y3 = input[(idx + 2).coerceIn(0, last)]

            val a0 = -0.5f * y0 + 1.5f * y1 - 1.5f * y2 + 0.5f * y3
            val a1 = y0 - 2.5f * y1 + 2.0f * y2 - 0.5f * y3
            val a2 = -0.5f * y0 + 0.5f * y2
            val a3 = y1

            out[i] = ((a0 * t + a1) * t + a2) * t + a3
        }
        return out
    }

    /**
     * Subtle, natural studio EQ shaping for feminine/masculine vocal warmth.
     * Avoids harsh narrow boosts or metallic treble spikes.
     */
    private fun applyVocalWarmthShape(data: FloatArray, sampleRate: Int, shift: Float) {
        if (shift > 0f) {
            // Gently trim sub-bass rumble & slight low-chest mud without thinning the voice
            biquadHighPass(data, sampleRate, 95f + shift * 55f, 0.65f)
            biquadPeak(data, sampleRate, 260f, 0.8f, -2.2f * shift)
            // Smooth natural warmth & presence lift (wide gentle Q so zero nasal honk!)
            biquadPeak(data, sampleRate, 1850f + shift * 350f, 0.65f, 2.1f * shift)
            // Gentle de-harshing roll-off above ~7.8 kHz removes digital hiss/sibilance
            biquadLowPass(data, sampleRate, 8200f - shift * 600f, 0.65f)
        } else {
            val depth = -shift
            // Warm chest fullness & gentle softening for deeper male / narrator voices
            biquadPeak(data, sampleRate, 165f, 0.75f, 4.2f * depth)
            biquadPeak(data, sampleRate, 3000f, 0.75f, -2.8f * depth)
            biquadLowPass(data, sampleRate, 6200f - depth * 1800f, 0.65f)
        }
    }

    private fun applyRingModulator(data: FloatArray, sampleRate: Int, freqHz: Float, mix: Float) {
        val dry = 1f - mix
        val twoPiFOverSr = (2.0 * PI * freqHz) / sampleRate
        for (i in data.indices) {
            val carrier = sin(i * twoPiFOverSr).toFloat()
            val mod = data[i] * carrier
            data[i] = data[i] * dry + mod * mix * 1.35f
        }
    }

    private fun applyBitcrush(data: FloatArray, amount: Float) {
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

    private fun applyToneFilter(data: FloatArray, sampleRate: Int, mode: ToneFilterMode) {
        when (mode) {
            ToneFilterMode.NONE -> return
            ToneFilterMode.RADIO -> {
                biquadHighPass(data, sampleRate, 420f, 0.85f)
                biquadLowPass(data, sampleRate, 2900f, 0.9f)
                biquadPeak(data, sampleRate, 1350f, 1.4f, 4.0f)
            }
            ToneFilterMode.TELEPHONE -> {
                biquadHighPass(data, sampleRate, 560f, 0.75f)
                biquadLowPass(data, sampleRate, 2600f, 0.8f)
            }
            ToneFilterMode.DEEP_WARM -> {
                biquadPeak(data, sampleRate, 180f, 0.75f, 4.8f)
                biquadLowPass(data, sampleRate, 3600f, 0.707f)
            }
            ToneFilterMode.BRIGHT -> {
                biquadHighPass(data, sampleRate, 130f, 0.65f)
                biquadPeak(data, sampleRate, 3200f, 0.65f, 2.8f)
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
        val tailSamples = min(sampleRate * 2, (delaySamples * (1f + feedback * 2.2f)).roundToInt())
        val out = FloatArray(input.size + tailSamples)
        val delayLine = FloatArray(delaySamples)
        var idx = 0
        val dry = 1f - mix * 0.35f

        for (i in out.indices) {
            val x = if (i < input.size) input[i] else 0f
            val delayed = delayLine[idx]
            out[i] = x * dry + delayed * mix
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
        // Longer mutually-prime delay lengths avoid hollow metallic comb ringing on speech
        val combDelays = intArrayOf(
            max(160, (1129 * scale).roundToInt()),
            max(190, (1301 * scale).roundToInt()),
            max(220, (1487 * scale).roundToInt()),
            max(250, (1693 * scale).roundToInt())
        )
        val combGains = FloatArray(combDelays.size) { i ->
            (0.60f + roomSize * 0.25f - i * 0.015f).coerceIn(0.35f, 0.88f)
        }
        val allpassDelays = intArrayOf(
            max(50, (227 * scale).roundToInt()),
            max(65, (347 * scale).roundToInt())
        )

        val tailSamples = min(sampleRate * 2, (sampleRate * (0.35f + roomSize * 1.0f)).roundToInt())
        val out = FloatArray(input.size + tailSamples)

        val combBufs = Array(combDelays.size) { FloatArray(combDelays[it]) }
        val combIdx = IntArray(combDelays.size)
        val combLp = FloatArray(combDelays.size)

        val apBufs = Array(allpassDelays.size) { FloatArray(allpassDelays[it]) }
        val apIdx = IntArray(allpassDelays.size)

        val damp = 0.42f // warmer damping eliminates shiny metallic tail
        val apGain = 0.5f
        val dry = 1f - mix * 0.35f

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
            var wet = wetSum * 0.26f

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
        val target = if (maxAmp > 0.90f) 0.90f else if (maxAmp < 0.55f && maxAmp > 0.02f) 0.85f else 0.88f
        val gain = (target / maxAmp).coerceAtMost(3.5f)
        for (i in data.indices) {
            val v = data[i] * gain
            data[i] = if (abs(v) > 0.86f) tanh(v.toDouble()).toFloat() else v
        }
    }
}
