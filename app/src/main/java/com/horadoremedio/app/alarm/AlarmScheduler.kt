package com.horadoremedio.app.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.horadoremedio.app.MainActivity

class AlarmScheduler(private val context: Context) {

    private val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    private fun mainPendingIntent(): PendingIntent {
        val showIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            REQ_SHOW,
            showIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun receiverPendingIntent(action: String, requestCode: Int, cycleNumber: Int = 1, isTest: Boolean = false): PendingIntent {
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            this.action = action
            putExtra(AlarmConstants.EXTRA_CYCLE_NUMBER, cycleNumber)
            putExtra(AlarmConstants.EXTRA_IS_TEST, isTest)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun canScheduleExact(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else {
            true
        }
    }

    /**
     * Schedules ONLY the next unique upcoming timestamp via setAlarmClock() so Android
     * wakes reliably from Doze/lock screen and never hits the 500-alarm limit.
     * Always clears stale re-ring alarms. Cancels all alarms only when pause is indefinite
     * or nextTriggerEpochMs is null (allowing timed Hospital Pauses to schedule auto-resume).
     */
    fun scheduleNextAlarm(
        nextTriggerEpochMs: Long?,
        isPaused: Boolean,
        isIndefinitePause: Boolean = isPaused
    ) {
        cancelAlarmIntent(AlarmConstants.ACTION_RERING, REQ_RERING)
        if (isIndefinitePause || nextTriggerEpochMs == null) {
            cancelAlarmIntent(AlarmConstants.ACTION_RING, REQ_NEXT_ALARM)
            return
        }
        cancelAlarmIntent(AlarmConstants.ACTION_RING, REQ_NEXT_ALARM)
        setExactAlarmClock(
            triggerAtMs = nextTriggerEpochMs,
            operation = receiverPendingIntent(AlarmConstants.ACTION_RING, REQ_NEXT_ALARM, cycleNumber = 1)
        )
    }

    /**
     * Schedules the next re-ring 3 minutes after stopping AlarmForegroundService,
     * capped at MAX_RERING_CYCLES (12 cycles ~ 60 min) to avoid draining battery overnight.
     */
    fun scheduleReRing(cycleNumber: Int, nowEpochMs: Long = System.currentTimeMillis()): Boolean {
        if (cycleNumber >= AlarmConstants.MAX_RERING_CYCLES) {
            cancelAlarmIntent(AlarmConstants.ACTION_RERING, REQ_RERING)
            return false
        }
        val nextTrigger = nowEpochMs + AlarmConstants.PAUSE_BETWEEN_RINGS_MS
        setExactAlarmClock(
            triggerAtMs = nextTrigger,
            operation = receiverPendingIntent(AlarmConstants.ACTION_RERING, REQ_RERING, cycleNumber = cycleNumber + 1)
        )
        return true
    }

    fun scheduleTestAlarmIn5Seconds(nowEpochMs: Long = System.currentTimeMillis()) {
        val trigger = nowEpochMs + 5_000L
        setExactAlarmClock(
            triggerAtMs = trigger,
            operation = receiverPendingIntent(AlarmConstants.ACTION_TEST_ALARM, REQ_TEST_ALARM, cycleNumber = 1, isTest = true)
        )
    }

    fun cancelReRing() {
        cancelAlarmIntent(AlarmConstants.ACTION_RERING, REQ_RERING)
    }

    fun cancelAllAlarms() {
        cancelAlarmIntent(AlarmConstants.ACTION_RING, REQ_NEXT_ALARM)
        cancelAlarmIntent(AlarmConstants.ACTION_RERING, REQ_RERING)
        cancelAlarmIntent(AlarmConstants.ACTION_TEST_ALARM, REQ_TEST_ALARM)
    }

    private fun cancelAlarmIntent(action: String, requestCode: Int) {
        val intent = Intent(context, AlarmReceiver::class.java).apply { this.action = action }
        val existing = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (existing != null) {
            alarmManager.cancel(existing)
            existing.cancel()
        }
    }

    private fun setExactAlarmClock(triggerAtMs: Long, operation: PendingIntent) {
        if (canScheduleExact()) {
            try {
                val info = AlarmManager.AlarmClockInfo(triggerAtMs, mainPendingIntent())
                alarmManager.setAlarmClock(info, operation)
                return
            } catch (_: SecurityException) {
                // Fallback if user revoked exact alarm mid-flight
            }
        }
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, operation)
    }

    companion object {
        private const val REQ_SHOW = 100
        private const val REQ_NEXT_ALARM = 101
        private const val REQ_RERING = 102
        private const val REQ_TEST_ALARM = 103
    }
}
