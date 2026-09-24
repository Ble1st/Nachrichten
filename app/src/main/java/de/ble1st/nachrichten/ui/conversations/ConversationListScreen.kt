package de.ble1st.nachrichten.ui.conversations

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.ble1st.nachrichten.R
import de.ble1st.nachrichten.data.db.ThreadEntity
import de.ble1st.nachrichten.ui.theme.NachrichtenTheme
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationListScreen(
    onOpenThread: (Long) -> Unit,
    onNewMessage: () -> Unit,
    onOpenSettings: () -> Unit,
    selectedThreadId: Long? = null,
    onThreadDeleted: (Long) -> Unit = {},
    viewModel: ConversationListViewModel = viewModel(),
) {
    val threads by viewModel.threads.collectAsStateWithLifecycle()
    // Wischen löscht nicht mehr sofort die ganze Unterhaltung – ein versehentlicher Wisch war
    // vorher unwiderruflich. Stattdessen Rückfrage; die Zeile springt zurück.
    var pendingDeleteId by rememberSaveable { mutableStateOf<Long?>(null) }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text(stringResource(R.string.conversation_list_title)) },
                actions = {
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.settings_title))
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onNewMessage,
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text(stringResource(R.string.conversation_list_new)) },
            )
        },
    ) { padding ->
        if (threads.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center,
            ) {
                Text(stringResource(R.string.conversation_list_empty), style = MaterialTheme.typography.bodyLarge)
            }
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize().padding(padding)) {
                items(threads, key = { it.id }) { thread ->
                    val dismissState = rememberSwipeToDismissBoxState()
                    // Gewischt → Rückfrage öffnen und die Zeile zurückspringen lassen; gelöscht wird
                    // erst nach Bestätigung im Dialog.
                    LaunchedEffect(dismissState.currentValue) {
                        if (dismissState.currentValue != SwipeToDismissBoxValue.Settled) {
                            pendingDeleteId = thread.id
                            dismissState.reset()
                        }
                    }
                    val deleteLabel = stringResource(R.string.conversation_delete)
                    SwipeToDismissBox(
                        state = dismissState,
                        modifier = Modifier.semantics {
                            // Wischgesten sind mit TalkBack kaum ausführbar – Löschen gibt es deshalb
                            // zusätzlich als Bedienhilfen-Aktion („Aktionen“-Menü).
                            customActions = listOf(CustomAccessibilityAction(deleteLabel) { pendingDeleteId = thread.id; true })
                        },
                        backgroundContent = {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(MaterialTheme.colorScheme.errorContainer)
                                    .padding(horizontal = 20.dp),
                                contentAlignment = Alignment.CenterEnd,
                            ) {
                                Icon(
                                    Icons.Filled.Delete,
                                    contentDescription = deleteLabel,
                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                )
                            }
                        },
                        content = {
                            ThreadRow(
                                thread,
                                selected = thread.id == selectedThreadId,
                                onClick = { onOpenThread(thread.id) },
                            )
                        },
                    )
                }
            }
        }
    }

    pendingDeleteId?.let { id ->
        val name = threads.firstOrNull { it.id == id }?.displayName.orEmpty()
            .ifBlank { stringResource(R.string.conversation_list_unknown_sender) }
        AlertDialog(
            onDismissRequest = { pendingDeleteId = null },
            title = { Text(stringResource(R.string.conversation_delete_confirm_title)) },
            text = { Text(stringResource(R.string.conversation_delete_confirm_body, name)) },
            confirmButton = {
                TextButton(onClick = {
                    pendingDeleteId = null
                    viewModel.deleteThread(id)
                    onThreadDeleted(id)
                }) { Text(stringResource(R.string.conversation_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteId = null }) { Text(stringResource(R.string.dialog_cancel)) }
            },
        )
    }
}

@Composable
private fun ThreadRow(thread: ThreadEntity, selected: Boolean, onClick: () -> Unit) {
    val name = thread.displayName.ifBlank { stringResource(R.string.conversation_list_unknown_sender) }
    val unreadDescription = if (thread.unreadCount > 0) {
        pluralStringResource(R.plurals.conversation_unread, thread.unreadCount, thread.unreadCount)
    } else {
        null
    }
    ListItem(
        colors = if (selected) {
            ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
        } else {
            ListItemDefaults.colors()
        },
        leadingContent = {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Person,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        headlineContent = {
            Text(name, fontWeight = if (thread.unreadCount > 0) FontWeight.Bold else FontWeight.Normal)
        },
        supportingContent = {
            Text(thread.lastMessageSnippet, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        trailingContent = {
            Column(horizontalAlignment = Alignment.End) {
                if (thread.lastMessageTimestamp > 0) {
                    Text(
                        DateFormat.getDateInstance(DateFormat.SHORT).format(Date(thread.lastMessageTimestamp)),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                if (unreadDescription != null) {
                    // Eine nackte „3“ liest TalkBack ohne Zusammenhang vor – daher mit Beschreibung.
                    Badge(modifier = Modifier.padding(top = 4.dp).clearAndSetSemantics { contentDescription = unreadDescription }) {
                        Text(thread.unreadCount.toString())
                    }
                }
            }
        },
        modifier = Modifier
            .semantics { this.selected = selected }
            .clickable(role = Role.Button, onClick = onClick),
    )
}

@Preview(showBackground = true)
@Preview(showBackground = true, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES, fontScale = 1.5f)
@Composable
private fun ThreadRowPreview() {
    NachrichtenTheme(dynamicColor = false) {
        Column {
            ThreadRow(
                ThreadEntity(id = 1, participants = "+491701234", displayName = "Anna", lastMessageSnippet = "Bis gleich!", lastMessageTimestamp = 1_758_600_000_000, unreadCount = 2),
                selected = false,
                onClick = {},
            )
            ThreadRow(
                ThreadEntity(id = 2, participants = "DHL", displayName = "", lastMessageSnippet = "Ihr Paket kommt heute zwischen 10 und 14 Uhr an.", lastMessageTimestamp = 1_758_500_000_000),
                selected = true,
                onClick = {},
            )
        }
    }
}
