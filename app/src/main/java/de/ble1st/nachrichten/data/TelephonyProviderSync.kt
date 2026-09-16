package de.ble1st.nachrichten.data

import android.content.ContentValues
import android.content.Context
import android.provider.Telephony

/**
 * Schreibt SMS zusätzlich in den System-Telephony-Provider (content://sms). Das ist Teil des
 * "Standard-SMS-App"-Vertrags: andere Apps und das System selbst erwarten, dass der Provider
 * aktuell bleibt, unabhängig von unserer eigenen verschlüsselten Datenbank (siehe
 * [de.ble1st.nachrichten.data.db.AppDatabase]).
 */
class TelephonyProviderSync(private val context: Context) {
    fun recordIncoming(address: String, body: String, timestampMillis: Long) {
        val values = ContentValues().apply {
            put(Telephony.Sms.ADDRESS, address)
            put(Telephony.Sms.BODY, body)
            put(Telephony.Sms.DATE, timestampMillis)
            put(Telephony.Sms.READ, 0)
            put(Telephony.Sms.SEEN, 0)
            put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_INBOX)
        }
        context.contentResolver.insert(Telephony.Sms.Inbox.CONTENT_URI, values)
    }

    fun recordOutgoing(address: String, body: String, timestampMillis: Long) {
        val values = ContentValues().apply {
            put(Telephony.Sms.ADDRESS, address)
            put(Telephony.Sms.BODY, body)
            put(Telephony.Sms.DATE, timestampMillis)
            put(Telephony.Sms.READ, 1)
            put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_SENT)
        }
        context.contentResolver.insert(Telephony.Sms.Sent.CONTENT_URI, values)
    }
}
