package com.horadoremedio.app.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.horadoremedio.app.HoraDoRemedioApp
import com.horadoremedio.app.alarm.AlarmScheduler
import com.horadoremedio.app.data.local.StoredSettings
import com.horadoremedio.app.data.remote.PairingCodeResponse
import com.horadoremedio.app.domain.ActorRole
import com.horadoremedio.app.domain.AppMode
import com.horadoremedio.app.domain.DoseLog
import com.horadoremedio.app.domain.DoseStatus
import com.horadoremedio.app.domain.FamilyMember
import com.horadoremedio.app.domain.Medication
import com.horadoremedio.app.domain.PausePeriod
import com.horadoremedio.app.domain.PrnLog
import com.horadoremedio.app.domain.ScheduleCalculator
import com.horadoremedio.app.domain.ScheduleType
import com.horadoremedio.app.domain.TimelineSlotItem
import com.horadoremedio.app.update.AppUpdateManager
import com.horadoremedio.app.update.UpdateManifest
import com.horadoremedio.app.update.UpdateUiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

data class AppUiState(
    val loaded: Boolean = false,
    val settings: StoredSettings = StoredSettings(),
    val medications: List<Medication> = emptyList(),
    val allMedications: List<Medication> = emptyList(),
    val doseLogs: List<DoseLog> = emptyList(),
    val prnLogs: List<PrnLog> = emptyList(),
    val pausePeriods: List<PausePeriod> = emptyList(),
    val members: List<FamilyMember> = emptyList(),
    val todayTimeline: List<TimelineSlotItem> = emptyList(),
    val hasActiveDueAlarm: Boolean = false,
    val nowEpochMs: Long = System.currentTimeMillis(),
    val isBusy: Boolean = false,
    val errorMessage: String? = null,
    val generatedPairingCode: PairingCodeResponse? = null,
    val showPairingInOnboarding: Boolean = false,
    val transferCode: PairingCodeResponse? = null,
    val currentUserId: String? = null,
    val updateState: UpdateUiState = UpdateUiState.Idle
)

private data class ExtraUiState(
    val nowMs: Long,
    val isBusy: Boolean,
    val errorMessage: String?,
    val pairingCode: PairingCodeResponse?,
    val showPairingInOnboarding: Boolean,
    val transferCode: PairingCodeResponse?,
    val updateState: UpdateUiState
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val repo = (application as HoraDoRemedioApp).medicationRepository
    private val alarmScheduler = AlarmScheduler(application)
    private val updateManager = AppUpdateManager(application)

    private val nowTick = MutableStateFlow(System.currentTimeMillis())
    private val isBusy = MutableStateFlow(false)
    private val errorMessage = MutableStateFlow<String?>(null)
    private val pairingCode = MutableStateFlow<PairingCodeResponse?>(null)
    private val showPairingInOnboarding = MutableStateFlow(false)
    private val transferCode = MutableStateFlow<PairingCodeResponse?>(null)
    private val updateState = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)

    private val extraFlow = combine(
        nowTick, isBusy, errorMessage, pairingCode, showPairingInOnboarding, transferCode, updateState
    ) { arr ->
        ExtraUiState(
            nowMs = arr[0] as Long,
            isBusy = arr[1] as Boolean,
            errorMessage = arr[2] as String?,
            pairingCode = arr[3] as PairingCodeResponse?,
            showPairingInOnboarding = arr[4] as Boolean,
            transferCode = arr[5] as PairingCodeResponse?,
            updateState = arr[6] as UpdateUiState
        )
    }

    val uiState: StateFlow<AppUiState> = combine(
        repo.settingsStore.settingsFlow,
        repo.observeAllMedicationsIncludingArchived(),
        repo.observeDoseLogs(),
        repo.observePrnLogs(),
        repo.observePausePeriods(),
        repo.observeFamilyMembers(),
        extraFlow
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val settings = values[0] as StoredSettings
        @Suppress("UNCHECKED_CAST")
        val allMeds = values[1] as List<Medication>
        val activeMeds = allMeds.filter { it.archivedAtUtcMs == null }
        @Suppress("UNCHECKED_CAST")
        val logs = values[2] as List<DoseLog>
        @Suppress("UNCHECKED_CAST")
        val prns = values[3] as List<PrnLog>
        @Suppress("UNCHECKED_CAST")
        val pauses = values[4] as List<PausePeriod>
        @Suppress("UNCHECKED_CAST")
        val members = values[5] as List<FamilyMember>
        val extra = values[6] as ExtraUiState

        val effectivelyPaused = settings.isEffectivelyPaused(extra.nowMs)
        val zoneId = runCatching { ZoneId.of(settings.timezone) }.getOrDefault(ZoneId.systemDefault())
        val clinicalToday = ScheduleCalculator.clinicalDayFor(Instant.ofEpochMilli(extra.nowMs).atZone(zoneId))
        val slots = ScheduleCalculator.slotsForClinicalDay(activeMeds, clinicalToday, zoneId)
        val timeline = ScheduleCalculator.buildTimelineItems(
            slots = slots,
            logs = logs,
            pausePeriods = pauses,
            defaultDelayMinutes = settings.defaultDelayMinutes,
            nowEpochMs = extra.nowMs,
            isCurrentlyPaused = effectivelyPaused
        )
        val activeGroups = if (effectivelyPaused || settings.appMode == AppMode.CAREGIVER || settings.appMode == AppMode.UNSET) {
            emptyList()
        } else {
            ScheduleCalculator.buildActiveAlarmGroups(slots, logs, extra.nowMs, pauses)
        }

        AppUiState(
            loaded = true,
            settings = settings,
            medications = activeMeds,
            allMedications = allMeds,
            doseLogs = logs,
            prnLogs = prns,
            pausePeriods = pauses,
            members = members,
            todayTimeline = timeline,
            hasActiveDueAlarm = activeGroups.isNotEmpty(),
            nowEpochMs = extra.nowMs,
            isBusy = extra.isBusy,
            errorMessage = extra.errorMessage,
            generatedPairingCode = extra.pairingCode,
            showPairingInOnboarding = extra.showPairingInOnboarding,
            transferCode = extra.transferCode,
            currentUserId = repo.currentUserId(),
            updateState = extra.updateState
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), AppUiState())

    init {
        viewModelScope.launch {
            while (true) {
                delay(30_000L)
                nowTick.value = System.currentTimeMillis()
            }
        }
        viewModelScope.launch {
            repo.syncNow()
        }
        checkForUpdates(silent = true)
    }

    fun clearError() {
        errorMessage.value = null
    }

    fun startLocalDemo() = runBusy {
        repo.startLocalDemoMode()
    }

    fun setupPatientCloud(patientName: String, familyName: String, pin: String) = runBusy {
        val result = repo.setupPatientCloud(patientName, familyName, pin)
        result.onSuccess {
            pairingCode.value = it
            showPairingInOnboarding.value = true
        }.onFailure { errorMessage.value = it.message ?: "Erro ao criar família." }
    }

    fun reclaimPatient(code: String) = runBusy {
        repo.reclaimPatientDevice(code)
            .onFailure { errorMessage.value = it.message ?: "Código inválido ou expirado." }
    }

    fun joinCaregiver(code: String, displayName: String) = runBusy {
        repo.joinAsCaregiver(code, displayName)
            .onFailure { errorMessage.value = it.message ?: "Não foi possível conectar." }
    }

    fun generatePairingCode() = runBusy {
        repo.generatePairingCode()
            .onSuccess { pairingCode.value = it }
            .onFailure { errorMessage.value = it.message ?: "Erro ao gerar código." }
    }

    fun generateTransferCode() = runBusy {
        repo.createPatientTransferCode()
            .onSuccess { transferCode.value = it }
            .onFailure { errorMessage.value = it.message ?: "Erro ao gerar código de transferência." }
    }

    fun clearOnboardingPairingCode() {
        showPairingInOnboarding.value = false
        pairingCode.value = null
    }

    fun revokeMember(memberId: String) = runBusy {
        repo.revokeMember(memberId)
            .onFailure { errorMessage.value = it.message ?: "Erro ao revogar cuidador." }
    }

    fun saveCloudConfig(url: String, anonKey: String) {
        viewModelScope.launch {
            repo.settingsStore.update {
                it.copy(
                    supabaseUrlOverride = url.trim().trimEnd('/'),
                    supabaseAnonKeyOverride = anonKey.trim()
                )
            }
        }
    }

    fun saveMedication(med: Medication, photoUri: Uri?, removePhoto: Boolean = false) {
        viewModelScope.launch {
            repo.saveMedication(med, photoUri, removePhoto)
        }
    }

    fun toggleMedicationActive(med: Medication, active: Boolean) {
        viewModelScope.launch { repo.toggleMedicationActive(med, active) }
    }

    fun archiveMedication(medId: String) {
        viewModelScope.launch { repo.archiveMedication(medId) }
    }

    fun importInitialPreset() {
        viewModelScope.launch { repo.importInitialMotherRoutinePreset() }
    }

    fun manualMarkTaken(item: TimelineSlotItem) {
        viewModelScope.launch {
            repo.recordManualDose(
                medication = item.slot.medication,
                scheduledLocalDate = item.slot.scheduledLocalDate,
                scheduledLocalTime = item.slot.scheduledLocalTime,
                scheduledAtUtcMs = item.slot.scheduledAtUtcMs,
                status = DoseStatus.TAKEN,
                actorRole = ActorRole.CAREGIVER
            )
            nowTick.value = System.currentTimeMillis()
        }
    }

    fun manualSkip(item: TimelineSlotItem, reason: String?) {
        viewModelScope.launch {
            repo.recordManualDose(
                medication = item.slot.medication,
                scheduledLocalDate = item.slot.scheduledLocalDate,
                scheduledLocalTime = item.slot.scheduledLocalTime,
                scheduledAtUtcMs = item.slot.scheduledAtUtcMs,
                status = DoseStatus.SKIPPED,
                skipReason = reason,
                actorRole = ActorRole.CAREGIVER
            )
            nowTick.value = System.currentTimeMillis()
        }
    }

    fun manualUndo(item: TimelineSlotItem) {
        viewModelScope.launch {
            repo.recordManualDose(
                medication = item.slot.medication,
                scheduledLocalDate = item.slot.scheduledLocalDate,
                scheduledLocalTime = item.slot.scheduledLocalTime,
                scheduledAtUtcMs = item.slot.scheduledAtUtcMs,
                status = DoseStatus.PENDING,
                actorRole = ActorRole.CAREGIVER
            )
            nowTick.value = System.currentTimeMillis()
        }
    }

    fun logPrn(medication: Medication, note: String?, actorRole: ActorRole) {
        viewModelScope.launch {
            repo.recordPrnTaken(medication, note, actorRole)
        }
    }

    fun activateHospitalPause(reason: String, untilUtcMs: Long?) {
        viewModelScope.launch {
            repo.activateHospitalPause(reason, untilUtcMs)
            nowTick.value = System.currentTimeMillis()
        }
    }

    fun resumeHospitalPause() {
        viewModelScope.launch {
            repo.resumeFromHospitalPause()
            nowTick.value = System.currentTimeMillis()
        }
    }

    fun toggleTts(enabled: Boolean) {
        viewModelScope.launch { repo.setTtsEnabled(enabled) }
    }

    fun toggleCaregiverAlertsMuted(muted: Boolean) {
        viewModelScope.launch { repo.setCaregiverAlertsMuted(muted) }
    }

    fun updatePatientName(name: String) {
        viewModelScope.launch { repo.updatePatientName(name) }
    }

    fun updateMyCaregiverName(name: String) {
        viewModelScope.launch { repo.updateMyCaregiverName(name) }
    }

    fun renameFamilyMember(member: FamilyMember, newName: String) {
        viewModelScope.launch { repo.renameFamilyMember(member, newName) }
    }

    fun setSnoozeMinutes(minutes: Int) {
        viewModelScope.launch { repo.setSnoozeMinutes(minutes) }
    }

    fun setDelayToleranceMinutes(minutes: Int) {
        viewModelScope.launch { repo.setDefaultDelayMinutes(minutes) }
    }

    fun resetPatientPin(newPin: String, onSuccess: () -> Unit = {}) {
        viewModelScope.launch {
            repo.resetPatientPin(newPin)
                .onSuccess { onSuccess() }
                .onFailure { errorMessage.value = it.message ?: "Erro ao atualizar PIN." }
        }
    }

    fun refreshSync() = runBusy {
        repo.syncNow()
        nowTick.value = System.currentTimeMillis()
    }

    fun switchDemoRole(isCaregiver: Boolean) {
        viewModelScope.launch {
            repo.settingsStore.update { it.copy(demoActiveRoleIsCaregiver = isCaregiver) }
        }
    }

    fun testAlarmIn5Seconds() {
        alarmScheduler.scheduleTestAlarmIn5Seconds()
    }

    fun unpair() = runBusy {
        showPairingInOnboarding.value = false
        pairingCode.value = null
        transferCode.value = null
        repo.unpairDevice()
    }

    fun checkForUpdates(silent: Boolean = false) {
        viewModelScope.launch {
            if (!silent) {
                updateState.value = UpdateUiState.Checking
            }
            updateManager.checkForUpdate()
                .onSuccess { manifest ->
                    updateState.value = when {
                        manifest != null -> UpdateUiState.Available(manifest)
                        !silent -> UpdateUiState.UpToDate(com.horadoremedio.app.BuildConfig.VERSION_NAME)
                        else -> UpdateUiState.Idle
                    }
                }
                .onFailure { err ->
                    updateState.value = if (!silent) {
                        UpdateUiState.Error(err.message ?: "Erro ao verificar atualizações.")
                    } else {
                        UpdateUiState.Idle
                    }
                }
        }
    }

    fun downloadAndInstallUpdate(manifest: UpdateManifest) {
        viewModelScope.launch {
            updateState.value = UpdateUiState.Downloading(manifest, 0)
            updateManager.downloadApk(manifest) { pct ->
                updateState.value = UpdateUiState.Downloading(manifest, pct)
            }.onSuccess { file ->
                if (updateManager.canInstallPackages()) {
                    updateState.value = UpdateUiState.ReadyToInstall(manifest, file)
                    runCatching { updateManager.launchInstaller(file) }
                } else {
                    updateState.value = UpdateUiState.NeedsInstallPermission(manifest, file)
                }
            }.onFailure { err ->
                updateState.value = UpdateUiState.Error(err.message ?: "Erro ao baixar atualização.")
            }
        }
    }

    fun openInstallPermissionSettings() {
        runCatching {
            getApplication<Application>().startActivity(updateManager.buildInstallPermissionIntent())
        }
    }

    fun retryLaunchInstall() {
        val current = updateState.value
        val (manifest, file) = when (current) {
            is UpdateUiState.ReadyToInstall -> current.manifest to current.apkFile
            is UpdateUiState.NeedsInstallPermission -> current.manifest to current.apkFile
            else -> return
        }
        if (updateManager.canInstallPackages()) {
            updateState.value = UpdateUiState.ReadyToInstall(manifest, file)
            runCatching { updateManager.launchInstaller(file) }
        } else {
            openInstallPermissionSettings()
        }
    }

    fun dismissUpdateBanner() {
        updateState.value = UpdateUiState.Idle
    }

    private fun runBusy(block: suspend () -> Unit) {
        viewModelScope.launch {
            isBusy.value = true
            try {
                block()
            } catch (e: Exception) {
                errorMessage.value = e.message ?: "Erro inesperado."
            } finally {
                isBusy.value = false
            }
        }
    }
}
