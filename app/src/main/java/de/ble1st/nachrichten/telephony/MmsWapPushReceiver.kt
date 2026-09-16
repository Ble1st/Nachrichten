package de.ble1st.nachrichten.telephony

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import de.ble1st.nachrichten.NachrichtenApp
import de.ble1st.nachrichten.telephony.mmspdu.MmsPduReader

/** Empfängt die WAP-Push-Benachrichtigung (m-notification-ind) für eingehende MMS. Das System
 * hat den WSP-Push-Umschlag bereits entfernt; "data" enthält die reine MMS-PDU. */
class MmsWapPushReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val data = intent.getByteArrayExtra("data") ?: return
        val notification = runCatching { MmsPduReader.parseNotificationInd(data) }.getOrNull() ?: return

        val app = context.applicationContext as NachrichtenApp
        goAsyncIO {
            val messageId = app.messageRepository.insertIncomingMmsPlaceholder(notification.contentLocation)
            MmsDownloader(app).download(messageId, notification.contentLocation)
        }
    }
}
