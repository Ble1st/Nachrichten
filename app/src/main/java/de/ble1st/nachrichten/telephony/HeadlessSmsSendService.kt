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
        val recipient = intent?.data?.schemeSpecificPart
        val text = intent?.getStringExtra(Intent.EXTRA_TEXT)
        if (recipient != null && !text.isNullOrBlank()) {
            val app = applicationContext as NachrichtenApp
            CoroutineScope(Dispatchers.IO).launch {
                val (_, messageId) = app.messageRepository.insertOutgoingSms(recipient, text)
                SmsSender(app).send(messageId, recipient, text)
                stopSelf(startId)
            }
        } else {
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }
}
