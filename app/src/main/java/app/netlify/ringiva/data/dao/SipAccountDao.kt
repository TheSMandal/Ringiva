package app.netlify.ringiva.data.dao

import androidx.room.*
import app.netlify.ringiva.data.entity.SipAccountEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SipAccountDao {
    @Query("SELECT * FROM sip_accounts ORDER BY isDefault DESC, id ASC")
    fun getAllAccountsFlow(): Flow<List<SipAccountEntity>>

    @Query("SELECT * FROM sip_accounts ORDER BY isDefault DESC, id ASC")
    suspend fun getAllAccountsList(): List<SipAccountEntity>

    @Query("SELECT * FROM sip_accounts WHERE isEnabled = 1")
    suspend fun getEnabledAccounts(): List<SipAccountEntity>

    @Query("SELECT * FROM sip_accounts WHERE id = :id LIMIT 1")
    suspend fun getAccountById(id: Long): SipAccountEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAccount(account: SipAccountEntity): Long

    @Update
    suspend fun updateAccount(account: SipAccountEntity)

    @Delete
    suspend fun deleteAccount(account: SipAccountEntity)

    @Query("UPDATE sip_accounts SET isDefault = 0")
    suspend fun clearDefaultFlags()

    /** Set Default also enables Stay-registered (audit M-40,
     *  recorded choice): a default account that is not registered
     *  can never be dialled from, which made "default" a lie. */
    @Query("UPDATE sip_accounts SET isDefault = 1, isEnabled = 1 WHERE id = :id")
    suspend fun setDefaultAndEnable(id: Long)

    /** Per-account ON/OFF switch (v1.1.27): the enabled flag and
     *  the badge status move together in one statement, so a
     *  switched-off account can never keep showing a stale
     *  "Registered" (the old edit-screen save-OFF defect). */
    @Query("UPDATE sip_accounts SET isEnabled = :enabled, status = :status WHERE id = :id")
    suspend fun setEnabledAndStatus(id: Long, enabled: Boolean, status: String)

    @Query("UPDATE sip_accounts SET status = :status, lastError = :error, lastResponseCode = :code, lastRegisteredAt = :timestamp WHERE id = :id")
    suspend fun updateRegistrationStatus(id: Long, status: String, error: String?, code: Int, timestamp: Long)
}
