package de.ble1st.nachrichten.telephony

import de.ble1st.nachrichten.NachrichtenApp
import de.ble1st.nachrichten.data.address.AddressKeys
import de.ble1st.nachrichten.data.db.ThreadEntity
import de.ble1st.nachrichten.telephony.mmspdu.MmsPart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Gemeinsamer Sendeweg für die Konversationsansicht und die Direktantwort aus der Benachrichtigung
 * (siehe [de.ble1st.nachrichten.notification.NotificationActionReceiver]) – vorher lag die Logik nur
 * im ConversationViewModel, eine zweite Kopie wäre früher oder später auseinandergelaufen.
 *
 * Rückgabe `true` heißt nur: vom Telefonie-System angenommen. Das eigentliche Ergebnis kommt wie
 * gehabt über die Status-Receiver.
 */
class OutgoingMessages(private val app: NachrichtenApp) {

    suspend fun sendText(recipients: List<String>, text: String, subscriptionId: Int): Boolean {
        if (text.isBlank() || recipients.isEmpty()) return false
        if (recipients.size > 1) return sendMms(recipients, text, emptyList(), subscriptionId)
        val address = recipients.single()
        val stored = app.messageRepository.insertOutgoingSms(address, text, subscriptionId)
        val accepted = withContext(Dispatchers.IO) { SmsSender(app).send(stored.messageId, address, text, subscriptionId) }
        if (!accepted) app.messageRepository.failOutgoing(stored.messageId)
        return accepted
    }

    suspend fun sendMms(recipients: List<String>, text: String, parts: List<MmsPart>, subscriptionId: Int): Boolean {
        val transactionId = UUID.randomUUID().toString()
        val stored = app.messageRepository.insertOutgoingMms(recipients, text, parts, transactionId, subscriptionId)
        val accepted = withContext(Dispatchers.IO) {
            MmsSender(app).send(stored.messageId, transactionId, recipients, text, parts, subscriptionId)
        }
        if (!accepted) app.messageRepository.failOutgoing(stored.messageId)
        return accepted
    }

    companion object {
        /** Antworten an Buchstaben-Absender ("DHL") oder E-Mail-Adressen kann das Mobilfunknetz nicht zustellen. */
        fun canReply(thread: ThreadEntity?): Boolean {
            val participants = thread?.let { AddressKeys.splitParticipants(it.participants) }.orEmpty()
            return participants.isNotEmpty() && participants.all { AddressKeys.isPhoneKey(it) }
        }

        fun recipientsOf(thread: ThreadEntity): List<String> = AddressKeys.splitParticipants(thread.participants)
    }
}
