package de.ble1st.nachrichten.ui.conversation

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import de.ble1st.nachrichten.R
import de.ble1st.nachrichten.data.db.AttachmentEntity
import de.ble1st.nachrichten.data.db.MessageDirection
import de.ble1st.nachrichten.data.db.MessageEntity
import de.ble1st.nachrichten.data.db.MessageStatus

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationScreen(threadId: Long, onBack: () -> Unit) {
    val application = androidx.compose.ui.platform.LocalContext.current.applicationContext as android.app.Application
    val viewModel: ConversationViewModel = viewModel(factory = ConversationViewModel.Factory(application, threadId))

    val messages by viewModel.messages.collectAsState()
    val thread by viewModel.thread.collectAsState()
    var input by remember { mutableStateOf("") }
    var pendingAttachments by remember { mutableStateOf<List<Uri>>(emptyList()) }
    val listState = rememberLazyListState()

    val attachmentPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        pendingAttachments = uris
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(thread?.displayName.orEmpty()) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                    }
                },
            )
        },
        bottomBar = {
            Column {
                if (pendingAttachments.isNotEmpty()) {
                    Text(
                        "${pendingAttachments.size} Anhang/Anhänge ausgewählt",
                        modifier = Modifier.padding(horizontal = 16.dp),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { attachmentPicker.launch("*/*") }) {
                        Icon(Icons.Filled.AttachFile, contentDescription = stringResource(R.string.conversation_attach))
                    }
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text(stringResource(R.string.conversation_input_hint)) },
                    )
                    IconButton(onClick = {
                        if (pendingAttachments.isEmpty()) {
                            viewModel.sendText(input)
                        } else {
                            viewModel.sendWithAttachments(input, pendingAttachments)
                            pendingAttachments = emptyList()
                        }
                        input = ""
                    }) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = stringResource(R.string.conversation_send))
                    }
                }
            }
        },
    ) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(messages, key = { it.id }) { message ->
                MessageBubble(message, attachmentsProvider = { viewModel.attachmentsFor(message.id) })
            }
        }
    }
}

@Composable
private fun MessageBubble(message: MessageEntity, attachmentsProvider: suspend () -> List<AttachmentEntity>) {
    val isOutgoing = message.direction == MessageDirection.OUTGOING
    val context = androidx.compose.ui.platform.LocalContext.current
    var attachments by remember(message.id) { mutableStateOf<List<AttachmentEntity>>(emptyList()) }

    LaunchedEffect(message.id) {
        attachments = attachmentsProvider()
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isOutgoing) Arrangement.End else Arrangement.Start,
    ) {
        Surface(
            color = if (isOutgoing) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.secondaryContainer,
            shape = RoundedCornerShape(
                topStart = 20.dp,
                topEnd = 20.dp,
                bottomStart = if (isOutgoing) 20.dp else 4.dp,
                bottomEnd = if (isOutgoing) 4.dp else 20.dp,
            ),
            modifier = Modifier.widthIn(max = 280.dp),
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                attachments.forEach { attachment ->
                    if (attachment.contentType.startsWith("image/")) {
                        AsyncImage(
                            model = java.io.File(context.filesDir, "attachments/${attachment.relativePath}"),
                            contentDescription = attachment.fileName,
                            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                        )
                    } else {
                        Text(attachment.fileName, style = MaterialTheme.typography.labelMedium)
                    }
                }
                if (message.body.isNotBlank()) {
                    Text(message.body)
                }
                Text(statusLabel(message.status), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun statusLabel(status: MessageStatus): String = when (status) {

    MessageStatus.SENDING -> stringResource(R.string.conversation_status_sending)
    MessageStatus.SENT -> stringResource(R.string.conversation_status_sent)
    MessageStatus.DELIVERED -> stringResource(R.string.conversation_status_delivered)
    MessageStatus.FAILED -> stringResource(R.string.conversation_status_failed)
    MessageStatus.DOWNLOADING -> stringResource(R.string.conversation_status_downloading)
    MessageStatus.RECEIVED -> ""
}
