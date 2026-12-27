package com.horadoremedio.app.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import com.horadoremedio.app.data.local.DatabaseProvider
import com.horadoremedio.app.data.local.SettingsStore
import com.horadoremedio.app.data.local.toDomain
import com.horadoremedio.app.domain.AppMode
import com.horadoremedio.app.domain.ScheduleCalculator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Android 14/15 compliant mediaPlayback foreground service started strictly from AlarmReceiver
 * (or user-triggered test). Rings up to 2 minutes, stops itself cleanly, and schedules the next
 * re-ring 3 minutes later via AlarmManager.setAlarmClock() (capped at 12 cycles).
 */
class AlarmForegroundService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var audioController: AlarmAudioTtsController
    private var wakeLock: android.os.PowerManager.WakeLock? = null
    private var currentCycle = 1
    private var isTestAlarm = false
    private var isRinging = false
    private var stopRunnable: Runnable? = null
    private var lastSummaryTitle: String = "Hora do Remédio"
    private var lastSummaryBody: String = "Toque para abrir e confirmar seus medicamentos."

    override fun onCreate() {
        super.onCreate()
        audioController = AlarmAudioTtsController(this)
        ensureChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            AlarmConstants.ACTION_STOP_ALARM -> {
                stopAllAndFinish()
                return START_NOT_STICKY
            }
            AlarmConstants.ACTION_SILENCE_ALARM -> {
                silenceAlarmKeepPrompt()
                return START_NOT_STICKY
            }
            AlarmConstants.ACTION_REPEAT_SPEECH -> {
                if (isRinging) {
                    audioController.speakNow()
                } else {
                    speakOnceWhileSilenced(intent.getBooleanExtra(AlarmConstants.EXTRA_IS_TEST, false))
                }
                return START_NOT_STICKY
            }
            else -> {
                currentCycle = intent?.getIntExtra(AlarmConstants.EXTRA_CYCLE_NUMBER, 1) ?: 1
                isTestAlarm = intent?.getBooleanExtra(AlarmConstants.EXTRA_IS_TEST, false) ?: false
                startForegroundAndRing()
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundAndRing() {
        isRinging = true
        AlarmRuntimeState.setRinging(true)
        acquireWakeLock()
        val notif = buildAlarmNotification(
            title = if (isTestAlarm) "Teste de alarme" else "Hora do Remédio",
            body = "Toque para abrir e confirmar seus medicamentos."
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                AlarmConstants.NOTIFICATION_ID_ALARM,
                notif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(AlarmConstants.NOTIFICATION_ID_ALARM, notif)
        }

        // T+0 heartbeat immediately when waking from Doze
        if (!isTestAlarm) {
            scope.launch {
                runCatching { AlarmRuntimeBridge.onAlarmTriggeredHeartbeat?.invoke() }
            }
        }

        launchRingingAndLoadAnnouncement()
        scheduleAutoStop()
    }

    private fun launchRingingAndLoadAnnouncement() {
        scope.launch {
            val settings = SettingsStore(applicationContext).getSnapshot()
            if (!isTestAlarm && settings.isEffectivelyPaused()) {
                mainHandler.post { stopAllAndFinish() }
                return@launch
            }
            val isDemo = settings.appMode == AppMode.LOCAL_DEMO
            val db = DatabaseProvider.getDatabase(applicationContext, isDemo)
            val zoneId = runCatching { ZoneId.of(settings.timezone) }.getOrDefault(ZoneId.systemDefault())
            val nowMs = System.currentTimeMillis()
            val clinicalDay = ScheduleCalculator.clinicalDayFor(Instant.ofEpochMilli(nowMs).atZone(zoneId))
            val meds = db.medicationDao().getAllOnce().map { it.toDomain() }
            val logs = db.doseLogDao().getAllOnce().map { it.toDomain() }
            val pauses = db.pausePeriodDao().getAllOnce().map { it.toDomain() }
            val slots = ScheduleCalculator.slotsForClinicalDay(meds, clinicalDay, zoneId)
            val groups = ScheduleCalculator.buildActiveAlarmGroups(slots, logs, nowMs, pauses)

            if (!isTestAlarm && groups.isEmpty()) {
                mainHandler.post { stopAllAndFinish() }
                return@launch
            }

            val announcement = if (isTestAlarm && groups.isEmpty()) {
                "Teste de alarme do Hora do Remédio. O som e a voz estão funcionando perfeitamente."
            } else {
                AlarmAnnouncementFormatter.format(groups)
            }

            val summaryTitle = if (isTestAlarm) {
                "Teste de Alarme — Hora do Remédio"
            } else {
                val count = groups.sumOf { it.items.size }
                "Hora do Remédio ($count pendente${if (count == 1) "" else "s"})"
            }
            val summaryBody = if (groups.isNotEmpty()) {
                groups.joinToString(" • ") { g ->
                    val t = ScheduleCalculator.formatLocalTime(g.scheduledLocalTime)
                    "$t: " + g.items.joinToString(", ") { it.slot.medication.name }
                }
            } else {
                "Toque para ver a tela cheia do alarme."
            }

            mainHandler.post {
                lastSummaryTitle = summaryTitle
                lastSummaryBody = summaryBody
                if (!isRinging) return@post
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(AlarmConstants.NOTIFICATION_ID_ALARM, buildAlarmNotification(summaryTitle, summaryBody))
                audioController.start(announcement, settings.ttsEnabled)
                openAlarmActivityBestEffort()
            }
        }
    }

    private fun speakOnceWhileSilenced(isTest: Boolean) {
        isTestAlarm = isTest
        isRinging = false
        AlarmRuntimeState.setRinging(false)
        val initialNotif = buildSilencedNotification(lastSummaryTitle, lastSummaryBody)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                AlarmConstants.NOTIFICATION_ID_ALARM,
                initialNotif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(AlarmConstants.NOTIFICATION_ID_ALARM, initialNotif)
        }

        scope.launch {
            val settings = SettingsStore(applicationContext).getSnapshot()
            val isDemo = settings.appMode == AppMode.LOCAL_DEMO
            val db = DatabaseProvider.getDatabase(applicationContext, isDemo)
            val zoneId = runCatching { ZoneId.of(settings.timezone) }.getOrDefault(ZoneId.systemDefault())
            val nowMs = System.currentTimeMillis()
            val clinicalDay = ScheduleCalculator.clinicalDayFor(Instant.ofEpochMilli(nowMs).atZone(zoneId))
            val meds = db.medicationDao().getAllOnce().map { it.toDomain() }
            val logs = db.doseLogDao().getAllOnce().map { it.toDomain() }
            val pauses = db.pausePeriodDao().getAllOnce().map { it.toDomain() }
            val slots = ScheduleCalculator.slotsForClinicalDay(meds, clinicalDay, zoneId)
            val groups = ScheduleCalculator.buildActiveAlarmGroups(slots, logs, nowMs, pauses)

            val announcement = if (isTest && groups.isEmpty()) {
                "Teste de alarme do Hora do Remédio. O som e a voz estão funcionando perfeitamente."
            } else {
                AlarmAnnouncementFormatter.format(groups)
            }

            val summaryTitle = if (isTest) {
                "Teste de Alarme — Hora do Remédio"
            } else {
                val count = groups.sumOf { it.items.size }
                "Hora do Remédio ($count pendente${if (count == 1) "" else "s"})"
            }
            val summaryBody = if (groups.isNotEmpty()) {
                groups.joinToString(" • ") { g ->
                    val t = ScheduleCalculator.formatLocalTime(g.scheduledLocalTime)
                    "$t: " + g.items.joinToString(", ") { it.slot.medication.name }
                }
            } else {
                "Toque para ver a tela cheia do alarme."
            }

            mainHandler.post {
                lastSummaryTitle = summaryTitle
                lastSummaryBody = summaryBody
                if (announcement.isBlank()) {
                    stopForeground(STOP_FOREGROUND_DETACH)
                    stopSelf()
                    return@post
                }
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(AlarmConstants.NOTIFICATION_ID_ALARM, buildSilencedNotification(summaryTitle, summaryBody))
                audioController.speakOnce(announcement) {
                    if (!isRinging) {
                        stopForeground(STOP_FOREGROUND_DETACH)
                        stopSelf()
                    }
                }
            }
        }
    }

    private fun openAlarmActivityBestEffort() {
        runCatching {
            val activityIntent = Intent(this, AlarmActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(AlarmConstants.EXTRA_IS_TEST, isTestAlarm)
            }
            startActivity(activityIntent)
        }
    }

    private fun scheduleAutoStop() {
        stopRunnable?.let { mainHandler.removeCallbacks(it) }
        val r = Runnable {
            // Stop audioController strictly on the main thread
            audioController.stop()
            isRinging = false
            AlarmRuntimeState.setRinging(false)
            scope.launch {
                if (!isTestAlarm) {
                    AlarmScheduler(applicationContext).scheduleReRing(currentCycle)
                }
                mainHandler.post {
                    releaseWakeLock()
                    stopForeground(STOP_FOREGROUND_DETACH)
                    stopSelf()
                }
            }
        }
        stopRunnable = r
        mainHandler.postDelayed(r, AlarmConstants.RING_DURATION_MS)
    }

    private fun silenceAlarmKeepPrompt() {
        val wasRinging = isRinging
        isRinging = false
        AlarmRuntimeState.setRinging(false)
        stopRunnable?.let { mainHandler.removeCallbacks(it) }
        audioController.stop()
        releaseWakeLock()
        AlarmScheduler(applicationContext).cancelReRing()
        if (wasRinging) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(
                AlarmConstants.NOTIFICATION_ID_ALARM,
                buildSilencedNotification(lastSummaryTitle, lastSummaryBody)
            )
            stopForeground(STOP_FOREGROUND_DETACH)
        }
        stopSelf()
    }

    private fun stopAllAndFinish() {
        isRinging = false
        AlarmRuntimeState.setRinging(false)
        stopRunnable?.let { mainHandler.removeCallbacks(it) }
        audioController.stop()
        releaseWakeLock()
        AlarmScheduler(applicationContext).cancelReRing()
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(AlarmConstants.NOTIFICATION_ID_ALARM)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun acquireWakeLock() {
        runCatching {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
                wakeLock = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "HoraDoRemedio:AlarmRing")
            }
            wakeLock?.acquire(AlarmConstants.RING_DURATION_MS + 10_000L)
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
    }

    private fun buildAlarmNotification(title: String, body: String): Notification {
        val fullScreenIntent = Intent(this, AlarmActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(AlarmConstants.EXTRA_IS_TEST, isTestAlarm)
        }
        val fullScreenPending = PendingIntent.getActivity(
            this,
            200,
            fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val deleteIntent = Intent(this, AlarmReceiver::class.java).apply {
            action = AlarmConstants.ACTION_NOTIF_DELETED
            putExtra(AlarmConstants.EXTRA_CYCLE_NUMBER, currentCycle)
            putExtra(AlarmConstants.EXTRA_IS_TEST, isTestAlarm)
        }
        val deletePending = PendingIntent.getBroadcast(
            this,
            201,
            deleteIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val silenceIntent = Intent(this, AlarmReceiver::class.java).apply {
            action = AlarmConstants.ACTION_SILENCE_ALARM
        }
        val silencePending = PendingIntent.getBroadcast(
            this,
            202,
            silenceIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, AlarmConstants.CHANNEL_ALARM_URGENT)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(fullScreenPending)
            .setFullScreenIntent(fullScreenPending, true)
            .setDeleteIntent(deletePending)
            .addAction(android.R.drawable.ic_media_play, "ABRIR ALARME", fullScreenPending)
            .addAction(android.R.drawable.ic_lock_silent_mode, "SILENCIAR SOM", silencePending)
            .build()
    }

    private fun buildSilencedNotification(title: String, body: String): Notification {
        val openIntent = Intent(this, AlarmActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(AlarmConstants.EXTRA_IS_TEST, isTestAlarm)
        }
        val openPending = PendingIntent.getActivity(
            this,
            200,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, AlarmConstants.CHANNEL_ALARM_URGENT)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("$title • Som desligado")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setSilent(true)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(openPending)
            .addAction(android.R.drawable.ic_menu_view, "CONFIRMAR REMÉDIOS", openPending)
            .build()
    }

    override fun onDestroy() {
        isRinging = false
        AlarmRuntimeState.setRinging(false)
        stopRunnable?.let { mainHandler.removeCallbacks(it) }
        audioController.stop()
        releaseWakeLock()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        fun silenceAlarm(context: Context) {
            AlarmRuntimeState.setRinging(false)
            AlarmScheduler(context.applicationContext).cancelReRing()
            val silenceIntent = Intent(context, AlarmForegroundService::class.java).apply {
                action = AlarmConstants.ACTION_SILENCE_ALARM
            }
            runCatching { context.startService(silenceIntent) }
        }

        fun stopService(context: Context) {
            AlarmRuntimeState.setRinging(false)
            AlarmScheduler(context.applicationContext).cancelReRing()
            val stopIntent = Intent(context, AlarmForegroundService::class.java).apply {
                action = AlarmConstants.ACTION_STOP_ALARM
            }
            runCatching { context.startService(stopIntent) }
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(AlarmConstants.NOTIFICATION_ID_ALARM)
        }

        fun ensureChannels(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(AlarmConstants.CHANNEL_ALARM_URGENT) == null) {
                val alarmChannel = NotificationChannel(
                    AlarmConstants.CHANNEL_ALARM_URGENT,
                    "Alarmes de Medicamentos",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Despertador urgente para horários de medicamentos"
                    setSound(null, null) // Audio managed explicitly by AlarmAudioTtsController
                    enableVibration(true)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                    setBypassDnd(true)
                }
                nm.createNotificationChannel(alarmChannel)
            }
            if (nm.getNotificationChannel(AlarmConstants.CHANNEL_CAREGIVER_ALERTS) == null) {
                val alertChannel = NotificationChannel(
                    AlarmConstants.CHANNEL_CAREGIVER_ALERTS,
                    "Alertas de Cuidador",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Doses atrasadas, puladas ou uso de remédio se necessário"
                    enableVibration(true)
                }
                nm.createNotificationChannel(alertChannel)
            }
            if (nm.getNotificationChannel(AlarmConstants.CHANNEL_SYNC_UPDATES) == null) {
                val syncChannel = NotificationChannel(
                    AlarmConstants.CHANNEL_SYNC_UPDATES,
                    "Atualizações de Lista",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Avisos discretos quando a lista de remédios é atualizada"
                }
                nm.createNotificationChannel(syncChannel)
            }
        }
    }
}
