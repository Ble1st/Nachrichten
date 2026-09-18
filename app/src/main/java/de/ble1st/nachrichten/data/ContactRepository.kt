package de.ble1st.nachrichten.data

import android.content.Context
import android.provider.ContactsContract
import de.ble1st.nachrichten.data.address.AddressKeys
import de.ble1st.nachrichten.data.address.AddressNormalizer
import de.ble1st.nachrichten.data.db.AppDatabase
import de.ble1st.nachrichten.data.db.ContactCacheEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Löst Telefonnummern in Anzeigenamen auf, mit einem lokalen Cache – Kontaktabfragen bei jedem
 * Neuzeichnen der Thread-Liste wären unnötig teuer. */
class ContactRepository(
    private val context: Context,
    private val db: AppDatabase,
    private val normalizer: AddressNormalizer,
) {
    suspend fun displayNameFor(address: String): String {
        val normalized = normalizer.key(address).ifEmpty { address }
        db.contactCacheDao().find(normalized)?.let { return it.displayName }

        // Alphanumerische Absender ("DHL") stehen in keinem Adressbuch – der Name ist die Adresse.
        val resolved = if (AddressKeys.isPhoneKey(normalized)) {
            withContext(Dispatchers.IO) { lookupContactName(address) } ?: address
        } else {
            address
        }
        db.contactCacheDao().upsert(ContactCacheEntity(normalized, resolved))
        return resolved
    }

    private fun lookupContactName(address: String): String? {
        val uri = android.net.Uri.withAppendedPath(
            ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
            android.net.Uri.encode(address),
        )
        context.contentResolver.query(
            uri,
            arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                return cursor.getString(0)
            }
        }
        return null
    }
}
