package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.dao.*
import com.example.data.entity.*
import com.example.data.security.KeystoreHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Database(
    entities = [
        SipAccountEntity::class,
        CallRecordEntity::class,
        ContactEntity::class,
        CallRecordingEntity::class,
        BlockedNumberEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class VoiphoneDatabase : RoomDatabase() {
    abstract fun sipAccountDao(): SipAccountDao
    abstract fun callRecordDao(): CallRecordDao
    abstract fun contactDao(): ContactDao
    abstract fun callRecordingDao(): CallRecordingDao
    abstract fun blockedNumberDao(): BlockedNumberDao

    companion object {
        @Volatile
        private var INSTANCE: VoiphoneDatabase? = null

        fun getInstance(context: Context): VoiphoneDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    VoiphoneDatabase::class.java,
                    "voiphone_database.db"
                )
                    .fallbackToDestructiveMigration()
                    .addCallback(object : Callback() {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            super.onCreate(db)
                            CoroutineScope(Dispatchers.IO).launch {
                                populateInitialData(getInstance(context))
                            }
                        }
                    })
                    .build()
                INSTANCE = instance
                instance
            }
        }

        private suspend fun populateInitialData(db: VoiphoneDatabase) {
            // Seed a starter SIP account profile
            val initialAccount = SipAccountEntity(
                accountName = "Voiphone Primary SIP",
                sipUsername = "1001",
                authUsername = "1001",
                passwordEncrypted = KeystoreHelper.encrypt("voip1234"),
                sipDomain = "sip.voiphone.org",
                registrar = "sip.voiphone.org",
                sipServer = "sip.voiphone.org",
                sipPort = 5060,
                displayName = "Samim Voiphone",
                callerId = "+1 (555) 019-2831",
                transport = "UDP",
                isDefault = true,
                isEnabled = true,
                status = "Disabled"
            )
            db.sipAccountDao().insertAccount(initialAccount)

            // Seed sample contacts
            val contacts = listOf(
                ContactEntity(
                    name = "Samim Mandal",
                    primaryNumber = "+1 (555) 019-2831",
                    sipUri = "sip:samim@voiphone.org",
                    isFavorite = true,
                    avatarColorHex = "#5CB82A"
                ),
                ContactEntity(
                    name = "Voiphone Support",
                    primaryNumber = "100",
                    sipUri = "sip:support@voiphone.org",
                    isFavorite = true,
                    avatarColorHex = "#3B82F6"
                ),
                ContactEntity(
                    name = "VoIP Echo Test",
                    primaryNumber = "*43",
                    sipUri = "sip:echo@sip2sip.info",
                    isFavorite = true,
                    avatarColorHex = "#8B5CF6"
                ),
                ContactEntity(
                    name = "Conference Bridge",
                    primaryNumber = "8000",
                    sipUri = "sip:conf@voiphone.org",
                    isFavorite = false,
                    avatarColorHex = "#EC4899"
                )
            )
            contacts.forEach { db.contactDao().insertContact(it) }

            // Seed sample call history records
            val now = System.currentTimeMillis()
            val history = listOf(
                CallRecordEntity(
                    callerName = "Samim Mandal",
                    callerNumber = "+1 (555) 019-2831",
                    sipUri = "sip:samim@voiphone.org",
                    accountName = "Voiphone Primary SIP",
                    callType = "Incoming",
                    timestamp = now - 15 * 60 * 1000,
                    durationSeconds = 142,
                    sipResponse = "200 OK",
                    transport = "UDP",
                    codec = "Opus (48 kHz)",
                    networkType = "Wi-Fi"
                ),
                CallRecordEntity(
                    callerName = "VoIP Echo Test",
                    callerNumber = "*43",
                    sipUri = "sip:echo@sip2sip.info",
                    accountName = "Voiphone Primary SIP",
                    callType = "Outgoing",
                    timestamp = now - 2 * 3600 * 1000,
                    durationSeconds = 48,
                    sipResponse = "200 OK",
                    transport = "UDP",
                    codec = "G.711 μ-law",
                    networkType = "Wi-Fi"
                ),
                CallRecordEntity(
                    callerName = "Unknown Caller",
                    callerNumber = "+1 (555) 014-9982",
                    sipUri = "sip:unknown@external.net",
                    accountName = "Voiphone Primary SIP",
                    callType = "Missed",
                    timestamp = now - 6 * 3600 * 1000,
                    durationSeconds = 0,
                    sipResponse = "486 Busy Here",
                    transport = "UDP",
                    codec = "G.711 μ-law",
                    networkType = "Mobile (5G)"
                )
            )
            history.forEach { db.callRecordDao().insertCall(it) }
        }
    }
}
