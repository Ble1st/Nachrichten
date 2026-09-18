package de.ble1st.nachrichten.telephony

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat

data class SimOption(val subscriptionId: Int, val label: String)

const val NO_SUBSCRIPTION = SubscriptionManager.INVALID_SUBSCRIPTION_ID

/**
 * Android bietet keinen berechtigungsfreien Weg, die aktiven SIMs aufzuzählen:
 * getActiveSubscriptionInfoList() verlangt READ_PHONE_STATE und liefert ohne sie eine leere Liste.
 * Die Berechtigung wird deshalb nur auf Geräten mit mehreren SIM-Slots und erst bei Bedarf
 * angefragt; ohne sie sendet die App über die vom System festgelegte SMS-SIM.
 */
class SimSubscriptions(private val context: Context) {
    fun isMultiSimDevice(): Boolean {
        val telephony = context.getSystemService(TelephonyManager::class.java) ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            telephony.activeModemCount > 1
        } else {
            @Suppress("DEPRECATION")
            telephony.phoneCount > 1
        }
    }

    fun hasPhoneStatePermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun activeSims(): List<SimOption> {
        if (!hasPhoneStatePermission()) return emptyList()
        val subscriptions = context.getSystemService(SubscriptionManager::class.java) ?: return emptyList()
        return runCatching { subscriptions.activeSubscriptionInfoList.orEmpty() }.getOrDefault(emptyList())
            .sortedBy { it.simSlotIndex }
            .map { info ->
                val name = info.displayName?.toString()?.takeIf { it.isNotBlank() }
                SimOption(info.subscriptionId, "SIM ${info.simSlotIndex + 1}" + (name?.let { " · $it" } ?: ""))
            }
    }
}

fun subscriptionIdFrom(intent: Intent): Int =
    intent.getIntExtra(SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX, intent.getIntExtra("subscription", NO_SUBSCRIPTION))

/** Vor Android 12 ist SmsManager kein System-Service – getSystemService() liefert dort null. */
fun smsManagerFor(context: Context, subscriptionId: Int): SmsManager {
    val specific = subscriptionId != NO_SUBSCRIPTION
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val manager = context.getSystemService(SmsManager::class.java)
        if (specific) manager.createForSubscriptionId(subscriptionId) else manager
    } else {
        @Suppress("DEPRECATION")
        if (specific) SmsManager.getSmsManagerForSubscriptionId(subscriptionId) else SmsManager.getDefault()
    }
}

/** Eigene Rufnummern, soweit die SIM sie kennt (READ_SMS genügt). Viele SIMs liefern nichts – dann
 * greift in [de.ble1st.nachrichten.data.address.AddressKeys.incomingParticipants] die Regel
 * "einziger Empfänger = dieses Gerät". */
class OwnNumbers(private val context: Context) {
    @SuppressLint("MissingPermission", "HardwareIds")
    fun addresses(): List<String> {
        val telephony = context.getSystemService(TelephonyManager::class.java) ?: return emptyList()
        val subscriptionIds = SimSubscriptions(context).activeSims().map { it.subscriptionId }
        val managers = if (subscriptionIds.isEmpty()) listOf(telephony) else subscriptionIds.map { telephony.createForSubscriptionId(it) }
        return managers.mapNotNull { manager ->
            runCatching {
                @Suppress("DEPRECATION")
                manager.line1Number
            }.getOrNull()?.takeIf { it.isNotBlank() }
        }.distinct()
    }
}
