package de.ble1st.nachrichten

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import de.ble1st.nachrichten.ui.nav.AppNavHost
import de.ble1st.nachrichten.ui.theme.NachrichtenTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val openThreadId = intent?.getLongExtra(EXTRA_OPEN_THREAD_ID, -1L)?.takeIf { it >= 0 }
        setContent {
            NachrichtenTheme {
                AppNavHost(initialThreadId = openThreadId)
            }
        }
    }

    companion object {
        const val EXTRA_OPEN_THREAD_ID = "open_thread_id"
    }
}
