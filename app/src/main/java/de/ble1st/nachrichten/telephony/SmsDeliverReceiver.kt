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
        val timestamp = messages[0].timestampMillis

        val app = context.applicationContext as NachrichtenApp
        goAsyncIO {
            val (threadId, _) = app.messageRepository.insertIncomingSms(address, body, timestamp)
            val displayName = app.contactRepository.displayNameFor(address)
            app.notifier.notifyNewMessage(threadId, displayName, body)
        }
    }
}
