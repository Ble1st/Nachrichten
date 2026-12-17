package de.ble1st.nachrichten.telephony

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import de.ble1st.nachrichten.NachrichtenApp
import de.ble1st.nachrichten.telephony.mmspdu.MmsPart
import de.ble1st.nachrichten.telephony.mmspdu.MmsPduWriter
import java.io.File
import java.io.IOException

private const val TAG = "MmsSender"

/**
 * Baut die m-send-req-PDU selbst ([MmsPduWriter]) und übergibt nur noch den fertigen Bytestrom
 * an SmsManager.sendMultimediaMessage – den eigentlichen APN/HTTP-Transport übernimmt der
 * Telefonie-Prozess des Systems, siehe Begründung im Manifest-Kommentar.
 */
class MmsSender(private val context: Context) {
    /** false, wenn das System die MMS gar nicht erst angenommen hat (keine Rückmeldung zu erwarten). */
    fun send(
        messageId: Long,
        transactionId: String,
        recipients: List<String>,
        text: String,
        attachments: List<MmsPart>,
        subscriptionId: Int,
    ): Boolean {
        val file = File(MmsFileProvider.pduCacheDir(context), "send_$messageId.dat")
        return try {
            file.writeBytes(MmsPduWriter.buildSendReq(transactionId, recipients, text, attachments))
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
            smsManagerFor(context, subscriptionId).sendMultimediaMessage(context, uri, null, null, sentIntent)
            true
        } catch (e: IOException) {
            abgebrochen(file, messageId, "MMS-PDU konnte nicht geschrieben werden", e)
        } catch (e: IllegalArgumentException) {
            abgebrochen(file, messageId, "MMS wurde vom System abgelehnt", e)
        } catch (e: IllegalStateException) {
            abgebrochen(file, messageId, "MMS konnte nicht an das System übergeben werden", e)
        } catch (e: SecurityException) {
            abgebrochen(file, messageId, "MMS ohne Berechtigung oder Standard-Rolle nicht möglich", e)
        }
    }

    private fun abgebrochen(file: File, messageId: Long, grund: String, e: Exception): Boolean {
        Log.w(TAG, "$grund (messageId=$messageId)", e)
        file.delete()
        return false
    }
}

class MmsSendResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val messageId = intent.getLongExtra(EXTRA_MESSAGE_ID, -1L)
        val filePath = intent.getStringExtra(EXTRA_FILE_PATH)
        if (messageId < 0) return
        val success = resultCode == Activity.RESULT_OK

        val app = context.applicationContext as NachrichtenApp
        goAsyncIO {
            app.messageRepository.finalizeOutgoingMms(messageId, success)
        }
        filePath?.let { File(it).delete() }
    }

    companion object {
        const val EXTRA_MESSAGE_ID = "message_id"
        const val EXTRA_FILE_PATH = "file_path"
    }
}
