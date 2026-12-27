package com.horadoremedio.app

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.horadoremedio.app.alarm.AlarmActivity
import com.horadoremedio.app.domain.ActorRole
import com.horadoremedio.app.domain.AppMode
import com.horadoremedio.app.domain.ScheduleCalculator
import com.horadoremedio.app.domain.ScheduleType
import com.horadoremedio.app.ui.MainViewModel
import com.horadoremedio.app.ui.caregiver.CaregiverScaffold
import com.horadoremedio.app.ui.onboarding.OnboardingScreen
import com.horadoremedio.app.ui.patient.PatientHomeScreen
import com.horadoremedio.app.ui.theme.HoraDoRemedioTheme
import java.time.Instant
import java.time.ZoneId

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            HoraDoRemedioTheme {
                val context = LocalContext.current
                val state by viewModel.uiState.collectAsState()

                if (!state.loaded) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                    return@HoraDoRemedioTheme
                }

                val isDemo = state.settings.appMode == AppMode.LOCAL_DEMO
                val showOnboarding = !state.settings.onboardingCompleted ||
                    state.settings.appMode == AppMode.UNSET ||
                    state.showPairingInOnboarding

                val actingAsPatient = state.settings.appMode == AppMode.PATIENT ||
                    (isDemo && !state.settings.demoActiveRoleIsCaregiver)
                val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current

                // Auto-route directly to AlarmActivity whenever unacknowledged due alarms exist while STARTED
                LaunchedEffect(state.hasActiveDueAlarm, actingAsPatient, state.settings.isPaused, state.settings.pausedUntilUtcMs) {
                    val isStarted = lifecycleOwner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
                    if (isStarted && actingAsPatient && state.hasActiveDueAlarm &&
                        !state.settings.isEffectivelyPaused(state.nowEpochMs) && state.settings.onboardingCompleted
                    ) {
                        context.startActivity(
                            Intent(context, AlarmActivity::class.java).apply {
                                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
                            }
                        )
                    }
                }

                val prnMeds = remember(state.medications) {
                    state.medications.filter { it.isActive && it.scheduleType == ScheduleType.PRN }
                }
                val latestPrnByMed = remember(state.prnLogs) {
                    state.prnLogs.groupBy { it.medicationId }.mapValues { (_, list) -> list.maxBy { it.takenAtUtcMs } }
                }
                val zoneId = remember(state.settings.timezone) {
                    runCatching { ZoneId.of(state.settings.timezone) }.getOrDefault(ZoneId.systemDefault())
                }
                val todayPrnLogs = remember(state.prnLogs, state.nowEpochMs, zoneId) {
                    val today = ScheduleCalculator.clinicalDayFor(Instant.ofEpochMilli(state.nowEpochMs).atZone(zoneId))
                    state.prnLogs.filter {
                        ScheduleCalculator.clinicalDayFor(Instant.ofEpochMilli(it.takenAtUtcMs).atZone(zoneId)) == today
                    }
                }

                when {
                    showOnboarding -> {
                        OnboardingScreen(
                            settings = state.settings,
                            isBusy = state.isBusy,
                            errorMessage = state.errorMessage,
                            generatedPairing = state.generatedPairingCode,
                            onStartDemo = viewModel::startLocalDemo,
                            onSetupPatient = viewModel::setupPatientCloud,
                            onReclaimPatient = viewModel::reclaimPatient,
                            onJoinCaregiver = viewModel::joinCaregiver,
                            onSaveCloudConfig = viewModel::saveCloudConfig,
                            onPatientFinishToHome = viewModel::clearOnboardingPairingCode,
                            onClearError = viewModel::clearError
                        )
                    }
                    actingAsPatient -> {
                        PatientHomeScreen(
                            settings = state.settings,
                            timeline = state.todayTimeline,
                            prnMedications = prnMeds,
                            latestPrnByMedId = latestPrnByMed,
                            nowEpochMs = state.nowEpochMs,
                            pairingCode = state.generatedPairingCode,
                            updateState = state.updateState,
                            errorMessage = state.errorMessage,
                            onClearError = viewModel::clearError,
                            onLogPrn = { med, note -> viewModel.logPrn(med, note, ActorRole.PATIENT) },
                            onToggleTts = viewModel::toggleTts,
                            onSetSnoozeMinutes = viewModel::setSnoozeMinutes,
                            onUpdatePatientName = viewModel::updatePatientName,
                            onActivatePause = viewModel::activateHospitalPause,
                            onResumePause = viewModel::resumeHospitalPause,
                            onGeneratePairingCode = viewModel::generatePairingCode,
                            onTestAlarm5s = {
                                viewModel.testAlarmIn5Seconds()
                                Toast.makeText(context, "Alarme de teste agendado para daqui a 5 segundos!", Toast.LENGTH_LONG).show()
                            },
                            onSwitchDemoToCaregiver = { viewModel.switchDemoRole(true) },
                            onSaveCloudConfig = viewModel::saveCloudConfig,
                            onCheckUpdates = { viewModel.checkForUpdates(silent = false) },
                            onStartUpdateDownload = viewModel::downloadAndInstallUpdate,
                            onOpenInstallPermission = viewModel::openInstallPermissionSettings,
                            onInstallDownloaded = viewModel::retryLaunchInstall,
                            onDismissUpdateBanner = viewModel::dismissUpdateBanner,
                            onUnpair = viewModel::unpair,
                            onOpenPendingAlarm = {
                                context.startActivity(
                                    Intent(context, com.horadoremedio.app.alarm.AlarmActivity::class.java).apply {
                                        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
                                        putExtra(com.horadoremedio.app.alarm.AlarmConstants.EXTRA_IS_TEST, false)
                                    }
                                )
                            }
                        )
                    }
                    else -> {
                        CaregiverScaffold(
                            settings = state.settings,
                            members = state.members,
                            currentUserId = state.currentUserId,
                            medications = state.medications,
                            allMedications = state.allMedications,
                            doseLogs = state.doseLogs,
                            todayTimeline = state.todayTimeline,
                            todayPrnLogs = todayPrnLogs,
                            pausePeriods = state.pausePeriods,
                            nowEpochMs = state.nowEpochMs,
                            pairingCode = state.generatedPairingCode,
                            transferCode = state.transferCode,
                            updateState = state.updateState,
                            errorMessage = state.errorMessage,
                            onClearError = viewModel::clearError,
                            onManualMarkTaken = viewModel::manualMarkTaken,
                            onManualSkip = viewModel::manualSkip,
                            onManualUndo = viewModel::manualUndo,
                            onSaveMedication = viewModel::saveMedication,
                            onToggleMedicationActive = viewModel::toggleMedicationActive,
                            onArchiveMedication = viewModel::archiveMedication,
                            onImportInitialPreset = {
                                viewModel.importInitialPreset()
                                Toast.makeText(context, "14 medicamentos carregados!", Toast.LENGTH_SHORT).show()
                            },
                            onToggleTts = viewModel::toggleTts,
                            onToggleCaregiverAlertsMuted = viewModel::toggleCaregiverAlertsMuted,
                            onUpdatePatientName = viewModel::updatePatientName,
                            onUpdateMyCaregiverName = viewModel::updateMyCaregiverName,
                            onRenameMember = viewModel::renameFamilyMember,
                            onSetSnoozeMinutes = viewModel::setSnoozeMinutes,
                            onSetDelayToleranceMinutes = viewModel::setDelayToleranceMinutes,
                            onActivatePause = viewModel::activateHospitalPause,
                            onResumePause = viewModel::resumeHospitalPause,
                            onResetPatientPin = { pin ->
                                viewModel.resetPatientPin(pin) {
                                    Toast.makeText(context, "PIN atualizado!", Toast.LENGTH_SHORT).show()
                                }
                            },
                            onGeneratePairingCode = viewModel::generatePairingCode,
                            onGenerateTransferCode = viewModel::generateTransferCode,
                            onRevokeMember = viewModel::revokeMember,
                            onRefreshSync = viewModel::refreshSync,
                            onSaveCloudConfig = viewModel::saveCloudConfig,
                            onTestAlarm5s = {
                                viewModel.testAlarmIn5Seconds()
                                Toast.makeText(context, "Alarme de teste agendado para daqui a 5 segundos!", Toast.LENGTH_LONG).show()
                            },
                            onSwitchDemoToPatient = { viewModel.switchDemoRole(false) },
                            onCheckUpdates = { viewModel.checkForUpdates(silent = false) },
                            onStartUpdateDownload = viewModel::downloadAndInstallUpdate,
                            onOpenInstallPermission = viewModel::openInstallPermissionSettings,
                            onInstallDownloaded = viewModel::retryLaunchInstall,
                            onDismissUpdateBanner = viewModel::dismissUpdateBanner,
                            onUnpair = viewModel::unpair
                        )
                    }
                }
            }
        }
    }
}
