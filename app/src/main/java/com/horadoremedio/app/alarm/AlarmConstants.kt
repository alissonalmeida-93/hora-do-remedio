package com.horadoremedio.app.alarm

object AlarmConstants {
    const val CHANNEL_ALARM_URGENT = "alarm_urgent_v1"
    const val CHANNEL_CAREGIVER_ALERTS = "caregiver_alerts_v1"
    const val CHANNEL_SYNC_UPDATES = "sync_updates_v1"

    const val NOTIFICATION_ID_ALARM = 1001
    const val NOTIFICATION_ID_SYNC = 1002
    const val NOTIFICATION_ID_ALERT_BASE = 2000

    const val ACTION_RING = "com.horadoremedio.app.ACTION_RING"
    const val ACTION_RERING = "com.horadoremedio.app.ACTION_RERING"
    const val ACTION_STOP_ALARM = "com.horadoremedio.app.ACTION_STOP_ALARM"
    const val ACTION_SILENCE_ALARM = "com.horadoremedio.app.ACTION_SILENCE_ALARM"
    const val ACTION_REPEAT_SPEECH = "com.horadoremedio.app.ACTION_REPEAT_SPEECH"
    const val ACTION_NOTIF_DELETED = "com.horadoremedio.app.ACTION_NOTIF_DELETED"
    const val ACTION_TEST_ALARM = "com.horadoremedio.app.ACTION_TEST_ALARM"

    const val EXTRA_CYCLE_NUMBER = "extra_cycle_number"
    const val EXTRA_IS_TEST = "extra_is_test"

    const val MAX_RERING_CYCLES = 12
    const val RING_DURATION_MS = 120_000L       // 2 minutes ringing
    const val PAUSE_BETWEEN_RINGS_MS = 180_000L // 3 minutes paused
    const val MAX_SNOOZES = 3
}

object AlarmRuntimeState {
    private val _isRinging = kotlinx.coroutines.flow.MutableStateFlow(false)
    val isRinging: kotlinx.coroutines.flow.StateFlow<Boolean> = _isRinging

    fun setRinging(ringing: Boolean) {
        _isRinging.value = ringing
    }
}

/**
 * Lightweight bridge populated by HoraDoRemedioApp so AlarmForegroundService, AlarmActivity,
 * and BootReceiver can trigger T+0 heartbeats, dose sync persistence, and full reschedules.
 */
object AlarmRuntimeBridge {
    @Volatile
    var onAlarmTriggeredHeartbeat: (suspend () -> Unit)? = null

    @Volatile
    var onRescheduleRequested: (suspend () -> Unit)? = null

    @Volatile
    var onTimezoneChanged: (suspend (String) -> Unit)? = null

    @Volatile
    var onDoseLogRecorded: (suspend (com.horadoremedio.app.domain.DoseLog) -> Unit)? = null
}
