package de.ble1st.nachrichten

import android.app.Application
import de.ble1st.nachrichten.data.ContactRepository
import de.ble1st.nachrichten.data.MessageRepository
import de.ble1st.nachrichten.data.TelephonyProviderSync
import de.ble1st.nachrichten.data.db.AppDatabase
import de.ble1st.nachrichten.notification.MessageNotifier
import de.ble1st.nachrichten.settings.NachrichtenPreferences
import net.sqlcipher.database.SQLiteDatabase

class NachrichtenApp : Application() {
    val database by lazy { AppDatabase.create(this) }
    val providerSync by lazy { TelephonyProviderSync(this) }
    val contactRepository by lazy { ContactRepository(this, database) }
    val messageRepository by lazy { MessageRepository(this, database, contactRepository, providerSync) }
    val preferences by lazy { NachrichtenPreferences(this) }
    val notifier by lazy { MessageNotifier(this, preferences) }

    override fun onCreate() {
        super.onCreate()
        SQLiteDatabase.loadLibs(this)
    }
}
