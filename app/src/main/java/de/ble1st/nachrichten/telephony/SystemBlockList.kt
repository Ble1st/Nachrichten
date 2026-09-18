package de.ble1st.nachrichten.telephony

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.provider.BlockedNumberContract
import android.telecom.TelecomManager

/**
 * Bewusst keine eigene Filterlogik: Nummern landen in der systemweiten Sperrliste, die das
 * Telefonie-System schon vor der Zustellung an die SMS-App (und für Anrufe) auswertet. Schreiben
 * dürfen dort nur Standard-SMS- und Telefon-App.
 */
class SystemBlockList(private val context: Context) {
    fun isAvailable(): Boolean = runCatching { BlockedNumberContract.canCurrentUserBlockNumbers(context) }.getOrDefault(false)

    fun isBlocked(address: String): Boolean = runCatching { BlockedNumberContract.isBlocked(context, address) }.getOrDefault(false)

    fun block(address: String): Boolean = runCatching {
        val values = ContentValues().apply { put(BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER, address) }
        context.contentResolver.insert(BlockedNumberContract.BlockedNumbers.CONTENT_URI, values) != null
    }.getOrDefault(false)

    fun unblock(address: String): Boolean = runCatching { BlockedNumberContract.unblock(context, address) > 0 }.getOrDefault(false)

    fun manageIntent(): Intent? = runCatching {
        context.getSystemService(TelecomManager::class.java)?.createManageBlockedNumbersIntent()
    }.getOrNull()
}
