package com.horadoremedio.app.ui.caregiver

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.LocalHospital
import androidx.compose.material.icons.filled.PersonRemove
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.horadoremedio.app.data.local.StoredSettings
import com.horadoremedio.app.data.remote.PairingCodeResponse
import com.horadoremedio.app.domain.ActorRole
import com.horadoremedio.app.domain.AppMode
import com.horadoremedio.app.domain.FamilyMember
import com.horadoremedio.app.ui.components.CloudConfigDialog
import com.horadoremedio.app.ui.components.HospitalPauseDialog
import com.horadoremedio.app.ui.components.PermissionChecklistCard
import com.horadoremedio.app.ui.components.PinDialog
import com.horadoremedio.app.ui.components.QrCodeCard
import com.horadoremedio.app.ui.theme.AppColors

@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
fun CaregiverSettingsScreen(
    settings: StoredSettings,
    members: List<FamilyMember>,
    pairingCode: PairingCodeResponse?,
    transferCode: PairingCodeResponse?,
    onToggleTts: (Boolean) -> Unit,
    onSetSnoozeMinutes: (Int) -> Unit,
    onSetDelayToleranceMinutes: (Int) -> Unit,
    onActivatePause: (String, Long?) -> Unit,
    onResumePause: () -> Unit,
    onResetPatientPin: (String) -> Unit,
    onGeneratePairingCode: () -> Unit,
    onGenerateTransferCode: () -> Unit,
    onRevokeMember: (String) -> Unit,
    onSaveCloudConfig: (String, String) -> Unit,
    onTestAlarm5s: () -> Unit,
    onSwitchDemoToPatient: () -> Unit,
    onUnpair: () -> Unit
) {
    val isDemo = settings.appMode == AppMode.LOCAL_DEMO
    var showPauseDialog by remember { mutableStateOf(false) }
    var showPinReset by remember { mutableStateOf(false) }
    var showCloudDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (isDemo) {
            Card(colors = CardDefaults.cardColors(containerColor = AppColors.TealSoft), shape = RoundedCornerShape(18.dp)) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Controles do Modo Demonstração", fontWeight = FontWeight.Bold, color = AppColors.TealDark)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onSwitchDemoToPatient,
                            colors = ButtonDefaults.buttonColors(containerColor = AppColors.TealPrimary),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.SwapHoriz, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Ver Paciente")
                        }
                        OutlinedButton(onClick = onTestAlarm5s, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.Alarm, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Alarme 5s")
                        }
                    }
                }
            }
        }

        // Hospital Pause
        Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(18.dp)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.LocalHospital, contentDescription = null, tint = AppColors.HospitalSlate)
                    Spacer(Modifier.width(8.dp))
                    Text("Modo Hospital / Pausar Tudo", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                }
                Text(
                    "Suspende todos os alarmes no celular do paciente e evita alertas de atraso enquanto as enfermeiras administram.",
                    fontSize = 13.sp,
                    color = AppColors.MutedInk
                )
                if (settings.isPaused) {
                    Button(
                        onClick = onResumePause,
                        colors = ButtonDefaults.buttonColors(containerColor = AppColors.EmeraldTaken),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Retomar Alarmes Agora") }
                } else {
                    Button(
                        onClick = { showPauseDialog = true },
                        colors = ButtonDefaults.buttonColors(containerColor = AppColors.HospitalSlate),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Ativar Pausa Global") }
                }
            }
        }

        // Alarm preferences (synced to Patient phone)
        Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(18.dp)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Preferências do Alarme", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Voz falada (TTS pt-BR)", fontWeight = FontWeight.SemiBold)
                        Text("Lê o nome e a dose do remédio no despertador", fontSize = 13.sp, color = AppColors.MutedInk)
                    }
                    Switch(checked = settings.ttsEnabled, onCheckedChange = onToggleTts)
                }

                Text("Tempo padrão do botão Adiar:", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(5, 10, 15).forEach { min ->
                        FilterChip(
                            selected = settings.snoozeMinutes == min,
                            onClick = { onSetSnoozeMinutes(min) },
                            label = { Text("$min min") }
                        )
                    }
                }

                Text("Tolerância antes do alerta de atraso:", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(10, 15, 20, 30).forEach { min ->
                        FilterChip(
                            selected = settings.defaultDelayMinutes == min,
                            onClick = { onSetDelayToleranceMinutes(min) },
                            label = { Text("$min min") }
                        )
                    }
                }
            }
        }

        // Security & Pairing
        Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(18.dp)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Família e Segurança", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                OutlinedButton(onClick = { showPinReset = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Redefinir PIN do celular do paciente")
                }
                if (!isDemo) {
                    OutlinedButton(onClick = onGeneratePairingCode, modifier = Modifier.fillMaxWidth()) {
                        Text("Convidar outro cuidador (código/QR)")
                    }
                    pairingCode?.let {
                        QrCodeCard(code = it.code, qrPayload = it.qrToken.ifBlank { it.code }, expiresLabel = "Válido por 15 min")
                    }
                    OutlinedButton(onClick = onGenerateTransferCode, modifier = Modifier.fillMaxWidth()) {
                        Text("Re-vincular celular do paciente")
                    }
                    transferCode?.let {
                        QrCodeCard(code = it.code, qrPayload = it.qrToken.ifBlank { it.code }, expiresLabel = "Transferência (15 min)")
                    }
                    if (members.isNotEmpty()) {
                        Text("Dispositivos conectados:", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        members.forEach { m ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(m.displayName, fontWeight = FontWeight.Medium)
                                    Text(m.role.labelPt, fontSize = 12.sp, color = AppColors.MutedInk)
                                }
                                if (m.role == ActorRole.CAREGIVER) {
                                    IconButton(onClick = { onRevokeMember(m.id) }) {
                                        Icon(Icons.Default.PersonRemove, contentDescription = "Revogar", tint = AppColors.CrimsonAlert)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        PermissionChecklistCard(includePatientAlarmPermissions = isDemo)

        OutlinedButton(onClick = { showCloudDialog = true }, modifier = Modifier.fillMaxWidth()) {
            Text("Configurar nuvem Supabase")
        }

        TextButton(onClick = onUnpair, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text("Desvincular / Voltar ao início", color = AppColors.CrimsonAlert)
        }
        Spacer(Modifier.height(16.dp))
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
    if (showPinReset) {
        PinDialog(
            title = "Novo PIN do paciente",
            confirmLabel = "Salvar PIN",
            onDismiss = { showPinReset = false },
            onConfirm = { newPin ->
                onResetPatientPin(newPin)
                showPinReset = false
            }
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
}
