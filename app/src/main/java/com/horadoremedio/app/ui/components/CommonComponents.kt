package com.horadoremedio.app.ui.components

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.speech.tts.TextToSpeech
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.LocalHospital
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import coil.compose.rememberAsyncImagePainter
import coil.request.ImageRequest
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.horadoremedio.app.alarm.HoldToConfirmButton
import com.horadoremedio.app.domain.Medication
import com.horadoremedio.app.domain.PrnLog
import com.horadoremedio.app.domain.ScheduleCalculator
import com.horadoremedio.app.domain.SkipReason
import com.horadoremedio.app.ui.theme.AppColors
import com.horadoremedio.app.update.UpdateManifest
import com.horadoremedio.app.update.UpdateUiState
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors

@Composable
fun MedicationPhotoImage(
    localPath: String?,
    photoUpdatedAtUtcMs: Long?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    placeholder: @Composable () -> Unit
) {
    val context = LocalContext.current
    val file = localPath?.takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.exists() }
    if (file != null) {
        val versionKey = "${file.absolutePath}|${photoUpdatedAtUtcMs ?: 0L}|${file.lastModified()}|${file.length()}"
        val request = remember(versionKey) {
            ImageRequest.Builder(context)
                .data(file)
                .memoryCacheKey(versionKey)
                .diskCacheKey(versionKey)
                .crossfade(false)
                .build()
        }
        Image(
            painter = rememberAsyncImagePainter(model = request),
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = modifier
        )
    } else {
        placeholder()
    }
}

@Composable
fun EditNameDialog(
    title: String,
    label: String,
    initialValue: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var value by remember(initialValue) { mutableStateOf(initialValue) }
    val clean = value.trim()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = { Text(label) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(clean) },
                enabled = clean.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(containerColor = AppColors.TealPrimary)
            ) {
                Text("Salvar")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancelar") }
        }
    )
}

@Composable
fun PinDialog(
    title: String = "Digite o PIN do cuidador",
    confirmLabel: String = "Entrar",
    errorMessage: String? = null,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var pin by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = pin,
                    onValueChange = { value ->
                        if (value.length <= 4 && value.all { it.isDigit() }) pin = value
                    },
                    label = { Text("PIN de 4 dígitos") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (!errorMessage.isNullOrBlank()) {
                    Text(errorMessage, color = AppColors.CrimsonAlert, fontSize = 14.sp)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(pin) },
                enabled = pin.length == 4,
                colors = ButtonDefaults.buttonColors(containerColor = AppColors.TealPrimary)
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancelar") }
        }
    )
}

@Composable
fun QrCodeCard(
    code: String,
    qrPayload: String,
    expiresLabel: String? = null
) {
    val bitmap = remember(qrPayload) { generateQrBitmap(qrPayload, 420) }
    Card(
        colors = CardDefaults.cardColors(containerColor = Color.White),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .padding(20.dp)
                .fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("Código de vinculação", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Spacer(Modifier.height(8.dp))
            Text(
                text = code.chunked(3).joinToString(" "),
                fontSize = 36.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 4.sp,
                color = AppColors.TealPrimary
            )
            if (!expiresLabel.isNullOrBlank()) {
                Text(expiresLabel, fontSize = 13.sp, color = AppColors.MutedInk)
            }
            if (bitmap != null) {
                Spacer(Modifier.height(14.dp))
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = "QR Code de pareamento",
                    modifier = Modifier
                        .size(200.dp)
                        .clip(RoundedCornerShape(12.dp))
                )
            }
        }
    }
}

private fun generateQrBitmap(content: String, sizePx: Int): Bitmap? {
    if (content.isBlank()) return null
    return runCatching {
        val bitMatrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx)
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.RGB_565)
        for (x in 0 until sizePx) {
            for (y in 0 until sizePx) {
                bmp.setPixel(x, y, if (bitMatrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
            }
        }
        bmp
    }.getOrNull()
}

@OptIn(ExperimentalGetImage::class)
@Composable
fun QrScannerDialog(
    onScanned: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var hasCameraPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasCameraPerm = granted
    }
    var scannedOnce by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (!hasCameraPerm) permLauncher.launch(Manifest.permission.CAMERA)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.QrCodeScanner, contentDescription = null, tint = AppColors.TealPrimary)
                Spacer(Modifier.width(8.dp))
                Text("Escanear QR Code")
            }
        },
        text = {
            if (!hasCameraPerm) {
                Text("Permita o uso da câmera para escanear o QR Code do celular do paciente.")
            } else {
                val cameraExecutor = remember { Executors.newSingleThreadExecutor() }
                DisposableEffect(Unit) {
                    onDispose { cameraExecutor.shutdown() }
                }
                AndroidView(
                    factory = { ctx ->
                        val previewView = PreviewView(ctx)
                        val providerFuture = ProcessCameraProvider.getInstance(ctx)
                        providerFuture.addListener({
                            val cameraProvider = providerFuture.get()
                            val preview = Preview.Builder().build().also {
                                it.setSurfaceProvider(previewView.surfaceProvider)
                            }
                            val scanner = BarcodeScanning.getClient()
                            val analysis = ImageAnalysis.Builder()
                                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                .build()
                            analysis.setAnalyzer(cameraExecutor) { proxy ->
                                val mediaImage = proxy.image
                                if (mediaImage != null && !scannedOnce) {
                                    val img = InputImage.fromMediaImage(mediaImage, proxy.imageInfo.rotationDegrees)
                                    scanner.process(img)
                                        .addOnSuccessListener { barcodes ->
                                            val raw = barcodes.firstOrNull()?.rawValue
                                            if (!raw.isNullOrBlank() && !scannedOnce) {
                                                scannedOnce = true
                                                onScanned(raw)
                                            }
                                        }
                                        .addOnCompleteListener { proxy.close() }
                                } else {
                                    proxy.close()
                                }
                            }
                            runCatching {
                                cameraProvider.unbindAll()
                                cameraProvider.bindToLifecycle(
                                    lifecycleOwner,
                                    CameraSelector.DEFAULT_BACK_CAMERA,
                                    preview,
                                    analysis
                                )
                            }
                        }, ContextCompat.getMainExecutor(ctx))
                        previewView
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(260.dp)
                        .clip(RoundedCornerShape(16.dp))
                )
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Fechar") }
        }
    )
}

@Composable
fun PermissionChecklistCard(
    includePatientAlarmPermissions: Boolean = true
) {
    val context = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        tick++
    }

    val notifOk = remember(tick) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else true
    }
    val exactOk = remember(tick) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).canScheduleExactAlarms()
        } else true
    }
    val fullScreenOk = remember(tick) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).canUseFullScreenIntent()
        } else true
    }
    val batteryOk = remember(tick) {
        (context.getSystemService(Context.POWER_SERVICE) as PowerManager)
            .isIgnoringBatteryOptimizations(context.packageName)
    }

    var ttsPtBrStatus by remember { mutableStateOf<Boolean?>(null) }
    if (includePatientAlarmPermissions) {
        DisposableEffect(Unit) {
            var engine: TextToSpeech? = null
            engine = TextToSpeech(context.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    val res = engine?.isLanguageAvailable(Locale("pt", "BR")) ?: TextToSpeech.LANG_MISSING_DATA
                    ttsPtBrStatus = res >= TextToSpeech.LANG_AVAILABLE
                } else {
                    ttsPtBrStatus = false
                }
            }
            onDispose { runCatching { engine?.shutdown() } }
        }
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = Color.White),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Permissões essenciais", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                TextButton(onClick = { tick++ }) { Text("Atualizar") }
            }

            PermRow(
                title = "Notificações",
                subtitle = if (notifOk) "Liberado" else "Necessário para avisar horários e atrasos",
                ok = notifOk,
                onFix = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
            )

            if (includePatientAlarmPermissions) {
                PermRow(
                    title = "Alarmes exatos",
                    subtitle = if (exactOk) "Liberado" else "Garante o toque no minuto exato",
                    ok = exactOk,
                    onFix = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            runCatching {
                                context.startActivity(
                                    Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                                        data = Uri.parse("package:${context.packageName}")
                                    }
                                )
                            }
                        }
                    }
                )
                PermRow(
                    title = "Tela cheia no bloqueio",
                    subtitle = if (fullScreenOk) "Liberado" else "Permite abrir o despertador com a tela apagada",
                    ok = fullScreenOk,
                    onFix = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                            runCatching {
                                context.startActivity(
                                    Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                                        data = Uri.parse("package:${context.packageName}")
                                    }
                                )
                            }
                        }
                    }
                )
                PermRow(
                    title = "Sem economia de bateria",
                    subtitle = if (batteryOk) "Liberado" else "Evita que o celular silencie o alarme em repouso",
                    ok = batteryOk,
                    onFix = {
                        runCatching {
                            context.startActivity(
                                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                    data = Uri.parse("package:${context.packageName}")
                                }
                            )
                        }
                    }
                )
                PermRow(
                    title = "Voz em Português (TTS)",
                    subtitle = when (ttsPtBrStatus) {
                        true -> "Voz pt-BR pronta"
                        false -> "Instale o pacote de voz pt-BR (opcional)"
                        null -> "Verificando..."
                    },
                    ok = ttsPtBrStatus != false,
                    onFix = {
                        runCatching { context.startActivity(Intent("com.android.settings.TTS_SETTINGS")) }
                    }
                )
            }
        }
    }
}

@Composable
private fun PermRow(title: String, subtitle: String, ok: Boolean, onFix: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (ok) AppColors.EmeraldSoft else AppColors.AmberSoft)
            .clickable(enabled = !ok, onClick = onFix)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = if (ok) Icons.Default.CheckCircle else Icons.Default.Warning,
            contentDescription = null,
            tint = if (ok) AppColors.EmeraldTaken else AppColors.AmberWarn
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = AppColors.Ink)
            Text(subtitle, fontSize = 13.sp, color = AppColors.MutedInk)
        }
        if (!ok) {
            Text("Ativar", color = AppColors.TealDark, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }
    }
}

@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
fun HospitalPauseDialog(
    onConfirm: (reason: String, pausedUntilUtcMs: Long?) -> Unit,
    onDismiss: () -> Unit
) {
    var reason by remember { mutableStateOf("No hospital") }
    var selectedHours by remember { mutableStateOf<Int?>(null) } // null = até retomar manualmente
    val presets = listOf("No hospital", "Internada", "Exames / Consulta", "Em viagem")

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.LocalHospital, contentDescription = null, tint = AppColors.HospitalSlate) },
        title = { Text("Pausar todos os alarmes?", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Ideal para internação ou hospital: todos os despertadores e alertas de atraso ficam suspensos sem marcar falhas no histórico.",
                    fontSize = 14.sp,
                    color = AppColors.MutedInk
                )
                OutlinedTextField(
                    value = reason,
                    onValueChange = { reason = it },
                    label = { Text("Motivo") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    presets.forEach { p ->
                        FilterChip(
                            selected = reason == p,
                            onClick = { reason = p },
                            label = { Text(p) }
                        )
                    }
                }
                Text("Retomar automaticamente:", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(null to "Manualmente", 12 to "Em 12h", 24 to "Em 24h", 48 to "Em 48h").forEach { (hrs, lbl) ->
                        FilterChip(
                            selected = selectedHours == hrs,
                            onClick = { selectedHours = hrs },
                            label = { Text(lbl) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val until = selectedHours?.let { System.currentTimeMillis() + it * 3_600_000L }
                    onConfirm(reason.ifBlank { "No hospital" }, until)
                },
                colors = ButtonDefaults.buttonColors(containerColor = AppColors.HospitalSlate)
            ) {
                Text("Pausar Tudo")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancelar") }
        }
    )
}

@Composable
fun SkipReasonDialog(
    medicationName: String,
    dosage: String,
    onConfirm: (String?) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedReason by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Marcar como pulado?", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("$medicationName — $dosage", fontWeight = FontWeight.SemiBold)
                Text("Motivo opcional:", fontSize = 14.sp, color = AppColors.MutedInk)
                SkipReason.entries.forEach { reason ->
                    val chosen = selectedReason == reason.labelPt
                    OutlinedButton(
                        onClick = { selectedReason = if (chosen) null else reason.labelPt },
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (chosen) AppColors.AmberSoft else Color.Transparent
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(reason.labelPt, color = AppColors.Ink)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(selectedReason) },
                colors = ButtonDefaults.buttonColors(containerColor = AppColors.CrimsonAlert)
            ) {
                Text("Confirmar Pulo")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancelar") }
        }
    )
}

@Composable
fun PrnLogDialog(
    prnMedications: List<Medication>,
    latestLogsByMedId: Map<String, PrnLog>,
    timezone: String,
    onConfirmTake: (Medication, String?) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedMed by remember { mutableStateOf(prnMedications.firstOrNull()) }
    var note by remember { mutableStateOf("") }
    var submitted by remember { mutableStateOf(false) }
    val zoneId = remember(timezone) { runCatching { ZoneId.of(timezone) }.getOrDefault(ZoneId.systemDefault()) }
    val fmt = remember { DateTimeFormatter.ofPattern("HH:mm") }
    val dateFmt = remember { DateTimeFormatter.ofPattern("dd/MM 'às' HH:mm") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Remédio se necessário", fontWeight = FontWeight.Bold, fontSize = 22.sp) },
        text = {
            if (prnMedications.isEmpty()) {
                Text("Nenhum remédio \"se necessário\" cadastrado ainda. O cuidador pode adicionar na aba Remédios.")
            } else {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    prnMedications.forEach { med ->
                        val chosen = selectedMed?.id == med.id
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (chosen) AppColors.TealSoft else Color(0xFFF3F4F6))
                                .clickable { selectedMed = med }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(med.name, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                                Text(med.dosageDisplay, fontSize = 15.sp, color = AppColors.TealDark)
                            }
                        }
                    }

                    selectedMed?.let { med ->
                        val latest = latestLogsByMedId[med.id]
                        val lastLabel = if (latest != null) {
                            val zdt = Instant.ofEpochMilli(latest.takenAtUtcMs).atZone(zoneId)
                            val today = LocalDate.now(zoneId)
                            if (zdt.toLocalDate() == today) {
                                "Última vez tomado: hoje às ${zdt.format(fmt)}"
                            } else {
                                "Última vez tomado: ${zdt.format(dateFmt)}"
                            }
                        } else {
                            "Ainda não registrado antes"
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (latest != null) AppColors.AmberSoft else AppColors.EmeraldSoft)
                                .padding(12.dp)
                        ) {
                            Text(
                                text = lastLabel,
                                fontWeight = FontWeight.Bold,
                                color = if (latest != null) Color(0xFF92400E) else AppColors.EmeraldTaken,
                                fontSize = 15.sp
                            )
                        }

                        OutlinedTextField(
                            value = note,
                            onValueChange = { note = it },
                            label = { Text("Motivo / observação (opcional)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        HoldToConfirmButton(
                            label = "REGISTRAR DOSE",
                            onConfirmed = {
                                if (!submitted) {
                                    submitted = true
                                    onConfirmTake(med, note.takeIf { it.isNotBlank() })
                                    onDismiss()
                                }
                            }
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Fechar") }
        }
    )
}

@Composable
fun CloudConfigDialog(
    currentUrl: String,
    currentAnonKey: String,
    onSave: (url: String, anonKey: String) -> Unit,
    onDismiss: () -> Unit
) {
    var url by remember { mutableStateOf(currentUrl) }
    var anonKey by remember { mutableStateOf(currentAnonKey) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Conexão Supabase (Nuvem)", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Cole a URL do projeto e a chave anon/publishable do seu Supabase gratuito (consulte GUIA_CONFIGURACAO.md).",
                    fontSize = 13.sp,
                    color = AppColors.MutedInk
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("URL Supabase (https://...supabase.co)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = anonKey,
                    onValueChange = { anonKey = it },
                    label = { Text("Anon Key") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(url.trim(), anonKey.trim()) },
                colors = ButtonDefaults.buttonColors(containerColor = AppColors.TealPrimary)
            ) {
                Text("Salvar")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancelar") }
        }
    )
}

fun formatRelativeMinutesPt(targetEpochMs: Long, nowEpochMs: Long): String {
    val diffMin = ((targetEpochMs - nowEpochMs) / 60_000L)
    return when {
        diffMin < -1 -> "Atrasado há ${-diffMin} min"
        diffMin in -1..1 -> "Agora"
        diffMin < 60 -> "Em $diffMin min"
        else -> {
            val h = diffMin / 60
            val m = diffMin % 60
            if (m == 0L) "Em ${h}h" else "Em ${h}h ${m}min"
        }
    }
}

fun formatLastSeenPt(lastSeenMs: Long?, nowEpochMs: Long): Pair<String, Boolean> {
    if (lastSeenMs == null) return "Sem comunicação ainda" to false
    val diffMin = ((nowEpochMs - lastSeenMs) / 60_000L).coerceAtLeast(0L)
    return when {
        diffMin < 2 -> "Online agora" to true
        diffMin < 60 -> "Visto há $diffMin min" to (diffMin <= 45)
        diffMin < 1440 -> "Sem sinal há ${diffMin / 60}h" to false
        else -> "Sem sinal há ${diffMin / 1440}d" to false
    }
}

@Composable
fun AppUpdateCard(
    updateState: UpdateUiState,
    currentVersionName: String,
    currentVersionCode: Int,
    compactBanner: Boolean = false,
    onCheckUpdates: () -> Unit,
    onStartDownload: (UpdateManifest) -> Unit,
    onOpenInstallPermission: () -> Unit,
    onInstallDownloaded: () -> Unit,
    onDismiss: () -> Unit
) {
    val bgColor = when (updateState) {
        is UpdateUiState.Available,
        is UpdateUiState.Downloading,
        is UpdateUiState.ReadyToInstall,
        is UpdateUiState.NeedsInstallPermission -> AppColors.TealSoft
        is UpdateUiState.Error -> AppColors.CrimsonSoft
        is UpdateUiState.UpToDate -> AppColors.EmeraldSoft
        else -> Color.White
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = bgColor),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(if (compactBanner) 12.dp else 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(
                        Icons.Default.SystemUpdate,
                        contentDescription = null,
                        tint = if (updateState is UpdateUiState.Error) AppColors.CrimsonAlert else AppColors.TealDark
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (compactBanner) "Atualização do aplicativo" else "Atualizações do aplicativo",
                        fontWeight = FontWeight.Bold,
                        fontSize = if (compactBanner) 15.sp else 17.sp,
                        color = AppColors.Ink
                    )
                }
                if (compactBanner && (updateState is UpdateUiState.Available || updateState is UpdateUiState.Error)) {
                    TextButton(onClick = onDismiss) { Text("Depois", fontSize = 12.sp) }
                }
            }

            if (!compactBanner) {
                Text(
                    text = "Versão instalada: v$currentVersionName (código $currentVersionCode)",
                    fontSize = 13.sp,
                    color = AppColors.MutedInk
                )
            }

            when (updateState) {
                UpdateUiState.Idle -> {
                    if (!compactBanner) {
                        Text(
                            "Atualiza por cima sem perder nenhum remédio ou histórico.",
                            fontSize = 13.sp,
                            color = AppColors.MutedInk
                        )
                        OutlinedButton(onClick = onCheckUpdates, modifier = Modifier.fillMaxWidth()) {
                            Text("Verificar atualizações")
                        }
                    }
                }
                UpdateUiState.Checking -> {
                    Text("Verificando no GitHub Releases...", fontSize = 13.sp, color = AppColors.TealDark)
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                is UpdateUiState.UpToDate -> {
                    Text(
                        "Você já está na versão mais recente (v${updateState.currentVersionName}).",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = AppColors.EmeraldTaken
                    )
                    if (!compactBanner) {
                        OutlinedButton(onClick = onCheckUpdates, modifier = Modifier.fillMaxWidth()) {
                            Text("Verificar novamente")
                        }
                    }
                }
                is UpdateUiState.Available -> {
                    Text(
                        "Nova versão disponível: v${updateState.manifest.versionName}",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.TealDark
                    )
                    if (updateState.manifest.notes.isNotBlank()) {
                        Text(updateState.manifest.notes, fontSize = 13.sp, color = AppColors.Ink)
                    }
                    Button(
                        onClick = { onStartDownload(updateState.manifest) },
                        colors = ButtonDefaults.buttonColors(containerColor = AppColors.TealPrimary),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Atualizar para v${updateState.manifest.versionName}")
                    }
                }
                is UpdateUiState.Downloading -> {
                    Text(
                        "Baixando v${updateState.manifest.versionName}... ${updateState.progressPercent}%",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = AppColors.TealDark
                    )
                    LinearProgressIndicator(
                        progress = { (updateState.progressPercent / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                is UpdateUiState.NeedsInstallPermission -> {
                    Text(
                        "Download concluído! Na primeira vez, autorize \"Instalar apps desconhecidos\" para o Hora do Remédio e depois toque em \"Instalar agora\".",
                        fontSize = 13.sp,
                        color = AppColors.Ink
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(onClick = onOpenInstallPermission, modifier = Modifier.weight(1f)) {
                            Text("Autorizar")
                        }
                        Button(
                            onClick = onInstallDownloaded,
                            colors = ButtonDefaults.buttonColors(containerColor = AppColors.TealPrimary),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Instalar agora")
                        }
                    }
                }
                is UpdateUiState.ReadyToInstall -> {
                    Text(
                        "Versão v${updateState.manifest.versionName} pronta para instalar (mantém todos os dados).",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = AppColors.TealDark
                    )
                    Button(
                        onClick = onInstallDownloaded,
                        colors = ButtonDefaults.buttonColors(containerColor = AppColors.EmeraldTaken),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Instalar v${updateState.manifest.versionName} agora")
                    }
                }
                is UpdateUiState.Error -> {
                    Text(
                        updateState.message,
                        fontSize = 13.sp,
                        color = AppColors.CrimsonAlert
                    )
                    OutlinedButton(onClick = onCheckUpdates, modifier = Modifier.fillMaxWidth()) {
                        Text("Tentar novamente")
                    }
                }
            }
        }
    }
}
