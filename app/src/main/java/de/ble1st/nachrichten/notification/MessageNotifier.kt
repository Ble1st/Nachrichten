package de.ble1st.nachrichten.notification

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import androidx.core.content.LocusIdCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import de.ble1st.nachrichten.MainActivity
import de.ble1st.nachrichten.NachrichtenApp
import de.ble1st.nachrichten.R
import de.ble1st.nachrichten.settings.NachrichtenPreferences
import de.ble1st.nachrichten.telephony.OutgoingMessages
import kotlinx.coroutines.flow.first

private const val TAG = "MessageNotifier"

/**
 * Benachrichtigungen als echte Android-„Unterhaltungen“: [NotificationCompat.MessagingStyle],
 * langlebige Konversations-Verknüpfung (Shortcut + LocusId) – nur damit landen sie im
 * Unterhaltungs-Bereich, können priorisiert und als Bubble angezeigt werden –, Direktantwort und
 * „Als gelesen markieren“.
 *
 * Härtung:
 *  - Standardmäßig nur der Absendername, nicht der Nachrichtentext, siehe
 *    [NachrichtenPreferences.showNotificationContent].
 *  - Auf dem Sperrbildschirm zusätzlich eine öffentliche Fassung ganz ohne Absender und Text
 *    ([NotificationCompat.Builder.setPublicVersion]) – unabhängig davon, ob der Nutzer systemweit
 *    „vertrauliche Inhalte ausblenden“ eingestellt hat.
 *  - Antworten und Als-gelesen-Markieren verlangen ab Android 12 ein entsperrtes Gerät
 *    ([NotificationCompat.Action.Builder.setAuthenticationRequired]); sonst könnte jeder mit dem
 *    gesperrten Telefon in der Hand im Namen des Besitzers SMS verschicken.
 */
class MessageNotifier(
    private val context: Context,
    private val preferences: NachrichtenPreferences,
) {
    private val app get() = context.applicationContext as NachrichtenApp

    init {
        val manager = ContextCompat.getSystemService(context, NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.notification_channel_messages),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        manager?.createNotificationChannel(channel)
    }

    suspend fun notifyNewMessage(threadId: Long, senderDisplayName: String, body: String) {
        // Suspend statt runBlocking: Aufrufer laufen ohnehin in einer Coroutine (goAsyncIO).
        val showContent = preferences.showNotificationContent.first()
        val thread = app.messageRepository.getThread(threadId)
        val canReply = OutgoingMessages.canReply(thread)
        val sender = senderPerson(threadId, senderDisplayName)

        val style = if (showContent) {
            existingStyle(threadId) ?: NotificationCompat.MessagingStyle(me())
        } else {
            // Ohne Inhaltsvorschau keinen Verlauf mitschleppen – eine Liste aus lauter „Neue
            // Nachricht“-Zeilen hilft niemandem.
            NotificationCompat.MessagingStyle(me())
        }
        style.addMessage(
            if (showContent) body else context.getString(R.string.notification_new_message_generic),
            System.currentTimeMillis(),
            sender,
        )
        publishShortcut(threadId, senderDisplayName, sender)
        post(threadId, buildNotification(threadId, style, canReply, alertOnce = false))
    }

    /** Nach einer Direktantwort: eigene Nachricht anhängen (beendet auch die Lade-Animation der
     * Antwortzeile) bzw. bei Fehler einen Hinweis zeigen. */
    suspend fun onReplied(threadId: Long, text: String, accepted: Boolean) {
        val showContent = preferences.showNotificationContent.first()
        val style = existingStyle(threadId) ?: NotificationCompat.MessagingStyle(me())
        val line = when {
            !accepted -> context.getString(R.string.notification_reply_failed)
            showContent -> text
            else -> context.getString(R.string.notification_reply_sent)
        }
        style.addMessage(line, System.currentTimeMillis(), null as Person?)
        val canReply = OutgoingMessages.canReply(app.messageRepository.getThread(threadId))
        post(threadId, buildNotification(threadId, style, canReply, alertOnce = true))
    }

    fun cancel(threadId: Long) {
        NotificationManagerCompat.from(context).cancel(notificationId(threadId))
    }

    /** Beim Löschen einer Konversation: Benachrichtigung und Verknüpfung dürfen nicht übrig bleiben. */
    fun removeConversation(threadId: Long) {
        cancel(threadId)
        runCatching { ShortcutManagerCompat.removeLongLivedShortcuts(context, listOf(shortcutId(threadId))) }
            .onFailure { Log.w(TAG, "Verknüpfung für Thread $threadId nicht entfernbar", it) }
    }

    private fun buildNotification(
        threadId: Long,
        style: NotificationCompat.MessagingStyle,
        canReply: Boolean,
        alertOnce: Boolean,
    ): Notification {
        val openIntent = MainActivity.openThreadIntent(context, threadId).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            requestCode(threadId, REQUEST_OPEN),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val publicVersion = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_message)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(context.getString(R.string.notification_new_message_generic))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .build()

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_message)
            .setStyle(style)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setShortcutId(shortcutId(threadId))
            .setLocusId(LocusIdCompat(shortcutId(threadId)))
            .setOnlyAlertOnce(alertOnce)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)

        if (canReply) builder.addAction(replyAction(threadId))
        builder.addAction(markReadAction(threadId))
        return builder.build()
    }

    private fun replyAction(threadId: Long): NotificationCompat.Action {
        val remoteInput = RemoteInput.Builder(NotificationActionReceiver.KEY_REPLY_TEXT)
            .setLabel(context.getString(R.string.notification_reply_label))
            .build()
        // MUTABLE ist hier Pflicht: das System trägt den eingegebenen Text in das Intent ein. Das
        // Intent ist explizit auf den eigenen, nicht exportierten Receiver gerichtet – ein Fill-in
        // kann das Ziel nicht umbiegen.
        val pending = PendingIntent.getBroadcast(
            context,
            requestCode(threadId, REQUEST_REPLY),
            NotificationActionReceiver.intent(context, NotificationActionReceiver.ACTION_REPLY, threadId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
        return NotificationCompat.Action.Builder(
            R.drawable.ic_notification_reply,
            context.getString(R.string.notification_reply),
            pending,
        )
            .addRemoteInput(remoteInput)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .setShowsUserInterface(false)
            // Keine vom System generierten Antwortvorschläge: die bräuchten den Nachrichtentext.
            .setAllowGeneratedReplies(false)
            .setAuthenticationRequired(true)
            .build()
    }

    private fun markReadAction(threadId: Long): NotificationCompat.Action {
        val pending = PendingIntent.getBroadcast(
            context,
            requestCode(threadId, REQUEST_MARK_READ),
            NotificationActionReceiver.intent(context, NotificationActionReceiver.ACTION_MARK_READ, threadId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Action.Builder(
            R.drawable.ic_notification_done,
            context.getString(R.string.notification_mark_read),
            pending,
        )
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
            .setShowsUserInterface(false)
            .setAuthenticationRequired(true)
            .build()
    }

    /** Langlebige Konversations-Verknüpfung: Voraussetzung für den „Unterhaltungen“-Bereich. */
    private fun publishShortcut(threadId: Long, displayName: String, person: Person) {
        val label = displayName.ifBlank { context.getString(R.string.conversation_list_unknown_sender) }
        val shortcut = ShortcutInfoCompat.Builder(context, shortcutId(threadId))
            .setShortLabel(label)
            .setLongLived(true)
            .setPerson(person)
            .setLocusId(LocusIdCompat(shortcutId(threadId)))
            .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
            .setCategories(setOf(SHORTCUT_CATEGORY_CONVERSATION))
            .setIntent(
                // Auch hier der nicht exportierte Alias: Der Launcher startet Verknüpfungen mit der
                // Identität dieser App, ein exportierter Einstieg ist dafür nicht nötig.
                MainActivity.openThreadIntent(context, threadId)
                    .setAction(Intent.ACTION_VIEW),
            )
            .build()
        runCatching { ShortcutManagerCompat.pushDynamicShortcut(context, shortcut) }
            .onFailure { Log.w(TAG, "Konversations-Verknüpfung für Thread $threadId nicht veröffentlicht", it) }
    }

    private fun existingStyle(threadId: Long): NotificationCompat.MessagingStyle? {
        val manager = ContextCompat.getSystemService(context, NotificationManager::class.java) ?: return null
        val active = manager.activeNotifications.firstOrNull { it.id == notificationId(threadId) } ?: return null
        return NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(active.notification)
    }

    private fun post(threadId: Long, notification: Notification) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        ) {
            NotificationManagerCompat.from(context).notify(notificationId(threadId), notification)
        } else {
            Log.w(TAG, "POST_NOTIFICATIONS fehlt – Benachrichtigung für Thread $threadId unterdrückt")
        }
    }

    private fun me(): Person = Person.Builder().setName(context.getString(R.string.notification_me)).build()

    private fun senderPerson(threadId: Long, displayName: String): Person = Person.Builder()
        .setName(displayName.ifBlank { context.getString(R.string.conversation_list_unknown_sender) })
        .setKey(shortcutId(threadId))
        .build()

    private fun notificationId(threadId: Long): Int = threadId.toInt()

    private fun requestCode(threadId: Long, kind: Int): Int = (threadId.toInt() shl 2) or kind

    private companion object {
        const val CHANNEL_ID = "messages"
        const val REQUEST_OPEN = 0
        const val REQUEST_REPLY = 1
        const val REQUEST_MARK_READ = 2

        /** Wert von ShortcutInfo.SHORTCUT_CATEGORY_CONVERSATION (API 30), als Literal für minSdk 26. */
        const val SHORTCUT_CATEGORY_CONVERSATION = "android.shortcut.conversation"

        fun shortcutId(threadId: Long) = "thread_$threadId"
    }
}
