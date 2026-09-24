package de.ble1st.nachrichten

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import de.ble1st.nachrichten.launch.ComposeIntentParser
import de.ble1st.nachrichten.launch.LaunchRequest
import de.ble1st.nachrichten.launch.ThreadLaunchPolicy
import de.ble1st.nachrichten.ui.nav.AppNavHost
import de.ble1st.nachrichten.ui.theme.NachrichtenTheme

class MainActivity : ComponentActivity() {
    /** Noch nicht abgearbeiteter Auftrag aus dem Start-/Folge-Intent, siehe [AppNavHost]. */
    private var pendingLaunch by mutableStateOf<LaunchRequest?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (BuildConfig.SECURE_WINDOW) {
            // Keine Nachrichteninhalte in der Übersicht der zuletzt genutzten Apps, in Screenshots
            // oder Bildschirmaufnahmen. Im Debug-Build aus, siehe build.gradle.kts.
            window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        }
        enableEdgeToEdge()
        // Nach einer Neuerstellung (Drehen, Prozess-Neustart) wurde der Intent bereits verarbeitet –
        // ihn erneut auszuwerten, würde dieselbe Konversation ein zweites Mal öffnen.
        if (savedInstanceState == null) pendingLaunch = launchRequestFrom(intent)
        setContent {
            NachrichtenTheme {
                AppNavHost(launchRequest = pendingLaunch, onLaunchHandled = { pendingLaunch = null })
            }
        }
    }

    /** singleTop: Tippen auf eine Benachrichtigung oder „SMS senden“ aus einer anderen App landet bei
     * laufender App hier statt in onCreate – früher wurde das stillschweigend ignoriert. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingLaunch = launchRequestFrom(intent)
    }

    private fun launchRequestFrom(intent: Intent?): LaunchRequest? {
        if (intent == null) return null
        val threadExtra = if (intent.hasExtra(EXTRA_OPEN_THREAD_ID)) intent.getLongExtra(EXTRA_OPEN_THREAD_ID, -1L) else null
        val threadDecision = ThreadLaunchPolicy.decide(intent.component?.className, threadExtra)
        if (threadDecision is ThreadLaunchPolicy.Decision.Rejected) {
            // Fremde App (oder falscher eigener Einstieg) wollte eine Unterhaltung öffnen – verworfen.
            // Ein eventuell zusätzlich enthaltener SENDTO/SEND-Auftrag wird unten normal ausgewertet.
            Log.w(TAG, "Thread-Extra über ${threadDecision.componentClassName} ignoriert – nur über ${ThreadLaunchPolicy.OPEN_THREAD_ALIAS} erlaubt")
        }
        val request = when {
            threadDecision is ThreadLaunchPolicy.Decision.Accept -> LaunchRequest.OpenThread(threadDecision.threadId)
            intent.action == Intent.ACTION_SENDTO -> ComposeIntentParser.fromSendTo(
                scheme = intent.data?.scheme,
                encodedSchemeSpecificPart = intent.data?.encodedSchemeSpecificPart,
                extraSmsBody = intent.getCharSequenceExtra(EXTRA_SMS_BODY)?.toString(),
                extraText = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString(),
            )
            intent.action == Intent.ACTION_SEND && intent.type == "text/plain" ->
                ComposeIntentParser.fromSend(intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString())
            else -> null
        }
        Log.d(TAG, "Intent ${intent.action} → ${request?.javaClass?.simpleName ?: "kein Auftrag"}")
        return request
    }

    companion object {
        private const val TAG = "MainActivity"
        const val EXTRA_OPEN_THREAD_ID = "open_thread_id"

        /** Intent, der eine Unterhaltung öffnet – zielt auf den nicht exportierten Alias, weil
         * MainActivity das Thread-Extra nur von dort annimmt (siehe [ThreadLaunchPolicy]). */
        fun openThreadIntent(context: Context, threadId: Long): Intent =
            Intent().setClassName(context, ThreadLaunchPolicy.OPEN_THREAD_ALIAS)
                .putExtra(EXTRA_OPEN_THREAD_ID, threadId)

        /** Inoffizielles, aber von praktisch allen SMS-Apps verstandenes Extra für den Vorbefüll-Text. */
        private const val EXTRA_SMS_BODY = "sms_body"
    }
}
