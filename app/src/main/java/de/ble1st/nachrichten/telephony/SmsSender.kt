package de.ble1st.nachrichten.telephony

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.telephony.SmsManager
import de.ble1st.nachrichten.NachrichtenApp
import de.ble1st.nachrichten.data.db.MessageStatus

class SmsSender(private val context: Context) {
    fun send(messageId: Long, address: String, body: String) {
        val smsManager = context.getSystemService(SmsManager::class.java)
        val parts = smsManager.divideMessage(body)

        val sentIntents = ArrayList<PendingIntent>()
        parts.indices.forEach { index ->
            val intent = Intent(context, SmsStatusReceiver::class.java).apply {
                action = SmsStatusReceiver.ACTION_SENT
                putExtra(SmsStatusReceiver.EXTRA_MESSAGE_ID, messageId)
            }
            sentIntents.add(
                PendingIntent.getBroadcast(
                    context,
                    requestCode(messageId, index),
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        }

        smsManager.sendMultipartTextMessage(address, null, parts, sentIntents, null)
    }

    private fun requestCode(messageId: Long, partIndex: Int): Int =
        ((messageId.toInt() and 0x00FFFFFF) shl 6) or (partIndex and 0x3F)
}

/** Empfängt die Sent-PendingIntents von [SmsSender]. Nicht exportiert – nur diese App kann die
 * dazugehörigen PendingIntents überhaupt auslösen. */
class SmsStatusReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val messageId = intent.getLongExtra(EXTRA_MESSAGE_ID, -1L)
        if (messageId < 0) return
        val status = if (resultCode == Activity.RESULT_OK) MessageStatus.SENT else MessageStatus.FAILED

        val app = context.applicationContext as NachrichtenApp
        goAsyncIO {
            app.messageRepository.updateMessageStatus(messageId, status)
        }
    }

    companion object {
        const val ACTION_SENT = "de.ble1st.nachrichten.SMS_SENT"
        const val EXTRA_MESSAGE_ID = "message_id"
    }
}
