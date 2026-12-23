package app.netlify.ringiva

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.netlify.ringiva.data.RingivaDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Room migration tests (v1.1.27) running in CI unit tests under
 * Robolectric (real SQLite), not instrumented-only.
 *
 * Why not MigrationTestHelper: it needs the androidx.room
 * room-testing artifact (not a dependency) plus the exported
 * schemas packaged as test assets, and there is no committed
 * 1.json at all (v1 shipped with exportSchema = false). Instead
 * each test builds a database file with the exact DDL of the old
 * version, seeds real rows, sets PRAGMA user_version, then opens
 * it through Room with the production migrations — Room runs the
 * migration and validates the resulting schema against the v3
 * entities, which is the same check a phone upgrade performs.
 *
 * DDL provenance: the v2 statements below are copied verbatim
 * from the committed app/schemas/.../2.json (createSql + index
 * createSql). The v1 tables are the same statements minus
 * deleted_device_contacts and minus every index — verified
 * against the v1.1.24 entities: MIGRATION_1_2 added only indexes,
 * the tombstone table and honest-value updates, no columns.
 * The v1 identity hash is unknowable (never exported), so the v1
 * file omits room_master_table; Room treats a missing master
 * table as a pre-Room database and stamps the current hash after
 * migrating. That is the one respect in which the v1 file is not
 * byte-identical to a real v1.1.24 database.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RoomMigrationTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(DB_NAME)
    }

    @After
    fun tearDown() {
        context.deleteDatabase(DB_NAME)
    }

    @Test
    fun migrate2To3KeepsAccountAndAddsTurnSrtpDefaults() {
        createDatabase(version = 2) { db ->
            db.execSQL(INSERT_ACCOUNT)
            // room_master_table exactly as Room v2 wrote it
            // (identity hash from the committed 2.json).
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS room_master_table " +
                    "(id INTEGER PRIMARY KEY,identity_hash TEXT)"
            )
            db.execSQL(
                "INSERT OR REPLACE INTO room_master_table " +
                    "(id,identity_hash) VALUES(42, " +
                    "'db1f6a0956bd746df49d9f80dbea9fad')"
            )
        }

        val room = openRoom()
        try {
            val accounts = runBlocking {
                room.sipAccountDao().getAllAccountsList()
            }
            assertEquals(1, accounts.size)
            val account = accounts[0]
            assertEquals("Alliance", account.accountName)
            assertEquals("encrypted-password", account.passwordEncrypted)
            assertTrue(account.isDefault)
            assertTrue(account.isEnabled)
            // v3 columns arrive with previous-behaviour defaults.
            assertEquals("", account.turnUsername)
            assertEquals("", account.turnPasswordEncrypted)
            assertEquals("Off", account.srtpMode)
            assertEquals(3, userVersion(room))
        } finally {
            room.close()
        }
    }

    @Test
    fun migrate1To2To3ChainKeepsDataAndAppliesBothMigrations() {
        createDatabase(version = 1) { db ->
            db.execSQL(INSERT_ACCOUNT)
            // Duplicate device contacts sharing a lookup key: the
            // favourite must survive the unique-index dedupe.
            db.execSQL(
                "INSERT INTO contacts (name, primaryNumber, isFavorite, " +
                    "isBlocked, avatarColorHex, isDeviceContact, " +
                    "deviceLookupKey) VALUES " +
                    "('Rumi Old', '9775675823', 0, 0, '#5CB82A', 1, 'key-1')"
            )
            db.execSQL(
                "INSERT INTO contacts (name, primaryNumber, isFavorite, " +
                    "isBlocked, avatarColorHex, isDeviceContact, " +
                    "deviceLookupKey) VALUES " +
                    "('Rumi', '9775675823', 1, 0, '#5CB82A', 1, 'key-1')"
            )
            // Exact duplicate blocked rules: oldest survives.
            db.execSQL(
                "INSERT INTO blocked_numbers (pattern, blockType, label, " +
                    "createdAt) VALUES ('9000000000', 'Number', 'Spam', 1)"
            )
            db.execSQL(
                "INSERT INTO blocked_numbers (pattern, blockType, label, " +
                    "createdAt) VALUES ('9000000000', 'Number', 'Spam 2', 2)"
            )
            // Unanswered row carrying the full set of old invented
            // defaults: honest-value repair must rewrite it.
            db.execSQL(
                "INSERT INTO call_history (callerName, callerNumber, " +
                    "sipUri, accountName, callType, timestamp, " +
                    "durationSeconds, sipResponse, transport, codec, " +
                    "networkType) VALUES ('', '9775663225', '', " +
                    "'Alliance', 'Missed', 1000, 0, '200 OK', 'UDP', " +
                    "'G.711 \u03bc-law (PCMU)', 'Wi-Fi')"
            )
            // Answered row with the same values: may be real,
            // must stay untouched.
            db.execSQL(
                "INSERT INTO call_history (callerName, callerNumber, " +
                    "sipUri, accountName, callType, timestamp, " +
                    "durationSeconds, sipResponse, transport, codec, " +
                    "networkType) VALUES ('Samim', '9775663225', '', " +
                    "'Alliance', 'Incoming', 2000, 60, '200 OK', 'UDP', " +
                    "'G.711 \u03bc-law (PCMU)', 'Wi-Fi')"
            )
        }

        val room = openRoom()
        try {
            val accounts = runBlocking {
                room.sipAccountDao().getAllAccountsList()
            }
            assertEquals(1, accounts.size)
            assertEquals("Off", accounts[0].srtpMode)

            val contacts = runBlocking {
                room.contactDao().getAllContactsList()
            }
            assertEquals(1, contacts.size)
            assertEquals("Rumi", contacts[0].name)
            assertTrue(contacts[0].isFavorite)

            val blocked = runBlocking {
                room.blockedNumberDao().getAllBlockedList()
            }
            assertEquals(1, blocked.size)
            assertEquals("Spam", blocked[0].label)

            val history = runBlocking {
                room.callRecordDao().getAllCalls()
            }
            assertEquals(2, history.size)
            val missed = history.first { it.callType == "Missed" }
            assertEquals("Unknown", missed.transport)
            assertEquals("Unknown", missed.codec)
            assertEquals("Unknown", missed.networkType)
            assertEquals("Unknown", missed.sipResponse)
            val answered = history.first { it.callType == "Incoming" }
            assertEquals("UDP", answered.transport)
            assertEquals("200 OK", answered.sipResponse)

            assertEquals(3, userVersion(room))
        } finally {
            room.close()
        }
    }

    private fun userVersion(room: RingivaDatabase): Int {
        room.openHelper.readableDatabase.query("PRAGMA user_version")
            .use { cursor ->
                assertTrue(cursor.moveToFirst())
                return cursor.getInt(0)
            }
    }

    private fun openRoom(): RingivaDatabase =
        Room.databaseBuilder(context, RingivaDatabase::class.java, DB_NAME)
            .addMigrations(
                RingivaDatabase.MIGRATION_1_2,
                RingivaDatabase.MIGRATION_2_3
            )
            .allowMainThreadQueries()
            .build()

    /**
     * Creates the database file with the old version's exact DDL,
     * seeds it via [seed], and stamps PRAGMA user_version — the
     * state a phone upgrading from that version presents to Room.
     */
    private fun createDatabase(version: Int, seed: (SQLiteDatabase) -> Unit) {
        val path = context.getDatabasePath(DB_NAME)
        path.parentFile?.mkdirs()
        val db = SQLiteDatabase.openOrCreateDatabase(path, null)
        try {
            val statements = when (version) {
                1 -> V1_TABLES
                2 -> V2_TABLES + V2_INDEXES
                else -> error("unsupported version $version")
            }
            statements.forEach { db.execSQL(it) }
            seed(db)
            db.version = version
        } finally {
            db.close()
        }
    }

    private companion object {
        const val DB_NAME = "migration-test.db"

        // One account with every NOT NULL column of the v1/v2
        // sip_accounts table (no turnUsername/turnPasswordEncrypted/
        // srtpMode — those are what 2 -> 3 adds).
        const val INSERT_ACCOUNT =
            "INSERT INTO sip_accounts (accountName, sipUsername, " +
                "authUsername, passwordEncrypted, sipDomain, registrar, " +
                "sipServer, sipProxy, outboundProxy, sipPort, displayName, " +
                "callerId, transport, isDefault, isEnabled, regInterval, " +
                "regExpiry, regRetry, sipOutbound, rport, keepAlive, " +
                "stunServer, iceEnabled, turnServer, natTraversal, dnsSrv, " +
                "ipVersion, userAgent, localSipPort, rtpPortStart, " +
                "rtpPortEnd, status, lastError, lastResponseCode, " +
                "lastRegisteredAt) VALUES ('Alliance', 'user1', 'user1', " +
                "'encrypted-password', 'sip.example.com', " +
                "'sip.example.com', '', '', '', 5060, '', '', 'UDP', 1, 1, " +
                "3600, 3600, 30, 0, 1, 1, 'stun.l.google.com:19302', 0, " +
                "'', 'STUN', 1, 'IPv4', 'Ringiva', 5060, 4000, 4050, " +
                "'Registered', NULL, 200, 1000)"

        val V1_TABLES = listOf(
            "CREATE TABLE IF NOT EXISTS `sip_accounts` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `accountName` TEXT NOT NULL, `sipUsername` TEXT NOT NULL, `authUsername` TEXT NOT NULL, `passwordEncrypted` TEXT NOT NULL, `sipDomain` TEXT NOT NULL, `registrar` TEXT NOT NULL, `sipServer` TEXT NOT NULL, `sipProxy` TEXT NOT NULL, `outboundProxy` TEXT NOT NULL, `sipPort` INTEGER NOT NULL, `displayName` TEXT NOT NULL, `callerId` TEXT NOT NULL, `transport` TEXT NOT NULL, `isDefault` INTEGER NOT NULL, `isEnabled` INTEGER NOT NULL, `regInterval` INTEGER NOT NULL, `regExpiry` INTEGER NOT NULL, `regRetry` INTEGER NOT NULL, `sipOutbound` INTEGER NOT NULL, `rport` INTEGER NOT NULL, `keepAlive` INTEGER NOT NULL, `stunServer` TEXT NOT NULL, `iceEnabled` INTEGER NOT NULL, `turnServer` TEXT NOT NULL, `natTraversal` TEXT NOT NULL, `dnsSrv` INTEGER NOT NULL, `ipVersion` TEXT NOT NULL, `userAgent` TEXT NOT NULL, `localSipPort` INTEGER NOT NULL, `rtpPortStart` INTEGER NOT NULL, `rtpPortEnd` INTEGER NOT NULL, `status` TEXT NOT NULL, `lastError` TEXT, `lastResponseCode` INTEGER NOT NULL, `lastRegisteredAt` INTEGER NOT NULL)",
            "CREATE TABLE IF NOT EXISTS `call_history` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `callerName` TEXT NOT NULL, `callerNumber` TEXT NOT NULL, `sipUri` TEXT NOT NULL, `accountName` TEXT NOT NULL, `callType` TEXT NOT NULL, `timestamp` INTEGER NOT NULL, `durationSeconds` INTEGER NOT NULL, `sipResponse` TEXT NOT NULL, `transport` TEXT NOT NULL, `codec` TEXT NOT NULL, `networkType` TEXT NOT NULL)",
            "CREATE TABLE IF NOT EXISTS `contacts` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `primaryNumber` TEXT NOT NULL, `secondaryNumber` TEXT, `sipUri` TEXT, `isFavorite` INTEGER NOT NULL, `isBlocked` INTEGER NOT NULL, `customRingtoneUri` TEXT, `customVibrationPattern` TEXT, `preferredAccountId` INTEGER, `avatarColorHex` TEXT NOT NULL, `isDeviceContact` INTEGER NOT NULL DEFAULT 0, `deviceContactId` INTEGER DEFAULT NULL, `deviceLookupKey` TEXT DEFAULT NULL, `accountType` TEXT DEFAULT NULL, `accountName` TEXT DEFAULT NULL)",
            "CREATE TABLE IF NOT EXISTS `call_recordings` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `callerName` TEXT NOT NULL, `callerNumber` TEXT NOT NULL, `filePath` TEXT NOT NULL, `durationMs` INTEGER NOT NULL, `timestamp` INTEGER NOT NULL, `direction` TEXT NOT NULL, `sipAccount` TEXT NOT NULL, `fileSize` INTEGER NOT NULL)",
            "CREATE TABLE IF NOT EXISTS `blocked_numbers` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `pattern` TEXT NOT NULL, `blockType` TEXT NOT NULL, `label` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)",
        )
        val V2_TABLES = listOf(
            "CREATE TABLE IF NOT EXISTS `sip_accounts` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `accountName` TEXT NOT NULL, `sipUsername` TEXT NOT NULL, `authUsername` TEXT NOT NULL, `passwordEncrypted` TEXT NOT NULL, `sipDomain` TEXT NOT NULL, `registrar` TEXT NOT NULL, `sipServer` TEXT NOT NULL, `sipProxy` TEXT NOT NULL, `outboundProxy` TEXT NOT NULL, `sipPort` INTEGER NOT NULL, `displayName` TEXT NOT NULL, `callerId` TEXT NOT NULL, `transport` TEXT NOT NULL, `isDefault` INTEGER NOT NULL, `isEnabled` INTEGER NOT NULL, `regInterval` INTEGER NOT NULL, `regExpiry` INTEGER NOT NULL, `regRetry` INTEGER NOT NULL, `sipOutbound` INTEGER NOT NULL, `rport` INTEGER NOT NULL, `keepAlive` INTEGER NOT NULL, `stunServer` TEXT NOT NULL, `iceEnabled` INTEGER NOT NULL, `turnServer` TEXT NOT NULL, `natTraversal` TEXT NOT NULL, `dnsSrv` INTEGER NOT NULL, `ipVersion` TEXT NOT NULL, `userAgent` TEXT NOT NULL, `localSipPort` INTEGER NOT NULL, `rtpPortStart` INTEGER NOT NULL, `rtpPortEnd` INTEGER NOT NULL, `status` TEXT NOT NULL, `lastError` TEXT, `lastResponseCode` INTEGER NOT NULL, `lastRegisteredAt` INTEGER NOT NULL)",
            "CREATE TABLE IF NOT EXISTS `call_history` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `callerName` TEXT NOT NULL, `callerNumber` TEXT NOT NULL, `sipUri` TEXT NOT NULL, `accountName` TEXT NOT NULL, `callType` TEXT NOT NULL, `timestamp` INTEGER NOT NULL, `durationSeconds` INTEGER NOT NULL, `sipResponse` TEXT NOT NULL, `transport` TEXT NOT NULL, `codec` TEXT NOT NULL, `networkType` TEXT NOT NULL)",
            "CREATE TABLE IF NOT EXISTS `contacts` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `primaryNumber` TEXT NOT NULL, `secondaryNumber` TEXT, `sipUri` TEXT, `isFavorite` INTEGER NOT NULL, `isBlocked` INTEGER NOT NULL, `customRingtoneUri` TEXT, `customVibrationPattern` TEXT, `preferredAccountId` INTEGER, `avatarColorHex` TEXT NOT NULL, `isDeviceContact` INTEGER NOT NULL DEFAULT 0, `deviceContactId` INTEGER DEFAULT NULL, `deviceLookupKey` TEXT DEFAULT NULL, `accountType` TEXT DEFAULT NULL, `accountName` TEXT DEFAULT NULL)",
            "CREATE TABLE IF NOT EXISTS `call_recordings` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `callerName` TEXT NOT NULL, `callerNumber` TEXT NOT NULL, `filePath` TEXT NOT NULL, `durationMs` INTEGER NOT NULL, `timestamp` INTEGER NOT NULL, `direction` TEXT NOT NULL, `sipAccount` TEXT NOT NULL, `fileSize` INTEGER NOT NULL)",
            "CREATE TABLE IF NOT EXISTS `blocked_numbers` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `pattern` TEXT NOT NULL, `blockType` TEXT NOT NULL, `label` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)",
            "CREATE TABLE IF NOT EXISTS `deleted_device_contacts` (`tombstoneKey` TEXT NOT NULL, `deletedAt` INTEGER NOT NULL, PRIMARY KEY(`tombstoneKey`))",
        )
        val V2_INDEXES = listOf(
            "CREATE INDEX IF NOT EXISTS `index_call_history_timestamp` ON `call_history` (`timestamp`)",
            "CREATE INDEX IF NOT EXISTS `index_call_history_callerNumber` ON `call_history` (`callerNumber`)",
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_contacts_deviceLookupKey` ON `contacts` (`deviceLookupKey`)",
            "CREATE INDEX IF NOT EXISTS `index_contacts_primaryNumber` ON `contacts` (`primaryNumber`)",
            "CREATE INDEX IF NOT EXISTS `index_call_recordings_timestamp` ON `call_recordings` (`timestamp`)",
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_blocked_numbers_pattern_blockType` ON `blocked_numbers` (`pattern`, `blockType`)",
        )
    }
}
