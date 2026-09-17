package de.ble1st.nachrichten.telephony

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.SmsManager
import android.util.Log
import de.ble1st.nachrichten.NachrichtenApp
import de.ble1st.nachrichten.data.db.MessageStatus
import de.ble1st.nachrichten.telephony.mmspdu.MmsPduReader
import java.io.File

private const val TAG = "MmsDownloader"

class MmsDownloader(private val context: Context) {
    fun download(messageId: Long, contentLocation: String) {
        val file = File(MmsFileProvider.pduCacheDir(context), "recv_$messageId.dat")
        val uri = MmsFileProvider.uriFor(context, file)

        val intent = Intent(context, MmsDownloadResultReceiver::class.java).apply {
            putExtra(MmsDownloadResultReceiver.EXTRA_MESSAGE_ID, messageId)
            putExtra(MmsDownloadResultReceiver.EXTRA_FILE_PATH, file.absolutePath)
        }
        val downloadedIntent = PendingIntent.getBroadcast(
            context,
            messageId.toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val smsManager = context.getSystemService(SmsManager::class.java)
        smsManager.downloadMultimediaMessage(context, contentLocation, uri, null, downloadedIntent)
    }
}

class MmsDownloadResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val messageId = intent.getLongExtra(EXTRA_MESSAGE_ID, -1L)
        val filePath = intent.getStringExtra(EXTRA_FILE_PATH)
        if (messageId < 0 || filePath == null) return
        val file = File(filePath)

        val app = context.applicationContext as NachrichtenApp
        if (resultCode != Activity.RESULT_OK || !file.exists()) {
            goAsyncIO { app.messageRepository.updateMessageStatus(messageId, MessageStatus.FAILED) }
            file.delete()
            return
        }

        goAsyncIO {
            // Genau wie beim WAP-Push-Empfang (MmsWapPushReceiver) darf eine kaputte/böswillige
            // PDU hier nicht die App zum Absturz bringen, sondern muss sauber als fehlgeschlagener
            // Download behandelt werden.
            val retrieveConf = runCatching { MmsPduReader.parseRetrieveConf(file.readBytes()) }
                .getOrElse { error ->
                    Log.w(TAG, "Konnte heruntergeladene MMS-PDU nicht parsen (messageId=$messageId)", error)
                    app.messageRepository.updateMessageStatus(messageId, MessageStatus.FAILED)
                    file.delete()
                    return@goAsyncIO
                }
            val (threadId, _) = app.messageRepository.completeIncomingMms(
                placeholderMessageId = messageId,
                from = retrieveConf.from,
                text = retrieveConf.text,
                parts = retrieveConf.parts,
            )
            val displayName = retrieveConf.from?.let { app.contactRepository.displayNameFor(it) }
            app.notifier.notifyNewMessage(threadId, displayName ?: "MMS", retrieveConf.text)
            file.delete()
        }
    }

    companion object {
        const val EXTRA_MESSAGE_ID = "message_id"
        const val EXTRA_FILE_PATH = "file_path"
    }
}
