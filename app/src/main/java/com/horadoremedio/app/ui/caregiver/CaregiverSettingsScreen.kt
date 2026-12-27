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
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LocalHospital
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PersonRemove
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.AlertDialog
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
import com.horadoremedio.app.BuildConfig
import com.horadoremedio.app.data.local.StoredSettings
import com.horadoremedio.app.data.remote.PairingCodeResponse
import com.horadoremedio.app.domain.ActorRole
import com.horadoremedio.app.domain.AppMode
import com.horadoremedio.app.domain.FamilyMember
import com.horadoremedio.app.ui.components.AppUpdateCard
import com.horadoremedio.app.ui.components.CloudConfigDialog
import com.horadoremedio.app.ui.components.EditNameDialog
import com.horadoremedio.app.ui.components.HospitalPauseDialog
import com.horadoremedio.app.ui.components.PermissionChecklistCard
import com.horadoremedio.app.ui.components.PinDialog
import com.horadoremedio.app.ui.components.QrCodeCard
import com.horadoremedio.app.ui.theme.AppColors
import com.horadoremedio.app.update.UpdateManifest
import com.horadoremedio.app.update.UpdateUiState

@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
fun CaregiverSettingsScreen(
    settings: StoredSettings,
    members: List<FamilyMember>,
    currentUserId: String?,
    pairingCode: PairingCodeResponse?,
    transferCode: PairingCodeResponse?,
    updateState: UpdateUiState,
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
    val isDemo = settings.appMode == AppMode.LOCAL_DEMO
    var showPauseDialog by remember { mutableStateOf(false) }
    var showPinReset by remember { mutableStateOf(false) }
    var showCloudDialog by remember { mutableStateOf(false) }
    var showEditPatientName by remember { mutableStateOf(false) }
    var showEditMyName by remember { mutableStateOf(false) }
    var memberToRename by remember { mutableStateOf<FamilyMember?>(null) }
    var memberToRevoke by remember { mutableStateOf<FamilyMember?>(null) }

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

        // Per-caregiver notifications mute
        Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(18.dp)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.NotificationsOff, contentDescription = null, tint = AppColors.TealPrimary)
                    Spacer(Modifier.width(8.dp))
                    Text("Notificações neste celular", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Silenciar alertas neste celular", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Desativa notificações push só neste aparelho; você continua vendo tudo ao abrir o app. Não afeta outros cuidadores.",
                            fontSize = 13.sp,
                            color = AppColors.MutedInk
                        )
                    }
                    Switch(
                        checked = settings.caregiverAlertsMuted,
                        onCheckedChange = onToggleCaregiverAlertsMuted
                    )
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

        // Family, Names, Multi-caregiver & Security
        Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(18.dp)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Família, Nomes e Cuidadores", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Text(
                    "Vários cuidadores podem monitorar o mesmo paciente ao mesmo tempo, cada um escolhendo se recebe notificações.",
                    fontSize = 13.sp,
                    color = AppColors.MutedInk
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Nome do paciente", fontSize = 12.sp, color = AppColors.MutedInk)
                        Text(settings.patientName, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    }
                    IconButton(onClick = { showEditPatientName = true }) {
                        Icon(Icons.Default.Edit, contentDescription = "Editar nome do paciente", tint = AppColors.TealPrimary)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Seu nome (este aparelho)", fontSize = 12.sp, color = AppColors.MutedInk)
                        Text(settings.displayName.ifBlank { "Cuidador" }, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    }
                    IconButton(onClick = { showEditMyName = true }) {
                        Icon(Icons.Default.Edit, contentDescription = "Editar seu nome", tint = AppColors.TealPrimary)
                    }
                }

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
                }
                if (members.isNotEmpty()) {
                    Text("Dispositivos conectados:", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    members.forEach { m ->
                        val isSelf = (isDemo && m.id == "demo-caregiver-1") ||
                            (!currentUserId.isNullOrBlank() && m.userId == currentUserId)
                        val roleSubtitle = buildString {
                            append(m.role.labelPt)
                            if (isSelf) append(" (este aparelho)")
                            if (m.role == ActorRole.CAREGIVER && m.alertsMuted) append(" • Alertas silenciados")
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(m.displayName, fontWeight = FontWeight.Medium)
                                Text(roleSubtitle, fontSize = 12.sp, color = AppColors.MutedInk)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(onClick = { memberToRename = m }) {
                                    Icon(Icons.Default.Edit, contentDescription = "Renomear ${m.displayName}", tint = AppColors.TealPrimary)
                                }
                                if (!isDemo && m.role == ActorRole.CAREGIVER && !isSelf) {
                                    IconButton(onClick = { memberToRevoke = m }) {
                                        Icon(Icons.Default.PersonRemove, contentDescription = "Revogar", tint = AppColors.CrimsonAlert)
                                    }
                                }
                            }
                        }
                    }
                }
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
    if (showEditPatientName) {
        EditNameDialog(
            title = "Editar nome do paciente",
            label = "Nome do paciente",
            initialValue = settings.patientName,
            onConfirm = { newName ->
                onUpdatePatientName(newName)
                showEditPatientName = false
            },
            onDismiss = { showEditPatientName = false }
        )
    }
    if (showEditMyName) {
        EditNameDialog(
            title = "Editar seu nome",
            label = "Seu nome (cuidador)",
            initialValue = settings.displayName.ifBlank { "Cuidador" },
            onConfirm = { newName ->
                onUpdateMyCaregiverName(newName)
                showEditMyName = false
            },
            onDismiss = { showEditMyName = false }
        )
    }
    memberToRename?.let { target ->
        EditNameDialog(
            title = if (target.role == ActorRole.PATIENT) "Renomear paciente" else "Renomear cuidador",
            label = "Nome",
            initialValue = target.displayName,
            onConfirm = { newName ->
                onRenameMember(target, newName)
                memberToRename = null
            },
            onDismiss = { memberToRename = null }
        )
    }
    memberToRevoke?.let { target ->
        AlertDialog(
            onDismissRequest = { memberToRevoke = null },
            title = { Text("Revogar acesso de ${target.displayName}?", fontWeight = FontWeight.Bold) },
            text = { Text("Este cuidador deixará de acompanhar a rotina até ser convidado novamente com um novo código.") },
            confirmButton = {
                Button(
                    onClick = {
                        onRevokeMember(target.id)
                        memberToRevoke = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AppColors.CrimsonAlert)
                ) {
                    Text("Revogar")
                }
            },
            dismissButton = {
                TextButton(onClick = { memberToRevoke = null }) { Text("Cancelar") }
            }
        )
    }
}
