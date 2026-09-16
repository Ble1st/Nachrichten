package de.ble1st.nachrichten.telephony

import android.content.BroadcastReceiver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** BroadcastReceiver.onReceive() muss synchron zurückkehren, unsere Verarbeitung braucht aber
 * Datenbankzugriffe (suspend). goAsync() hält den Prozess am Leben, bis pendingResult.finish()
 * aufgerufen wird. */
fun BroadcastReceiver.goAsyncIO(block: suspend () -> Unit) {
    val pendingResult = goAsync()
    CoroutineScope(Dispatchers.IO).launch {
        try {
            block()
        } finally {
            pendingResult.finish()
        }
    }
}
