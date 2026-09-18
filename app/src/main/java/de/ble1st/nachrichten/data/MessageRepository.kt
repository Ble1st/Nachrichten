package de.ble1st.nachrichten.data

import android.content.Context
import androidx.room.withTransaction
import de.ble1st.nachrichten.data.address.AddressKeys
import de.ble1st.nachrichten.data.address.AddressNormalizer
import de.ble1st.nachrichten.data.db.AppDatabase
import de.ble1st.nachrichten.data.db.AttachmentEntity
import de.ble1st.nachrichten.data.db.MessageDirection
import de.ble1st.nachrichten.data.db.MessageEntity
import de.ble1st.nachrichten.data.db.MessageKind
import de.ble1st.nachrichten.data.db.MessageStatus
import de.ble1st.nachrichten.data.db.SmsPartReportEntity
import de.ble1st.nachrichten.data.db.ThreadEntity
import de.ble1st.nachrichten.telephony.mmspdu.MmsPart
import de.ble1st.nachrichten.telephony.mmspdu.MmsRetrieveConf
import kotlinx.coroutines.flow.Flow
import java.io.File

data class StoredMessage(val threadId: Long, val messageId: Long, val threadDisplayName: String)

class MessageRepository(
    private val context: Context,
    private val db: AppDatabase,
    private val contactRepository: ContactRepository,
    private val providerSync: TelephonyProviderSync,
    private val normalizer: AddressNormalizer,
) {
    private val attachmentsDir: File
        get() = File(context.filesDir, "attachments").apply { mkdirs() }

    fun observeThreads(): Flow<List<ThreadEntity>> = db.threadDao().observeThreads()

    fun observeMessages(threadId: Long): Flow<List<MessageEntity>> = db.messageDao().observeMessages(threadId)

    suspend fun getThread(threadId: Long): ThreadEntity? = db.threadDao().getById(threadId)

    suspend fun getOrCreateThreadId(addresses: List<String>): Long = threadFor(addresses).id

    suspend fun attachmentsFor(messageId: Long): List<AttachmentEntity> = db.attachmentDao().forMessage(messageId)

    fun attachmentFile(attachment: AttachmentEntity): File = File(attachmentsDir, attachment.relativePath)

    suspend fun markThreadRead(threadId: Long) = db.threadDao().clearUnread(threadId)

    suspend fun lastSubscriptionId(threadId: Long): Int? = db.messageDao().lastSubscriptionId(threadId)

    private suspend fun threadFor(addresses: List<String>): ThreadEntity {
        val keys = normalizer.keys(addresses)
        require(keys.isNotEmpty()) { "Keine gültige Empfängeradresse" }
        val participants = AddressKeys.participantsKey(keys)
        db.threadDao().findByParticipants(participants)?.let { return it }
        // "+49170…" und "0170…" sollen im selben Thread landen, auch wenn ein Schlüssel ohne
        // Länderkennung entstanden ist (z.B. ohne eingelegte SIM).
        db.threadDao().allParticipants()
            .firstOrNull { AddressKeys.sameParticipantsLoosely(it, participants) }
            ?.let { match -> db.threadDao().findByParticipants(match)?.let { return it } }

        val displayName = keys.map { contactRepository.displayNameFor(it) }.joinToString(", ")
        val insertedId = db.threadDao().insertIgnore(
            ThreadEntity(
                participants = participants,
                displayName = displayName,
                lastMessageSnippet = "",
                lastMessageTimestamp = 0L,
            ),
        )
        // insertedId == -1 bedeutet: der Unique-Index auf "participants" hat den Insert
        // ignoriert, weil ein paralleler Aufruf (z.B. gleichzeitig eingehende SMS/MMS) den
        // Thread zwischen dem findByParticipants() oben und hier bereits angelegt hat.
        val id = if (insertedId != -1L) insertedId else db.threadDao().findByParticipants(participants)!!.id
        return db.threadDao().getById(id)!!
    }

    private suspend fun touchThread(threadId: Long, snippet: String, timestamp: Long, incrementUnread: Boolean) {
        val thread = db.threadDao().getById(threadId) ?: return
        db.threadDao().update(
            thread.copy(
                lastMessageSnippet = snippet,
                lastMessageTimestamp = maxOf(timestamp, thread.lastMessageTimestamp),
                unreadCount = if (incrementUnread) thread.unreadCount + 1 else thread.unreadCount,
            ),
        )
    }

    suspend fun insertIncomingSms(address: String, body: String, receivedAt: Long, sentAt: Long, subscriptionId: Int): StoredMessage {
        val thread = threadFor(listOf(address))
        val messageId = db.messageDao().insert(
            MessageEntity(
                threadId = thread.id,
                kind = MessageKind.SMS,
                direction = MessageDirection.INCOMING,
                status = MessageStatus.RECEIVED,
                address = address,
                body = body,
                timestamp = receivedAt,
                subscriptionId = subscriptionId,
            ),
        )
        touchThread(thread.id, body, receivedAt, incrementUnread = true)
        providerSync.recordIncomingSms(address, body, receivedAt, sentAt, subscriptionId)
        return StoredMessage(thread.id, messageId, thread.displayName)
    }

    suspend fun insertOutgoingSms(address: String, body: String, subscriptionId: Int): StoredMessage {
        val thread = threadFor(listOf(address))
        val timestamp = System.currentTimeMillis()
        val messageId = db.messageDao().insert(
            MessageEntity(
                threadId = thread.id,
                kind = MessageKind.SMS,
                direction = MessageDirection.OUTGOING,
                status = MessageStatus.SENDING,
                address = address,
                body = body,
                timestamp = timestamp,
                subscriptionId = subscriptionId,
            ),
        )
        touchThread(thread.id, body, timestamp, incrementUnread = false)
        return StoredMessage(thread.id, messageId, thread.displayName)
    }

    /** Sendeversuch ist schon vor der Übergabe ans System gescheitert (keine Rückmeldung zu erwarten). */
    suspend fun failOutgoing(messageId: Long) {
        if (db.messageDao().transitionStatus(messageId, MessageStatus.SENDING, MessageStatus.FAILED) == 1) {
            db.smsPartReportDao().deleteFor(messageId)
        }
    }

    suspend fun onSmsPartSent(messageId: Long, partIndex: Int, partCount: Int, success: Boolean) {
        var finalized: MessageEntity? = null
        db.withTransaction {
            val reports = db.smsPartReportDao()
            reports.upsert(SmsPartReportEntity(messageId, SmsPartReportEntity.TYPE_SENT, partIndex, success))
            val sent = SmsPartOutcomes.evaluate(partCount, resultsOf(messageId, SmsPartReportEntity.TYPE_SENT))
            val target = when (sent) {
                PartsOutcome.PENDING -> return@withTransaction
                PartsOutcome.FAILED -> MessageStatus.FAILED
                PartsOutcome.SUCCEEDED -> when (SmsPartOutcomes.evaluate(partCount, resultsOf(messageId, SmsPartReportEntity.TYPE_DELIVERED))) {
                    PartsOutcome.SUCCEEDED -> MessageStatus.DELIVERED
                    PartsOutcome.FAILED -> MessageStatus.FAILED
                    PartsOutcome.PENDING -> MessageStatus.SENT
                }
            }
            if (db.messageDao().transitionStatus(messageId, MessageStatus.SENDING, target) == 1) {
                if (target != MessageStatus.SENT) reports.deleteFor(messageId)
                finalized = db.messageDao().getById(messageId)
            }
        }
        finalized?.let {
            providerSync.recordOutgoingSms(it.address, it.body, it.timestamp, it.subscriptionId, failed = it.status == MessageStatus.FAILED)
        }
    }

    /** Solange noch Sendebestätigungen fehlen (Status SENDING), zieht [onSmsPartSent] den
     * Zustellstatus nach; hier wird nur ein bereits als gesendet markierter Status verfeinert. */
    suspend fun onSmsPartDeliveryReport(messageId: Long, partIndex: Int, partCount: Int, result: DeliveryReportResult) {
        if (result == DeliveryReportResult.PENDING) return
        db.withTransaction {
            val reports = db.smsPartReportDao()
            reports.upsert(
                SmsPartReportEntity(messageId, SmsPartReportEntity.TYPE_DELIVERED, partIndex, result == DeliveryReportResult.DELIVERED),
            )
            val target = when (SmsPartOutcomes.evaluate(partCount, resultsOf(messageId, SmsPartReportEntity.TYPE_DELIVERED))) {
                PartsOutcome.PENDING -> return@withTransaction
                PartsOutcome.SUCCEEDED -> MessageStatus.DELIVERED
                PartsOutcome.FAILED -> MessageStatus.FAILED
            }
            if (db.messageDao().transitionStatus(messageId, MessageStatus.SENT, target) == 1) {
                reports.deleteFor(messageId)
            }
        }
    }

    private suspend fun resultsOf(messageId: Long, type: String): Map<Int, Boolean> =
        db.smsPartReportDao().reports(messageId, type).associate { it.partIndex to it.success }

    suspend fun insertOutgoingMms(
        recipients: List<String>,
        text: String,
        attachments: List<MmsPart>,
        transactionId: String,
        subscriptionId: Int,
    ): StoredMessage {
        val thread = threadFor(recipients)
        val timestamp = System.currentTimeMillis()
        val snippet = snippetFor(text, attachments.size)
        val messageId = db.messageDao().insert(
            MessageEntity(
                threadId = thread.id,
                kind = MessageKind.MMS,
                direction = MessageDirection.OUTGOING,
                status = MessageStatus.SENDING,
                address = thread.participants,
                body = text,
                timestamp = timestamp,
                mmsReferenceId = transactionId,
                subscriptionId = subscriptionId,
            ),
        )
        attachments.forEach { part -> saveAttachment(messageId, part) }
        touchThread(thread.id, snippet, timestamp, incrementUnread = false)
        return StoredMessage(thread.id, messageId, thread.displayName)
    }

    suspend fun finalizeOutgoingMms(messageId: Long, success: Boolean) {
        val target = if (success) MessageStatus.SENT else MessageStatus.FAILED
        if (db.messageDao().transitionStatus(messageId, MessageStatus.SENDING, target) != 1) return
        val message = db.messageDao().getById(messageId) ?: return
        providerSync.recordOutgoingMms(
            recipients = AddressKeys.splitParticipants(message.address),
            parts = providerParts(message),
            timestamp = message.timestamp,
            subscriptionId = message.subscriptionId,
            failed = !success,
        )
    }

    /**
     * Legt den Platzhalter für eine gemeldete, noch nicht geladene MMS an. Mit bekanntem Absender
     * landet er direkt in dessen Unterhaltung; ohne Absender in einem eigenen, eindeutigen
     * Platzhalter-Thread (Schlüssel = Content-Location), damit sich gleichzeitig eingehende MMS
     * keinen Thread teilen. Liefert null, wenn dieselbe MMS schon bekannt ist (wiederholter Push).
     */
    suspend fun insertIncomingMmsPlaceholder(contentLocation: String, from: String?, subscriptionId: Int): Long? {
        if (db.messageDao().findByMmsReference(contentLocation) != null) return null
        val timestamp = System.currentTimeMillis()
        val threadId = if (from != null && normalizer.key(from).isNotEmpty()) {
            threadFor(listOf(from)).id
        } else {
            val pendingKey = AddressKeys.PENDING_PREFIX + contentLocation
            db.threadDao().findByParticipants(pendingKey)?.id
                ?: db.threadDao().upsert(
                    ThreadEntity(participants = pendingKey, displayName = "", lastMessageSnippet = "", lastMessageTimestamp = 0L),
                )
        }
        val messageId = db.messageDao().insert(
            MessageEntity(
                threadId = threadId,
                kind = MessageKind.MMS,
                direction = MessageDirection.INCOMING,
                status = MessageStatus.DOWNLOADING,
                address = from.orEmpty(),
                body = "",
                timestamp = timestamp,
                mmsReferenceId = contentLocation,
                subscriptionId = subscriptionId,
            ),
        )
        touchThread(threadId, SNIPPET_MMS, timestamp, incrementUnread = false)
        return messageId
    }

    suspend fun markDownloadFailed(messageId: Long) {
        if (db.messageDao().transitionStatus(messageId, MessageStatus.DOWNLOADING, MessageStatus.FAILED) != 1) return
        val message = db.messageDao().getById(messageId) ?: return
        touchThread(message.threadId, SNIPPET_MMS_FAILED, message.timestamp, incrementUnread = false)
    }

    /** Setzt eine fehlgeschlagene eingehende MMS zurück auf "wird geladen" und liefert sie zum
     * erneuten Download; null, wenn sie nicht (mehr) wiederholbar ist. */
    suspend fun prepareDownloadRetry(messageId: Long): MessageEntity? {
        val message = db.messageDao().getById(messageId) ?: return null
        if (message.kind != MessageKind.MMS || message.direction != MessageDirection.INCOMING || message.mmsReferenceId == null) return null
        if (db.messageDao().transitionStatus(messageId, MessageStatus.FAILED, MessageStatus.DOWNLOADING) != 1) return null
        touchThread(message.threadId, SNIPPET_MMS, message.timestamp, incrementUnread = false)
        return message.copy(status = MessageStatus.DOWNLOADING)
    }

    suspend fun completeIncomingMms(
        placeholderMessageId: Long,
        retrieveConf: MmsRetrieveConf,
        ownAddresses: List<String>,
    ): StoredMessage? {
        val placeholder = db.messageDao().getById(placeholderMessageId) ?: return null
        val sender = retrieveConf.from?.takeIf { normalizer.key(it).isNotEmpty() } ?: placeholder.address.ifBlank { UNKNOWN_SENDER }
        val participants = AddressKeys.incomingParticipants(
            fromKey = normalizer.key(sender),
            recipientKeys = (retrieveConf.to + retrieveConf.cc).map { normalizer.key(it) },
            ownKeys = ownAddresses.map { normalizer.key(it) },
        )
        val thread = threadFor(participants)
        val text = retrieveConf.text
        val attachments = retrieveConf.attachments

        db.messageDao().update(
            placeholder.copy(
                threadId = thread.id,
                address = sender,
                body = text,
                status = MessageStatus.RECEIVED,
            ),
        )
        attachments.forEach { part -> saveAttachment(placeholderMessageId, part) }
        touchThread(thread.id, snippetFor(text, attachments.size), placeholder.timestamp, incrementUnread = true)

        if (placeholder.threadId != thread.id && db.messageDao().countForThread(placeholder.threadId) == 0) {
            db.threadDao().getById(placeholder.threadId)?.let { db.threadDao().delete(it) }
        }

        val stored = db.messageDao().getById(placeholderMessageId)
        if (stored != null) {
            providerSync.recordIncomingMms(
                from = sender,
                to = retrieveConf.to,
                cc = retrieveConf.cc,
                threadAddresses = AddressKeys.splitParticipants(thread.participants).toSet(),
                subject = retrieveConf.subject,
                parts = providerParts(stored),
                receivedAt = stored.timestamp,
                sentAtSeconds = retrieveConf.date,
                subscriptionId = stored.subscriptionId,
            )
        }
        return StoredMessage(thread.id, placeholderMessageId, thread.displayName)
    }

    private suspend fun providerParts(message: MessageEntity): List<ProviderMmsPart> {
        val textPart = message.body.takeIf { it.isNotEmpty() }?.let { ProviderMmsPart("text/plain", "text_0.txt", text = it) }
        val files = db.attachmentDao().forMessage(message.id).map { attachment ->
            ProviderMmsPart(attachment.contentType, attachment.fileName, file = attachmentFile(attachment))
        }
        return listOfNotNull(textPart) + files
    }

    private fun snippetFor(text: String, attachmentCount: Int): String =
        if (attachmentCount > 0) "$text [$attachmentCount Anhang/Anhänge]".trim() else text

    private suspend fun saveAttachment(messageId: Long, part: MmsPart) {
        val dir = attachmentsDir
        val relativePath = "${messageId}_${sanitizeAttachmentFileName(part.fileName)}"
        val file = File(dir, relativePath)
        // part.fileName stammt bei eingehenden MMS unvalidiert aus dem Content-Location-Header
        // der PDU (siehe MmsPduReader); sanitizeAttachmentFileName() entfernt zwar bereits
        // Pfadanteile/".."/Steuerzeichen, aber ein zusätzlicher Canonical-Path-Vergleich stellt
        // sicher, dass der Anhang unabhängig von künftigen Änderungen nie außerhalb von
        // attachmentsDir landen kann (Path-Traversal-Schutz in Tiefe).
        val canonicalDir = dir.canonicalFile
        val canonicalFile = file.canonicalFile
        if (canonicalFile.parentFile != canonicalDir) {
            throw SecurityException("Unsicherer Anhang-Pfad für Nachricht $messageId")
        }
        file.writeBytes(part.data)
        db.attachmentDao().insert(
            AttachmentEntity(
                messageId = messageId,
                contentType = part.contentType,
                fileName = part.fileName,
                relativePath = relativePath,
                sizeBytes = part.data.size.toLong(),
            ),
        )
    }

    suspend fun deleteThread(threadId: Long) {
        db.threadDao().getById(threadId)?.let { db.threadDao().delete(it) }
    }

    private companion object {
        const val UNKNOWN_SENDER = "Unbekannt"
        const val SNIPPET_MMS = "MMS"
        const val SNIPPET_MMS_FAILED = "MMS konnte nicht geladen werden"
    }
}

/** Reduziert einen (potenziell böswilligen) Anhang-Dateinamen auf einen sicheren Basisnamen:
 * kein Pfadanteil, keine Steuerzeichen/Nullbytes und kein "..", damit daraus gebaute Dateien
 * garantiert innerhalb von attachmentsDir bleiben. Als Top-Level-Funktion (statt Methode auf
 * MessageRepository) direkt ohne Context/DB unit-testbar. */
internal fun sanitizeAttachmentFileName(rawName: String): String {
    val nameOnly = File(rawName).name
    val cleaned = nameOnly.filter { it.code >= 0x20 && it.code != 0x7F }
    val safe = if (cleaned.isBlank() || cleaned == "." || cleaned == ".." || cleaned.contains("..")) {
        ""
    } else {
        cleaned
    }
    return safe.ifBlank { "anhang" }
}
