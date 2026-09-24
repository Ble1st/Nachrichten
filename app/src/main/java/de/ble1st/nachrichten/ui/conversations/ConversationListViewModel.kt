package de.ble1st.nachrichten.ui.conversations

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.ble1st.nachrichten.NachrichtenApp
import de.ble1st.nachrichten.data.db.ThreadEntity
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ConversationListViewModel(application: Application) : AndroidViewModel(application) {
    private val app get() = getApplication<NachrichtenApp>()

    val threads: StateFlow<List<ThreadEntity>> = app.messageRepository.observeThreads()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun deleteThread(threadId: Long) {
        viewModelScope.launch {
            app.messageRepository.deleteThread(threadId)
            app.notifier.removeConversation(threadId)
        }
    }
}
