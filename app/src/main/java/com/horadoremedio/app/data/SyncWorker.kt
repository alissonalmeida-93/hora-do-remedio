package com.horadoremedio.app.data

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.horadoremedio.app.alarm.AlarmRuntimeBridge
import java.util.concurrent.TimeUnit

class SyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return runCatching {
            val app = applicationContext as? SyncProvider
            if (app != null) {
                app.medicationRepository.syncNow()
            } else {
                AlarmRuntimeBridge.onRescheduleRequested?.invoke()
            }
            Result.success()
        }.getOrElse {
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }

    interface SyncProvider {
        val medicationRepository: MedicationRepository
    }

    companion object {
        private const val WORK_PERIODIC = "hora_remedio_periodic_sync"
        private const val WORK_EXPEDITED = "hora_remedio_expedited_sync"

        fun schedulePeriodic(context: Context) {
            runCatching {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
                val req = PeriodicWorkRequestBuilder<SyncWorker>(30, TimeUnit.MINUTES)
                    .setConstraints(constraints)
                    .build()
                WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                    WORK_PERIODIC,
                    ExistingPeriodicWorkPolicy.UPDATE,
                    req
                )
            }
        }

        fun enqueueExpedited(context: Context) {
            runCatching {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
                val req = OneTimeWorkRequestBuilder<SyncWorker>()
                    .setConstraints(constraints)
                    .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                    .build()
                WorkManager.getInstance(context).enqueueUniqueWork(
                    WORK_EXPEDITED,
                    ExistingWorkPolicy.REPLACE,
                    req
                )
            }
        }
    }
}
