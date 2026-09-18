package de.ble1st.nachrichten.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ThreadDao {
    /** Platzhalter-Threads für MMS ohne bekannten Absender bleiben verborgen, solange sie nur laden;
     * mit fehlgeschlagenem Download erscheinen sie, damit der Nutzer ihn wiederholen kann. */
    @Query(
        """
        SELECT * FROM threads
        WHERE participants NOT LIKE 'pending:%'
           OR EXISTS (SELECT 1 FROM messages WHERE messages.threadId = threads.id AND messages.status = 'FAILED')
        ORDER BY lastMessageTimestamp DESC
        """,
    )
    fun observeThreads(): Flow<List<ThreadEntity>>

    @Query("SELECT * FROM threads WHERE id = :id")
    suspend fun getById(id: Long): ThreadEntity?

    @Query("SELECT * FROM threads WHERE participants = :participants LIMIT 1")
    suspend fun findByParticipants(participants: String): ThreadEntity?

    @Query("SELECT participants FROM threads WHERE participants NOT LIKE 'pending:%'")
    suspend fun allParticipants(): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(thread: ThreadEntity): Long

    /** Für die Race-Condition-Absicherung in MessageRepository.threadFor(): liefert -1 statt
     * den Unique-Index auf "participants" zu verletzen, wenn ein anderer Aufruf den Thread
     * inzwischen bereits angelegt hat (OnConflictStrategy.REPLACE wäre hier gefährlich, weil es
     * den bestehenden Thread inkl. seiner Nachrichten per CASCADE löschen und neu anlegen würde). */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(thread: ThreadEntity): Long

    @Update
    suspend fun update(thread: ThreadEntity)

    @Query("UPDATE threads SET unreadCount = 0 WHERE id = :id")
    suspend fun clearUnread(id: Long)

    @Delete
    suspend fun delete(thread: ThreadEntity)
}

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE threadId = :threadId ORDER BY timestamp ASC")
    fun observeMessages(threadId: Long): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE id = :id")
    suspend fun getById(id: Long): MessageEntity?

    @Query("SELECT * FROM messages WHERE mmsReferenceId = :reference LIMIT 1")
    suspend fun findByMmsReference(reference: String): MessageEntity?

    @Query("SELECT COUNT(*) FROM messages WHERE threadId = :threadId")
    suspend fun countForThread(threadId: Long): Int

    @Query("SELECT subscriptionId FROM messages WHERE threadId = :threadId AND subscriptionId != -1 ORDER BY timestamp DESC LIMIT 1")
    suspend fun lastSubscriptionId(threadId: Long): Int?

    /** Statusübergang nur aus dem erwarteten Ausgangszustand: Die Zeilenanzahl zeigt, ob genau
     * dieser Aufruf den Übergang vollzogen hat (Grundlage für "Provider-Eintrag genau einmal"). */
    @Query("UPDATE messages SET status = :to WHERE id = :id AND status = :from")
    suspend fun transitionStatus(id: Long, from: MessageStatus, to: MessageStatus): Int

    @Insert
    suspend fun insert(message: MessageEntity): Long

    @Update
    suspend fun update(message: MessageEntity)
}

@Dao
interface AttachmentDao {
    @Query("SELECT * FROM attachments WHERE messageId = :messageId")
    suspend fun forMessage(messageId: Long): List<AttachmentEntity>

    @Insert
    suspend fun insert(attachment: AttachmentEntity): Long
}

@Dao
interface SmsPartReportDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(report: SmsPartReportEntity)

    @Query("SELECT * FROM sms_part_reports WHERE messageId = :messageId AND type = :type")
    suspend fun reports(messageId: Long, type: String): List<SmsPartReportEntity>

    @Query("DELETE FROM sms_part_reports WHERE messageId = :messageId")
    suspend fun deleteFor(messageId: Long)
}

@Dao
interface ContactCacheDao {
    @Query("SELECT * FROM contact_cache WHERE normalizedAddress = :address")
    suspend fun find(address: String): ContactCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: ContactCacheEntity)
}
