package com.example.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class RecorderTelemetry(
    val isRecording: Boolean = false,
    val elapsedMs: Long = 0L,
    val rmsLevel: Float = 0f,
    val peakLevel: Float = 0f,
    val liveBars: List<Float> = List(48) { 0.05f }
)

class AudioRecorderEngine {
    companion object {
        private const val MAX_DURATION_SEC = 120
        private const val BAR_COUNT = 48
        private val SAMPLE_RATE_CANDIDATES = intArrayOf(22050, 44100, 16000)
    }

    private val recordingFlag = AtomicBoolean(false)
    private var activeRecorder: AudioRecord? = null
    private var recordingJob: Job? = null

    private val _telemetry = MutableStateFlow(RecorderTelemetry())
    val telemetry: StateFlow<RecorderTelemetry> = _telemetry.asStateFlow()

    @SuppressLint("MissingPermission")
    suspend fun recordUntilStopped(
        onAutoStopped: ((AudioBuffer) -> Unit)? = null
    ): AudioBuffer? = withContext(Dispatchers.IO) {
        if (recordingFlag.getAndSet(true)) return@withContext null

        var chosenRate = WavCodec.DEFAULT_SAMPLE_RATE
        var recorder: AudioRecord? = null
        var minBufBytes = 0

        for (rate in SAMPLE_RATE_CANDIDATES) {
            val minSize = AudioRecord.getMinBufferSize(
                rate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minSize <= 0) continue
            val bufSize = max(minSize * 2, rate) // safe buffer
            val candidate = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    rate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufSize
                )
            }.getOrNull()
            if (candidate != null && candidate.state == AudioRecord.STATE_INITIALIZED) {
                recorder = candidate
                chosenRate = rate
                minBufBytes = bufSize
                break
            } else {
                candidate?.release()
            }
        }

        // Fallback to DEFAULT audio source if MIC failed on certain emulators
        if (recorder == null) {
            val fallbackRate = 16000
            val minSize = AudioRecord.getMinBufferSize(
                fallbackRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)
            val candidate = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.DEFAULT,
                    fallbackRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minSize * 2
                )
            }.getOrNull()
            if (candidate != null && candidate.state == AudioRecord.STATE_INITIALIZED) {
                recorder = candidate
                chosenRate = fallbackRate
                minBufBytes = minSize * 2
            } else {
                candidate?.release()
                recordingFlag.set(false)
                return@withContext null
            }
        }

        activeRecorder = recorder
        val maxSamples = chosenRate * MAX_DURATION_SEC
        var collected = FloatArray(min(chosenRate * 12, maxSamples))
        var totalSamples = 0
        val shortReadBuf = ShortArray(min(2048, max(512, minBufBytes / 4)))
        val bars = FloatArray(BAR_COUNT) { 0.05f }
        var barCursor = 0
        var lastUiEmitMs = 0L
        val startMs = System.currentTimeMillis()
        var hitLimit = false

        _telemetry.value = RecorderTelemetry(isRecording = true)

        try {
            recorder.startRecording()
            while (recordingFlag.get() && isActive) {
                val readCount = recorder.read(shortReadBuf, 0, shortReadBuf.size)
                if (readCount > 0) {
                    if (totalSamples + readCount > collected.size) {
                        val nextCap = min(maxSamples, max(collected.size * 2, totalSamples + readCount))
                        if (nextCap <= collected.size) {
                            hitLimit = true
                            break
                        }
                        collected = collected.copyOf(nextCap)
                    }
                    var sumSq = 0.0
                    var peak = 0f
                    val room = min(readCount, collected.size - totalSamples)
                    for (i in 0 until room) {
                        val sample = (shortReadBuf[i] / 32768f).coerceIn(-1f, 1f)
                        collected[totalSamples++] = sample
                        val a = abs(sample)
                        if (a > peak) peak = a
                        sumSq += sample * sample
                    }
                    val rms = sqrt(sumSq / max(1, room)).toFloat()
                    // Boost visual reactivity for normal speech levels
                    val visualLevel = (rms * 3.8f).coerceIn(0.06f, 1f)
                    val peakVisual = (peak * 1.4f).coerceIn(0f, 1f)

                    val now = System.currentTimeMillis()
                    if (now - lastUiEmitMs >= 40L) {
                        bars[barCursor] = visualLevel
                        barCursor = (barCursor + 1) % BAR_COUNT
                        val ordered = List(BAR_COUNT) { idx ->
                            bars[(barCursor + idx) % BAR_COUNT]
                        }
                        _telemetry.value = RecorderTelemetry(
                            isRecording = true,
                            elapsedMs = (totalSamples.toLong() * 1000L) / chosenRate,
                            rmsLevel = visualLevel,
                            peakLevel = peakVisual,
                            liveBars = ordered
                        )
                        lastUiEmitMs = now
                    }
                    if (totalSamples >= maxSamples) {
                        hitLimit = true
                        break
                    }
                } else if (readCount < 0) {
                    break
                }
            }
        } catch (_: Throwable) {
            // Gracefully stop and salvage recorded audio
        } finally {
            recordingFlag.set(false)
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
            activeRecorder = null
            _telemetry.value = RecorderTelemetry(
                isRecording = false,
                elapsedMs = 0L,
                rmsLevel = 0f,
                peakLevel = 0f,
                liveBars = List(BAR_COUNT) { 0.05f }
            )
        }

        if (totalSamples < chosenRate / 5) {
            return@withContext null
        }

        val trimmed = collected.copyOf(totalSamples)
        val resampled = if (chosenRate != WavCodec.DEFAULT_SAMPLE_RATE) {
            WavCodec.resampleLinear(trimmed, chosenRate, WavCodec.DEFAULT_SAMPLE_RATE)
        } else {
            trimmed
        }
        val result = AudioBuffer(resampled, WavCodec.DEFAULT_SAMPLE_RATE)
        if (hitLimit) {
            onAutoStopped?.invoke(result)
        }
        result
    }

    fun stop() {
        recordingFlag.set(false)
        recordingJob?.cancel()
    }

    fun release() {
        stop()
        runCatching { activeRecorder?.release() }
        activeRecorder = null
    }
}
