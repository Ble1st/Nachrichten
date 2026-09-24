package de.ble1st.nachrichten.notification

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.RemoteInput
import de.ble1st.nachrichten.NachrichtenApp
import de.ble1st.nachrichten.telephony.NO_SUBSCRIPTION
import de.ble1st.nachrichten.telephony.OutgoingMessages
import de.ble1st.nachrichten.telephony.goAsyncIO

private const val TAG = "NotificationAction"

/**
 * Direktantwort und „Als gelesen markieren“ aus der Benachrichtigung. Nicht exportiert und ohne
 * Intent-Filter – erreichbar nur über die expliziten PendingIntents aus [MessageNotifier]. Gesendet
 * wird über denselben Weg wie in der Konversationsansicht ([OutgoingMessages]) und über die zuletzt
 * in dieser Konversation genutzte SIM.
 */
class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val threadId = intent.getLongExtra(EXTRA_THREAD_ID, -1L)
        if (threadId < 0) return
        val app = context.applicationContext as NachrichtenApp

        when (intent.action) {
            ACTION_REPLY -> {
                val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_REPLY_TEXT)?.toString()
                if (text.isNullOrBlank()) return
                goAsyncIO {
                    val thread = app.messageRepository.getThread(threadId)
                    val accepted = if (thread != null && OutgoingMessages.canReply(thread)) {
                        val subscriptionId = app.messageRepository.lastSubscriptionId(threadId) ?: NO_SUBSCRIPTION
                        OutgoingMessages(app).sendText(OutgoingMessages.recipientsOf(thread), text, subscriptionId)
                    } else {
                        false
                    }
                    Log.i(TAG, "Direktantwort in Thread $threadId: angenommen=$accepted")
                    // Wer antwortet, hat die Nachricht gelesen.
                    if (accepted) app.messageRepository.markThreadRead(threadId)
                    app.notifier.onReplied(threadId, text, accepted)
                }
            }
            ACTION_MARK_READ -> goAsyncIO {
                app.messageRepository.markThreadRead(threadId)
                app.notifier.cancel(threadId)
                Log.i(TAG, "Thread $threadId aus der Benachrichtigung als gelesen markiert")
            }
        }
    }

    companion object {
        const val ACTION_REPLY = "de.ble1st.nachrichten.action.NOTIFICATION_REPLY"
        const val ACTION_MARK_READ = "de.ble1st.nachrichten.action.NOTIFICATION_MARK_READ"
        const val KEY_REPLY_TEXT = "reply_text"
        private const val EXTRA_THREAD_ID = "thread_id"

        fun intent(context: Context, action: String, threadId: Long): Intent =
            Intent(context, NotificationActionReceiver::class.java)
                .setAction(action)
                .setPackage(context.packageName)
                .putExtra(EXTRA_THREAD_ID, threadId)
    }
}
