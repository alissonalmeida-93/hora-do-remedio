package com.horadoremedio.app.alarm

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.horadoremedio.app.data.local.DatabaseProvider
import com.horadoremedio.app.data.local.SettingsStore
import com.horadoremedio.app.data.local.toDomain
import com.horadoremedio.app.domain.AppMode
import com.horadoremedio.app.domain.ScheduleCalculator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.ZoneId

/**
 * Reschedules AlarmManager only — NEVER starts a foreground service directly from BOOT_COMPLETED
 * to comply with Android 14/15 restrictions.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val allowed = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
        )
        if (action !in allowed) return

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val appCtx = context.applicationContext
                if (action == Intent.ACTION_TIMEZONE_CHANGED) {
                    val tz = ZoneId.systemDefault().id
                    SettingsStore(appCtx).update { it.copy(timezone = tz) }
                    runCatching { AlarmRuntimeBridge.onTimezoneChanged?.invoke(tz) }
                }

                val bridge = AlarmRuntimeBridge.onRescheduleRequested
                if (bridge != null) {
                    bridge.invoke()
                } else {
                    val settings = SettingsStore(appCtx).getSnapshot()
                    val isDemo = settings.appMode == AppMode.LOCAL_DEMO
                    val db = DatabaseProvider.getDatabase(appCtx, isDemo)
                    val meds = db.medicationDao().getAllOnce().map { it.toDomain() }
                    val logs = db.doseLogDao().getAllOnce().map { it.toDomain() }
                    val pauses = db.pausePeriodDao().getAllOnce().map { it.toDomain() }
                    val zoneId = runCatching { ZoneId.of(settings.timezone) }.getOrDefault(ZoneId.systemDefault())
                    val next = ScheduleCalculator.findNextAlarmEpochMs(
                        medications = meds,
                        logs = logs,
                        pausePeriods = pauses,
                        isPaused = settings.isPaused,
                        pausedUntilUtcMs = settings.pausedUntilUtcMs,
                        nowEpochMs = System.currentTimeMillis(),
                        zoneId = zoneId
                    )
                    AlarmScheduler(appCtx).scheduleNextAlarm(next, settings.isPaused)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
