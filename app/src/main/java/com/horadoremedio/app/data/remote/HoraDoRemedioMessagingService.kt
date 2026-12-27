package com.horadoremedio.app.data.remote

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.horadoremedio.app.MainActivity
import com.horadoremedio.app.alarm.AlarmConstants
import com.horadoremedio.app.alarm.AlarmForegroundService
import com.horadoremedio.app.data.SyncWorker
import com.horadoremedio.app.data.local.EncryptedTokenStore

class HoraDoRemedioMessagingService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        EncryptedTokenStore(applicationContext).saveFcmToken(token)
        SyncWorker.enqueueExpedited(applicationContext)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        processIncomingMessage(
            data = message.data,
            fallbackTitle = message.notification?.title,
            fallbackBody = message.notification?.body
        )
    }

    internal fun processIncomingMessage(
        data: Map<String, String>,
        fallbackTitle: String?,
        fallbackBody: String?
    ) {
        AlarmForegroundService.ensureChannels(applicationContext)
        val eventType = data["type"] ?: "GENERIC"
        val title = data["title"] ?: fallbackTitle ?: "Hora do Remédio"
        val body = data["body"] ?: fallbackBody ?: ""
        val caregiverAlertsMuted = com.horadoremedio.app.data.local.SettingsStore(applicationContext)
            .isCaregiverAlertsMutedSync()

        when (eventType) {
            "SYNC_MEDICATIONS", "PAUSE_CHANGED" -> {
                // Show a quiet visible notification so Android doesn't deprioritize future FCM pushes
                showNotification(
                    channelId = AlarmConstants.CHANNEL_SYNC_UPDATES,
                    notificationId = AlarmConstants.NOTIFICATION_ID_SYNC,
                    title = title.ifBlank { "Lista de remédios atualizada" },
                    body = body.ifBlank { "Lista de remédios atualizada pelo cuidador" },
                    priority = NotificationCompat.PRIORITY_LOW
                )
                SyncWorker.enqueueExpedited(applicationContext)
            }
            "DELAYED_DOSE", "SKIPPED_DOSE", "PRN_LOGGED" -> {
                if (!caregiverAlertsMuted) {
                    showNotification(
                        channelId = AlarmConstants.CHANNEL_CAREGIVER_ALERTS,
                        notificationId = AlarmConstants.NOTIFICATION_ID_ALERT_BASE + (System.currentTimeMillis() % 1000).toInt(),
                        title = title,
                        body = body,
                        priority = NotificationCompat.PRIORITY_HIGH
                    )
                }
                SyncWorker.enqueueExpedited(applicationContext)
            }
            else -> {
                if (body.isNotBlank() && !caregiverAlertsMuted) {
                    showNotification(
                        channelId = AlarmConstants.CHANNEL_CAREGIVER_ALERTS,
                        notificationId = AlarmConstants.NOTIFICATION_ID_ALERT_BASE,
                        title = title,
                        body = body,
                        priority = NotificationCompat.PRIORITY_DEFAULT
                    )
                }
            }
        }
    }

    private fun showNotification(
        channelId: String,
        notificationId: Int,
        title: String,
        body: String,
        priority: Int
    ) {
        val openIntent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            applicationContext,
            notificationId,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(applicationContext, channelId)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(priority)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(notificationId, notif)
    }
}
