package com.example.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class AudioBuffer(
    val samples: FloatArray,
    val sampleRate: Int
) {
    val durationMs: Long
        get() = if (sampleRate <= 0) 0L else (samples.size.toLong() * 1000L) / sampleRate
}

object WavCodec {
    const val DEFAULT_SAMPLE_RATE = 22050
    private const val MAX_IMPORT_DURATION_SEC = 120

    fun writeWav(file: File, buffer: AudioBuffer) {
        file.parentFile?.mkdirs()
        FileOutputStream(file).use { fos ->
            BufferedOutputStream(fos, 16384).use { bos ->
                writeWavToStream(bos, buffer.samples, buffer.sampleRate)
            }
        }
    }

    fun writeWavToStream(out: OutputStream, samples: FloatArray, sampleRate: Int) {
        val numChannels = 1
        val bitsPerSample = 16
        val byteRate = sampleRate * numChannels * (bitsPerSample / 8)
        val blockAlign = numChannels * (bitsPerSample / 8)
        val dataSize = samples.size * 2
        val totalSize = 36 + dataSize

        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(totalSize)
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16) // PCM chunk size
        header.putShort(1.toShort()) // Audio format = PCM
        header.putShort(numChannels.toShort())
        header.putInt(sampleRate)
        header.putInt(byteRate)
        header.putShort(blockAlign.toShort())
        header.putShort(bitsPerSample.toShort())
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(dataSize)
        out.write(header.array())

        val pcmBytes = ByteArray(min(samples.size * 2, 16384))
        var offset = 0
        while (offset < samples.size) {
            val chunkCount = min(pcmBytes.size / 2, samples.size - offset)
            var b = 0
            for (i in 0 until chunkCount) {
                val clamped = samples[offset + i].coerceIn(-1f, 1f)
                val s = (clamped * 32767f).roundToInt().coerceIn(-32768, 32767)
                pcmBytes[b++] = (s and 0xFF).toByte()
                pcmBytes[b++] = ((s shr 8) and 0xFF).toByte()
            }
            out.write(pcmBytes, 0, chunkCount * 2)
            offset += chunkCount
        }
        out.flush()
    }

    fun readWav(file: File): AudioBuffer? {
        if (!file.exists() || file.length() < 44) return null
        return runCatching {
            FileInputStream(file).use { fis ->
                DataInputStream(fis).use { dis ->
                    val header = ByteArray(44)
                    dis.readFully(header)
                    val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
                    val riff = String(header, 0, 4, Charsets.US_ASCII)
                    val wave = String(header, 8, 4, Charsets.US_ASCII)
                    if (riff != "RIFF" || wave != "WAVE") return null

                    // Scan chunks safely for fmt and data
                    fis.channel.position(12)
                    var sampleRate = DEFAULT_SAMPLE_RATE
                    var channels = 1
                    var bitsPerSample = 16
                    var dataBytes: ByteArray? = null

                    val chunkHeader = ByteArray(8)
                    while (fis.channel.position() + 8 <= file.length()) {
                        if (fis.read(chunkHeader) != 8) break
                        val cbb = ByteBuffer.wrap(chunkHeader).order(ByteOrder.LITTLE_ENDIAN)
                        val chunkId = String(chunkHeader, 0, 4, Charsets.US_ASCII)
                        val chunkSize = cbb.getInt(4)
                        if (chunkSize < 0) break

                        when (chunkId) {
                            "fmt " -> {
                                val fmtBytes = ByteArray(min(chunkSize, 64))
                                fis.read(fmtBytes)
                                val fbb = ByteBuffer.wrap(fmtBytes).order(ByteOrder.LITTLE_ENDIAN)
                                channels = fbb.getShort(2).toInt().coerceAtLeast(1)
                                sampleRate = fbb.getInt(4).coerceIn(8000, 96000)
                                bitsPerSample = fbb.getShort(14).toInt()
                                val remaining = chunkSize - fmtBytes.size
                                if (remaining > 0) fis.channel.position(fis.channel.position() + remaining)
                            }
                            "data" -> {
                                val safeSize = min(chunkSize.toLong(), file.length() - fis.channel.position()).toInt()
                                dataBytes = ByteArray(safeSize)
                                var readTotal = 0
                                while (readTotal < safeSize) {
                                    val r = fis.read(dataBytes, readTotal, safeSize - readTotal)
                                    if (r <= 0) break
                                    readTotal += r
                                }
                                break
                            }
                            else -> {
                                val skip = chunkSize + (chunkSize and 1)
                                fis.channel.position(fis.channel.position() + skip)
                            }
                        }
                    }

                    val pcm = dataBytes ?: return null
                    if (bitsPerSample != 16) return null
                    val frameSize = channels * 2
                    val frames = pcm.size / frameSize
                    if (frames == 0) return null
                    val samples = FloatArray(frames)
                    val pbb = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
                    for (i in 0 until frames) {
                        var sum = 0f
                        for (ch in 0 until channels) {
                            val idx = (i * channels + ch) * 2
                            if (idx + 1 < pcm.size) {
                                sum += pbb.getShort(idx) / 32768f
                            }
                        }
                        samples[i] = (sum / channels).coerceIn(-1f, 1f)
                    }
                    AudioBuffer(samples, sampleRate)
                }
            }
        }.getOrNull()
    }

    suspend fun decodeUri(context: Context, uri: Uri): AudioBuffer? = withContext(Dispatchers.IO) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            var audioTrackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val trackFormat = extractor.getTrackFormat(i)
                val mime = trackFormat.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    format = trackFormat
                    break
                }
            }
            if (audioTrackIndex < 0 || format == null) return@withContext null

            val mime = format.getString(MediaFormat.KEY_MIME) ?: return@withContext null
            extractor.selectTrack(audioTrackIndex)
            val srcRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
            val srcChannels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            } else {
                1
            }

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            val maxSamples = srcRate * MAX_IMPORT_DURATION_SEC
            var capacity = min(srcRate * 10, maxSamples)
            var collected = FloatArray(capacity)
            var count = 0
            var inputDone = false
            var outputDone = false
            var currentRate = srcRate
            var currentChannels = srcChannels

            while (!outputDone && count < maxSamples) {
                if (!inputDone) {
                    val inIndex = codec.dequeueInputBuffer(10_000)
                    if (inIndex >= 0) {
                        val inBuffer = codec.getInputBuffer(inIndex)
                        if (inBuffer != null) {
                            val sampleSize = extractor.readSampleData(inBuffer, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(inIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIndex, 0, sampleSize, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIndex = codec.dequeueOutputBuffer(bufferInfo, 10_000)
                when {
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            currentRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            currentChannels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                        }
                    }
                    outIndex >= 0 -> {
                        val outBuffer = codec.getOutputBuffer(outIndex)
                        if (outBuffer != null && bufferInfo.size > 0) {
                            outBuffer.position(bufferInfo.offset)
                            outBuffer.limit(bufferInfo.offset + bufferInfo.size)
                            val shortBuf = outBuffer.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            val totalShorts = shortBuf.remaining()
                            val frames = totalShorts / currentChannels
                            if (count + frames > collected.size) {
                                val newCap = min(maxSamples, max(collected.size * 2, count + frames))
                                collected = collected.copyOf(newCap)
                            }
                            var f = 0
                            while (f < frames && count < collected.size) {
                                var sum = 0f
                                for (c in 0 until currentChannels) {
                                    sum += shortBuf.get(f * currentChannels + c) / 32768f
                                }
                                collected[count++] = (sum / currentChannels).coerceIn(-1f, 1f)
                                f++
                            }
                        }
                        codec.releaseOutputBuffer(outIndex, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }

            if (count < 256) return@withContext null
            val raw = collected.copyOf(count)
            val resampled = if (currentRate != DEFAULT_SAMPLE_RATE) {
                resampleLinear(raw, currentRate, DEFAULT_SAMPLE_RATE)
            } else {
                raw
            }
            AudioBuffer(resampled, DEFAULT_SAMPLE_RATE)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    fun resampleLinear(input: FloatArray, fromRate: Int, toRate: Int): FloatArray {
        if (input.isEmpty() || fromRate == toRate) return input
        val ratio = fromRate.toDouble() / toRate.toDouble()
        val outLen = max(1, (input.size / ratio).roundToInt())
        val out = FloatArray(outLen)
        val lastIdx = input.size - 1
        for (i in 0 until outLen) {
            val pos = i * ratio
            val idx = pos.toInt()
            val frac = (pos - idx).toFloat()
            val s0 = input[min(idx, lastIdx)]
            val s1 = input[min(idx + 1, lastIdx)]
            out[i] = s0 + (s1 - s0) * frac
        }
        return out
    }

    fun extractWaveformPeaks(samples: FloatArray, barCount: Int = 56): FloatArray {
        if (samples.isEmpty() || barCount <= 0) return FloatArray(barCount.coerceAtLeast(1)) { 0.08f }
        val peaks = FloatArray(barCount)
        val window = max(1, samples.size / barCount)
        var maxPeak = 0.01f
        for (b in 0 until barCount) {
            val start = b * window
            val end = min(samples.size, start + window)
            if (start >= end) {
                peaks[b] = 0f
                continue
            }
            var peak = 0f
            val step = max(1, (end - start) / 128)
            var i = start
            while (i < end) {
                val v = abs(samples[i])
                if (v > peak) peak = v
                i += step
            }
            peaks[b] = peak
            if (peak > maxPeak) maxPeak = peak
        }
        for (b in peaks.indices) {
            peaks[b] = (peaks[b] / maxPeak).coerceIn(0.06f, 1f)
        }
        return peaks
    }

    fun serializePeaks(peaks: FloatArray): String =
        peaks.joinToString(",") { "%.3f".format(java.util.Locale.US, it) }

    fun deserializePeaks(serialized: String): FloatArray {
        if (serialized.isBlank()) return FloatArray(48) { 0.1f }
        val parsed = serialized.split(",").mapNotNull { it.toFloatOrNull() }.toFloatArray()
        return if (parsed.isEmpty()) FloatArray(48) { 0.1f } else parsed
    }
}
