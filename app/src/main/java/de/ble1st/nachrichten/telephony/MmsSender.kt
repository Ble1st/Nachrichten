package de.ble1st.nachrichten.telephony

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.SmsManager
import de.ble1st.nachrichten.NachrichtenApp
import de.ble1st.nachrichten.data.db.MessageStatus
import de.ble1st.nachrichten.telephony.mmspdu.MmsPart
import de.ble1st.nachrichten.telephony.mmspdu.MmsPduWriter
import java.io.File

/**
 * Baut die m-send-req-PDU selbst ([MmsPduWriter]) und übergibt nur noch den fertigen Bytestrom
 * an [SmsManager.sendMultimediaMessage] – den eigentlichen APN/HTTP-Transport übernimmt der
 * Telefonie-Prozess des Systems, siehe Begründung im Manifest-Kommentar.
 */
class MmsSender(private val context: Context) {
    fun send(messageId: Long, transactionId: String, recipients: List<String>, text: String, attachments: List<MmsPart>) {
        val pdu = MmsPduWriter.buildSendReq(transactionId, recipients, text, attachments)

        val file = File(MmsFileProvider.pduCacheDir(context), "send_$messageId.dat")
        file.writeBytes(pdu)
        val uri = MmsFileProvider.uriFor(context, file)

        val intent = Intent(context, MmsSendResultReceiver::class.java).apply {
            putExtra(MmsSendResultReceiver.EXTRA_MESSAGE_ID, messageId)
            putExtra(MmsSendResultReceiver.EXTRA_FILE_PATH, file.absolutePath)
        }
        val sentIntent = PendingIntent.getBroadcast(
            context,
            messageId.toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val smsManager = context.getSystemService(SmsManager::class.java)
        smsManager.sendMultimediaMessage(context, uri, null, null, sentIntent)
    }
}

class MmsSendResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val messageId = intent.getLongExtra(EXTRA_MESSAGE_ID, -1L)
        val filePath = intent.getStringExtra(EXTRA_FILE_PATH)
        if (messageId < 0) return
        val status = if (resultCode == Activity.RESULT_OK) MessageStatus.SENT else MessageStatus.FAILED

        val app = context.applicationContext as NachrichtenApp
        goAsyncIO {
            app.messageRepository.updateMessageStatus(messageId, status)
        }
        filePath?.let { File(it).delete() }
    }

    companion object {
        const val EXTRA_MESSAGE_ID = "message_id"
        const val EXTRA_FILE_PATH = "file_path"
    }
}
