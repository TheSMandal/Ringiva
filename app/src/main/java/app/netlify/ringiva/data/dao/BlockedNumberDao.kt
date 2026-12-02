package app.netlify.ringiva.data.dao

import androidx.room.*
import app.netlify.ringiva.data.entity.BlockedNumberEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface BlockedNumberDao {
    @Query("SELECT * FROM blocked_numbers ORDER BY createdAt DESC")
    fun getAllBlockedFlow(): Flow<List<BlockedNumberEntity>>

    @Query("SELECT * FROM blocked_numbers")
    suspend fun getAllBlockedList(): List<BlockedNumberEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBlocked(blocked: BlockedNumberEntity): Long

    @Delete
    suspend fun deleteBlocked(blocked: BlockedNumberEntity)

    @Query("SELECT COUNT(*) FROM blocked_numbers WHERE pattern = :pattern")
    suspend fun isBlocked(pattern: String): Int
}
