package de.ble1st.nachrichten.data

import android.content.ContentValues
import android.content.Context
import android.database.SQLException
import android.net.Uri
import android.provider.Telephony
import android.util.Log
import de.ble1st.nachrichten.telephony.NO_SUBSCRIPTION
import de.ble1st.nachrichten.telephony.mmspdu.MmsHeaders
import de.ble1st.nachrichten.telephony.mmspdu.WspCodec
import java.io.File
import java.io.IOException

private const val TAG = "TelephonyProviderSync"

/** Ein MMS-Teil für den Provider: Text inline, Binärdaten als Datei (wird gestreamt, nicht geladen). */
data class ProviderMmsPart(val contentType: String, val name: String, val text: String? = null, val file: File? = null)

/**
 * Schreibt SMS und MMS zusätzlich in den System-Telephony-Provider. Das ist Teil des
 * "Standard-SMS-App"-Vertrags: Für die Standard-App persistiert das System weder gesendete noch
 * empfangene Nachrichten selbst, andere Apps und das System erwarten sie aber dort – unabhängig
 * von unserer eigenen verschlüsselten Datenbank (siehe [de.ble1st.nachrichten.data.db.AppDatabase]).
 * Fehler hier (z.B. Rolle inzwischen entzogen) dürfen die eigene Speicherung nicht abbrechen.
 */
class TelephonyProviderSync(private val context: Context) {
    fun recordIncomingSms(address: String, body: String, receivedAt: Long, sentAt: Long, subscriptionId: Int) = guarded {
        val values = ContentValues().apply {
            put(Telephony.Sms.ADDRESS, address)
            put(Telephony.Sms.BODY, body)
            put(Telephony.Sms.DATE, receivedAt)
            put(Telephony.Sms.DATE_SENT, sentAt)
            put(Telephony.Sms.READ, 0)
            put(Telephony.Sms.SEEN, 0)
            put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_INBOX)
            putSubscription(Telephony.Sms.SUBSCRIPTION_ID, subscriptionId)
        }
        context.contentResolver.insert(Telephony.Sms.Inbox.CONTENT_URI, values)
    }

    fun recordOutgoingSms(address: String, body: String, timestamp: Long, subscriptionId: Int, failed: Boolean) = guarded {
        val values = ContentValues().apply {
            put(Telephony.Sms.ADDRESS, address)
            put(Telephony.Sms.BODY, body)
            put(Telephony.Sms.DATE, timestamp)
            put(Telephony.Sms.READ, 1)
            put(Telephony.Sms.SEEN, 1)
            put(Telephony.Sms.TYPE, if (failed) Telephony.Sms.MESSAGE_TYPE_FAILED else Telephony.Sms.MESSAGE_TYPE_SENT)
            putSubscription(Telephony.Sms.SUBSCRIPTION_ID, subscriptionId)
        }
        context.contentResolver.insert(Telephony.Sms.CONTENT_URI, values)
    }

    fun recordIncomingMms(
        from: String,
        to: List<String>,
        cc: List<String>,
        threadAddresses: Set<String>,
        subject: String?,
        parts: List<ProviderMmsPart>,
        receivedAt: Long,
        sentAtSeconds: Long?,
        subscriptionId: Int,
    ) = guarded {
        insertMms(
            box = Telephony.Mms.MESSAGE_BOX_INBOX,
            messageType = MmsHeaders.TYPE_RETRIEVE_CONF,
            threadAddresses = threadAddresses,
            addresses = listOf(from to ADDRESS_TYPE_FROM) + to.map { it to ADDRESS_TYPE_TO } + cc.map { it to ADDRESS_TYPE_CC },
            subject = subject,
            parts = parts,
            timestamp = receivedAt,
            sentAtSeconds = sentAtSeconds,
            subscriptionId = subscriptionId,
            read = false,
        )
    }

    fun recordOutgoingMms(recipients: List<String>, parts: List<ProviderMmsPart>, timestamp: Long, subscriptionId: Int, failed: Boolean) = guarded {
        insertMms(
            box = if (failed) Telephony.Mms.MESSAGE_BOX_FAILED else Telephony.Mms.MESSAGE_BOX_SENT,
            messageType = MmsHeaders.TYPE_SEND_REQ,
            threadAddresses = recipients.toSet(),
            addresses = listOf(INSERT_ADDRESS_TOKEN to ADDRESS_TYPE_FROM) + recipients.map { it to ADDRESS_TYPE_TO },
            subject = null,
            parts = parts,
            timestamp = timestamp,
            sentAtSeconds = null,
            subscriptionId = subscriptionId,
            read = true,
        )
    }

    private fun insertMms(
        box: Int,
        messageType: Int,
        threadAddresses: Set<String>,
        addresses: List<Pair<String, Int>>,
        subject: String?,
        parts: List<ProviderMmsPart>,
        timestamp: Long,
        sentAtSeconds: Long?,
        subscriptionId: Int,
        read: Boolean,
    ) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(Telephony.Mms.THREAD_ID, Telephony.Threads.getOrCreateThreadId(context, threadAddresses))
            put(Telephony.Mms.DATE, timestamp / 1000)
            sentAtSeconds?.let { put(Telephony.Mms.DATE_SENT, it) }
            put(Telephony.Mms.MESSAGE_BOX, box)
            put(Telephony.Mms.READ, if (read) 1 else 0)
            put(Telephony.Mms.SEEN, if (read) 1 else 0)
            put(Telephony.Mms.MESSAGE_TYPE, messageType)
            put(Telephony.Mms.CONTENT_TYPE, "application/vnd.wap.multipart.mixed")
            put(Telephony.Mms.TEXT_ONLY, if (parts.all { it.file == null }) 1 else 0)
            subject?.let {
                put(Telephony.Mms.SUBJECT, it)
                put(Telephony.Mms.SUBJECT_CHARSET, WspCodec.CHARSET_UTF8)
            }
            putSubscription(Telephony.Mms.SUBSCRIPTION_ID, subscriptionId)
        }
        val messageUri = resolver.insert(Telephony.Mms.CONTENT_URI, values) ?: return
        val messageId = messageUri.lastPathSegment?.toLongOrNull() ?: return

        parts.forEachIndexed { index, part ->
            val partValues = ContentValues().apply {
                put(Telephony.Mms.Part.MSG_ID, messageId)
                put(Telephony.Mms.Part.CONTENT_TYPE, part.contentType)
                put(Telephony.Mms.Part.CONTENT_ID, "<part$index>")
                put(Telephony.Mms.Part.CONTENT_LOCATION, part.name)
                put(Telephony.Mms.Part.NAME, part.name)
                part.text?.let {
                    put(Telephony.Mms.Part.CHARSET, WspCodec.CHARSET_UTF8)
                    put(Telephony.Mms.Part.TEXT, it)
                }
            }
            val partUri = resolver.insert(Uri.parse("content://mms/$messageId/part"), partValues) ?: return@forEachIndexed
            part.file?.let { file ->
                resolver.openOutputStream(partUri)?.use { output -> file.inputStream().use { it.copyTo(output) } }
            }
        }

        addresses.forEach { (address, type) ->
            val addressValues = ContentValues().apply {
                put(Telephony.Mms.Addr.MSG_ID, messageId)
                put(Telephony.Mms.Addr.ADDRESS, address)
                put(Telephony.Mms.Addr.TYPE, type)
                put(Telephony.Mms.Addr.CHARSET, WspCodec.CHARSET_UTF8)
            }
            resolver.insert(Uri.parse("content://mms/$messageId/addr"), addressValues)
        }
    }

    private fun ContentValues.putSubscription(column: String, subscriptionId: Int) {
        if (subscriptionId != NO_SUBSCRIPTION) put(column, subscriptionId)
    }

    private inline fun guarded(block: () -> Unit) {
        try {
            block()
        } catch (e: SQLException) {
            Log.w(TAG, "Schreiben in den Telephony-Provider fehlgeschlagen", e)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Telephony-Provider hat die Werte abgelehnt", e)
        } catch (e: SecurityException) {
            Log.w(TAG, "Kein Zugriff auf den Telephony-Provider (Rolle entzogen?)", e)
        } catch (e: IOException) {
            Log.w(TAG, "MMS-Teil konnte nicht in den Provider geschrieben werden", e)
        }
    }

    private companion object {
        // PduHeaders.FROM/TO/CC aus OMA-MMS-ENC; die Klasse selbst ist nicht öffentlich.
        const val ADDRESS_TYPE_FROM = 0x89
        const val ADDRESS_TYPE_TO = 0x97
        const val ADDRESS_TYPE_CC = 0x82
        const val INSERT_ADDRESS_TOKEN = "insert-address-token"
    }
}
