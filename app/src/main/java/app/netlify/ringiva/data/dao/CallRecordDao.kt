package app.netlify.ringiva.data.dao

import androidx.room.*
import app.netlify.ringiva.data.entity.CallRecordEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface CallRecordDao {
    @Query("SELECT * FROM call_history ORDER BY timestamp DESC")
    fun getAllCallsFlow(): Flow<List<CallRecordEntity>>

    @Query("SELECT * FROM call_history WHERE callType = :type ORDER BY timestamp DESC")
    fun getCallsByTypeFlow(type: String): Flow<List<CallRecordEntity>>

    @Query("SELECT * FROM call_history WHERE id = :id LIMIT 1")
    suspend fun getCallById(id: Long): CallRecordEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCall(call: CallRecordEntity): Long

    @Delete
    suspend fun deleteCall(call: CallRecordEntity)

    @Query("DELETE FROM call_history")
    suspend fun clearHistory()
}
