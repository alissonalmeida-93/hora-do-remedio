package com.horadoremedio.app.ui.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Elderly
import androidx.compose.material.icons.filled.FamilyRestroom
import androidx.compose.material.icons.filled.Medication
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Science
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.horadoremedio.app.data.local.StoredSettings
import com.horadoremedio.app.data.remote.PairingCodeResponse
import com.horadoremedio.app.ui.components.CloudConfigDialog
import com.horadoremedio.app.ui.components.PermissionChecklistCard
import com.horadoremedio.app.ui.components.QrCodeCard
import com.horadoremedio.app.ui.components.QrScannerDialog
import com.horadoremedio.app.ui.theme.AppColors

private enum class OnboardingStep {
    CHOOSE_MODE,
    PATIENT_SETUP,
    PATIENT_PAIRING,
    CAREGIVER_JOIN
}

@Composable
fun OnboardingScreen(
    settings: StoredSettings,
    isBusy: Boolean,
    errorMessage: String?,
    generatedPairing: PairingCodeResponse?,
    onStartDemo: () -> Unit,
    onSetupPatient: (patientName: String, familyName: String, pin: String) -> Unit,
    onReclaimPatient: (codeOrToken: String) -> Unit,
    onJoinCaregiver: (codeOrToken: String, displayName: String) -> Unit,
    onSaveCloudConfig: (url: String, anonKey: String) -> Unit,
    onPatientFinishToHome: () -> Unit,
    onClearError: () -> Unit
) {
    var step by remember(generatedPairing) {
        mutableStateOf(if (generatedPairing != null) OnboardingStep.PATIENT_PAIRING else OnboardingStep.CHOOSE_MODE)
    }
    var showCloudDialog by remember { mutableStateOf(false) }
    var showScanner by remember { mutableStateOf(false) }
    var isTransferMode by remember { mutableStateOf(false) }

    var patientName by remember { mutableStateOf("Mamãe") }
    var familyName by remember { mutableStateOf("Remédios da Mãe") }
    var pin by remember { mutableStateOf("") }
    var joinCode by remember { mutableStateOf("") }
    var caregiverName by remember { mutableStateOf("Filho(a)") }

    Surface(modifier = Modifier.fillMaxSize(), color = AppColors.CreamBg) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.Medication,
                    contentDescription = null,
                    tint = AppColors.TealPrimary,
                    modifier = Modifier.size(38.dp)
                )
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("Hora do Remédio", fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, color = AppColors.Ink)
                    Text("Cuidado diário com alarmes confiáveis", fontSize = 15.sp, color = AppColors.MutedInk)
                }
            }

            if (!errorMessage.isNullOrBlank()) {
                Card(colors = CardDefaults.cardColors(containerColor = AppColors.CrimsonSoft)) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(errorMessage, color = AppColors.CrimsonAlert, modifier = Modifier.weight(1f), fontSize = 14.sp)
                        TextButton(onClick = onClearError) { Text("OK") }
                    }
                }
            }

            when (step) {
                OnboardingStep.CHOOSE_MODE -> {
                    Text(
                        "Como este celular será usado?",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 6.dp)
                    )

                    ModeChoiceCard(
                        icon = Icons.Default.Science,
                        title = "Modo Local / Demonstração",
                        subtitle = "Teste imediatamente sem internet ou conta. Já vem com opção dos 14 remédios, alarme em 5s e troca Paciente ↔ Cuidador.",
                        accent = AppColors.TealPrimary,
                        onClick = onStartDemo
                    )

                    ModeChoiceCard(
                        icon = Icons.Default.Elderly,
                        title = "Celular do Paciente",
                        subtitle = "Tela simples com letras grandes, despertador em tela cheia, voz falada opcional e proteção por PIN.",
                        accent = AppColors.EmeraldTaken,
                        onClick = {
                            isTransferMode = false
                            step = OnboardingStep.PATIENT_SETUP
                        }
                    )

                    ModeChoiceCard(
                        icon = Icons.Default.FamilyRestroom,
                        title = "Celular do Cuidador",
                        subtitle = "Vários cuidadores podem acompanhar 1 paciente. Receba alertas de atraso/pulo (ou silencie só no seu aparelho) e edite horários e fotos.",
                        accent = AppColors.HospitalSlate,
                        onClick = { step = OnboardingStep.CAREGIVER_JOIN }
                    )

                    OutlinedButton(
                        onClick = { showCloudDialog = true },
                        modifier = Modifier.fillMaxWidth().height(50.dp)
                    ) {
                        Icon(Icons.Default.Cloud, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (settings.isCloudConfigured) "Nuvem Supabase configurada"
                            else "Configurar nuvem Supabase (opcional)"
                        )
                    }
                }

                OnboardingStep.PATIENT_SETUP -> {
                    TextButton(onClick = { step = OnboardingStep.CHOOSE_MODE }) { Text("← Voltar") }
                    Text("Configurar Celular do Paciente", fontSize = 22.sp, fontWeight = FontWeight.Bold)

                    if (!isTransferMode) {
                        OutlinedTextField(
                            value = patientName,
                            onValueChange = { patientName = it },
                            label = { Text("Nome da pessoa") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = familyName,
                            onValueChange = { familyName = it },
                            label = { Text("Nome da família / rotina") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = pin,
                            onValueChange = { v -> if (v.length <= 4 && v.all { it.isDigit() }) pin = v },
                            label = { Text("PIN do cuidador (4 dígitos)") },
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        TextButton(onClick = { isTransferMode = true }) {
                            Text("Troquei de celular? Re-vincular com código de transferência")
                        }
                    } else {
                        Text(
                            "Digite ou escaneie o código de transferência gerado no celular do cuidador para recuperar todos os remédios e histórico.",
                            color = AppColors.MutedInk
                        )
                        OutlinedTextField(
                            value = joinCode,
                            onValueChange = { joinCode = it },
                            label = { Text("Código de transferência") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedButton(onClick = { showScanner = true }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.QrCodeScanner, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Escanear QR Code")
                        }
                        TextButton(onClick = { isTransferMode = false }) { Text("Criar nova família em vez disso") }
                    }

                    PermissionChecklistCard(includePatientAlarmPermissions = true)

                    if (!settings.isCloudConfigured) {
                        OutlinedButton(onClick = { showCloudDialog = true }, modifier = Modifier.fillMaxWidth()) {
                            Text("Configurar Supabase antes de continuar")
                        }
                    }

                    Button(
                        onClick = {
                            if (isTransferMode) onReclaimPatient(joinCode)
                            else onSetupPatient(patientName.trim(), familyName.trim(), pin)
                        },
                        enabled = !isBusy && settings.isCloudConfigured &&
                            (if (isTransferMode) joinCode.isNotBlank() else pin.length == 4 && patientName.isNotBlank()),
                        colors = ButtonDefaults.buttonColors(containerColor = AppColors.TealPrimary),
                        modifier = Modifier.fillMaxWidth().height(56.dp)
                    ) {
                        if (isBusy) CircularProgressIndicator(color = Color.White, modifier = Modifier.size(22.dp))
                        else Text(if (isTransferMode) "Re-vincular Celular" else "Criar e Gerar Código", fontSize = 17.sp)
                    }
                }

                OnboardingStep.PATIENT_PAIRING -> {
                    Text("Vincular um Cuidador", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "No celular do cuidador, escolha \"Celular do Cuidador\" e digite ou escaneie o código abaixo (válido por 15 min):",
                        color = AppColors.MutedInk
                    )
                    generatedPairing?.let {
                        QrCodeCard(
                            code = it.code,
                            qrPayload = it.qrToken.ifBlank { it.code },
                            expiresLabel = "Expira em 15 minutos"
                        )
                    }
                    Button(
                        onClick = onPatientFinishToHome,
                        colors = ButtonDefaults.buttonColors(containerColor = AppColors.EmeraldTaken),
                        modifier = Modifier.fillMaxWidth().height(58.dp)
                    ) {
                        Text("Ir para a tela inicial do Paciente", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    }
                }

                OnboardingStep.CAREGIVER_JOIN -> {
                    TextButton(onClick = { step = OnboardingStep.CHOOSE_MODE }) { Text("← Voltar") }
                    Text("Conectar como Cuidador", fontSize = 22.sp, fontWeight = FontWeight.Bold)

                    OutlinedTextField(
                        value = caregiverName,
                        onValueChange = { caregiverName = it },
                        label = { Text("Seu nome (ex.: Maria, Filho)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = joinCode,
                        onValueChange = { joinCode = it },
                        label = { Text("Código de 6 dígitos ou token QR") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(onClick = { showScanner = true }, modifier = Modifier.fillMaxWidth().height(50.dp)) {
                        Icon(Icons.Default.QrCodeScanner, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Escanear QR Code do Paciente")
                    }

                    PermissionChecklistCard(includePatientAlarmPermissions = false)

                    if (!settings.isCloudConfigured) {
                        OutlinedButton(onClick = { showCloudDialog = true }, modifier = Modifier.fillMaxWidth()) {
                            Text("Configurar Supabase antes de conectar")
                        }
                    }

                    Button(
                        onClick = { onJoinCaregiver(joinCode, caregiverName) },
                        enabled = !isBusy && settings.isCloudConfigured && joinCode.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = AppColors.HospitalSlate),
                        modifier = Modifier.fillMaxWidth().height(56.dp)
                    ) {
                        if (isBusy) CircularProgressIndicator(color = Color.White, modifier = Modifier.size(22.dp))
                        else Text("Conectar à Família", fontSize = 17.sp)
                    }
                }
            }
        }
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

    if (showScanner) {
        QrScannerDialog(
            onScanned = { scanned ->
                joinCode = scanned
                showScanner = false
            },
            onDismiss = { showScanner = false }
        )
    }
}

@Composable
private fun ModeChoiceCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    accent: Color,
    onClick: () -> Unit
) {
    Card(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                color = accent.copy(alpha = 0.14f),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.size(54.dp)
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.padding(12.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = AppColors.Ink)
                Spacer(Modifier.height(4.dp))
                Text(subtitle, fontSize = 14.sp, color = AppColors.MutedInk)
            }
        }
    }
}
