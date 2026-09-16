package de.ble1st.nachrichten.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import de.ble1st.nachrichten.data.crypto.DatabaseKeyStore
import net.sqlcipher.database.SupportFactory

@Database(
    entities = [ThreadEntity::class, MessageEntity::class, AttachmentEntity::class, ContactCacheEntity::class],
    version = 1,
    exportSchema = false,
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun threadDao(): ThreadDao
    abstract fun messageDao(): MessageDao
    abstract fun attachmentDao(): AttachmentDao
    abstract fun contactCacheDao(): ContactCacheDao

    companion object {
        fun create(context: Context): AppDatabase {
            val passphrase = DatabaseKeyStore(context).getOrCreatePassphrase()
            val factory = SupportFactory(passphrase)
            return Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "nachrichten.db")
                .openHelperFactory(factory)
                .build()
        }
    }
}
