package de.ble1st.nachrichten.telephony

import android.app.Service
import android.content.Intent
import android.os.IBinder
import de.ble1st.nachrichten.NachrichtenApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Pflicht-Komponente für Standard-SMS-Apps: erlaubt "Schnellantwort per SMS" z.B. vom
 * Anrufbildschirm aus (android.intent.action.RESPOND_VIA_MESSAGE), ohne dass die volle UI
 * geöffnet werden muss. */
class HeadlessSmsSendService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val recipients = intent?.data?.schemeSpecificPart
            ?.split(',', ';')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()
        val text = intent?.getStringExtra(Intent.EXTRA_TEXT)
        if (intent == null || recipients.isEmpty() || text.isNullOrBlank()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val subscriptionId = subscriptionIdFrom(intent)
        val app = applicationContext as NachrichtenApp
        CoroutineScope(Dispatchers.IO).launch {
            try {
                recipients.forEach { recipient ->
                    val stored = app.messageRepository.insertOutgoingSms(recipient, text, subscriptionId)
                    if (!SmsSender(app).send(stored.messageId, recipient, text, subscriptionId)) {
                        app.messageRepository.failOutgoing(stored.messageId)
                    }
                }
            } finally {
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }
}
