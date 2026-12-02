package app.netlify.ringiva.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import app.netlify.ringiva.data.dao.*
import app.netlify.ringiva.data.entity.*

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
abstract class RingivaDatabase : RoomDatabase() {
    abstract fun sipAccountDao(): SipAccountDao
    abstract fun callRecordDao(): CallRecordDao
    abstract fun contactDao(): ContactDao
    abstract fun callRecordingDao(): CallRecordingDao
    abstract fun blockedNumberDao(): BlockedNumberDao

    companion object {
        @Volatile
        private var INSTANCE: RingivaDatabase? = null

        fun getInstance(context: Context): RingivaDatabase {
            return INSTANCE ?: synchronized(this) {
                // Audit B5: no seed/demo data is inserted on first launch.
                // A fresh database starts empty, so first launch shows the
                // existing empty state in SipAccountsScreen
                // ("No SIP Accounts Configured") with its Add Account
                // entry point. Nothing fake is ever inserted, in any build.
                //
                // Audit m4: there is no RoomDatabase.Callback here any
                // more. The previous onCreate callback called
                // getInstance(context) while this outer getInstance was
                // still mid-build, briefly creating a second RoomDatabase
                // instance that the outer call then overwrote. With no
                // onCreate work left to do, the callback is deleted and
                // getInstance builds exactly one instance.
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    RingivaDatabase::class.java,
                    "ringiva_database.db"
                )
                    .fallbackToDestructiveMigration()
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
