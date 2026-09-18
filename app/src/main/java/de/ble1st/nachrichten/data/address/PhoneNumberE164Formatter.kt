package de.ble1st.nachrichten.data.address

import android.content.Context
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import java.util.Locale

/** Das Land der SIM zuerst: Beim Roaming würde das Netzland nationale Nummern falsch deuten.
 * Liefert null für ungültige Nummern (z.B. Kurzwahlen), die dann ohne Länderkennung bleiben. */
class PhoneNumberE164Formatter(private val context: Context) {
    fun format(number: String): String? {
        val iso = countryIso() ?: return null
        return runCatching { PhoneNumberUtils.formatNumberToE164(number, iso) }.getOrNull()
    }

    private fun countryIso(): String? {
        val telephony = context.getSystemService(TelephonyManager::class.java)
        return listOf(telephony?.simCountryIso, telephony?.networkCountryIso, Locale.getDefault().country)
            .firstOrNull { !it.isNullOrBlank() }
            ?.uppercase(Locale.ROOT)
    }
}
