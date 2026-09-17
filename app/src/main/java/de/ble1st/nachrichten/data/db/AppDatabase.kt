package de.ble1st.nachrichten.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import de.ble1st.nachrichten.data.crypto.DatabaseKeyStore
import net.sqlcipher.database.SupportFactory

@Database(
    entities = [ThreadEntity::class, MessageEntity::class, AttachmentEntity::class, ContactCacheEntity::class],
    version = 2,
    exportSchema = false,
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun threadDao(): ThreadDao
    abstract fun messageDao(): MessageDao
    abstract fun attachmentDao(): AttachmentDao
    abstract fun contactCacheDao(): ContactCacheDao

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

        fun create(context: Context): AppDatabase {
            val passphrase = DatabaseKeyStore(context).getOrCreatePassphrase()
            val factory = SupportFactory(passphrase)
            return Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "nachrichten.db")
                .openHelperFactory(factory)
                .addMigrations(MIGRATION_1_2)
                .build()
        }
    }
}
