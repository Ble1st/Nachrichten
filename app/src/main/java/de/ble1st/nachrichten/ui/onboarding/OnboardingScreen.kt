package de.ble1st.nachrichten.ui.onboarding

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import de.ble1st.nachrichten.R
import de.ble1st.nachrichten.role.DefaultSmsRoleManager

private val requiredPermissions: List<String>
    get() = buildList {
        add(Manifest.permission.SEND_SMS)
        add(Manifest.permission.RECEIVE_SMS)
        add(Manifest.permission.READ_SMS)
        add(Manifest.permission.RECEIVE_MMS)
        add(Manifest.permission.READ_CONTACTS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

@Composable
fun OnboardingScreen(onReady: () -> Unit) {
    val context = LocalContext.current
    val roleManager = remember { DefaultSmsRoleManager(context) }

    var isDefault by remember { mutableStateOf(roleManager.isDefault()) }
    var permissionsGranted by remember { mutableStateOf(hasAllPermissions(context)) }

    val roleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        isDefault = roleManager.isDefault()
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permissionsGranted = hasAllPermissions(context)
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        isDefault = roleManager.isDefault()
        permissionsGranted = hasAllPermissions(context)
    }

    LaunchedEffect(isDefault, permissionsGranted) {
        if (isDefault && permissionsGranted) onReady()
    }

    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.Start,
        ) {
            Text(stringResource(R.string.onboarding_title), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.onboarding_body), style = MaterialTheme.typography.bodyMedium)

            StatusRow(done = isDefault, label = stringResource(R.string.settings_default_app))
            if (!isDefault) {
                Button(onClick = { roleLauncher.launch(roleManager.createRequestIntent()) }) {
                    Text(stringResource(R.string.onboarding_set_default))
                }
            }

            Text(stringResource(R.string.onboarding_permissions_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.onboarding_permissions_body), style = MaterialTheme.typography.bodyMedium)
            StatusRow(done = permissionsGranted, label = stringResource(R.string.onboarding_permissions_title))
            if (!permissionsGranted) {
                Button(onClick = { permissionLauncher.launch(requiredPermissions.toTypedArray()) }) {
                    Text(stringResource(R.string.onboarding_grant_permissions))
                }
            }
        }
    }
}

@Composable
private fun StatusRow(done: Boolean, label: String) {
    Row {
        Icon(
            imageVector = if (done) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
            contentDescription = null,
        )
        Text(label, modifier = Modifier.padding(start = 8.dp))
    }
}

private fun hasAllPermissions(context: android.content.Context): Boolean =
    requiredPermissions.all {
        androidx.core.content.ContextCompat.checkSelfPermission(context, it) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }
