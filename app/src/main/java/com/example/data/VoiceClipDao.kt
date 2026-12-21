package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface VoiceClipDao {
    @Query("SELECT * FROM voice_clips ORDER BY createdAt DESC")
    fun getAllClips(): Flow<List<VoiceClipEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertClip(clip: VoiceClipEntity): Long

    @Query("UPDATE voice_clips SET title = :title WHERE id = :id")
    suspend fun renameClip(id: Long, title: String)

    @Query("DELETE FROM voice_clips WHERE id = :id")
    suspend fun deleteClipById(id: Long)
}
