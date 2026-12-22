package app.netlify.ringiva.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import app.netlify.ringiva.data.dao.*
import app.netlify.ringiva.data.entity.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Room database, version 3 (v1.1.26; v2 in v1.1.25, audit R-09).
 *
 * The old configuration — version 1, exportSchema = false,
 * fallbackToDestructiveMigration(), no migrations — meant the next
 * entity change would either crash every launch or silently wipe
 * accounts/contacts/history/favourites/blocked/recordings. Now:
 *  - exportSchema = true (the build must set the Room schema
 *    location to app/schemas — see the v1.1.25 cross-edit note;
 *    without it Room only warns, it does not fail the build);
 *  - a real Migration(1, 2) carries every v1.1.24 row across;
 *  - destructive fallback is GONE for upgrades. It remains only for
 *    downgrades (installing an older build over a v2 database),
 *    where no migration path can exist — that is the explicit
 *    downgrade policy, stated here instead of hidden.
 */
@Database(
    entities = [
        SipAccountEntity::class,
        CallRecordEntity::class,
        ContactEntity::class,
        CallRecordingEntity::class,
        BlockedNumberEntity::class,
        DeletedDeviceContactEntity::class
    ],
    version = 3,
    exportSchema = true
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

        /**
         * v1 -> v2 (v1.1.25): indexes + tombstone table + honest
         * history values. No table is dropped or recreated, so all
         * v1.1.24 accounts (with encrypted passwords), contacts,
         * favourites, history, blocked rules and recordings survive
         * the upgrade in place. Index names follow Room's generated
         * convention (index_<table>_<columns>) and match the entity
         * @Index declarations exactly, which Room validates.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // De-duplicate contacts sharing a device lookup key
                // BEFORE the unique index exists, or index creation
                // would fail and crash the upgrade. Keeper: the
                // favourite row if any, else the oldest row.
                db.execSQL(
                    """
                    DELETE FROM contacts
                    WHERE deviceLookupKey IS NOT NULL
                      AND EXISTS (
                        SELECT 1 FROM contacts AS other
                        WHERE other.deviceLookupKey = contacts.deviceLookupKey
                          AND (other.isFavorite > contacts.isFavorite
                               OR (other.isFavorite = contacts.isFavorite
                                   AND other.id < contacts.id))
                      )
                    """.trimIndent()
                )
                // Exact duplicate blocked rules (same pattern+type):
                // keep the oldest, so the unique index can be built.
                db.execSQL(
                    """
                    DELETE FROM blocked_numbers
                    WHERE EXISTS (
                        SELECT 1 FROM blocked_numbers AS other
                        WHERE other.pattern = blocked_numbers.pattern
                          AND other.blockType = blocked_numbers.blockType
                          AND other.id < blocked_numbers.id
                      )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_contacts_deviceLookupKey " +
                        "ON contacts (deviceLookupKey)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_contacts_primaryNumber " +
                        "ON contacts (primaryNumber)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_call_history_timestamp " +
                        "ON call_history (timestamp)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_call_history_callerNumber " +
                        "ON call_history (callerNumber)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_call_recordings_timestamp " +
                        "ON call_recordings (timestamp)"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_blocked_numbers_pattern_blockType " +
                        "ON blocked_numbers (pattern, blockType)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS deleted_device_contacts " +
                        "(tombstoneKey TEXT NOT NULL PRIMARY KEY, deletedAt INTEGER NOT NULL)"
                )
                // Honest history values (audit M-25): rows carrying
                // the full set of old invented defaults on a call
                // that was never answered cannot have measured a
                // codec/transport/network — those were entity
                // defaults, not facts. Answered rows are untouched:
                // their values may be real. sipResponse on Rejected
                // rows is kept (486/603 were written explicitly).
                db.execSQL(
                    """
                    UPDATE call_history
                    SET transport = 'Unknown', codec = 'Unknown', networkType = 'Unknown'
                    WHERE callType IN ('Rejected', 'Missed', 'Failed', 'Cancelled')
                      AND transport = 'UDP'
                      AND codec = 'G.711 μ-law (PCMU)'
                      AND networkType = 'Wi-Fi'
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    UPDATE call_history
                    SET sipResponse = 'Unknown'
                    WHERE callType IN ('Missed', 'Failed', 'Cancelled')
                      AND sipResponse = '200 OK'
                      AND durationSeconds = 0
                    """.trimIndent()
                )
            }
        }

        /**
         * v2 -> v3 (v1.1.26, audit M-18): TURN credentials + SRTP
         * mode columns on sip_accounts. Additive only with defaults
         * matching previous behaviour (no TURN auth, SRTP off), so
         * every existing account registers exactly as before.
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE sip_accounts ADD COLUMN turnUsername " +
                        "TEXT NOT NULL DEFAULT ''"
                )
                db.execSQL(
                    "ALTER TABLE sip_accounts ADD COLUMN turnPasswordEncrypted " +
                        "TEXT NOT NULL DEFAULT ''"
                )
                db.execSQL(
                    "ALTER TABLE sip_accounts ADD COLUMN srtpMode " +
                        "TEXT NOT NULL DEFAULT 'Off'"
                )
            }
        }

        fun getInstance(context: Context): RingivaDatabase {
            return INSTANCE ?: synchronized(this) {
                // Audit B5: no seed/demo data is inserted on first launch.
                // A fresh database starts empty, so first launch shows the
                // existing empty state in SipAccountsScreen
                // ("No SIP Accounts Configured") with its Add Account
                // entry point. Nothing fake is ever inserted, in any build.
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    RingivaDatabase::class.java,
                    "ringiva_database.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    // Downgrade-only destructive fallback: an older
                    // build cannot read a newer schema and no
                    // downgrade migration exists. Upgrades NEVER
                    // destroy data (audit R-09).
                    .fallbackToDestructiveMigrationOnDowngrade()
                    .build()
                INSTANCE = instance
                // Audit R-07: warm the caller-ID cache from the DB on
                // IO as soon as the database exists, so a process
                // revived in the background (boot/watchdog/alarm,
                // app never opened) still resolves saved callers
                // and honours the DND favourite exception. This also
                // runs any pending migration off the main thread.
                val appContext = context.applicationContext
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    try {
                        CallerIdResolver.getInstance(appContext)
                            .refreshFromDatabase(appContext)
                    } catch (_: Throwable) {
                        // Best effort: resolveWithFallback retries on
                        // the first incoming call.
                    }
                }
                instance
            }
        }
    }
}
