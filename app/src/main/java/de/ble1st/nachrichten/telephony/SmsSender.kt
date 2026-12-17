package de.ble1st.nachrichten.telephony

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.SmsMessage
import android.util.Log
import de.ble1st.nachrichten.NachrichtenApp
import de.ble1st.nachrichten.data.SmsPartOutcomes

private const val TAG = "SmsSender"

class SmsSender(private val context: Context) {
    /** false, wenn das System die Nachricht gar nicht erst angenommen hat – dann kommen auch keine
     * Rückmeldungen, und der Aufrufer muss den Status selbst auf FAILED setzen. */
    fun send(messageId: Long, address: String, body: String, subscriptionId: Int): Boolean {
        return try {
            val smsManager = smsManagerFor(context, subscriptionId)
            val parts = smsManager.divideMessage(body)
            val sentIntents = ArrayList<PendingIntent>()
            val deliveryIntents = ArrayList<PendingIntent>()
            parts.indices.forEach { index ->
                sentIntents.add(statusIntent(SmsStatusReceiver.ACTION_SENT, messageId, index, parts.size, PendingIntent.FLAG_IMMUTABLE))
                // Der Zustellbericht (TP-Status) kommt als "pdu"-Extra, das das System per fillIn
                // ergänzt – das ignoriert Android bei FLAG_IMMUTABLE. Das Intent ist explizit auf den
                // nicht exportierten Receiver adressiert, ein Umleiten ist damit ausgeschlossen.
                deliveryIntents.add(statusIntent(SmsStatusReceiver.ACTION_DELIVERED, messageId, index, parts.size, PendingIntent.FLAG_MUTABLE))
            }
            smsManager.sendMultipartTextMessage(address, null, parts, sentIntents, deliveryIntents)
            true
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "SMS-Adresse oder Text wurde abgelehnt (messageId=$messageId)", e)
            false
        } catch (e: IllegalStateException) {
            Log.w(TAG, "SMS konnte nicht an das System übergeben werden (messageId=$messageId)", e)
            false
        } catch (e: SecurityException) {
            Log.w(TAG, "SMS ohne Berechtigung oder Standard-Rolle nicht möglich (messageId=$messageId)", e)
            false
        }
    }

    private fun statusIntent(action: String, messageId: Long, partIndex: Int, partCount: Int, mutability: Int): PendingIntent {
        val intent = Intent(context, SmsStatusReceiver::class.java).apply {
            this.action = action
            setPackage(context.packageName)
            putExtra(SmsStatusReceiver.EXTRA_MESSAGE_ID, messageId)
            putExtra(SmsStatusReceiver.EXTRA_PART_INDEX, partIndex)
            putExtra(SmsStatusReceiver.EXTRA_PART_COUNT, partCount)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode(messageId, partIndex),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or mutability,
        )
    }

    private fun requestCode(messageId: Long, partIndex: Int): Int =
        ((messageId.toInt() and 0x00FFFFFF) shl 6) or (partIndex and 0x3F)
}

/** Empfängt Sende- und Zustellrückmeldungen je SMS-Teil von [SmsSender]. Nicht exportiert – nur
 * diese App kann die dazugehörigen PendingIntents überhaupt erzeugen. */
class SmsStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val messageId = intent.getLongExtra(EXTRA_MESSAGE_ID, -1L)
        if (messageId < 0) return
        val partIndex = intent.getIntExtra(EXTRA_PART_INDEX, 0)
        val partCount = intent.getIntExtra(EXTRA_PART_COUNT, 1)
        val repository = (context.applicationContext as NachrichtenApp).messageRepository

        when (intent.action) {
            ACTION_SENT -> {
                val success = resultCode == Activity.RESULT_OK
                goAsyncIO { repository.onSmsPartSent(messageId, partIndex, partCount, success) }
            }
            ACTION_DELIVERED -> {
                val pdu = intent.getByteArrayExtra("pdu") ?: return
                val format = intent.getStringExtra("format")
                val status = runCatching { SmsMessage.createFromPdu(pdu, format)?.status }.getOrNull() ?: return
                val result = SmsPartOutcomes.classifyDeliveryStatus(format, status)
                goAsyncIO { repository.onSmsPartDeliveryReport(messageId, partIndex, partCount, result) }
            }
        }
    }

    companion object {
        const val ACTION_SENT = "de.ble1st.nachrichten.SMS_SENT"
        const val ACTION_DELIVERED = "de.ble1st.nachrichten.SMS_DELIVERED"
        const val EXTRA_MESSAGE_ID = "message_id"
        const val EXTRA_PART_INDEX = "part_index"
        const val EXTRA_PART_COUNT = "part_count"
    }
}
