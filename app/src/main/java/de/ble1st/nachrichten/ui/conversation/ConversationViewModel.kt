package de.ble1st.nachrichten.ui.conversation

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import de.ble1st.nachrichten.NachrichtenApp
import de.ble1st.nachrichten.R
import de.ble1st.nachrichten.data.address.AddressKeys
import de.ble1st.nachrichten.data.db.AttachmentEntity
import de.ble1st.nachrichten.data.db.MessageEntity
import de.ble1st.nachrichten.data.db.ThreadEntity
import de.ble1st.nachrichten.telephony.AttachmentPreparation
import de.ble1st.nachrichten.telephony.AttachmentPreparer
import de.ble1st.nachrichten.telephony.MmsDownloader
import de.ble1st.nachrichten.telephony.MmsSender
import de.ble1st.nachrichten.telephony.NO_SUBSCRIPTION
import de.ble1st.nachrichten.telephony.SimOption
import de.ble1st.nachrichten.telephony.SimSubscriptions
import de.ble1st.nachrichten.telephony.SmsSender
import de.ble1st.nachrichten.telephony.SystemBlockList
import de.ble1st.nachrichten.telephony.maxMmsMessageBytes
import de.ble1st.nachrichten.telephony.mmspdu.MmsPart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

data class BlockState(val available: Boolean = false, val blocked: Boolean = false)

class ConversationViewModel(application: Application, private val threadId: Long) : AndroidViewModel(application) {
    private val app get() = getApplication<NachrichtenApp>()
    private val sims = SimSubscriptions(application)
    private val blockList = SystemBlockList(application)

    val messages: StateFlow<List<MessageEntity>> = app.messageRepository.observeMessages(threadId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _thread = MutableStateFlow<ThreadEntity?>(null)
    val thread: StateFlow<ThreadEntity?> = _thread.asStateFlow()

    private val _simOptions = MutableStateFlow<List<SimOption>>(emptyList())
    val simOptions: StateFlow<List<SimOption>> = _simOptions.asStateFlow()

    private val _selectedSubscriptionId = MutableStateFlow(NO_SUBSCRIPTION)
    val selectedSubscriptionId: StateFlow<Int> = _selectedSubscriptionId.asStateFlow()

    /** Mehrere SIM-Slots, aber ohne READ_PHONE_STATE nicht aufzählbar: die Auswahl fragt erst dann. */
    val simPermissionNeeded: Boolean get() = sims.isMultiSimDevice() && !sims.hasPhoneStatePermission()

    private val _sendError = MutableStateFlow<String?>(null)
    val sendError: StateFlow<String?> = _sendError.asStateFlow()

    private val _blockState = MutableStateFlow(BlockState())
    val blockState: StateFlow<BlockState> = _blockState.asStateFlow()

    init {
        viewModelScope.launch {
            app.messageRepository.markThreadRead(threadId)
            val loaded = app.messageRepository.getThread(threadId)
            _thread.value = loaded
            _selectedSubscriptionId.value = app.messageRepository.lastSubscriptionId(threadId) ?: NO_SUBSCRIPTION
            refreshSims()
            refreshBlockState(loaded)
        }
    }

    /** Antworten an Buchstaben-Absender ("DHL") oder E-Mail-Adressen kann das Mobilfunknetz nicht zustellen. */
    fun canReply(thread: ThreadEntity?): Boolean {
        val participants = thread?.let { AddressKeys.splitParticipants(it.participants) }.orEmpty()
        return participants.isNotEmpty() && participants.all { AddressKeys.isPhoneKey(it) }
    }

    fun refreshSims() {
        viewModelScope.launch {
            val options = withContext(Dispatchers.IO) { sims.activeSims() }
            _simOptions.value = options
            if (options.none { it.subscriptionId == _selectedSubscriptionId.value }) {
                _selectedSubscriptionId.value = NO_SUBSCRIPTION
            }
        }
    }

    fun selectNextSim() {
        val options = _simOptions.value
        if (options.isEmpty()) return
        val current = options.indexOfFirst { it.subscriptionId == _selectedSubscriptionId.value }
        _selectedSubscriptionId.value = options[(current + 1) % options.size].subscriptionId
    }

    fun dismissError() {
        _sendError.value = null
    }

    fun sendText(text: String) {
        if (text.isBlank()) return
        val thread = _thread.value ?: return
        if (!canReply(thread)) return
        val recipients = AddressKeys.splitParticipants(thread.participants)
        val subscriptionId = _selectedSubscriptionId.value
        _sendError.value = null
        viewModelScope.launch {
            if (recipients.size > 1) {
                sendMms(recipients, text, emptyList(), subscriptionId)
                return@launch
            }
            val address = recipients.single()
            val stored = app.messageRepository.insertOutgoingSms(address, text, subscriptionId)
            val accepted = withContext(Dispatchers.IO) { SmsSender(app).send(stored.messageId, address, text, subscriptionId) }
            if (!accepted) {
                app.messageRepository.failOutgoing(stored.messageId)
                _sendError.value = app.getString(R.string.error_send_failed)
            }
        }
    }

    fun sendWithAttachments(text: String, attachmentUris: List<Uri>) {
        val thread = _thread.value ?: return
        if (!canReply(thread)) return
        val recipients = AddressKeys.splitParticipants(thread.participants)
        val subscriptionId = _selectedSubscriptionId.value
        _sendError.value = null
        viewModelScope.launch {
            val preparation = withContext(Dispatchers.IO) {
                AttachmentPreparer(app).prepare(attachmentUris, text, maxMmsMessageBytes(app, subscriptionId))
            }
            when (preparation) {
                is AttachmentPreparation.TooLarge -> _sendError.value = app.getString(R.string.error_attachment_too_large, preparation.name)
                is AttachmentPreparation.Unreadable -> _sendError.value = app.getString(R.string.error_attachment_unreadable, preparation.name)
                is AttachmentPreparation.Ready -> sendMms(recipients, text, preparation.parts, subscriptionId)
            }
        }
    }

    private suspend fun sendMms(recipients: List<String>, text: String, parts: List<MmsPart>, subscriptionId: Int) {
        val transactionId = UUID.randomUUID().toString()
        val stored = app.messageRepository.insertOutgoingMms(recipients, text, parts, transactionId, subscriptionId)
        val accepted = withContext(Dispatchers.IO) {
            MmsSender(app).send(stored.messageId, transactionId, recipients, text, parts, subscriptionId)
        }
        if (!accepted) {
            app.messageRepository.failOutgoing(stored.messageId)
            _sendError.value = app.getString(R.string.error_send_failed)
        }
    }

    fun retryDownload(messageId: Long) {
        viewModelScope.launch {
            val message = app.messageRepository.prepareDownloadRetry(messageId) ?: return@launch
            val contentLocation = message.mmsReferenceId ?: return@launch
            val started = withContext(Dispatchers.IO) {
                MmsDownloader(app).download(messageId, contentLocation, message.subscriptionId)
            }
            if (!started) app.messageRepository.markDownloadFailed(messageId)
        }
    }

    fun toggleBlocked() {
        val address = singleParticipant(_thread.value) ?: return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                if (blockList.isBlocked(address)) blockList.unblock(address) else blockList.block(address)
            }
            refreshBlockState(_thread.value)
        }
    }

    private suspend fun refreshBlockState(thread: ThreadEntity?) {
        val address = singleParticipant(thread)
        _blockState.value = withContext(Dispatchers.IO) {
            if (address == null || !blockList.isAvailable()) BlockState() else BlockState(available = true, blocked = blockList.isBlocked(address))
        }
    }

    private fun singleParticipant(thread: ThreadEntity?): String? =
        thread?.let { AddressKeys.splitParticipants(it.participants) }?.singleOrNull()
            ?.takeUnless { it.startsWith(AddressKeys.PENDING_PREFIX) }

    suspend fun attachmentsFor(messageId: Long): List<AttachmentEntity> = app.messageRepository.attachmentsFor(messageId)

    class Factory(private val application: Application, private val threadId: Long) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
            return ConversationViewModel(application, threadId) as T
        }
    }
}
