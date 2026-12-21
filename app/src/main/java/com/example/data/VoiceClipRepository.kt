package com.example.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.example.audio.AudioBuffer
import com.example.audio.VoiceEffectParams
import com.example.audio.VoicePreset
import com.example.audio.WavCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File

class VoiceClipRepository(
    private val context: Context,
    private val dao: VoiceClipDao
) {
    val allClips: Flow<List<VoiceClipEntity>> = dao.getAllClips()

    private val recordingsDir: File
        get() = File(context.filesDir, "recordings").apply { mkdirs() }

    private val shareCacheDir: File
        get() = File(context.cacheDir, "shared").apply { mkdirs() }

    suspend fun saveClip(
        title: String,
        preset: VoicePreset,
        params: VoiceEffectParams,
        originalBuffer: AudioBuffer,
        processedBuffer: AudioBuffer
    ): VoiceClipEntity = withContext(Dispatchers.IO) {
        val stamp = System.currentTimeMillis()
        val processedFile = File(recordingsDir, "vox_$stamp.wav")
        val originalFile = File(recordingsDir, "raw_$stamp.wav")

        WavCodec.writeWav(processedFile, processedBuffer)
        WavCodec.writeWav(originalFile, originalBuffer)

        val peaks = WavCodec.extractWaveformPeaks(processedBuffer.samples, 44)
        val entity = VoiceClipEntity(
            title = title.trim().ifBlank { "${preset.name} Take" },
            presetId = preset.id,
            presetName = preset.name,
            accentHex = preset.accentHex,
            durationMs = processedBuffer.durationMs,
            sampleRate = processedBuffer.sampleRate,
            filePath = processedFile.absolutePath,
            originalFilePath = originalFile.absolutePath,
            waveformPeaks = WavCodec.serializePeaks(peaks),
            sizeBytes = processedFile.length(),
            paramsJson = params.toJsonString(),
            createdAt = stamp
        )
        val id = dao.insertClip(entity)
        entity.copy(id = id)
    }

    suspend fun renameClip(id: Long, newTitle: String) {
        val clean = newTitle.trim()
        if (clean.isNotEmpty()) {
            dao.renameClip(id, clean)
        }
    }

    suspend fun deleteClip(clip: VoiceClipEntity) = withContext(Dispatchers.IO) {
        dao.deleteClipById(clip.id)
        runCatching { File(clip.filePath).delete() }
        runCatching { File(clip.originalFilePath).delete() }
    }

    suspend fun loadAudio(filePath: String): AudioBuffer? = withContext(Dispatchers.IO) {
        WavCodec.readWav(File(filePath))
    }

    suspend fun exportToUri(buffer: AudioBuffer, targetUri: Uri): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.openOutputStream(targetUri)?.use { out ->
                WavCodec.writeWavToStream(out, buffer.samples, buffer.sampleRate)
            } != null
        }.getOrDefault(false)
    }

    suspend fun exportFileToUri(sourcePath: String, targetUri: Uri): Boolean = withContext(Dispatchers.IO) {
        val src = File(sourcePath)
        if (!src.exists()) return@withContext false
        runCatching {
            context.contentResolver.openOutputStream(targetUri)?.use { out ->
                src.inputStream().use { input -> input.copyTo(out) }
            } != null
        }.getOrDefault(false)
    }

    suspend fun createShareIntentForBuffer(
        buffer: AudioBuffer,
        fileName: String,
        chooserTitle: String
    ): Intent? = withContext(Dispatchers.IO) {
        runCatching {
            val safeName = sanitizeFileName(fileName)
            val file = File(shareCacheDir, "$safeName.wav")
            WavCodec.writeWav(file, buffer)
            buildShareIntent(file, chooserTitle)
        }.getOrNull()
    }

    fun createShareIntentForClip(clip: VoiceClipEntity, chooserTitle: String): Intent? {
        val file = File(clip.filePath)
        if (!file.exists()) return null
        return runCatching { buildShareIntent(file, chooserTitle) }.getOrNull()
    }

    private fun buildShareIntent(file: File, chooserTitle: String): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "audio/wav"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, chooserTitle).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun sanitizeFileName(name: String): String {
        val cleaned = name.replace(Regex("[^a-zA-Z0-9._-]"), "_").trim('_')
        return cleaned.ifBlank { "voxmod_clip" }.take(40)
    }
}
