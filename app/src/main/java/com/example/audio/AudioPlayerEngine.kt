package com.example.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class PlaybackState(
    val activeTag: String? = null,
    val isPlaying: Boolean = false,
    val progress: Float = 0f,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val outputLevel: Float = 0f,
    val loop: Boolean = false
)

class AudioPlayerEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var playJob: Job? = null

    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    @Volatile
    private var currentBuffer: AudioBuffer? = null

    @Volatile
    private var currentSampleOffset: Int = 0

    @Volatile
    private var loopEnabled: Boolean = false

    fun setLoop(enabled: Boolean) {
        loopEnabled = enabled
        _state.value = _state.value.copy(loop = enabled)
    }

    fun play(
        buffer: AudioBuffer,
        tag: String,
        startProgress: Float = 0f,
        onCompleted: (() -> Unit)? = null
    ) {
        stop()
        if (buffer.samples.isEmpty()) return

        currentBuffer = buffer
        val startOffset = (startProgress.coerceIn(0f, 0.99f) * buffer.samples.size).roundToInt()
        currentSampleOffset = startOffset

        _state.value = _state.value.copy(
            activeTag = tag,
            isPlaying = true,
            progress = startProgress.coerceIn(0f, 1f),
            positionMs = (startOffset.toLong() * 1000L) / buffer.sampleRate,
            durationMs = buffer.durationMs,
            outputLevel = 0f,
            loop = loopEnabled
        )

        playJob = scope.launch {
            val sr = buffer.sampleRate
            val minBuf = AudioTrack.getMinBufferSize(
                sr,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(2048)

            val track = runCatching {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sr)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(max(minBuf * 2, 4096))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            }.getOrNull() ?: run {
                _state.value = _state.value.copy(isPlaying = false, outputLevel = 0f)
                return@launch
            }

            val chunkSamples = 1024
            val pcmShort = ShortArray(chunkSamples)

            try {
                track.play()
                val samples = buffer.samples
                var pos = currentSampleOffset
                while (isActive) {
                    if (pos >= samples.size) {
                        if (loopEnabled) {
                            pos = 0
                        } else {
                            break
                        }
                    }
                    val count = min(chunkSamples, samples.size - pos)
                    var peak = 0f
                    for (i in 0 until count) {
                        val s = samples[pos + i].coerceIn(-1f, 1f)
                        pcmShort[i] = (s * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()
                        val a = abs(s)
                        if (a > peak) peak = a
                    }
                    val written = track.write(pcmShort, 0, count)
                    if (written <= 0) break
                    pos += written
                    currentSampleOffset = pos

                    val progress = (pos.toFloat() / max(1, samples.size)).coerceIn(0f, 1f)
                    _state.value = _state.value.copy(
                        isPlaying = true,
                        progress = progress,
                        positionMs = (pos.toLong() * 1000L) / sr,
                        durationMs = buffer.durationMs,
                        outputLevel = peak.coerceIn(0f, 1f)
                    )
                }

                if (isActive && !loopEnabled) {
                    _state.value = _state.value.copy(
                        isPlaying = false,
                        progress = 0f,
                        positionMs = 0L,
                        outputLevel = 0f
                    )
                    onCompleted?.invoke()
                }
            } catch (_: Throwable) {
                _state.value = _state.value.copy(isPlaying = false, outputLevel = 0f)
            } finally {
                runCatching { track.pause() }
                runCatching { track.flush() }
                runCatching { track.stop() }
                runCatching { track.release() }
            }
        }
    }

    fun seekTo(buffer: AudioBuffer, tag: String, progress: Float) {
        val clamped = progress.coerceIn(0f, 1f)
        val wasPlaying = _state.value.isPlaying && _state.value.activeTag == tag
        if (wasPlaying) {
            play(buffer, tag, startProgress = clamped)
        } else {
            currentSampleOffset = (clamped * buffer.samples.size).roundToInt()
            _state.value = _state.value.copy(
                activeTag = tag,
                progress = clamped,
                positionMs = (currentSampleOffset.toLong() * 1000L) / buffer.sampleRate,
                durationMs = buffer.durationMs
            )
        }
    }

    fun stop() {
        playJob?.cancel()
        playJob = null
        currentSampleOffset = 0
        _state.value = _state.value.copy(
            isPlaying = false,
            progress = 0f,
            positionMs = 0L,
            outputLevel = 0f
        )
    }

    fun release() {
        stop()
        scope.cancel()
    }
}
