package de.ble1st.nachrichten.telephony

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import de.ble1st.nachrichten.NachrichtenApp

/** Wird nur aufgerufen, solange diese App Standard-SMS-App ist (SMS_DELIVER statt des
 * informativen SMS_RECEIVED, das an alle Apps geht). Diese App ist dann dafür verantwortlich,
 * die Nachricht selbst persistent zu machen – die Plattform tut das für den Standard-Handler
 * nicht automatisch. */
class SmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) return

        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        if (messages.isEmpty()) return

        val address = messages[0].originatingAddress ?: return
        val body = messages.joinToString("") { it.messageBody ?: "" }
        // Die Zeit der SMS-Zentrale kann falsch gehen oder in einer anderen Zone liegen; sortiert
        // wird nach Empfangszeit, die SMSC-Zeit landet nur als DATE_SENT im Provider.
        val receivedAt = System.currentTimeMillis()
        val sentAt = messages[0].timestampMillis
        val subscriptionId = subscriptionIdFrom(intent)

        val app = context.applicationContext as NachrichtenApp
        goAsyncIO {
            val stored = app.messageRepository.insertIncomingSms(address, body, receivedAt, sentAt, subscriptionId)
            app.notifier.notifyNewMessage(stored.threadId, stored.threadDisplayName, body)
        }
    }
}
