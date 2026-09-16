package de.ble1st.nachrichten.ui.conversation

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import de.ble1st.nachrichten.NachrichtenApp
import de.ble1st.nachrichten.data.db.AttachmentEntity
import de.ble1st.nachrichten.data.db.MessageEntity
import de.ble1st.nachrichten.data.db.ThreadEntity
import de.ble1st.nachrichten.telephony.MmsSender
import de.ble1st.nachrichten.telephony.SmsSender
import de.ble1st.nachrichten.telephony.mmspdu.MmsPart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ConversationViewModel(application: Application, private val threadId: Long) : AndroidViewModel(application) {
    private val app get() = getApplication<NachrichtenApp>()

    val messages: StateFlow<List<MessageEntity>> = app.messageRepository.observeMessages(threadId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _thread = MutableStateFlow<ThreadEntity?>(null)
    val thread: StateFlow<ThreadEntity?> = _thread.asStateFlow()

    init {
        viewModelScope.launch {
            app.messageRepository.markThreadRead(threadId)
            _thread.value = app.messageRepository.getThread(threadId)
        }
    }

    fun sendText(text: String) {
        if (text.isBlank()) return
        val thread = _thread.value ?: return
        val address = thread.participants
        viewModelScope.launch {
            val (_, messageId) = app.messageRepository.insertOutgoingSms(address, text)
            SmsSender(app).send(messageId, address, text)
        }
    }

    fun sendWithAttachments(text: String, attachmentUris: List<Uri>) {
        val thread = _thread.value ?: return
        val address = thread.participants
        val transactionId = java.util.UUID.randomUUID().toString()
        viewModelScope.launch {
            val parts = attachmentUris.mapNotNull { uri -> readAttachment(uri) }
            val (_, messageId) = app.messageRepository.insertOutgoingMmsPlaceholder(
                recipients = listOf(address),
                text = text,
                attachmentCount = parts.size,
                transactionId = transactionId,
            )
            parts.forEach { part -> app.messageRepository.saveOutgoingAttachment(messageId, part) }
            MmsSender(app).send(messageId, transactionId, listOf(address), text, parts)
        }
    }

    suspend fun attachmentsFor(messageId: Long): List<AttachmentEntity> = app.messageRepository.attachmentsFor(messageId)

    private fun readAttachment(uri: Uri): MmsPart? {
        val resolver = app.contentResolver
        val type = resolver.getType(uri) ?: "application/octet-stream"
        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
        val name = uri.lastPathSegment ?: "anhang"
        return MmsPart(type, name, bytes)
    }

    class Factory(private val application: Application, private val threadId: Long) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
            return ConversationViewModel(application, threadId) as T
        }
    }
}
