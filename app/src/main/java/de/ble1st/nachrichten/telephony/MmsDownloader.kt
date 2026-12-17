package de.ble1st.nachrichten.telephony

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import de.ble1st.nachrichten.NachrichtenApp
import de.ble1st.nachrichten.telephony.mmspdu.MmsPduReader
import java.io.File

private const val TAG = "MmsDownloader"

class MmsDownloader(private val context: Context) {
    /** false, wenn das System den Download nicht angenommen hat (keine Rückmeldung zu erwarten). */
    fun download(messageId: Long, contentLocation: String, subscriptionId: Int): Boolean {
        val file = File(MmsFileProvider.pduCacheDir(context), "recv_$messageId.dat")
        return try {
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
            smsManagerFor(context, subscriptionId).downloadMultimediaMessage(context, contentLocation, uri, null, downloadedIntent)
            true
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "MMS-Download wurde abgelehnt (messageId=$messageId)", e)
            false
        } catch (e: IllegalStateException) {
            Log.w(TAG, "MMS-Download konnte nicht gestartet werden (messageId=$messageId)", e)
            false
        } catch (e: SecurityException) {
            Log.w(TAG, "MMS-Download ohne Berechtigung oder Standard-Rolle nicht möglich (messageId=$messageId)", e)
            false
        }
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
            goAsyncIO { app.messageRepository.markDownloadFailed(messageId) }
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
                    app.messageRepository.markDownloadFailed(messageId)
                    file.delete()
                    return@goAsyncIO
                }
            val stored = app.messageRepository.completeIncomingMms(
                placeholderMessageId = messageId,
                retrieveConf = retrieveConf,
                ownAddresses = OwnNumbers(app).addresses(),
            )
            file.delete()
            stored?.let { app.notifier.notifyNewMessage(it.threadId, it.threadDisplayName, retrieveConf.text) }
        }
    }

    companion object {
        const val EXTRA_MESSAGE_ID = "message_id"
        const val EXTRA_FILE_PATH = "file_path"
    }
}
