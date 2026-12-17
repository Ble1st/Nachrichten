package de.ble1st.nachrichten.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import de.ble1st.nachrichten.NachrichtenApp
import de.ble1st.nachrichten.R
import de.ble1st.nachrichten.role.DefaultSmsRoleManager
import de.ble1st.nachrichten.telephony.SystemBlockList
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit, onOpenLizenzen: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as NachrichtenApp
    val scope = rememberCoroutineScope()
    val roleManager = remember { DefaultSmsRoleManager(context) }

    var isDefault by remember { mutableStateOf(roleManager.isDefault()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { isDefault = roleManager.isDefault() }

    val roleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        isDefault = roleManager.isDefault()
    }

    val showContent by app.preferences.showNotificationContent.collectAsStateWithLifecycle(initialValue = false)
    val manageBlockedIntent = remember { SystemBlockList(context).manageIntent() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.navigate_back))
                    }
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_default_app)) },
                supportingContent = {
                    Text(
                        if (isDefault) stringResource(R.string.settings_default_app_active) else stringResource(R.string.settings_default_app_inactive),
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            )
            if (!isDefault) {
                Row(modifier = Modifier.padding(start = 16.dp)) {
                    androidx.compose.material3.TextButton(onClick = { roleLauncher.launch(roleManager.createRequestIntent()) }) {
                        Text(stringResource(R.string.onboarding_set_default))
                    }
                }
            }

            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_notification_preview_title)) },
                supportingContent = { Text(stringResource(R.string.settings_notification_preview_body), style = MaterialTheme.typography.bodySmall) },
                trailingContent = {
                    Switch(
                        checked = showContent,
                        onCheckedChange = { checked ->
                            scope.launch { app.preferences.setShowNotificationContent(checked) }
                        },
                    )
                },
            )

            if (manageBlockedIntent != null) {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.settings_blocked_numbers)) },
                    supportingContent = { Text(stringResource(R.string.settings_blocked_numbers_body), style = MaterialTheme.typography.bodySmall) },
                    modifier = Modifier.clickable {
                        runCatching { context.startActivity(manageBlockedIntent) }
                    },
                )
            }

            ListItem(
                headlineContent = { Text(stringResource(R.string.lizenzen_title)) },
                modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenLizenzen),
            )
        }
    }
}
