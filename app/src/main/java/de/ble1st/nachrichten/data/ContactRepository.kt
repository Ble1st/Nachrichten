package de.ble1st.nachrichten.data

import android.content.Context
import android.provider.ContactsContract
import de.ble1st.nachrichten.data.db.AppDatabase
import de.ble1st.nachrichten.data.db.ContactCacheEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Löst Telefonnummern in Anzeigenamen auf, mit einem lokalen Cache – Kontaktabfragen bei jedem
 * Neuzeichnen der Thread-Liste wären unnötig teuer. */
class ContactRepository(
    private val context: Context,
    private val db: AppDatabase,
) {
    suspend fun displayNameFor(address: String): String {
        val normalized = normalize(address)
        db.contactCacheDao().find(normalized)?.let { return it.displayName }

        val resolved = withContext(Dispatchers.IO) { lookupContactName(address) } ?: address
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

    private fun normalize(address: String): String = address.filter { it.isDigit() || it == '+' }
}
