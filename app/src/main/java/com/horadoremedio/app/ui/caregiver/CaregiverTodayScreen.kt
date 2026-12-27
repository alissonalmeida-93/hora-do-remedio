package com.horadoremedio.app.ui.caregiver

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LocalHospital
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.horadoremedio.app.data.local.StoredSettings
import com.horadoremedio.app.domain.ActorRole
import com.horadoremedio.app.domain.AppMode
import com.horadoremedio.app.domain.DoseStatus
import com.horadoremedio.app.domain.FamilyMember
import com.horadoremedio.app.domain.PrnLog
import com.horadoremedio.app.domain.ScheduleCalculator
import com.horadoremedio.app.domain.TimelineSlotDisplayStatus
import com.horadoremedio.app.domain.TimelineSlotItem
import com.horadoremedio.app.ui.components.HospitalPauseDialog
import com.horadoremedio.app.ui.components.SkipReasonDialog
import com.horadoremedio.app.ui.components.formatLastSeenPt
import com.horadoremedio.app.ui.theme.AppColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun CaregiverTodayScreen(
    settings: StoredSettings,
    members: List<FamilyMember>,
    timeline: List<TimelineSlotItem>,
    todayPrnLogs: List<PrnLog>,
    nowEpochMs: Long,
    onManualMarkTaken: (TimelineSlotItem) -> Unit,
    onManualSkip: (TimelineSlotItem, String?) -> Unit,
    onManualUndo: (TimelineSlotItem) -> Unit,
    onActivatePause: (String, Long?) -> Unit,
    onResumePause: () -> Unit,
    onRefreshSync: () -> Unit
) {
    val isDemo = settings.appMode == AppMode.LOCAL_DEMO
    val patientMember = members.firstOrNull { it.role == ActorRole.PATIENT }
    val memberNamesByUserId = remember(members) { members.associate { it.userId to it.displayName } }
    val zoneId = remember(settings.timezone) { runCatching { ZoneId.of(settings.timezone) }.getOrDefault(ZoneId.systemDefault()) }
    val timeFmt = remember { DateTimeFormatter.ofPattern("HH:mm") }
    var showPauseDialog by remember { mutableStateOf(false) }
    var skipTarget by remember { mutableStateOf<TimelineSlotItem?>(null) }

    val takenCount = timeline.count {
        it.displayStatus == TimelineSlotDisplayStatus.TAKEN || it.displayStatus == TimelineSlotDisplayStatus.TAKEN_LATE
    }
    val delayedCount = timeline.count { it.displayStatus == TimelineSlotDisplayStatus.DELAYED }
    val pausedCount = timeline.count { it.displayStatus == TimelineSlotDisplayStatus.PAUSED_HOSPITAL }

    val groupedByTime = remember(timeline) {
        timeline.groupBy { ScheduleCalculator.formatLocalTime(it.slot.scheduledLocalTime) }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { Spacer(Modifier.height(4.dp)) }

        if (settings.caregiverAlertsMuted) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(AppColors.AmberSoft)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Default.NotificationsOff,
                        contentDescription = null,
                        tint = AppColors.AmberWarn,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Alertas silenciados neste celular — visível apenas ao abrir o app",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF92400E)
                    )
                }
            }
        }

        // Status chips: patient liveness + sync status
        if (!isDemo) {
            item {
                val (seenLabel, seenOk) = formatLastSeenPt(patientMember?.lastSeenAtUtcMs, nowEpochMs)
                val synced = (patientMember?.lastSyncedConfigVersion ?: 0L) >= settings.configVersion
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatusChip(
                        text = seenLabel,
                        ok = seenOk,
                        modifier = Modifier.weight(1f)
                    )
                    StatusChip(
                        text = if (synced) "Sincronizado" else "Aguardando paciente",
                        ok = synced,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onRefreshSync) {
                        Icon(Icons.Default.Refresh, contentDescription = "Atualizar", tint = AppColors.TealPrimary)
                    }
                }
            }
        }

        // Top Hospital Pause Card
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (settings.isPaused) AppColors.HospitalSoft else Color.White
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Default.LocalHospital,
                        contentDescription = null,
                        tint = AppColors.HospitalSlate,
                        modifier = Modifier.size(30.dp)
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (settings.isPaused) "Modo Hospital ATIVO" else "Alarmes ativos normalmente",
                            fontWeight = FontWeight.Bold,
                            color = if (settings.isPaused) AppColors.HospitalSlate else AppColors.Ink,
                            fontSize = 16.sp
                        )
                        Text(
                            text = if (settings.isPaused) (settings.pauseReason ?: "Todos os alarmes pausados")
                            else "Pause tudo se estiver no hospital",
                            fontSize = 13.sp,
                            color = AppColors.MutedInk
                        )
                    }
                    if (settings.isPaused) {
                        Button(
                            onClick = onResumePause,
                            colors = ButtonDefaults.buttonColors(containerColor = AppColors.EmeraldTaken)
                        ) {
                            Text("Retomar")
                        }
                    } else {
                        OutlinedButton(onClick = { showPauseDialog = true }) {
                            Text("Pausar")
                        }
                    }
                }
            }
        }

        // Summary counters
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SummaryBox("Tomadas", "$takenCount/${timeline.size}", AppColors.EmeraldSoft, AppColors.EmeraldTaken, Modifier.weight(1f))
                SummaryBox("Atrasadas", "$delayedCount", if (delayedCount > 0) AppColors.CrimsonSoft else Color.White, if (delayedCount > 0) AppColors.CrimsonAlert else AppColors.MutedInk, Modifier.weight(1f))
                SummaryBox("Pausadas", "$pausedCount", if (pausedCount > 0) AppColors.HospitalSoft else Color.White, if (pausedCount > 0) AppColors.HospitalSlate else AppColors.MutedInk, Modifier.weight(1f))
            }
        }

        item {
            Text(
                text = "Folhinha do Dia (05:00 – 04:59)",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = AppColors.TealDark,
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        if (timeline.isEmpty()) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Color.White), modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "Nenhum remédio agendado para hoje. Use a aba Remédios para cadastrar ou carregar a rotina inicial (14 remédios).",
                        modifier = Modifier.padding(16.dp),
                        color = AppColors.MutedInk
                    )
                }
            }
        } else {
            groupedByTime.forEach { (timeStr, itemsAtTime) ->
                item(key = "slot-$timeStr-${itemsAtTime.first().slot.isEarlyMorningNextDay}") {
                    val isMadrugada = itemsAtTime.first().slot.isEarlyMorningNextDay
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (isMadrugada) Color(0xFFE0E7FF) else AppColors.TealSoft)
                                        .padding(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        text = if (isMadrugada) "$timeStr • Madrugada" else timeStr,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 16.sp,
                                        color = if (isMadrugada) Color(0xFF3730A3) else AppColors.TealDark
                                    )
                                }
                            }
                            itemsAtTime.forEach { row ->
                                CaregiverDoseRow(
                                    row = row,
                                    memberNamesByUserId = memberNamesByUserId,
                                    zoneId = zoneId,
                                    timeFmt = timeFmt,
                                    onMarkTaken = { onManualMarkTaken(row) },
                                    onSkipClick = { skipTarget = row },
                                    onUndo = { onManualUndo(row) }
                                )
                            }
                        }
                    }
                }
            }
        }

        if (todayPrnLogs.isNotEmpty()) {
            item {
                Text(
                    "Remédios \"se necessário\" tomados hoje",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.TealDark,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
            items(todayPrnLogs, key = { it.id }) { prn ->
                val hhmm = Instant.ofEpochMilli(prn.takenAtUtcMs).atZone(zoneId).format(timeFmt)
                val actorName = prn.actorUserId?.let { memberNamesByUserId[it] } ?: prn.actorRole.labelPt
                Card(colors = CardDefaults.cardColors(containerColor = AppColors.AmberSoft), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("${prn.medicationNameSnapshot} — ${prn.dosageSnapshot}", fontWeight = FontWeight.Bold)
                        Text(
                            "Registrado às $hhmm por $actorName" +
                                (prn.note?.let { " • $it" } ?: ""),
                            fontSize = 13.sp,
                            color = AppColors.Ink
                        )
                    }
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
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

    skipTarget?.let { target ->
        SkipReasonDialog(
            medicationName = target.slot.medication.name,
            dosage = target.slot.medication.dosageDisplay,
            onConfirm = { reason ->
                onManualSkip(target, reason)
                skipTarget = null
            },
            onDismiss = { skipTarget = null }
        )
    }
}

@Composable
private fun CaregiverDoseRow(
    row: TimelineSlotItem,
    memberNamesByUserId: Map<String, String>,
    zoneId: ZoneId,
    timeFmt: DateTimeFormatter,
    onMarkTaken: () -> Unit,
    onSkipClick: () -> Unit,
    onUndo: () -> Unit
) {
    val med = row.slot.medication
    val log = row.log
    val actorLabel = log?.actorUserId?.let { memberNamesByUserId[it] } ?: log?.actorRole?.labelPt ?: ""
    val (badgeBg, badgeFg, badgeText) = when (row.displayStatus) {
        TimelineSlotDisplayStatus.TAKEN -> {
            val hhmm = log?.takenAtUtcMs?.let { Instant.ofEpochMilli(it).atZone(zoneId).format(timeFmt) } ?: ""
            Triple(AppColors.EmeraldSoft, AppColors.EmeraldTaken, "Tomado $hhmm • $actorLabel")
        }
        TimelineSlotDisplayStatus.TAKEN_LATE -> {
            val hhmm = log?.takenAtUtcMs?.let { Instant.ofEpochMilli(it).atZone(zoneId).format(timeFmt) } ?: ""
            Triple(AppColors.AmberSoft, AppColors.AmberWarn, "Tomado atrasado $hhmm • $actorLabel")
        }
        TimelineSlotDisplayStatus.SNOOZED -> Triple(AppColors.AmberSoft, AppColors.AmberWarn, "Adiado (${log?.snoozeCount ?: 1}x)")
        TimelineSlotDisplayStatus.DELAYED -> Triple(AppColors.CrimsonSoft, AppColors.CrimsonAlert, "Atrasado")
        TimelineSlotDisplayStatus.SKIPPED -> Triple(
            AppColors.CrimsonSoft,
            AppColors.CrimsonAlert,
            "Pulado${log?.skipReason?.let { " ($it)" } ?: ""} • $actorLabel"
        )
        TimelineSlotDisplayStatus.PAUSED_HOSPITAL -> Triple(AppColors.HospitalSoft, AppColors.HospitalSlate, "Pausado (Hospital)")
        TimelineSlotDisplayStatus.PENDING -> Triple(Color(0xFFF3F4F6), AppColors.MutedInk, "Pendente")
    }

    val isClosed = row.displayStatus == TimelineSlotDisplayStatus.TAKEN ||
        row.displayStatus == TimelineSlotDisplayStatus.TAKEN_LATE ||
        row.displayStatus == TimelineSlotDisplayStatus.SKIPPED

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(med.name, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = AppColors.Ink)
            Text(med.dosageDisplay, fontSize = 13.sp, color = AppColors.MutedInk)
            Spacer(Modifier.height(4.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(badgeBg)
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Text(badgeText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = badgeFg)
            }
        }
        if (isClosed) {
            IconButton(onClick = onUndo) {
                Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Desfazer", tint = AppColors.MutedInk)
            }
        } else {
            IconButton(onClick = onMarkTaken) {
                Icon(Icons.Default.Check, contentDescription = "Marcar tomado", tint = AppColors.EmeraldTaken)
            }
            IconButton(onClick = onSkipClick) {
                Icon(Icons.Default.Close, contentDescription = "Marcar pulado", tint = AppColors.CrimsonAlert)
            }
        }
    }
}

@Composable
private fun StatusChip(text: String, ok: Boolean, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (ok) AppColors.EmeraldSoft else AppColors.AmberSoft)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            Icons.Default.Sync,
            contentDescription = null,
            tint = if (ok) AppColors.EmeraldTaken else AppColors.AmberWarn,
            modifier = Modifier.size(14.dp)
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = text,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (ok) AppColors.EmeraldTaken else AppColors.AmberWarn,
            maxLines = 1
        )
    }
}

@Composable
private fun SummaryBox(label: String, value: String, bg: Color, fg: Color, modifier: Modifier = Modifier) {
    Card(colors = CardDefaults.cardColors(containerColor = bg), shape = RoundedCornerShape(14.dp), modifier = modifier) {
        Column(modifier = Modifier.padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp, color = fg)
            Text(label, fontSize = 12.sp, color = AppColors.MutedInk)
        }
    }
}
