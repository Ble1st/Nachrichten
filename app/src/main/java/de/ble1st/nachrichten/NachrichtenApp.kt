package de.ble1st.nachrichten

import android.app.Application
import de.ble1st.nachrichten.data.ContactRepository
import de.ble1st.nachrichten.data.MessageRepository
import de.ble1st.nachrichten.data.TelephonyProviderSync
import de.ble1st.nachrichten.data.address.AddressNormalizer
import de.ble1st.nachrichten.data.address.PhoneNumberE164Formatter
import de.ble1st.nachrichten.data.db.AppDatabase
import de.ble1st.nachrichten.notification.MessageNotifier
import de.ble1st.nachrichten.settings.NachrichtenPreferences

class NachrichtenApp : Application() {
    val addressNormalizer by lazy { AddressNormalizer(PhoneNumberE164Formatter(this)::format) }
    val database by lazy { AppDatabase.create(this, addressNormalizer::key) }
    val providerSync by lazy { TelephonyProviderSync(this) }
    val contactRepository by lazy { ContactRepository(this, database, addressNormalizer) }
    val messageRepository by lazy { MessageRepository(this, database, contactRepository, providerSync, addressNormalizer) }
    val preferences by lazy { NachrichtenPreferences(this) }
    val notifier by lazy { MessageNotifier(this, preferences) }

    override fun onCreate() {
        super.onCreate()
        // Native SQLCipher-Bibliothek aus sqlcipher-android (ersetzt SQLiteDatabase.loadLibs der alten Lib).
        System.loadLibrary("sqlcipher")
    }
}
