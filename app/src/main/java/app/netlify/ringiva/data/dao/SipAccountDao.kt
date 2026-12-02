package app.netlify.ringiva.data.dao

import androidx.room.*
import app.netlify.ringiva.data.entity.SipAccountEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SipAccountDao {
    @Query("SELECT * FROM sip_accounts ORDER BY isDefault DESC, id ASC")
    fun getAllAccountsFlow(): Flow<List<SipAccountEntity>>

    @Query("SELECT * FROM sip_accounts WHERE isEnabled = 1")
    suspend fun getEnabledAccounts(): List<SipAccountEntity>

    @Query("SELECT * FROM sip_accounts WHERE id = :id LIMIT 1")
    suspend fun getAccountById(id: Long): SipAccountEntity?

    @Query("SELECT * FROM sip_accounts WHERE isDefault = 1 LIMIT 1")
    suspend fun getDefaultAccount(): SipAccountEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAccount(account: SipAccountEntity): Long

    @Update
    suspend fun updateAccount(account: SipAccountEntity)

    @Delete
    suspend fun deleteAccount(account: SipAccountEntity)

    @Query("UPDATE sip_accounts SET isDefault = 0")
    suspend fun clearDefaultFlags()

    @Query("UPDATE sip_accounts SET status = :status, lastError = :error, lastResponseCode = :code, lastRegisteredAt = :timestamp WHERE id = :id")
    suspend fun updateRegistrationStatus(id: Long, status: String, error: String?, code: Int, timestamp: Long)
}
