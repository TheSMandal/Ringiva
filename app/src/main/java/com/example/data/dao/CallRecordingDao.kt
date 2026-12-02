package com.example.data.dao

import androidx.room.*
import com.example.data.entity.CallRecordingEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface CallRecordingDao {
    @Query("SELECT * FROM call_recordings ORDER BY timestamp DESC")
    fun getAllRecordingsFlow(): Flow<List<CallRecordingEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRecording(recording: CallRecordingEntity): Long

    @Delete
    suspend fun deleteRecording(recording: CallRecordingEntity)

    @Query("UPDATE call_recordings SET callerName = :name WHERE id = :id")
    suspend fun renameRecording(id: Long, name: String)
}
