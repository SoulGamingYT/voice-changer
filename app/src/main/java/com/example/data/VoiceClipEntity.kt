package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "voice_clips")
data class VoiceClipEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val presetId: String,
    val presetName: String,
    val accentHex: Long,
    val durationMs: Long,
    val sampleRate: Int,
    val filePath: String,
    val originalFilePath: String,
    val waveformPeaks: String,
    val sizeBytes: Long,
    val paramsJson: String,
    val createdAt: Long = System.currentTimeMillis()
)
