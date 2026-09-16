package de.ble1st.nachrichten.role

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Telephony

/** Standard-SMS-App-Status abfragen/anfordern: RoleManager ab API 29, davor der ältere
 * ACTION_CHANGE_DEFAULT-Weg (Android 8/9). */
class DefaultSmsRoleManager(private val context: Context) {
    fun isDefault(): Boolean = Telephony.Sms.getDefaultSmsPackage(context) == context.packageName

    fun createRequestIntent(): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleManager = context.getSystemService(RoleManager::class.java)
            roleManager.createRequestRoleIntent(RoleManager.ROLE_SMS)
        } else {
            Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT).apply {
                putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, context.packageName)
            }
        }
    }
}
