package de.ble1st.nachrichten.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

enum class MessageDirection { INCOMING, OUTGOING }

enum class MessageStatus { SENDING, SENT, DELIVERED, FAILED, DOWNLOADING, RECEIVED }

enum class MessageKind { SMS, MMS }

@Entity(
    tableName = "threads",
    // Verhindert, dass zwei gleichzeitig eingehende SMS/MMS (Race Condition bei
    // check-then-insert in MessageRepository.threadFor) doppelte Threads für dieselben
    // Teilnehmer anlegen.
    indices = [Index(value = ["participants"], unique = true)],
)
data class ThreadEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Kommagetrennte, normalisierte Telefonnummern der Teilnehmer (ohne uns selbst). */
    val participants: String,
    val displayName: String,
    val lastMessageSnippet: String,
    val lastMessageTimestamp: Long,
    val unreadCount: Int = 0,
)

@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = ThreadEntity::class,
            parentColumns = ["id"],
            childColumns = ["threadId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("threadId")],
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val threadId: Long,
    val kind: MessageKind,
    val direction: MessageDirection,
    val status: MessageStatus,
    val address: String,
    val body: String,
    val timestamp: Long,
    /** Für MMS: Transaktions-ID (Senden) bzw. Content-Location (Empfangen) zur Zuordnung. */
    val mmsReferenceId: String? = null,
)

@Entity(
    tableName = "attachments",
    foreignKeys = [
        ForeignKey(
            entity = MessageEntity::class,
            parentColumns = ["id"],
            childColumns = ["messageId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("messageId")],
)
data class AttachmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val messageId: Long,
    val contentType: String,
    val fileName: String,
    /** Pfad relativ zum App-privaten Anhang-Verzeichnis. */
    val relativePath: String,
    val sizeBytes: Long,
)

@Entity(tableName = "contact_cache")
data class ContactCacheEntity(
    @PrimaryKey val normalizedAddress: String,
    val displayName: String,
)
