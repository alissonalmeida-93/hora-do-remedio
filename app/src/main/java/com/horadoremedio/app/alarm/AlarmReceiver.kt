package com.horadoremedio.app.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import androidx.core.content.ContextCompat
import com.horadoremedio.app.data.local.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class AlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val cycle = intent.getIntExtra(AlarmConstants.EXTRA_CYCLE_NUMBER, 1)
        val isTest = intent.getBooleanExtra(AlarmConstants.EXTRA_IS_TEST, false)

        if (action == AlarmConstants.ACTION_STOP_ALARM) {
            AlarmForegroundService.stopService(context)
            return
        }
        if (action == AlarmConstants.ACTION_SILENCE_ALARM) {
            AlarmForegroundService.silenceAlarm(context)
            return
        }

        val pendingResult = goAsync()
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HoraDoRemedio:AlarmWake")
        wakeLock.acquire(10_000L)

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val settings = SettingsStore(context.applicationContext).getSnapshot()
                if (!isTest && settings.isEffectivelyPaused()) {
                    return@launch
                }
                // On swipe-away while unacknowledged or scheduled ring, re-launch foreground service
                val serviceIntent = Intent(context.applicationContext, AlarmForegroundService::class.java).apply {
                    this.action = action
                    putExtra(AlarmConstants.EXTRA_CYCLE_NUMBER, cycle)
                    putExtra(AlarmConstants.EXTRA_IS_TEST, isTest)
                }
                ContextCompat.startForegroundService(context.applicationContext, serviceIntent)
            } finally {
                if (wakeLock.isHeld) wakeLock.release()
                pendingResult.finish()
            }
        }
    }
}
