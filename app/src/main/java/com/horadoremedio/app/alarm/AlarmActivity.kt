package com.horadoremedio.app.alarm

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Medication
import androidx.compose.material.icons.filled.Snooze
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.horadoremedio.app.data.local.DatabaseProvider
import com.horadoremedio.app.data.local.SettingsStore
import com.horadoremedio.app.data.local.toDomain
import com.horadoremedio.app.data.local.toEntity
import com.horadoremedio.app.domain.ActiveAlarmGroup
import com.horadoremedio.app.domain.ActiveAlarmItem
import com.horadoremedio.app.domain.ActorRole
import com.horadoremedio.app.domain.AppMode
import com.horadoremedio.app.domain.DoseLog
import com.horadoremedio.app.domain.DoseStatus
import com.horadoremedio.app.domain.ScheduleCalculator
import com.horadoremedio.app.domain.SkipReason
import com.horadoremedio.app.ui.components.MedicationPhotoImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/**
 * Full-screen alarm activity shown over lock screen and waking the display.
 * Drives all currently due/unacknowledged doses reactively from Room ActiveAlarmQueue,
 * grouped by scheduled time so 5-minute spaced alarms (06:00 -> 06:05) never collide.
 */
class AlarmActivity : ComponentActivity() {

    private var isTestAlarmState = mutableStateOf(false)
    private val refreshTick = MutableStateFlow(System.currentTimeMillis())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isTestAlarmState.value = intent?.getBooleanExtra(AlarmConstants.EXTRA_IS_TEST, false) ?: false
        configureLockScreenFlags()

        val settingsStore = SettingsStore(applicationContext)

        setContent {
            val scope = rememberCoroutineScope()
            val settings by settingsStore.settingsFlow.collectAsState(initial = null)
            val currentSettings = settings ?: return@setContent
            val isDemo = currentSettings.appMode == AppMode.LOCAL_DEMO
            val isTestAlarm by isTestAlarmState
            val db = remember(isDemo) { DatabaseProvider.getDatabase(applicationContext, isDemo) }
            val zoneId = remember(currentSettings.timezone) {
                runCatching { ZoneId.of(currentSettings.timezone) }.getOrDefault(ZoneId.systemDefault())
            }

            // Refresh queue every 15s so close-spaced alarms (e.g., 06:00 -> 06:05) appear live
            LaunchedEffect(Unit) {
                while (true) {
                    delay(15_000L)
                    refreshTick.value = System.currentTimeMillis()
                }
            }

            val queueFlow = remember(db, zoneId) {
                combine(
                    db.medicationDao().observeAll(),
                    db.doseLogDao().observeAll(),
                    db.pausePeriodDao().observeAll(),
                    refreshTick
                ) { medEntities, logEntities, pauseEntities, tickMs ->
                    val clinicalDay = ScheduleCalculator.clinicalDayFor(Instant.ofEpochMilli(tickMs).atZone(zoneId))
                    val slots = ScheduleCalculator.slotsForClinicalDay(
                        medications = medEntities.map { it.toDomain() },
                        clinicalDate = clinicalDay,
                        zoneId = zoneId
                    )
                    ScheduleCalculator.buildActiveAlarmGroups(
                        slots = slots,
                        logs = logEntities.map { it.toDomain() },
                        nowEpochMs = tickMs,
                        pausePeriods = pauseEntities.map { it.toDomain() }
                    )
                }
            }

            val groups by queueFlow.collectAsState(initial = emptyList())
            val isRinging by AlarmRuntimeState.isRinging.collectAsState()
            var hasSeenItems by remember { mutableStateOf(false) }
            val submittedKeys = remember { mutableSetOf<String>() }

            LaunchedEffect(groups, currentSettings.isPaused, currentSettings.pausedUntilUtcMs, isTestAlarm) {
                if (currentSettings.isEffectivelyPaused() && !isTestAlarm) {
                    AlarmForegroundService.stopService(applicationContext)
                    finish()
                    return@LaunchedEffect
                }
                if (groups.isNotEmpty()) {
                    hasSeenItems = true
                } else if (hasSeenItems && !isTestAlarm) {
                    AlarmForegroundService.stopService(applicationContext)
                    AlarmRuntimeBridge.onRescheduleRequested?.invoke()
                    finish()
                }
            }

            AlarmScreen(
                groups = groups,
                isTestAlarm = isTestAlarm,
                isRinging = isRinging,
                ttsEnabled = currentSettings.ttsEnabled,
                snoozeMinutes = currentSettings.snoozeMinutes,
                onSilenceAlarm = {
                    AlarmForegroundService.silenceAlarm(applicationContext)
                },
                onRepeatSpeech = {
                    val repeatIntent = Intent(applicationContext, AlarmForegroundService::class.java).apply {
                        action = AlarmConstants.ACTION_REPEAT_SPEECH
                        putExtra(AlarmConstants.EXTRA_IS_TEST, isTestAlarm)
                    }
                    ContextCompat.startForegroundService(applicationContext, repeatIntent)
                },
                onTake = { item ->
                    if (submittedKeys.add(item.slot.naturalKey)) {
                        scope.launch {
                            recordTaken(db, currentSettings.familyId.ifBlank { "demo-family" }, item)
                            refreshTick.value = System.currentTimeMillis()
                        }
                    }
                },
                onSnooze = { item ->
                    scope.launch {
                        recordSnooze(
                            db,
                            currentSettings.familyId.ifBlank { "demo-family" },
                            item,
                            currentSettings.snoozeMinutes
                        )
                        refreshTick.value = System.currentTimeMillis()
                    }
                },
                onSkip = { item, reason ->
                    if (submittedKeys.add(item.slot.naturalKey)) {
                        scope.launch {
                            recordSkip(db, currentSettings.familyId.ifBlank { "demo-family" }, item, reason)
                            refreshTick.value = System.currentTimeMillis()
                        }
                    }
                },
                onDismissTest = {
                    AlarmForegroundService.stopService(applicationContext)
                    finish()
                }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        isTestAlarmState.value = intent.getBooleanExtra(AlarmConstants.EXTRA_IS_TEST, false)
        refreshTick.value = System.currentTimeMillis()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        // Prevent accidental muting with hardware Volume Down while alarm is actively ringing
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN && AlarmRuntimeState.isRinging.value) {
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun configureLockScreenFlags() {
        // Show directly over the lock screen WITHOUT popping PIN/biometric unlock prompt
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private suspend fun recordTaken(
        db: com.horadoremedio.app.data.local.AppDatabase,
        familyId: String,
        item: ActiveAlarmItem
    ) {
        val now = System.currentTimeMillis()
        val log = DoseLog(
            id = item.existingLog?.id ?: UUID.randomUUID().toString(),
            familyId = familyId,
            medicationId = item.slot.medication.id,
            medicationNameSnapshot = item.slot.medication.name,
            dosageSnapshot = item.slot.medication.dosageDisplay,
            scheduledLocalDate = item.slot.scheduledLocalDate,
            scheduledLocalTime = item.slot.scheduledLocalTime,
            scheduledAtUtcMs = item.slot.scheduledAtUtcMs,
            status = DoseStatus.TAKEN,
            takenAtUtcMs = now,
            snoozeCount = item.snoozeCount,
            snoozedUntilUtcMs = null,
            skipReason = null,
            actorRole = ActorRole.PATIENT,
            updatedAtUtcMs = now
        )
        persistDoseLog(db, log)
    }

    private suspend fun recordSnooze(
        db: com.horadoremedio.app.data.local.AppDatabase,
        familyId: String,
        item: ActiveAlarmItem,
        snoozeMinutes: Int
    ) {
        if (item.snoozeCount >= AlarmConstants.MAX_SNOOZES) return
        val now = System.currentTimeMillis()
        val log = DoseLog(
            id = item.existingLog?.id ?: UUID.randomUUID().toString(),
            familyId = familyId,
            medicationId = item.slot.medication.id,
            medicationNameSnapshot = item.slot.medication.name,
            dosageSnapshot = item.slot.medication.dosageDisplay,
            scheduledLocalDate = item.slot.scheduledLocalDate,
            scheduledLocalTime = item.slot.scheduledLocalTime,
            scheduledAtUtcMs = item.slot.scheduledAtUtcMs,
            status = DoseStatus.SNOOZED,
            takenAtUtcMs = null,
            snoozeCount = item.snoozeCount + 1,
            snoozedUntilUtcMs = now + snoozeMinutes * 60_000L,
            skipReason = null,
            actorRole = ActorRole.PATIENT,
            updatedAtUtcMs = now
        )
        persistDoseLog(db, log)
    }

    private suspend fun recordSkip(
        db: com.horadoremedio.app.data.local.AppDatabase,
        familyId: String,
        item: ActiveAlarmItem,
        reason: String?
    ) {
        val now = System.currentTimeMillis()
        val log = DoseLog(
            id = item.existingLog?.id ?: UUID.randomUUID().toString(),
            familyId = familyId,
            medicationId = item.slot.medication.id,
            medicationNameSnapshot = item.slot.medication.name,
            dosageSnapshot = item.slot.medication.dosageDisplay,
            scheduledLocalDate = item.slot.scheduledLocalDate,
            scheduledLocalTime = item.slot.scheduledLocalTime,
            scheduledAtUtcMs = item.slot.scheduledAtUtcMs,
            status = DoseStatus.SKIPPED,
            takenAtUtcMs = null,
            snoozeCount = item.snoozeCount,
            snoozedUntilUtcMs = null,
            skipReason = reason,
            actorRole = ActorRole.PATIENT,
            updatedAtUtcMs = now
        )
        persistDoseLog(db, log)
    }

    private suspend fun persistDoseLog(db: com.horadoremedio.app.data.local.AppDatabase, log: DoseLog) {
        val hook = AlarmRuntimeBridge.onDoseLogRecorded
        if (hook != null) {
            hook.invoke(log)
        } else {
            db.doseLogDao().upsertByNaturalKey(log.toEntity())
            AlarmRuntimeBridge.onRescheduleRequested?.invoke()
        }
    }
}

@Composable
private fun AlarmScreen(
    groups: List<ActiveAlarmGroup>,
    isTestAlarm: Boolean,
    isRinging: Boolean,
    ttsEnabled: Boolean,
    snoozeMinutes: Int,
    onSilenceAlarm: () -> Unit,
    onRepeatSpeech: () -> Unit,
    onTake: (ActiveAlarmItem) -> Unit,
    onSnooze: (ActiveAlarmItem) -> Unit,
    onSkip: (ActiveAlarmItem, String?) -> Unit,
    onDismissTest: () -> Unit
) {
    var skipCandidate by remember { mutableStateOf<ActiveAlarmItem?>(null) }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Color(0xFF0F2F2E)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 18.dp, vertical = 20.dp)
        ) {
            Text(
                text = if (isTestAlarm) "Teste de Alarme" else "Hora do Remédio",
                color = Color.White,
                fontSize = 30.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Segure o botão verde até completar para confirmar cada medicamento.",
                color = Color(0xFFD1FAE5),
                fontSize = 17.sp
            )

            if (isRinging) {
                Spacer(Modifier.height(14.dp))
                Button(
                    onClick = onSilenceAlarm,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFF59E0B),
                        contentColor = Color(0xFF111827)
                    ),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(60.dp)
                ) {
                    Icon(Icons.AutoMirrored.Filled.VolumeOff, contentDescription = null)
                    Spacer(Modifier.width(10.dp))
                    Text("Desligar som do alarme", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Desliga o toque e a voz. Os remédios continuam na tela até você confirmar.",
                    color = Color(0xFFFDE68A),
                    fontSize = 14.sp
                )
            } else if (groups.isNotEmpty() || isTestAlarm) {
                Spacer(Modifier.height(12.dp))
                Surface(
                    color = Color(0xFF134E4A),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.VolumeOff,
                            contentDescription = null,
                            tint = Color(0xFF99F6E4),
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "Alarme silenciado — os avisos ficam na tela até você confirmar abaixo.",
                            color = Color(0xFFCCFBF1),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            if (ttsEnabled) {
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    onClick = onRepeatSpeech,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                    modifier = Modifier.height(52.dp)
                ) {
                    Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (isRinging) "Ouvir novamente" else "Ouvir remédios novamente",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            if (groups.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                Icons.Default.Medication,
                                contentDescription = null,
                                tint = Color(0xFF0F766E),
                                modifier = Modifier.size(64.dp)
                            )
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = if (isTestAlarm) "Alarme tocando com sucesso!" else "Tudo certo por enquanto!",
                                fontSize = 24.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF111827)
                            )
                            Spacer(Modifier.height(20.dp))
                            Button(
                                onClick = onDismissTest,
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0F766E)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(60.dp)
                            ) {
                                Text("Encerrar", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    groups.forEach { group ->
                        item(key = "hdr-${group.scheduledLocalDate}-${group.scheduledLocalTime}") {
                            val timeStr = ScheduleCalculator.formatLocalTime(group.scheduledLocalTime)
                            val badgeColor = if (group.isOverdue) Color(0xFFDC2626) else Color(0xFF0D9488)
                            val badgeText = if (group.isOverdue) "$timeStr — Em atraso" else "$timeStr — Agora"
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(badgeColor)
                                    .padding(horizontal = 14.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = badgeText,
                                    color = Color.White,
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        items(
                            items = group.items,
                            key = { it.slot.naturalKey }
                        ) { item ->
                            AlarmMedicationCard(
                                item = item,
                                snoozeMinutes = snoozeMinutes,
                                onTake = { onTake(item) },
                                onSnooze = { onSnooze(item) },
                                onSkipClick = { skipCandidate = item }
                            )
                        }
                    }
                }
            }
        }
    }

    skipCandidate?.let { item ->
        var selectedReason by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { skipCandidate = null },
            title = {
                Text("Tem certeza que não vai tomar?", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "${item.slot.medication.name} (${item.slot.medication.dosageDisplay})",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text("Motivo opcional (avisa o cuidador):", fontSize = 15.sp)
                    SkipReason.entries.forEach { reason ->
                        val chosen = selectedReason == reason.labelPt
                        OutlinedButton(
                            onClick = { selectedReason = if (chosen) null else reason.labelPt },
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (chosen) Color(0xFFFEF3C7) else Color.Transparent
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(reason.labelPt, fontSize = 16.sp, color = Color(0xFF111827))
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onSkip(item, selectedReason)
                        skipCandidate = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB91C1C))
                ) {
                    Text("Confirmar Pulo", fontSize = 16.sp)
                }
            },
            dismissButton = {
                TextButton(onClick = { skipCandidate = null }) {
                    Text("Voltar", fontSize = 16.sp)
                }
            }
        )
    }
}

@Composable
private fun AlarmMedicationCard(
    item: ActiveAlarmItem,
    snoozeMinutes: Int,
    onTake: () -> Unit,
    onSnooze: () -> Unit,
    onSkipClick: () -> Unit
) {
    val med = item.slot.medication
    val remainingSnoozes = (AlarmConstants.MAX_SNOOZES - item.snoozeCount).coerceAtLeast(0)

    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFFFFFDF9)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MedicationPhotoImage(
                    localPath = med.photoLocalPath,
                    photoUpdatedAtUtcMs = med.photoUpdatedAtUtcMs,
                    contentDescription = "Foto de ${med.name}",
                    modifier = Modifier
                        .size(92.dp)
                        .clip(RoundedCornerShape(16.dp))
                ) {
                    Box(
                        modifier = Modifier
                            .size(84.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color(0xFFCCFBF1)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.Medication,
                            contentDescription = null,
                            tint = Color(0xFF0F766E),
                            modifier = Modifier.size(44.dp)
                        )
                    }
                }
                Spacer(Modifier.width(16.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = med.name,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color(0xFF111827)
                    )
                    Text(
                        text = med.dosageDisplay,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF0F766E)
                    )
                    if (med.instructions.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFFFEF3C7))
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = med.instructions,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Medium,
                                color = Color(0xFF92400E)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            HoldToConfirmButton(
                label = "TOMEI",
                onConfirmed = onTake
            )

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onSnooze,
                    enabled = remainingSnoozes > 0,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFD97706),
                        disabledContainerColor = Color(0xFFE5E7EB)
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(54.dp)
                ) {
                    Icon(Icons.Default.Snooze, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (remainingSnoozes > 0) "Adiar $snoozeMinutes min ($remainingSnoozes)" else "Sem soneca",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                TextButton(
                    onClick = onSkipClick,
                    modifier = Modifier.height(54.dp)
                ) {
                    Text(
                        text = "Não vou tomar / Pular",
                        color = Color(0xFF7F1D1D),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}
