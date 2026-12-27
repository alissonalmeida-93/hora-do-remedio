package com.horadoremedio.app.ui.patient

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LocalHospital
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MedicalServices
import androidx.compose.material.icons.filled.Medication
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.horadoremedio.app.BuildConfig
import com.horadoremedio.app.data.local.PinHasher
import com.horadoremedio.app.data.local.StoredSettings
import com.horadoremedio.app.data.remote.PairingCodeResponse
import com.horadoremedio.app.domain.AppMode
import com.horadoremedio.app.domain.Medication
import com.horadoremedio.app.domain.PrnLog
import com.horadoremedio.app.domain.ScheduleCalculator
import com.horadoremedio.app.domain.TimelineSlotDisplayStatus
import com.horadoremedio.app.domain.TimelineSlotItem
import com.horadoremedio.app.ui.components.AppUpdateCard
import com.horadoremedio.app.ui.components.CloudConfigDialog
import com.horadoremedio.app.ui.components.EditNameDialog
import com.horadoremedio.app.ui.components.HospitalPauseDialog
import com.horadoremedio.app.ui.components.MedicationPhotoImage
import com.horadoremedio.app.ui.components.PermissionChecklistCard
import com.horadoremedio.app.ui.components.PinDialog
import com.horadoremedio.app.ui.components.PrnLogDialog
import com.horadoremedio.app.ui.components.QrCodeCard
import com.horadoremedio.app.ui.components.formatRelativeMinutesPt
import com.horadoremedio.app.ui.theme.AppColors
import com.horadoremedio.app.update.UpdateManifest
import com.horadoremedio.app.update.UpdateUiState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@kotlin.OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PatientHomeScreen(
    settings: StoredSettings,
    timeline: List<TimelineSlotItem>,
    prnMedications: List<Medication>,
    latestPrnByMedId: Map<String, PrnLog>,
    nowEpochMs: Long,
    pairingCode: PairingCodeResponse?,
    updateState: UpdateUiState = UpdateUiState.Idle,
    errorMessage: String? = null,
    onClearError: () -> Unit = {},
    onLogPrn: (Medication, String?) -> Unit,
    onToggleTts: (Boolean) -> Unit,
    onSetSnoozeMinutes: (Int) -> Unit,
    onUpdatePatientName: (String) -> Unit,
    onActivatePause: (String, Long?) -> Unit,
    onResumePause: () -> Unit,
    onGeneratePairingCode: () -> Unit,
    onTestAlarm5s: () -> Unit,
    onSwitchDemoToCaregiver: () -> Unit,
    onSaveCloudConfig: (String, String) -> Unit,
    onCheckUpdates: () -> Unit,
    onStartUpdateDownload: (UpdateManifest) -> Unit,
    onOpenInstallPermission: () -> Unit,
    onInstallDownloaded: () -> Unit,
    onDismissUpdateBanner: () -> Unit,
    onUnpair: () -> Unit,
    onOpenPendingAlarm: () -> Unit = {}
) {
    val isDemo = settings.appMode == AppMode.LOCAL_DEMO
    val isPaused = settings.isEffectivelyPaused(nowEpochMs)
    var showPinPrompt by remember { mutableStateOf(false) }
    var pinError by remember { mutableStateOf<String?>(null) }
    var showSettingsDialog by remember { mutableStateOf(false) }
    var showEditPatientNameDialog by remember { mutableStateOf(false) }
    var showPrnDialog by remember { mutableStateOf(false) }
    var showPauseDialog by remember { mutableStateOf(false) }
    var showCloudDialog by remember { mutableStateOf(false) }

    val dueNowItems = remember(timeline, isPaused, nowEpochMs) {
        if (isPaused) emptyList()
        else timeline.filter { item ->
            item.slot.scheduledAtUtcMs <= nowEpochMs && (
                item.displayStatus == TimelineSlotDisplayStatus.PENDING ||
                    item.displayStatus == TimelineSlotDisplayStatus.DELAYED ||
                    (
                        item.displayStatus == TimelineSlotDisplayStatus.SNOOZED &&
                            (item.log?.snoozedUntilUtcMs == null || item.log.snoozedUntilUtcMs <= nowEpochMs)
                        )
                )
        }
    }

    val nextPending = remember(timeline, isPaused) {
        if (isPaused) null
        else timeline.firstOrNull {
            it.displayStatus == TimelineSlotDisplayStatus.PENDING ||
                it.displayStatus == TimelineSlotDisplayStatus.SNOOZED ||
                it.displayStatus == TimelineSlotDisplayStatus.DELAYED
        }
    }

    val groupedByPeriod = remember(timeline) {
        timeline.groupBy { item ->
            val hour = item.slot.scheduledLocalTime.hour
            when {
                item.slot.isEarlyMorningNextDay || hour < 5 -> "Madrugada (00:00 – 04:59)"
                hour < 12 -> "Manhã (05:00 – 11:59)"
                hour < 18 -> "Tarde (12:00 – 17:59)"
                else -> "Noite (18:00 – 23:59)"
            }
        }
    }

    Scaffold(
        containerColor = AppColors.CreamBg,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = AppColors.TealPrimary,
                    titleContentColor = Color.White,
                    actionIconContentColor = Color.White
                ),
                title = {
                    Column {
                        Text(
                            text = if (isDemo) "Olá, ${settings.patientName} (Demo)" else "Olá, ${settings.patientName}",
                            fontWeight = FontWeight.Bold,
                            fontSize = 21.sp
                        )
                        Text(
                            text = "Rotina das 05:00 às 04:59",
                            fontSize = 12.sp,
                            color = Color(0xFFCCFBF1)
                        )
                    }
                },
                actions = {
                    if (isDemo) {
                        IconButton(onClick = onSwitchDemoToCaregiver) {
                            Icon(Icons.Default.SwapHoriz, contentDescription = "Alternar para Cuidador")
                        }
                    }
                    IconButton(onClick = {
                        pinError = null
                        if (isDemo) showSettingsDialog = true else showPinPrompt = true
                    }) {
                        Icon(
                            imageVector = if (isDemo) Icons.Default.Settings else Icons.Default.Lock,
                            contentDescription = "Configurações do cuidador"
                        )
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item { Spacer(Modifier.height(4.dp)) }

            if (!errorMessage.isNullOrBlank()) {
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = AppColors.CrimsonSoft), modifier = Modifier.fillMaxWidth()) {
                        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(errorMessage, color = AppColors.CrimsonAlert, modifier = Modifier.weight(1f), fontSize = 14.sp)
                            TextButton(onClick = onClearError) { Text("OK") }
                        }
                    }
                }
            }

            if (isDemo) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = AppColors.TealSoft),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Modo Demonstração",
                                fontWeight = FontWeight.Bold,
                                color = AppColors.TealDark,
                                fontSize = 15.sp
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = onTestAlarm5s) {
                                    Text("Alarme 5s", fontSize = 13.sp)
                                }
                                Button(
                                    onClick = onSwitchDemoToCaregiver,
                                    colors = ButtonDefaults.buttonColors(containerColor = AppColors.TealPrimary)
                                ) {
                                    Text("Cuidador", fontSize = 13.sp)
                                }
                            }
                        }
                    }
                }
            }

            if (isPaused) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = AppColors.HospitalSoft),
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(20.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Default.LocalHospital,
                                    contentDescription = null,
                                    tint = AppColors.HospitalSlate,
                                    modifier = Modifier.size(34.dp)
                                )
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    "Alarmes Pausados",
                                    fontSize = 24.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = AppColors.HospitalSlate
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = settings.pauseReason ?: "Enfermeiras ou cuidador administrando os medicamentos.",
                                fontSize = 18.sp,
                                color = AppColors.Ink
                            )
                        }
                    }
                }
            } else {
                if (dueNowItems.isNotEmpty()) {
                    item(key = "due-now-banner") {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = AppColors.CrimsonSoft),
                            shape = RoundedCornerShape(20.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(18.dp)) {
                                Text(
                                    text = "${dueNowItems.size} remédio${if (dueNowItems.size == 1) "" else "s"} aguardando confirmação",
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = AppColors.CrimsonAlert
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = dueNowItems.joinToString(", ") {
                                        "${it.slot.medication.name} (${ScheduleCalculator.formatLocalTime(it.slot.scheduledLocalTime)})"
                                    },
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = AppColors.Ink
                                )
                                Spacer(Modifier.height(12.dp))
                                Button(
                                    onClick = onOpenPendingAlarm,
                                    colors = ButtonDefaults.buttonColors(containerColor = AppColors.EmeraldTaken),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.fillMaxWidth().height(54.dp)
                                ) {
                                    Text(
                                        text = "Abrir e confirmar remédios",
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
                item {
                    NextMedicationHeroCard(next = nextPending, nowEpochMs = nowEpochMs)
                }
            }

            item {
                Button(
                    onClick = { showPrnDialog = true },
                    colors = ButtonDefaults.buttonColors(containerColor = AppColors.TealDark),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth().height(58.dp)
                ) {
                    Icon(Icons.Default.MedicalServices, contentDescription = null)
                    Spacer(Modifier.width(10.dp))
                    Text("Tomei remédio se necessário", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
            }

            if (timeline.isEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "Nenhum medicamento programado para hoje ainda. Peça ao cuidador para adicionar.",
                            modifier = Modifier.padding(20.dp),
                            fontSize = 17.sp,
                            color = AppColors.MutedInk
                        )
                    }
                }
            } else {
                groupedByPeriod.forEach { (periodTitle, items) ->
                    item(key = "period-$periodTitle") {
                        Text(
                            text = periodTitle,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppColors.TealDark,
                            modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
                        )
                    }
                    items(items = items, key = { it.slot.naturalKey }) { row ->
                        PatientTimelineRow(row = row)
                    }
                }
            }

            item { Spacer(Modifier.height(24.dp)) }
        }
    }

    if (showPinPrompt) {
        PinDialog(
            title = "Área protegida (PIN)",
            errorMessage = pinError,
            onDismiss = { showPinPrompt = false },
            onConfirm = { entered ->
                if (settings.pinHash.isBlank() || PinHasher.verify(entered, settings.pinHash)) {
                    showPinPrompt = false
                    showSettingsDialog = true
                } else {
                    pinError = "PIN incorreto"
                }
            }
        )
    }

    if (showPrnDialog) {
        PrnLogDialog(
            prnMedications = prnMedications,
            latestLogsByMedId = latestPrnByMedId,
            timezone = settings.timezone,
            onConfirmTake = onLogPrn,
            onDismiss = { showPrnDialog = false }
        )
    }

    if (showSettingsDialog) {
        AlertDialog(
            onDismissRequest = { showSettingsDialog = false },
            title = { Text("Ajustes do Paciente", fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Nome do paciente", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Text(settings.patientName, fontSize = 14.sp, color = AppColors.MutedInk)
                        }
                        IconButton(onClick = { showEditPatientNameDialog = true }) {
                            Icon(Icons.Default.Edit, contentDescription = "Editar nome", tint = AppColors.TealPrimary)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Voz falada (TTS)", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Text("Lê o nome e a dose no alarme", fontSize = 13.sp, color = AppColors.MutedInk)
                        }
                        Switch(checked = settings.ttsEnabled, onCheckedChange = onToggleTts)
                    }

                    Text("Tempo do botão Adiar:", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(5, 10, 15).forEach { min ->
                            FilterChip(
                                selected = settings.snoozeMinutes == min,
                                onClick = { onSetSnoozeMinutes(min) },
                                label = { Text("$min min") }
                            )
                        }
                    }

                    if (settings.isPaused) {
                        Button(
                            onClick = onResumePause,
                            colors = ButtonDefaults.buttonColors(containerColor = AppColors.EmeraldTaken),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Retomar Alarmes Agora")
                        }
                    } else {
                        OutlinedButton(
                            onClick = { showPauseDialog = true },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.LocalHospital, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Modo Hospital / Pausar Tudo")
                        }
                    }

                    Button(
                        onClick = {
                            onTestAlarm5s()
                            showSettingsDialog = false
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = AppColors.TealPrimary),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Alarm, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Testar alarme em 5 segundos")
                    }

                    if (!isDemo) {
                        OutlinedButton(onClick = onGeneratePairingCode, modifier = Modifier.fillMaxWidth()) {
                            Text("Gerar código para cuidador")
                        }
                        pairingCode?.let {
                            QrCodeCard(code = it.code, qrPayload = it.qrToken.ifBlank { it.code }, expiresLabel = "Válido por 15 min")
                        }
                    }

                    AppUpdateCard(
                        updateState = updateState,
                        currentVersionName = BuildConfig.VERSION_NAME,
                        currentVersionCode = BuildConfig.VERSION_CODE,
                        compactBanner = false,
                        onCheckUpdates = onCheckUpdates,
                        onStartDownload = onStartUpdateDownload,
                        onOpenInstallPermission = onOpenInstallPermission,
                        onInstallDownloaded = onInstallDownloaded,
                        onDismiss = onDismissUpdateBanner
                    )

                    PermissionChecklistCard(includePatientAlarmPermissions = true)

                    OutlinedButton(onClick = { showCloudDialog = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("Configurar nuvem Supabase")
                    }

                    TextButton(onClick = {
                        showSettingsDialog = false
                        onUnpair()
                    }) {
                        Text("Desvincular / Trocar Modo", color = AppColors.CrimsonAlert)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSettingsDialog = false }) { Text("Fechar") }
            }
        )
    }

    if (showPauseDialog) {
        HospitalPauseDialog(
            onConfirm = { reason, until ->
                onActivatePause(reason, until)
                showPauseDialog = false
            },
            onDismiss = { showPauseDialog = false }
        )
    }

    if (showCloudDialog) {
        CloudConfigDialog(
            currentUrl = settings.effectiveSupabaseUrl,
            currentAnonKey = settings.effectiveSupabaseAnonKey,
            onSave = { u, k ->
                onSaveCloudConfig(u, k)
                showCloudDialog = false
            },
            onDismiss = { showCloudDialog = false }
        )
    }

    if (showEditPatientNameDialog) {
        EditNameDialog(
            title = "Editar nome do paciente",
            label = "Nome do paciente",
            initialValue = settings.patientName,
            onConfirm = { newName ->
                onUpdatePatientName(newName)
                showEditPatientNameDialog = false
            },
            onDismiss = { showEditPatientNameDialog = false }
        )
    }
}

@Composable
private fun NextMedicationHeroCard(next: TimelineSlotItem?, nowEpochMs: Long) {
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        if (next == null) {
            Column(
                modifier = Modifier.padding(24.dp).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = AppColors.EmeraldTaken, modifier = Modifier.size(48.dp))
                Spacer(Modifier.height(8.dp))
                Text("Todos os remédios de hoje concluídos!", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = AppColors.Ink)
            }
        } else {
            val med = next.slot.medication
            val timeStr = ScheduleCalculator.formatLocalTime(next.slot.scheduledLocalTime)
            val relative = formatRelativeMinutesPt(next.slot.scheduledAtUtcMs, nowEpochMs)
            val isLate = next.displayStatus == TimelineSlotDisplayStatus.DELAYED

            Column(modifier = Modifier.padding(20.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isLate) "EM ATRASO" else "PRÓXIMO REMÉDIO",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = if (isLate) AppColors.CrimsonAlert else AppColors.TealPrimary
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (isLate) AppColors.CrimsonSoft else AppColors.TealSoft)
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = relative,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isLate) AppColors.CrimsonAlert else AppColors.TealDark
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MedicationPhotoImage(
                        localPath = med.photoLocalPath,
                        photoUpdatedAtUtcMs = med.photoUpdatedAtUtcMs,
                        contentDescription = med.name,
                        modifier = Modifier.size(84.dp).clip(RoundedCornerShape(16.dp))
                    ) {
                        Box(
                            modifier = Modifier.size(76.dp).clip(RoundedCornerShape(16.dp)).background(AppColors.TealSoft),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Medication, contentDescription = null, tint = AppColors.TealPrimary, modifier = Modifier.size(40.dp))
                        }
                    }
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text(timeStr, fontSize = 34.sp, fontWeight = FontWeight.ExtraBold, color = AppColors.Ink)
                        Text(med.name, fontSize = 23.sp, fontWeight = FontWeight.Bold, color = AppColors.Ink)
                        Text(med.dosageDisplay, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = AppColors.TealPrimary)
                        if (med.instructions.isNotBlank()) {
                            Text(med.instructions, fontSize = 15.sp, color = AppColors.AmberWarn, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PatientTimelineRow(row: TimelineSlotItem) {
    val med = row.slot.medication
    val timeStr = ScheduleCalculator.formatLocalTime(row.slot.scheduledLocalTime)
    val (bg, fg, statusText) = when (row.displayStatus) {
        TimelineSlotDisplayStatus.TAKEN -> Triple(AppColors.EmeraldSoft, AppColors.EmeraldTaken, "Tomado")
        TimelineSlotDisplayStatus.TAKEN_LATE -> Triple(AppColors.EmeraldSoft, AppColors.AmberWarn, "Tomado (atraso)")
        TimelineSlotDisplayStatus.SNOOZED -> Triple(AppColors.AmberSoft, AppColors.AmberWarn, "Adiado")
        TimelineSlotDisplayStatus.DELAYED -> Triple(AppColors.CrimsonSoft, AppColors.CrimsonAlert, "Atrasado")
        TimelineSlotDisplayStatus.SKIPPED -> Triple(AppColors.CrimsonSoft, AppColors.CrimsonAlert, "Pulado")
        TimelineSlotDisplayStatus.PAUSED_HOSPITAL -> Triple(AppColors.HospitalSoft, AppColors.HospitalSlate, "Pausado")
        TimelineSlotDisplayStatus.PENDING -> Triple(Color.White, AppColors.MutedInk, "A tomar")
    }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = bg),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = timeStr,
                fontSize = 22.sp,
                fontWeight = FontWeight.ExtraBold,
                color = AppColors.Ink,
                modifier = Modifier.width(68.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(med.name, fontSize = 19.sp, fontWeight = FontWeight.Bold, color = AppColors.Ink)
                Text(med.dosageDisplay, fontSize = 16.sp, color = AppColors.MutedInk)
                if (med.instructions.isNotBlank()) {
                    Text(med.instructions, fontSize = 14.sp, color = AppColors.AmberWarn)
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Icon(
                    imageVector = if (row.displayStatus == TimelineSlotDisplayStatus.TAKEN || row.displayStatus == TimelineSlotDisplayStatus.TAKEN_LATE)
                        Icons.Default.CheckCircle else Icons.Default.Schedule,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(22.dp)
                )
                Text(statusText, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = fg)
            }
        }
    }
}
