package com.horadoremedio.app

import android.app.Application
import com.horadoremedio.app.alarm.AlarmForegroundService
import com.horadoremedio.app.alarm.AlarmRuntimeBridge
import com.horadoremedio.app.data.MedicationRepository
import com.horadoremedio.app.data.SyncWorker
import com.horadoremedio.app.data.local.EncryptedTokenStore
import com.horadoremedio.app.data.local.LocalPhotoStore
import com.horadoremedio.app.data.local.SettingsStore
import com.horadoremedio.app.data.remote.FcmHelper
import com.horadoremedio.app.domain.AppMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class HoraDoRemedioApp : Application(), SyncWorker.SyncProvider {

    override lateinit var medicationRepository: MedicationRepository
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        AlarmForegroundService.ensureChannels(this)

        val settingsStore = SettingsStore(this)
        val tokenStore = EncryptedTokenStore(this)
        val photoStore = LocalPhotoStore(this)

        medicationRepository = MedicationRepository(
            context = this,
            settingsStore = settingsStore,
            tokenStore = tokenStore,
            photoStore = photoStore
        )

        // Wire AlarmForegroundService, AlarmActivity, and BootReceiver hooks
        AlarmRuntimeBridge.onAlarmTriggeredHeartbeat = {
            medicationRepository.sendHeartbeat()
        }
        AlarmRuntimeBridge.onRescheduleRequested = {
            medicationRepository.rescheduleLocalAlarms()
        }
        AlarmRuntimeBridge.onTimezoneChanged = { tz ->
            medicationRepository.updateTimezone(tz)
        }
        AlarmRuntimeBridge.onDoseLogRecorded = { log ->
            medicationRepository.recordDoseLog(log)
        }

        // Safely capture FCM token if Firebase was configured via google-services.json
        FcmHelper.fetchAndSaveTokenIfAvailable(this) {
            appScope.launch { medicationRepository.sendHeartbeat() }
        }

        // Start Realtime + periodic WorkManager sync when already paired in Cloud mode
        appScope.launch {
            val s = settingsStore.getSnapshot()
            if (s.onboardingCompleted && s.appMode != AppMode.LOCAL_DEMO && s.familyId.isNotBlank()) {
                medicationRepository.realtimeClient.start(s.familyId)
                SyncWorker.schedulePeriodic(this@HoraDoRemedioApp)
            }
            medicationRepository.rescheduleLocalAlarms()
        }
    }
}
