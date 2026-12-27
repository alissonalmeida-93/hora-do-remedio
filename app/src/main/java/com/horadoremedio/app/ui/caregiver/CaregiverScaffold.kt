package com.horadoremedio.app.ui.caregiver

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Medication
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Today
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.horadoremedio.app.BuildConfig
import com.horadoremedio.app.data.local.StoredSettings
import com.horadoremedio.app.data.remote.PairingCodeResponse
import com.horadoremedio.app.domain.AppMode
import com.horadoremedio.app.domain.DoseLog
import com.horadoremedio.app.domain.FamilyMember
import com.horadoremedio.app.domain.Medication
import com.horadoremedio.app.domain.PausePeriod
import com.horadoremedio.app.domain.PrnLog
import com.horadoremedio.app.domain.TimelineSlotItem
import com.horadoremedio.app.ui.components.AppUpdateCard
import com.horadoremedio.app.ui.theme.AppColors
import com.horadoremedio.app.update.UpdateManifest
import com.horadoremedio.app.update.UpdateUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CaregiverScaffold(
    settings: StoredSettings,
    members: List<FamilyMember>,
    currentUserId: String?,
    medications: List<Medication>,
    allMedications: List<Medication>,
    doseLogs: List<DoseLog>,
    todayTimeline: List<TimelineSlotItem>,
    todayPrnLogs: List<PrnLog>,
    pausePeriods: List<PausePeriod>,
    nowEpochMs: Long,
    pairingCode: PairingCodeResponse?,
    transferCode: PairingCodeResponse?,
    updateState: UpdateUiState = UpdateUiState.Idle,
    errorMessage: String? = null,
    onClearError: () -> Unit = {},
    onManualMarkTaken: (TimelineSlotItem) -> Unit,
    onManualSkip: (TimelineSlotItem, String?) -> Unit,
    onManualUndo: (TimelineSlotItem) -> Unit,
    onSaveMedication: (Medication, Uri?, Boolean) -> Unit,
    onToggleMedicationActive: (Medication, Boolean) -> Unit,
    onArchiveMedication: (String) -> Unit,
    onImportInitialPreset: () -> Unit,
    onToggleTts: (Boolean) -> Unit,
    onToggleCaregiverAlertsMuted: (Boolean) -> Unit,
    onUpdatePatientName: (String) -> Unit,
    onUpdateMyCaregiverName: (String) -> Unit,
    onRenameMember: (FamilyMember, String) -> Unit,
    onSetSnoozeMinutes: (Int) -> Unit,
    onSetDelayToleranceMinutes: (Int) -> Unit,
    onActivatePause: (String, Long?) -> Unit,
    onResumePause: () -> Unit,
    onResetPatientPin: (String) -> Unit,
    onGeneratePairingCode: () -> Unit,
    onGenerateTransferCode: () -> Unit,
    onRevokeMember: (String) -> Unit,
    onRefreshSync: () -> Unit,
    onSaveCloudConfig: (String, String) -> Unit,
    onTestAlarm5s: () -> Unit,
    onSwitchDemoToPatient: () -> Unit,
    onCheckUpdates: () -> Unit,
    onStartUpdateDownload: (UpdateManifest) -> Unit,
    onOpenInstallPermission: () -> Unit,
    onInstallDownloaded: () -> Unit,
    onDismissUpdateBanner: () -> Unit,
    onUnpair: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val isDemo = settings.appMode == AppMode.LOCAL_DEMO
    val tabTitle = when (selectedTab) {
        0 -> if (isDemo) "Hoje • ${settings.patientName} (Demo)" else "Hoje • ${settings.patientName}"
        1 -> "Calendário e Histórico"
        2 -> "Medicamentos (${medications.size})"
        else -> "Ajustes"
    }

    Scaffold(
        containerColor = AppColors.CreamBg,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = AppColors.HospitalSlate,
                    titleContentColor = Color.White,
                    actionIconContentColor = Color.White
                ),
                title = { Text(tabTitle, fontWeight = FontWeight.Bold) },
                actions = {
                    if (isDemo) {
                        IconButton(onClick = onSwitchDemoToPatient) {
                            Icon(Icons.Default.SwapHoriz, contentDescription = "Ver como Paciente")
                        }
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar(containerColor = Color.White) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.Today, contentDescription = null) },
                    label = { Text("Hoje") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.CalendarMonth, contentDescription = null) },
                    label = { Text("Calendário") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Default.Medication, contentDescription = null) },
                    label = { Text("Remédios") }
                )
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                    label = { Text("Ajustes") }
                )
            }
        }
    ) { padding ->
        androidx.compose.foundation.layout.Column(modifier = Modifier.padding(padding)) {
            if (!errorMessage.isNullOrBlank()) {
                androidx.compose.material3.Card(
                    colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = AppColors.CrimsonSoft),
                    modifier = androidx.compose.ui.Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    androidx.compose.foundation.layout.Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                    ) {
                        Text(errorMessage, color = AppColors.CrimsonAlert, modifier = Modifier.weight(1f))
                        androidx.compose.material3.TextButton(onClick = onClearError) { Text("OK") }
                    }
                }
            }
            val showTopUpdateBanner = selectedTab != 3 && (
                updateState is UpdateUiState.Available ||
                    updateState is UpdateUiState.Downloading ||
                    updateState is UpdateUiState.NeedsInstallPermission ||
                    updateState is UpdateUiState.ReadyToInstall
                )
            if (showTopUpdateBanner) {
                Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    AppUpdateCard(
                        updateState = updateState,
                        currentVersionName = BuildConfig.VERSION_NAME,
                        currentVersionCode = BuildConfig.VERSION_CODE,
                        compactBanner = true,
                        onCheckUpdates = onCheckUpdates,
                        onStartDownload = onStartUpdateDownload,
                        onOpenInstallPermission = onOpenInstallPermission,
                        onInstallDownloaded = onInstallDownloaded,
                        onDismiss = onDismissUpdateBanner
                    )
                }
            }
            Box(modifier = Modifier.weight(1f)) {
                when (selectedTab) {
                    0 -> CaregiverTodayScreen(
                        settings = settings,
                        members = members,
                        timeline = todayTimeline,
                        todayPrnLogs = todayPrnLogs,
                        nowEpochMs = nowEpochMs,
                        onManualMarkTaken = onManualMarkTaken,
                        onManualSkip = onManualSkip,
                        onManualUndo = onManualUndo,
                        onActivatePause = onActivatePause,
                        onResumePause = onResumePause,
                        onRefreshSync = onRefreshSync
                    )
                    1 -> CaregiverCalendarScreen(
                        settings = settings,
                        medications = allMedications,
                        doseLogs = doseLogs,
                        pausePeriods = pausePeriods,
                        nowEpochMs = nowEpochMs
                    )
                    2 -> CaregiverMedicationsScreen(
                        familyId = settings.familyId.ifBlank { "demo-family" },
                        timezone = settings.timezone,
                        medications = medications,
                        onSaveMedication = onSaveMedication,
                        onToggleActive = onToggleMedicationActive,
                        onArchiveMedication = onArchiveMedication,
                        onImportInitialPreset = onImportInitialPreset
                    )
                    else -> CaregiverSettingsScreen(
                        settings = settings,
                        members = members,
                        currentUserId = currentUserId,
                        pairingCode = pairingCode,
                        transferCode = transferCode,
                        updateState = updateState,
                        onToggleTts = onToggleTts,
                        onToggleCaregiverAlertsMuted = onToggleCaregiverAlertsMuted,
                        onUpdatePatientName = onUpdatePatientName,
                        onUpdateMyCaregiverName = onUpdateMyCaregiverName,
                        onRenameMember = onRenameMember,
                        onSetSnoozeMinutes = onSetSnoozeMinutes,
                        onSetDelayToleranceMinutes = onSetDelayToleranceMinutes,
                        onActivatePause = onActivatePause,
                        onResumePause = onResumePause,
                        onResetPatientPin = onResetPatientPin,
                        onGeneratePairingCode = onGeneratePairingCode,
                        onGenerateTransferCode = onGenerateTransferCode,
                        onRevokeMember = onRevokeMember,
                        onSaveCloudConfig = onSaveCloudConfig,
                        onTestAlarm5s = onTestAlarm5s,
                        onSwitchDemoToPatient = onSwitchDemoToPatient,
                        onCheckUpdates = onCheckUpdates,
                        onStartUpdateDownload = onStartUpdateDownload,
                        onOpenInstallPermission = onOpenInstallPermission,
                        onInstallDownloaded = onInstallDownloaded,
                        onDismissUpdateBanner = onDismissUpdateBanner,
                        onUnpair = onUnpair
                    )
                }
            }
        }
    }
}
