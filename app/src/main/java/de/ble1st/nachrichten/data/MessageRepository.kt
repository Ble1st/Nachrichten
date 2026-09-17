package de.ble1st.nachrichten.data

import android.content.Context
import de.ble1st.nachrichten.data.db.AppDatabase
import de.ble1st.nachrichten.data.db.AttachmentEntity
import de.ble1st.nachrichten.data.db.MessageDirection
import de.ble1st.nachrichten.data.db.MessageEntity
import de.ble1st.nachrichten.data.db.MessageKind
import de.ble1st.nachrichten.data.db.MessageStatus
import de.ble1st.nachrichten.data.db.ThreadEntity
import de.ble1st.nachrichten.telephony.mmspdu.MmsPart
import kotlinx.coroutines.flow.Flow
import java.io.File

class MessageRepository(
    private val context: Context,
    private val db: AppDatabase,
    private val contactRepository: ContactRepository,
    private val providerSync: TelephonyProviderSync,
) {
    private val attachmentsDir: File
        get() = File(context.filesDir, "attachments").apply { mkdirs() }

    fun observeThreads(): Flow<List<ThreadEntity>> = db.threadDao().observeThreads()

    fun observeMessages(threadId: Long): Flow<List<MessageEntity>> = db.messageDao().observeMessages(threadId)

    suspend fun getThread(threadId: Long): ThreadEntity? = db.threadDao().getById(threadId)

    suspend fun getOrCreateThreadId(address: String): Long = threadFor(address).id

    suspend fun attachmentsFor(messageId: Long): List<AttachmentEntity> = db.attachmentDao().forMessage(messageId)

    fun attachmentFile(attachment: AttachmentEntity): File = File(attachmentsDir, attachment.relativePath)

    suspend fun markThreadRead(threadId: Long) = db.threadDao().clearUnread(threadId)

    private suspend fun threadFor(address: String): ThreadEntity {
        val normalized = normalizeAddress(address)
        db.threadDao().findByParticipants(normalized)?.let { return it }
        val displayName = contactRepository.displayNameFor(address)
        val insertedId = db.threadDao().insertIgnore(
            ThreadEntity(
                participants = normalized,
                displayName = displayName,
                lastMessageSnippet = "",
                lastMessageTimestamp = 0L,
            ),
        )
        // insertedId == -1 bedeutet: der Unique-Index auf "participants" hat den Insert
        // ignoriert, weil ein paralleler Aufruf (z.B. gleichzeitig eingehende SMS/MMS) den
        // Thread zwischen dem findByParticipants() oben und hier bereits angelegt hat.
        val id = if (insertedId != -1L) insertedId else db.threadDao().findByParticipants(normalized)!!.id
        return db.threadDao().getById(id)!!
    }

    private suspend fun touchThread(thread: ThreadEntity, snippet: String, timestamp: Long, incrementUnread: Boolean) {
        db.threadDao().upsert(
            thread.copy(
                lastMessageSnippet = snippet,
                lastMessageTimestamp = timestamp,
                unreadCount = if (incrementUnread) thread.unreadCount + 1 else thread.unreadCount,
            ),
        )
    }

    suspend fun insertIncomingSms(address: String, body: String, timestamp: Long): Pair<Long, Long> {
        val thread = threadFor(address)
        val messageId = db.messageDao().insert(
            MessageEntity(
                threadId = thread.id,
                kind = MessageKind.SMS,
                direction = MessageDirection.INCOMING,
                status = MessageStatus.RECEIVED,
                address = address,
                body = body,
                timestamp = timestamp,
            ),
        )
        touchThread(thread, body, timestamp, incrementUnread = true)
        providerSync.recordIncoming(address, body, timestamp)
        return thread.id to messageId
    }

    suspend fun insertOutgoingSms(address: String, body: String): Pair<Long, Long> {
        val thread = threadFor(address)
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
            ),
        )
        touchThread(thread, body, timestamp, incrementUnread = false)
        return thread.id to messageId
    }

    suspend fun updateMessageStatus(messageId: Long, status: MessageStatus) {
        db.messageDao().getById(messageId)?.let { db.messageDao().update(it.copy(status = status)) }
        if (status == MessageStatus.SENT || status == MessageStatus.DELIVERED) {
            db.messageDao().getById(messageId)?.let { providerSync.recordOutgoing(it.address, it.body, it.timestamp) }
        }
    }

    suspend fun insertOutgoingMmsPlaceholder(recipients: List<String>, text: String, attachmentCount: Int, transactionId: String): Pair<Long, Long> {
        val primaryAddress = recipients.first()
        val thread = threadFor(primaryAddress)
        val timestamp = System.currentTimeMillis()
        val snippet = if (attachmentCount > 0) "$text [$attachmentCount Anhang/Anhänge]" else text
        val messageId = db.messageDao().insert(
            MessageEntity(
                threadId = thread.id,
                kind = MessageKind.MMS,
                direction = MessageDirection.OUTGOING,
                status = MessageStatus.SENDING,
                address = primaryAddress,
                body = text,
                timestamp = timestamp,
                mmsReferenceId = transactionId,
            ),
        )
        touchThread(thread, snippet, timestamp, incrementUnread = false)
        return thread.id to messageId
    }

    /** Bis die heruntergeladene m-retrieve-conf den echten Absender liefert, hängt die Nachricht
     * an einem eigenen, garantiert eindeutigen Platzhalter-Thread (Schlüssel = Content-Location,
     * NICHT über [normalizeAddress] normalisiert) statt an einem gemeinsamen "Unbekannt"-Thread –
     * sonst würden mehrere gleichzeitig eingehende MMS sich einen Platzhalter teilen. */
    suspend fun insertIncomingMmsPlaceholder(contentLocation: String): Long {
        val pendingKey = "pending:$contentLocation"
        val pendingThreadId = db.threadDao().findByParticipants(pendingKey)?.id
            ?: db.threadDao().upsert(
                ThreadEntity(
                    participants = pendingKey,
                    displayName = "",
                    lastMessageSnippet = "",
                    lastMessageTimestamp = 0L,
                ),
            )
        return db.messageDao().insert(
            MessageEntity(
                threadId = pendingThreadId,
                kind = MessageKind.MMS,
                direction = MessageDirection.INCOMING,
                status = MessageStatus.DOWNLOADING,
                address = "",
                body = "",
                timestamp = System.currentTimeMillis(),
                mmsReferenceId = contentLocation,
            ),
        )
    }

    suspend fun completeIncomingMms(
        placeholderMessageId: Long,
        from: String?,
        text: String,
        parts: List<MmsPart>,
    ): Pair<Long, Long> {
        val address = from ?: "Unbekannt"
        val thread = threadFor(address)
        val timestamp = System.currentTimeMillis()

        val message = db.messageDao().getById(placeholderMessageId)
        val pendingThreadId = message?.threadId
        val updated = message?.copy(
            threadId = thread.id,
            address = address,
            body = text,
            status = MessageStatus.RECEIVED,
            timestamp = timestamp,
        )
        if (updated != null) {
            db.messageDao().update(updated)
        }

        val nonTextParts = parts.filterNot { it.contentType.startsWith("text/") }
        nonTextParts.forEach { part -> saveAttachment(placeholderMessageId, part) }

        val snippet = if (nonTextParts.isNotEmpty()) "$text [${nonTextParts.size} Anhang/Anhänge]" else text
        touchThread(thread, snippet, timestamp, incrementUnread = true)

        if (pendingThreadId != null && pendingThreadId != thread.id && db.messageDao().countForThread(pendingThreadId) == 0) {
            db.threadDao().getById(pendingThreadId)?.let { db.threadDao().delete(it) }
        }

        return thread.id to placeholderMessageId
    }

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

    suspend fun saveOutgoingAttachment(messageId: Long, part: MmsPart) = saveAttachment(messageId, part)

    private fun normalizeAddress(address: String): String = address.filter { it.isDigit() || it == '+' }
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
