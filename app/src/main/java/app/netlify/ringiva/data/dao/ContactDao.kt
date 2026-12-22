package app.netlify.ringiva.data.dao

import androidx.room.*
import app.netlify.ringiva.data.entity.ContactEntity
import app.netlify.ringiva.data.entity.DeletedDeviceContactEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ContactDao {
    @Query("SELECT * FROM contacts ORDER BY isFavorite DESC, name ASC")
    fun getAllContactsFlow(): Flow<List<ContactEntity>>

    /** One-shot list for background caller-ID load / reconcile.
     *  Unlike a StateFlow's initial empty value, this always waits
     *  for the real DB contents (audit R-07/M-25). */
    @Query("SELECT * FROM contacts ORDER BY isFavorite DESC, name ASC")
    suspend fun getAllContactsList(): List<ContactEntity>

    @Query("SELECT * FROM contacts WHERE isFavorite = 1 ORDER BY name ASC")
    fun getFavoritesFlow(): Flow<List<ContactEntity>>

    @Query("SELECT * FROM contacts WHERE id = :id LIMIT 1")
    suspend fun getContactById(id: Long): ContactEntity?

    @Query("SELECT * FROM contacts WHERE primaryNumber = :number OR secondaryNumber = :number LIMIT 1")
    suspend fun findByNumber(number: String): ContactEntity?

    @Query("SELECT * FROM contacts WHERE name LIKE '%' || :query || '%' OR primaryNumber LIKE '%' || :query || '%' ORDER BY name ASC")
    fun searchContactsFlow(query: String): Flow<List<ContactEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertContact(contact: ContactEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(contacts: List<ContactEntity>)

    @Query("SELECT primaryNumber FROM contacts")
    suspend fun getAllPhoneNumbers(): List<String>

    @Update
    suspend fun updateContact(contact: ContactEntity)

    @Delete
    suspend fun deleteContact(contact: ContactEntity)

    @Query("DELETE FROM contacts WHERE id = :id")
    suspend fun deleteContactById(id: Long)

    @Query("UPDATE contacts SET isFavorite = :isFavorite WHERE id = :id")
    suspend fun setFavorite(id: Long, isFavorite: Boolean)

    /** Atomic SQL toggle (audit M-24): rapid double-taps and stale
     *  UI snapshots can no longer write the same value twice. */
    @Query("UPDATE contacts SET isFavorite = NOT isFavorite WHERE id = :id")
    suspend fun toggleFavorite(id: Long)

    // One-time v1.1.9 migration: clear every favourite. The only
    // favourites that ever existed came from the phone's STARRED sync
    // (never from the user inside Ringiva), so after the migration
    // Favourites starts EMPTY, as the user asked.
    @Query("UPDATE contacts SET isFavorite = 0")
    suspend fun clearAllFavorites()

    @Query("UPDATE contacts SET isBlocked = :isBlocked WHERE id = :id")
    suspend fun setBlocked(id: Long, isBlocked: Boolean)

    // --- Deleted-device-contact tombstones (audit R-08) ---
    @Query("SELECT tombstoneKey FROM deleted_device_contacts")
    suspend fun getAllTombstoneKeys(): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTombstones(tombstones: List<DeletedDeviceContactEntity>)

    @Query("DELETE FROM deleted_device_contacts WHERE tombstoneKey IN (:keys)")
    suspend fun deleteTombstones(keys: List<String>)
}
