package com.example.live

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.Process
import com.example.audio.VoiceEffectParams
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min

enum class LiveMode {
    IN_GAME,
    CALL_ASSIST
}

/**
 * High-priority low-latency live voice pass-through engine:
 * AudioRecord -> RealtimeDspProcessor (zero-alloc) -> AudioTrack (PERFORMANCE_MODE_LOW_LATENCY).
 */
class LiveVoiceEngine(
    private val onTelemetry: (micLevel: Float, latencyMs: Int) -> Unit,
    private val onError: () -> Unit
) {
    private val running = AtomicBoolean(false)
    private var audioThread: Thread? = null

    @Volatile
    private var activeParams: VoiceEffectParams = VoiceEffectParams()

    @Volatile
    private var noiseGateEnabled: Boolean = true

    @Volatile
    private var echoGuardEnabled: Boolean = true

    @Volatile
    private var currentMode: LiveMode = LiveMode.IN_GAME

    fun updateSettings(
        params: VoiceEffectParams,
        noiseGate: Boolean,
        echoGuard: Boolean
    ) {
        activeParams = params
        noiseGateEnabled = noiseGate
        echoGuardEnabled = echoGuard
    }

    val isRunning: Boolean
        get() = running.get()

    @SuppressLint("MissingPermission")
    fun start(mode: LiveMode): Boolean {
        if (running.getAndSet(true)) return true
        currentMode = mode

        val sampleRates = intArrayOf(22050, 16000, 44100)
        var chosenRate = 22050
        var recorder: AudioRecord? = null
        var recBufBytes = 0

        val audioSource = if (mode == LiveMode.CALL_ASSIST) {
            MediaRecorder.AudioSource.VOICE_COMMUNICATION
        } else {
            MediaRecorder.AudioSource.MIC
        }

        for (rate in sampleRates) {
            val minIn = AudioRecord.getMinBufferSize(
                rate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minIn <= 0) continue
            val bufBytes = max(minIn, 1024)
            val candidate = runCatching {
                AudioRecord(
                    audioSource,
                    rate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufBytes * 2
                )
            }.getOrNull()
            if (candidate != null && candidate.state == AudioRecord.STATE_INITIALIZED) {
                recorder = candidate
                chosenRate = rate
                recBufBytes = bufBytes
                break
            } else {
                candidate?.release()
            }
        }

        if (recorder == null) {
            // Fallback to DEFAULT source
            val fallbackRate = 16000
            val minIn = AudioRecord.getMinBufferSize(
                fallbackRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(2048)
            val candidate = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.DEFAULT,
                    fallbackRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minIn * 2
                )
            }.getOrNull()
            if (candidate != null && candidate.state == AudioRecord.STATE_INITIALIZED) {
                recorder = candidate
                chosenRate = fallbackRate
                recBufBytes = minIn
            } else {
                candidate?.release()
                running.set(false)
                onError()
                return false
            }
        }

        val minOut = AudioTrack.getMinBufferSize(
            chosenRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(1024)

        val trackBuilder = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(
                        if (mode == LiveMode.CALL_ASSIST) AudioAttributes.USAGE_VOICE_COMMUNICATION
                        else AudioAttributes.USAGE_MEDIA
                    )
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(chosenRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(max(minOut, recBufBytes))
            .setTransferMode(AudioTrack.MODE_STREAM)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            trackBuilder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
        }

        val track = runCatching { trackBuilder.build() }.getOrNull()
        if (track == null || track.state != AudioTrack.STATE_INITIALIZED) {
            recorder.release()
            track?.release()
            running.set(false)
            onError()
            return false
        }

        // Attach hardware AEC & Noise Suppressor when supported (especially valuable in Call Assist)
        val aec: AcousticEchoCanceler? = runCatching {
            if (AcousticEchoCanceler.isAvailable()) {
                AcousticEchoCanceler.create(recorder.audioSessionId)?.apply {
                    enabled = (mode == LiveMode.CALL_ASSIST) || echoGuardEnabled
                }
            } else null
        }.getOrNull()

        val ns: NoiseSuppressor? = runCatching {
            if (NoiseSuppressor.isAvailable()) {
                NoiseSuppressor.create(recorder.audioSessionId)?.apply {
                    enabled = noiseGateEnabled || (mode == LiveMode.CALL_ASSIST)
                }
            } else null
        }.getOrNull()

        val frameSamples = min(512, max(256, recBufBytes / 4))
        val approxLatencyMs = (((frameSamples + minOut / 2).toFloat() / chosenRate) * 1000f).toInt().coerceIn(18, 220)
        val dsp = RealtimeDspProcessor(chosenRate)
        val chunk = ShortArray(frameSamples)

        audioThread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            var lastEmit = 0L
            try {
                recorder.startRecording()
                track.play()
                while (running.get()) {
                    val read = recorder.read(chunk, 0, chunk.size)
                    if (read > 0) {
                        val rms = dsp.processInPlace(
                            pcm = chunk,
                            sampleCount = read,
                            params = activeParams,
                            noiseGateEnabled = noiseGateEnabled,
                            echoGuardEnabled = echoGuardEnabled || currentMode == LiveMode.CALL_ASSIST
                        )
                        track.write(chunk, 0, read)
                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 55L) {
                            onTelemetry(rms, approxLatencyMs)
                            lastEmit = now
                        }
                    } else if (read < 0) {
                        break
                    }
                }
            } catch (_: Throwable) {
                onError()
            } finally {
                running.set(false)
                runCatching { aec?.release() }
                runCatching { ns?.release() }
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
                runCatching { track.pause() }
                runCatching { track.flush() }
                runCatching { track.stop() }
                runCatching { track.release() }
                onTelemetry(0f, 0)
            }
        }, "VoxMod-LiveAudio").apply {
            isDaemon = true
            start()
        }
        return true
    }

    fun stop() {
        running.set(false)
        audioThread?.let { t ->
            runCatching { t.join(250L) }
        }
        audioThread = null
    }
}
