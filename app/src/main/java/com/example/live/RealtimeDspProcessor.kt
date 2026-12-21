package com.example.live

import com.example.audio.ToneFilterMode
import com.example.audio.VoiceEffectParams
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
 * Zero-allocation real-time streaming DSP processor for low-latency live voice morphing.
 * All delay lines and filter states are pre-allocated once per sample rate so the urgent
 * audio thread never triggers GC pauses while gaming or on a call.
 */
class RealtimeDspProcessor(private val sampleRate: Int) {

    // Pitch shifter ring buffer (dual-tap Hann crossfade, ~40ms window for low latency)
    private val pitchWindow = max(256, (sampleRate * 0.040f).roundToInt())
    private val pitchBufSize = pitchWindow * 2
    private val pitchBuf = FloatArray(pitchBufSize)
    private var pitchWriteIdx = 0
    private var pitchPhase = 0f

    // Ring modulator phase accumulator
    private var ringPhase = 0.0

    // Bitcrusher hold state
    private var crushCounter = 0
    private var crushHeld = 0f

    // Echo delay circular buffer (max 700ms)
    private val maxEchoSamples = max(512, (sampleRate * 0.70f).roundToInt())
    private val echoBuf = FloatArray(maxEchoSamples)
    private var echoWriteIdx = 0

    // Schroeder Reverb (4 parallel comb + 2 series allpass, pre-allocated)
    private val scale = sampleRate / 22050f
    private val combBufs = arrayOf(
        FloatArray(max(80, (779 * scale).roundToInt())),
        FloatArray(max(96, (937 * scale).roundToInt())),
        FloatArray(max(112, (1129 * scale).roundToInt())),
        FloatArray(max(128, (1301 * scale).roundToInt()))
    )
    private val combIdx = IntArray(combBufs.size)
    private val combLp = FloatArray(combBufs.size)
    private val apBufs = arrayOf(
        FloatArray(max(32, (173 * scale).roundToInt())),
        FloatArray(max(44, (251 * scale).roundToInt()))
    )
    private val apIdx = IntArray(apBufs.size)

    // Pre-allocated biquad filter cascade (up to 4 formant + 3 tone = 7 stages)
    private val biquadStages = Array(7) { BiquadState() }

    // Smooth noise gate envelope follower
    private var gateEnv = 0f
    private var gateGain = 1f

    // Cache last parameters to avoid recomputing filter coefficients every buffer
    private var cachedFormant = Float.NaN
    private var cachedTone: ToneFilterMode? = null

    fun reset() {
        pitchBuf.fill(0f)
        pitchWriteIdx = 0
        pitchPhase = 0f
        ringPhase = 0.0
        crushCounter = 0
        crushHeld = 0f
        echoBuf.fill(0f)
        echoWriteIdx = 0
        for (i in combBufs.indices) {
            combBufs[i].fill(0f)
            combIdx[i] = 0
            combLp[i] = 0f
        }
        for (i in apBufs.indices) {
            apBufs[i].fill(0f)
            apIdx[i] = 0
        }
        for (stage in biquadStages) stage.resetState()
        gateEnv = 0f
        gateGain = 1f
        cachedFormant = Float.NaN
        cachedTone = null
    }

    /**
     * Processes PCM16 buffer strictly in-place with zero heap allocations.
     * Returns normalized RMS amplitude [0..1] of the input mic signal for meters.
     */
    fun processInPlace(
        pcm: ShortArray,
        sampleCount: Int,
        params: VoiceEffectParams,
        noiseGateEnabled: Boolean,
        echoGuardEnabled: Boolean
    ): Float {
        if (sampleCount <= 0) return 0f

        updateFiltersIfNeeded(params.formantShift, params.toneFilter)

        val usePitch = abs(params.pitchSemitones) > 0.05f
        val pitchRatio = if (usePitch) 2.0.pow(params.pitchSemitones.coerceIn(-12f, 12f) / 12.0).toFloat() else 1f
        val pitchDelta = (1.0f - pitchRatio) / pitchWindow.toFloat()

        val useFormant = abs(params.formantShift) > 0.02f
        val useTone = params.toneFilter != ToneFilterMode.NONE

        val useRing = params.robotFreqHz > 0.5f && params.robotMix > 0.01f
        val ringInc = if (useRing) (2.0 * PI * params.robotFreqHz.coerceIn(1f, 200f)) / sampleRate else 0.0
        val ringMix = params.robotMix.coerceIn(0f, 1f)
        val ringDry = 1f - ringMix

        val useCrush = params.bitcrushAmount > 0.01f
        val crushLevels = if (useCrush) 2.0.pow(12.0 - params.bitcrushAmount.coerceIn(0f, 1f) * 8.5).toFloat().coerceAtLeast(6f) else 1f
        val crushHold = if (useCrush) (1 + (params.bitcrushAmount.coerceIn(0f, 1f) * 7f).roundToInt()).coerceAtLeast(1) else 1

        val useDrive = params.distortionDrive > 0.01f
        val driveGain = if (useDrive) 1f + params.distortionDrive.coerceIn(0f, 1f) * 7.5f else 1f
        val driveNorm = if (useDrive) tanh(driveGain.toDouble()).toFloat().coerceAtLeast(0.1f) else 1f
        val driveWet = if (useDrive) (0.32f + params.distortionDrive.coerceIn(0f, 1f) * 0.62f) else 0f
        val driveDry = 1f - driveWet

        // Tighter echo/reverb limits when Echo Guard is enabled (for speakerphone / Call Assist)
        val echoMix = if (echoGuardEnabled) (params.echoMix * 0.45f).coerceAtMost(0.35f) else params.echoMix.coerceIn(0f, 0.78f)
        val useEcho = echoMix > 0.01f
        val echoDelaySamples = max(64, min(maxEchoSamples - 1, ((params.echoDelayMs.coerceIn(60f, 650f) / 1000f) * sampleRate).roundToInt()))
        val echoFeedback = if (echoGuardEnabled) (params.echoFeedback * 0.55f).coerceAtMost(0.38f) else params.echoFeedback.coerceIn(0f, 0.72f)

        val reverbMix = if (echoGuardEnabled) (params.reverbMix * 0.42f).coerceAtMost(0.30f) else params.reverbMix.coerceIn(0f, 0.80f)
        val useReverb = reverbMix > 0.01f
        val roomSize = params.reverbRoomSize.coerceIn(0.2f, 0.92f)
        val combGainBase = (0.64f + roomSize * 0.24f).coerceIn(0.4f, 0.89f)
        val damp = 0.28f
        val dryRev = 1f - reverbMix * 0.42f

        val outputGain = if (echoGuardEnabled) 0.76f else 0.95f
        val gateThreshold = 0.022f

        var sumSq = 0.0

        for (i in 0 until sampleCount) {
            var x = pcm[i] / 32768f
            val absX = abs(x)
            sumSq += x * x

            // Optional smooth Noise Gate for gaming keyboards/fans
            if (noiseGateEnabled) {
                gateEnv = if (absX > gateEnv) gateEnv * 0.85f + absX * 0.15f else gateEnv * 0.996f + absX * 0.004f
                val targetGain = if (gateEnv > gateThreshold) 1f else 0.02f
                gateGain = gateGain * 0.96f + targetGain * 0.04f
                x *= gateGain
            }

            // 1. Low-latency dual-tap Hann pitch shifter
            if (usePitch) {
                pitchBuf[pitchWriteIdx] = x
                pitchPhase += pitchDelta
                if (pitchPhase >= 1.0f) pitchPhase -= floor(pitchPhase)
                if (pitchPhase < 0.0f) pitchPhase += 1.0f - floor(pitchPhase)

                val phaseB = if (pitchPhase + 0.5f >= 1.0f) pitchPhase - 0.5f else pitchPhase + 0.5f
                val sampleA = readCircularLinear(pitchBuf, pitchWriteIdx, pitchPhase * pitchWindow, pitchBufSize)
                val sampleB = readCircularLinear(pitchBuf, pitchWriteIdx, phaseB * pitchWindow, pitchBufSize)
                val weightA = 0.5f * (1.0f - cos(2.0 * PI * pitchPhase).toFloat())
                x = sampleA * weightA + sampleB * (1.0f - weightA)

                pitchWriteIdx++
                if (pitchWriteIdx >= pitchBufSize) pitchWriteIdx = 0
            }

            // 2. Vocal-tract formant shaping (stages 0..3)
            if (useFormant) {
                x = biquadStages[0].process(x)
                x = biquadStages[1].process(x)
                x = biquadStages[2].process(x)
                if (params.formantShift > 0f) {
                    x = biquadStages[3].process(x)
                }
            }

            // 3. Ring modulator
            if (useRing) {
                val carrier = sin(ringPhase).toFloat()
                ringPhase += ringInc
                if (ringPhase > 2.0 * PI) ringPhase -= 2.0 * PI
                x = x * ringDry + (x * carrier * 1.35f) * ringMix
            }

            // 4. Bitcrusher
            if (useCrush) {
                if (crushCounter % crushHold == 0) {
                    crushHeld = (x * crushLevels).roundToInt() / crushLevels
                }
                crushCounter++
                x = crushHeld
            }

            // 5. Soft-clip distortion
            if (useDrive) {
                val shaped = tanh((x * driveGain).toDouble()).toFloat() / driveNorm
                x = x * driveDry + shaped * driveWet
            }

            // 6. Tone EQ filter (stages 4..6)
            if (useTone) {
                x = biquadStages[4].process(x)
                x = biquadStages[5].process(x)
                if (params.toneFilter == ToneFilterMode.RADIO) {
                    x = biquadStages[6].process(x)
                }
            }

            // 7. Feedback echo delay
            if (useEcho) {
                var readIdx = echoWriteIdx - echoDelaySamples
                if (readIdx < 0) readIdx += maxEchoSamples
                val delayed = echoBuf[readIdx]
                echoBuf[echoWriteIdx] = (x + delayed * echoFeedback * 0.90f).coerceIn(-1.4f, 1.4f)
                echoWriteIdx++
                if (echoWriteIdx >= maxEchoSamples) echoWriteIdx = 0
                x = x * (1f - echoMix * 0.30f) + delayed * echoMix
            }

            // 8. Schroeder Reverb
            if (useReverb) {
                var wetSum = 0f
                for (c in combBufs.indices) {
                    val buf = combBufs[c]
                    val p = combIdx[c]
                    val y = buf[p]
                    combLp[c] = y * (1f - damp) + combLp[c] * damp
                    buf[p] = x + combLp[c] * (combGainBase - c * 0.015f)
                    combIdx[c] = if (p + 1 >= buf.size) 0 else p + 1
                    wetSum += y
                }
                var wet = wetSum * 0.28f
                for (a in apBufs.indices) {
                    val buf = apBufs[a]
                    val p = apIdx[a]
                    val bufOut = buf[p]
                    val y = -wet * 0.5f + bufOut
                    buf[p] = wet + bufOut * 0.5f
                    apIdx[a] = if (p + 1 >= buf.size) 0 else p + 1
                    wet = y
                }
                x = x * dryRev + wet * reverbMix
            }

            // 9. Soft limiter to guarantee zero harsh clipping
            x *= outputGain
            if (abs(x) > 0.85f) {
                x = tanh(x.toDouble()).toFloat()
            }
            pcm[i] = (x.coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()
        }

        val rms = kotlin.math.sqrt(sumSq / sampleCount).toFloat()
        return (rms * 4.2f).coerceIn(0f, 1f)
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

    private fun updateFiltersIfNeeded(formant: Float, tone: ToneFilterMode) {
        val clampedFormant = formant.coerceIn(-1f, 1f)
        if (clampedFormant != cachedFormant) {
            cachedFormant = clampedFormant
            if (clampedFormant > 0f) {
                biquadStages[0].configureHighPass(sampleRate, 110f + clampedFormant * 145f, 0.707f)
                biquadStages[1].configurePeak(sampleRate, 220f, 1.0f, -4.5f * clampedFormant)
                biquadStages[2].configurePeak(sampleRate, 2450f + clampedFormant * 550f, 1.15f, 5.2f * clampedFormant)
                biquadStages[3].configurePeak(sampleRate, 5200f, 0.85f, 3.6f * clampedFormant)
            } else if (clampedFormant < 0f) {
                val depth = -clampedFormant
                biquadStages[0].configurePeak(sampleRate, 170f, 0.9f, 5.8f * depth)
                biquadStages[1].configurePeak(sampleRate, 2900f, 1.0f, -4.2f * depth)
                biquadStages[2].configureLowPass(sampleRate, 5800f - depth * 2200f, 0.707f)
                biquadStages[3].setIdentity()
            } else {
                for (i in 0..3) biquadStages[i].setIdentity()
            }
        }

        if (tone != cachedTone) {
            cachedTone = tone
            when (tone) {
                ToneFilterMode.NONE -> {
                    biquadStages[4].setIdentity()
                    biquadStages[5].setIdentity()
                    biquadStages[6].setIdentity()
                }
                ToneFilterMode.RADIO -> {
                    biquadStages[4].configureHighPass(sampleRate, 420f, 0.85f)
                    biquadStages[5].configureLowPass(sampleRate, 2900f, 0.9f)
                    biquadStages[6].configurePeak(sampleRate, 1350f, 1.4f, 4.5f)
                }
                ToneFilterMode.TELEPHONE -> {
                    biquadStages[4].configureHighPass(sampleRate, 560f, 0.75f)
                    biquadStages[5].configureLowPass(sampleRate, 2600f, 0.8f)
                    biquadStages[6].setIdentity()
                }
                ToneFilterMode.DEEP_WARM -> {
                    biquadStages[4].configurePeak(sampleRate, 180f, 0.8f, 6.0f)
                    biquadStages[5].configureLowPass(sampleRate, 3200f, 0.707f)
                    biquadStages[6].setIdentity()
                }
                ToneFilterMode.BRIGHT -> {
                    biquadStages[4].configureHighPass(sampleRate, 140f, 0.707f)
                    biquadStages[5].configurePeak(sampleRate, 3600f, 0.9f, 5.5f)
                    biquadStages[6].setIdentity()
                }
            }
        }
    }

    private class BiquadState {
        private var b0 = 1.0
        private var b1 = 0.0
        private var b2 = 0.0
        private var a1 = 0.0
        private var a2 = 0.0
        private var x1 = 0.0
        private var x2 = 0.0
        private var y1 = 0.0
        private var y2 = 0.0

        fun setIdentity() {
            b0 = 1.0; b1 = 0.0; b2 = 0.0; a1 = 0.0; a2 = 0.0
        }

        fun resetState() {
            x1 = 0.0; x2 = 0.0; y1 = 0.0; y2 = 0.0
        }

        fun configureLowPass(sr: Int, cutoffHz: Float, q: Float) {
            val omega = 2.0 * PI * (cutoffHz.coerceIn(40f, sr * 0.45f) / sr)
            val sn = sin(omega)
            val cs = cos(omega)
            val alpha = sn / (2.0 * q)
            val a0 = 1.0 + alpha
            b0 = ((1.0 - cs) / 2.0) / a0
            b1 = (1.0 - cs) / a0
            b2 = ((1.0 - cs) / 2.0) / a0
            a1 = (-2.0 * cs) / a0
            a2 = (1.0 - alpha) / a0
        }

        fun configureHighPass(sr: Int, cutoffHz: Float, q: Float) {
            val omega = 2.0 * PI * (cutoffHz.coerceIn(20f, sr * 0.45f) / sr)
            val sn = sin(omega)
            val cs = cos(omega)
            val alpha = sn / (2.0 * q)
            val a0 = 1.0 + alpha
            b0 = ((1.0 + cs) / 2.0) / a0
            b1 = -(1.0 + cs) / a0
            b2 = ((1.0 + cs) / 2.0) / a0
            a1 = (-2.0 * cs) / a0
            a2 = (1.0 - alpha) / a0
        }

        fun configurePeak(sr: Int, centerHz: Float, q: Float, gainDb: Float) {
            val a = 10.0.pow(gainDb / 40.0)
            val omega = 2.0 * PI * (centerHz.coerceIn(30f, sr * 0.45f) / sr)
            val sn = sin(omega)
            val cs = cos(omega)
            val alpha = sn / (2.0 * q)
            val a0 = 1.0 + alpha / a
            b0 = (1.0 + alpha * a) / a0
            b1 = (-2.0 * cs) / a0
            b2 = (1.0 - alpha * a) / a0
            a1 = (-2.0 * cs) / a0
            a2 = (1.0 - alpha / a) / a0
        }

        fun process(input: Float): Float {
            val x0 = input.toDouble()
            val y0 = b0 * x0 + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1
            x1 = x0
            y2 = y1
            y1 = y0
            return y0.toFloat()
        }
    }
}
