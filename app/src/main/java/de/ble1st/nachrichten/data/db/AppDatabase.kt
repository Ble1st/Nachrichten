package de.ble1st.nachrichten.data.db

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import de.ble1st.nachrichten.data.address.AddressKeys
import de.ble1st.nachrichten.data.crypto.DatabaseKeyStore
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(
    entities = [
        ThreadEntity::class,
        MessageEntity::class,
        AttachmentEntity::class,
        ContactCacheEntity::class,
        SmsPartReportEntity::class,
    ],
    version = 3,
    exportSchema = false,
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun threadDao(): ThreadDao
    abstract fun messageDao(): MessageDao
    abstract fun attachmentDao(): AttachmentDao
    abstract fun contactCacheDao(): ContactCacheDao
    abstract fun smsPartReportDao(): SmsPartReportDao

    companion object {
        /** Fügt den Unique-Index auf threads.participants nach, der Race-Condition-Duplikate
         * verhindert (siehe MessageRepository.threadFor). Bereits vorhandene Duplikate werden
         * zusammengeführt (Nachrichten auf den jeweils ältesten Thread umgehängt), statt sie per
         * CASCADE zu verlieren, damit der Index anschließend widerspruchsfrei angelegt werden kann. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    UPDATE messages SET threadId = (
                        SELECT MIN(t2.id) FROM threads t2
                        WHERE t2.participants = (
                            SELECT t1.participants FROM threads t1 WHERE t1.id = messages.threadId
                        )
                    )
                    """.trimIndent(),
                )
                db.execSQL("DELETE FROM threads WHERE id NOT IN (SELECT MIN(id) FROM threads GROUP BY participants)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_threads_participants ON threads(participants)")
            }
        }

        fun migration2To3(key: (String) -> String) = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE messages ADD COLUMN subscriptionId INTEGER NOT NULL DEFAULT -1")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `sms_part_reports` (`messageId` INTEGER NOT NULL, `type` TEXT NOT NULL, " +
                        "`partIndex` INTEGER NOT NULL, `success` INTEGER NOT NULL, PRIMARY KEY(`messageId`, `type`, `partIndex`), " +
                        "FOREIGN KEY(`messageId`) REFERENCES `messages`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                rekeyThreads(db, key)
                // Der Cache war mit der alten Normalisierung verschlüsselt: alle Buchstaben-Absender teilten sich einen Namen.
                db.execSQL("DELETE FROM contact_cache")
            }
        }

        private fun rekeyThreads(db: SupportSQLiteDatabase, key: (String) -> String) {
            val threads = ArrayList<RekeyThread>()
            db.query("SELECT id, participants, displayName, unreadCount FROM threads").use { c ->
                while (c.moveToNext()) threads.add(RekeyThread(c.getLong(0), c.getString(1), c.getString(2), c.getInt(3)))
            }
            val messages = ArrayList<RekeyMessage>()
            db.query("SELECT id, threadId, address FROM messages").use { c ->
                while (c.moveToNext()) messages.add(RekeyMessage(c.getLong(0), c.getLong(1), c.getString(2)))
            }
            val plan = ThreadRekeyPlanner.plan(threads, messages, key)

            // Zwischennamen verhindern Konflikte mit dem Unique-Index, solange Schlüssel die Threads tauschen.
            threads.filterNot { it.participants.startsWith(AddressKeys.PENDING_PREFIX) }.forEach { thread ->
                db.execSQL("UPDATE threads SET participants = ? WHERE id = ?", arrayOf<Any>("migrating:${thread.id}", thread.id))
            }
            val threadIds = plan.threads.mapIndexed { index, planned ->
                planned.existingId ?: db.insert(
                    "threads",
                    SQLiteDatabase.CONFLICT_ABORT,
                    ContentValues().apply {
                        put("participants", "migrating:new:$index")
                        put("displayName", planned.displayName)
                        put("lastMessageSnippet", "")
                        put("lastMessageTimestamp", 0L)
                        put("unreadCount", planned.unreadCount)
                    },
                )
            }
            plan.messageTargets.forEach { (messageId, index) ->
                db.execSQL("UPDATE messages SET threadId = ? WHERE id = ?", arrayOf<Any>(threadIds[index], messageId))
            }
            plan.deleteThreadIds.forEach { id -> db.execSQL("DELETE FROM threads WHERE id = ?", arrayOf<Any>(id)) }
            plan.threads.forEachIndexed { index, planned ->
                db.execSQL(
                    "UPDATE threads SET participants = ?, displayName = ?, unreadCount = ? WHERE id = ?",
                    arrayOf<Any>(planned.participants, planned.displayName, planned.unreadCount, threadIds[index]),
                )
            }
            db.execSQL(
                """
                UPDATE threads SET
                    lastMessageTimestamp = COALESCE((SELECT MAX(timestamp) FROM messages WHERE messages.threadId = threads.id), lastMessageTimestamp),
                    lastMessageSnippet = COALESCE((SELECT body FROM messages WHERE messages.threadId = threads.id ORDER BY timestamp DESC, id DESC LIMIT 1), lastMessageSnippet)
                WHERE participants NOT LIKE 'pending:%'
                """.trimIndent(),
            )
        }

        private const val DATABASE_NAME = "nachrichten.db"

        /** sqlcipher-android (Nachfolger des abgekündigten android-database-sqlcipher) liest das
         * bestehende SQLCipher-4-Format unverändert; entscheidend ist nur, dass dieselbe Passphrase als
         * dieselben Rohbytes übergeben wird. Die Factory hält das Array für jede neue Verbindung – es
         * darf also nicht nachträglich überschrieben werden. */
        fun create(context: Context, addressKey: (String) -> String): AppDatabase {
            val passphrase = DatabaseKeyStore(context).getOrCreatePassphrase(context.getDatabasePath(DATABASE_NAME))
            val factory = SupportOpenHelperFactory(passphrase)
            return Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, DATABASE_NAME)
                .openHelperFactory(factory)
                .addMigrations(MIGRATION_1_2, migration2To3(addressKey))
                .build()
        }
    }
}
