package com.horadoremedio.app.ui.caregiver

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.horadoremedio.app.data.local.StoredSettings
import com.horadoremedio.app.domain.DaySummaryStatus
import com.horadoremedio.app.domain.DoseLog
import com.horadoremedio.app.domain.Medication
import com.horadoremedio.app.domain.PausePeriod
import com.horadoremedio.app.domain.ScheduleCalculator
import com.horadoremedio.app.domain.TimelineSlotDisplayStatus
import com.horadoremedio.app.ui.theme.AppColors
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun CaregiverCalendarScreen(
    settings: StoredSettings,
    medications: List<Medication>,
    doseLogs: List<DoseLog>,
    pausePeriods: List<PausePeriod>,
    nowEpochMs: Long
) {
    val zoneId = remember(settings.timezone) { runCatching { ZoneId.of(settings.timezone) }.getOrDefault(ZoneId.systemDefault()) }
    val today = remember(nowEpochMs, zoneId) {
        ScheduleCalculator.clinicalDayFor(Instant.ofEpochMilli(nowEpochMs).atZone(zoneId))
    }
    var currentMonth by remember { mutableStateOf(YearMonth.from(today)) }
    var selectedDate by remember { mutableStateOf(today) }

    val monthLabel = remember(currentMonth) {
        currentMonth.atDay(1)
            .format(DateTimeFormatter.ofPattern("MMMM 'de' yyyy", Locale("pt", "BR")))
            .replaceFirstChar { it.uppercase() }
    }
    val dateFmt = remember { DateTimeFormatter.ofPattern("dd/MM/yyyy") }
    val timeFmt = remember { DateTimeFormatter.ofPattern("HH:mm") }

    val selectedTimeline = remember(selectedDate, medications, doseLogs, pausePeriods, settings.defaultDelayMinutes, nowEpochMs, zoneId) {
        ScheduleCalculator.buildHistoricalTimelineItems(
            allMedications = medications,
            logs = doseLogs,
            clinicalDate = selectedDate,
            zoneId = zoneId,
            pausePeriods = pausePeriods,
            defaultDelayMinutes = settings.defaultDelayMinutes,
            nowEpochMs = nowEpochMs
        )
    }

    val firstDayOffset = currentMonth.atDay(1).dayOfWeek.value - 1 // Mon=0..Sun=6
    val totalDays = currentMonth.lengthOfMonth()
    val cells = List(firstDayOffset) { null } + (1..totalDays).map { currentMonth.atDay(it) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { Spacer(Modifier.height(4.dp)) }

        item {
            Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(20.dp)) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { currentMonth = currentMonth.minusMonths(1) }) {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Mês anterior")
                        }
                        Text(monthLabel, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        IconButton(onClick = { currentMonth = currentMonth.plusMonths(1) }) {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Próximo mês")
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth()) {
                        listOf("S", "T", "Q", "Q", "S", "S", "D").forEach { d ->
                            Text(
                                d,
                                modifier = Modifier.weight(1f),
                                textAlign = TextAlign.Center,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = AppColors.MutedInk
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    cells.chunked(7).forEach { week ->
                        Row(modifier = Modifier.fillMaxWidth()) {
                            for (i in 0 until 7) {
                                val day = week.getOrNull(i)
                                if (day == null) {
                                    Box(modifier = Modifier.weight(1f).height(44.dp))
                                } else {
                                    val summary = remember(day, medications, doseLogs, pausePeriods, nowEpochMs, zoneId, settings.defaultDelayMinutes, today) {
                                        if (day.isAfter(today)) DaySummaryStatus.NONE
                                        else {
                                            val items = ScheduleCalculator.buildHistoricalTimelineItems(
                                                allMedications = medications,
                                                logs = doseLogs,
                                                clinicalDate = day,
                                                zoneId = zoneId,
                                                pausePeriods = pausePeriods,
                                                defaultDelayMinutes = settings.defaultDelayMinutes,
                                                nowEpochMs = nowEpochMs
                                            )
                                            ScheduleCalculator.summarizeDay(items)
                                        }
                                    }
                                    val dotColor = when (summary) {
                                        DaySummaryStatus.ALL_TAKEN -> AppColors.EmeraldTaken
                                        DaySummaryStatus.PARTIAL -> AppColors.AmberWarn
                                        DaySummaryStatus.MISSED_OR_SKIPPED -> AppColors.CrimsonAlert
                                        DaySummaryStatus.PAUSED_HOSPITAL -> AppColors.HospitalSlate
                                        DaySummaryStatus.NONE -> Color.Transparent
                                    }
                                    val selected = day == selectedDate
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(44.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (selected) AppColors.TealSoft else Color.Transparent)
                                            .clickable { selectedDate = day },
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center
                                    ) {
                                        Text(
                                            text = "${day.dayOfMonth}",
                                            fontWeight = if (selected || day == today) FontWeight.Bold else FontWeight.Normal,
                                            color = if (selected) AppColors.TealDark else AppColors.Ink,
                                            fontSize = 14.sp
                                        )
                                        Box(
                                            modifier = Modifier
                                                .size(6.dp)
                                                .clip(CircleShape)
                                                .background(dotColor)
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        LegendDot("Tudo tomado", AppColors.EmeraldTaken)
                        LegendDot("Atraso/Pulo", AppColors.CrimsonAlert)
                        LegendDot("Hospital", AppColors.HospitalSlate)
                    }
                }
            }
        }

        item {
            Text(
                text = "Registros de ${selectedDate.format(dateFmt)}",
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
                color = AppColors.TealDark
            )
        }

        if (selectedTimeline.isEmpty()) {
            item {
                Text("Sem medicamentos agendados neste dia.", color = AppColors.MutedInk)
            }
        } else {
            items(selectedTimeline, key = { it.slot.naturalKey }) { row ->
                val med = row.slot.medication
                val timeStr = ScheduleCalculator.formatLocalTime(row.slot.scheduledLocalTime)
                val (bg, fg, lbl) = when (row.displayStatus) {
                    TimelineSlotDisplayStatus.TAKEN -> {
                        val h = row.log?.takenAtUtcMs?.let { Instant.ofEpochMilli(it).atZone(zoneId).format(timeFmt) } ?: ""
                        Triple(AppColors.EmeraldSoft, AppColors.EmeraldTaken, "Tomado $h")
                    }
                    TimelineSlotDisplayStatus.TAKEN_LATE -> {
                        val h = row.log?.takenAtUtcMs?.let { Instant.ofEpochMilli(it).atZone(zoneId).format(timeFmt) } ?: ""
                        Triple(AppColors.AmberSoft, AppColors.AmberWarn, "Tomado atrasado $h")
                    }
                    TimelineSlotDisplayStatus.PAUSED_HOSPITAL -> Triple(AppColors.HospitalSoft, AppColors.HospitalSlate, "Pausado (Hospital)")
                    TimelineSlotDisplayStatus.SKIPPED -> Triple(AppColors.CrimsonSoft, AppColors.CrimsonAlert, "Pulado")
                    TimelineSlotDisplayStatus.DELAYED -> Triple(AppColors.CrimsonSoft, AppColors.CrimsonAlert, "Sem registro")
                    TimelineSlotDisplayStatus.SNOOZED -> Triple(AppColors.AmberSoft, AppColors.AmberWarn, "Adiado")
                    TimelineSlotDisplayStatus.PENDING -> Triple(Color.White, AppColors.MutedInk, "Pendente")
                }
                Card(colors = CardDefaults.cardColors(containerColor = bg), modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(timeStr, fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.padding(end = 12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(row.log?.medicationNameSnapshot?.ifBlank { med.name } ?: med.name, fontWeight = FontWeight.Bold)
                            Text(row.log?.dosageSnapshot?.ifBlank { med.dosageDisplay } ?: med.dosageDisplay, fontSize = 13.sp, color = AppColors.MutedInk)
                        }
                        Text(lbl, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = fg)
                    }
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun LegendDot(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.size(4.dp))
        Text(label, fontSize = 11.sp, color = AppColors.MutedInk)
    }
}
