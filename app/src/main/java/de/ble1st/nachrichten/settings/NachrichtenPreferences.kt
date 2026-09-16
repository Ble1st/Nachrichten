package de.ble1st.nachrichten.settings

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "nachrichten_settings")

class NachrichtenPreferences(private val context: Context) {
    private val showNotificationContentKey = booleanPreferencesKey("show_notification_content")

    /** Härtung: Standard ist AUS – Benachrichtigungen zeigen nur den Absender, nicht den Text. */
    val showNotificationContent: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[showNotificationContentKey] ?: false
    }

    suspend fun setShowNotificationContent(show: Boolean) {
        context.dataStore.edit { it[showNotificationContentKey] = show }
    }
}
