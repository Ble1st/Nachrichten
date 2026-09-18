package de.ble1st.nachrichten.ui.newmessage

import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.PlatformImeOptions
import android.view.inputmethod.EditorInfo
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.ble1st.nachrichten.NachrichtenApp
import de.ble1st.nachrichten.R
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewMessageScreen(onBack: () -> Unit, onThreadReady: (Long) -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as NachrichtenApp
    val scope = rememberCoroutineScope()

    var address by remember { mutableStateOf("") }

    val contactPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickContact()) { uri ->
        val picked = uri?.let { readPhoneNumber(context, it) } ?: return@rememberLauncherForActivityResult
        address = if (address.isBlank()) picked else address.trimEnd().trimEnd(',', ';') + ", " + picked
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.new_message_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column {
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.new_message_to_hint)) },
                    keyboardOptions = KeyboardOptions(
                        platformImeOptions = PlatformImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING)
                    ),

                    trailingIcon = {
                        IconButton(onClick = { contactPicker.launch(null) }) {
                            Icon(Icons.Filled.Contacts, contentDescription = stringResource(R.string.new_message_pick_contact))
                        }
                    },
                )
            }
            Button(
                enabled = address.isNotBlank(),
                onClick = {
                    scope.launch {
                        val recipients = address.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
                        val threadId = runCatching { app.messageRepository.getOrCreateThreadId(recipients) }.getOrNull()
                            ?: return@launch
                        onThreadReady(threadId)
                    }
                },
            ) {
                Text(stringResource(R.string.onboarding_continue))
            }
        }
    }
}

private fun readPhoneNumber(context: android.content.Context, contactUri: android.net.Uri): String? {
    context.contentResolver.query(contactUri, null, null, null, null)?.use { cursor ->
        if (!cursor.moveToFirst()) return null
        val hasPhoneIndex = cursor.getColumnIndex(ContactsContract.Contacts.HAS_PHONE_NUMBER)
        val idIndex = cursor.getColumnIndex(ContactsContract.Contacts._ID)
        if (hasPhoneIndex < 0 || idIndex < 0) return null
        if (cursor.getInt(hasPhoneIndex) == 0) return null
        val contactId = cursor.getString(idIndex)

        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
            "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID} = ?",
            arrayOf(contactId),
            null,
        )?.use { phones ->
            if (phones.moveToFirst()) {
                return phones.getString(0)
            }
        }
    }
    return null
}
