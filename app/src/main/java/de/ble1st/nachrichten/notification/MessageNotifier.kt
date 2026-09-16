package de.ble1st.nachrichten.notification

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import de.ble1st.nachrichten.MainActivity
import de.ble1st.nachrichten.R
import de.ble1st.nachrichten.settings.NachrichtenPreferences
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/** Härtung: zeigt standardmäßig nur den Absendernamen, nicht den Nachrichtentext, siehe
 * [NachrichtenPreferences.showNotificationContent]. */
class MessageNotifier(
    private val context: Context,
    private val preferences: NachrichtenPreferences,
) {
    init {
        val manager = ContextCompat.getSystemService(context, NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.notification_channel_messages),
            NotificationManager.IMPORTANCE_HIGH,
        )
        manager?.createNotificationChannel(channel)
    }

    fun notifyNewMessage(threadId: Long, senderDisplayName: String, body: String) {
        val showContent = runBlocking { preferences.showNotificationContent.first() }

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_THREAD_ID, threadId)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            threadId.toInt(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.sym_action_chat)
            .setContentTitle(senderDisplayName)
            .setContentText(
                if (showContent) body else context.getString(R.string.notification_new_message_generic),
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        ) {
            NotificationManagerCompat.from(context).notify(threadId.toInt(), notification)
        }
    }

    private companion object {
        const val CHANNEL_ID = "messages"
    }
}
