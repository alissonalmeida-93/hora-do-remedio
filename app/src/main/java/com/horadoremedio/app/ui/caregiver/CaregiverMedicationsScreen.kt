package com.horadoremedio.app.ui.caregiver

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LibraryAdd
import androidx.compose.material.icons.filled.Medication
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import coil.compose.rememberAsyncImagePainter
import coil.request.ImageRequest
import com.horadoremedio.app.domain.Medication
import com.horadoremedio.app.domain.ScheduleType
import com.horadoremedio.app.ui.components.MedicationPhotoImage
import com.horadoremedio.app.ui.theme.AppColors
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID

@Composable
fun CaregiverMedicationsScreen(
    familyId: String,
    timezone: String,
    medications: List<Medication>,
    onSaveMedication: (Medication, Uri?, Boolean) -> Unit,
    onToggleActive: (Medication, Boolean) -> Unit,
    onArchiveMedication: (String) -> Unit,
    onImportInitialPreset: () -> Unit
) {
    var editingMed by remember { mutableStateOf<Medication?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var confirmArchive by remember { mutableStateOf<Medication?>(null) }
    val dateFmt = remember { DateTimeFormatter.ofPattern("dd/MM/yyyy") }

    Scaffold(
        containerColor = AppColors.CreamBg,
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    editingMed = null
                    showEditor = true
                },
                containerColor = AppColors.TealPrimary,
                contentColor = Color.White
            ) {
                Icon(Icons.Default.Add, contentDescription = "Novo medicamento")
            }
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item { Spacer(Modifier.height(4.dp)) }

            item {
                OutlinedButton(
                    onClick = onImportInitialPreset,
                    modifier = Modifier.fillMaxWidth().height(50.dp)
                ) {
                    Icon(Icons.Default.LibraryAdd, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Carregar rotina inicial (14 remédios)")
                }
            }

            if (medications.isEmpty()) {
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = Color.White), modifier = Modifier.fillMaxWidth()) {
                        Text(
                            "Nenhum medicamento cadastrado ainda. Toque em \"+\" para adicionar ou carregue a rotina inicial de 14 remédios.",
                            modifier = Modifier.padding(18.dp),
                            color = AppColors.MutedInk
                        )
                    }
                }
            }

            items(medications, key = { it.id }) { med ->
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = if (med.isActive) Color.White else Color(0xFFF3F4F6)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        MedicationPhotoImage(
                            localPath = med.photoLocalPath,
                            photoUpdatedAtUtcMs = med.photoUpdatedAtUtcMs,
                            contentDescription = med.name,
                            modifier = Modifier.size(56.dp).clip(RoundedCornerShape(12.dp))
                        ) {
                            Box(
                                modifier = Modifier.size(52.dp).clip(RoundedCornerShape(12.dp)).background(AppColors.TealSoft),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Default.Medication, contentDescription = null, tint = AppColors.TealPrimary)
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(med.name, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                            Text(med.dosageDisplay, fontSize = 14.sp, color = AppColors.TealDark)
                            val scheduleDesc = when (med.scheduleType) {
                                ScheduleType.DAILY_FIXED -> med.times.joinToString(" • ")
                                ScheduleType.WEEKLY_DAYS -> "Dias específicos • ${med.times.joinToString(", ")}"
                                ScheduleType.INTERVAL_HOURS -> "A cada ${med.intervalHours ?: 8}h (início ${med.intervalStartTime ?: "06:00"})"
                                ScheduleType.PRN -> "Se necessário (sem alarme)"
                            }
                            Text(scheduleDesc, fontSize = 12.sp, color = AppColors.MutedInk)
                            if (med.endDate != null) {
                                Text("Até ${med.endDate.format(dateFmt)}", fontSize = 12.sp, color = AppColors.AmberWarn, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Switch(checked = med.isActive, onCheckedChange = { onToggleActive(med, it) })
                        IconButton(onClick = {
                            editingMed = med
                            showEditor = true
                        }) {
                            Icon(Icons.Default.Edit, contentDescription = "Editar", tint = AppColors.TealPrimary)
                        }
                        IconButton(onClick = { confirmArchive = med }) {
                            Icon(Icons.Default.Delete, contentDescription = "Remover", tint = AppColors.CrimsonAlert)
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(76.dp)) }
        }
    }

    if (showEditor) {
        MedicationEditorDialog(
            familyId = familyId,
            timezone = timezone,
            existing = editingMed,
            onSave = { med, photoUri, removePhoto ->
                onSaveMedication(med, photoUri, removePhoto)
                showEditor = false
            },
            onDismiss = { showEditor = false }
        )
    }

    confirmArchive?.let { med ->
        AlertDialog(
            onDismissRequest = { confirmArchive = null },
            title = { Text("Arquivar ${med.name}?") },
            text = { Text("Os alarmes futuros serão cancelados, mas o histórico de doses já tomadas continuará salvo.") },
            confirmButton = {
                Button(
                    onClick = {
                        onArchiveMedication(med.id)
                        confirmArchive = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AppColors.CrimsonAlert)
                ) { Text("Arquivar") }
            },
            dismissButton = {
                TextButton(onClick = { confirmArchive = null }) { Text("Cancelar") }
            }
        )
    }
}

@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MedicationEditorDialog(
    familyId: String,
    timezone: String,
    existing: Medication?,
    onSave: (Medication, Uri?, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val zoneId = remember(timezone) { runCatching { java.time.ZoneId.of(timezone) }.getOrDefault(java.time.ZoneId.systemDefault()) }
    val timeRegex = remember { Regex("^([01]\\d|2[0-3]):[0-5]\\d$") }

    var name by remember { mutableStateOf(existing?.name ?: "") }
    var dosage by remember { mutableStateOf(existing?.dosageDisplay ?: "1 comprimido") }
    var instructions by remember { mutableStateOf(existing?.instructions ?: "") }
    var scheduleType by remember { mutableStateOf(existing?.scheduleType ?: ScheduleType.DAILY_FIXED) }
    val times = remember { mutableStateListOf<String>().apply { addAll(existing?.times ?: listOf("08:00")) } }
    var newTimeText by remember { mutableStateOf("") }
    var weekdaysMask by remember { mutableStateOf(existing?.weekdaysMask ?: 0b1111111) }
    var intervalHoursText by remember { mutableStateOf((existing?.intervalHours ?: 8).toString()) }
    var intervalStartText by remember { mutableStateOf(existing?.intervalStartTime ?: "06:00") }
    var endDateText by remember { mutableStateOf(existing?.endDate?.toString() ?: "") }
    var toleranceText by remember { mutableStateOf(existing?.delayToleranceMinutes?.toString() ?: "") }
    var pickedPhotoUri by remember { mutableStateOf<Uri?>(null) }
    var removePhoto by remember { mutableStateOf(false) }
    var tempCameraUri by remember { mutableStateOf<Uri?>(null) }
    var cameraPermissionError by remember { mutableStateOf<String?>(null) }

    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            pickedPhotoUri = uri
            removePhoto = false
        }
    }
    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok && tempCameraUri != null) {
            pickedPhotoUri = tempCameraUri
            removePhoto = false
        }
    }
    val launchCamera = remember(context) {
        {
            cameraPermissionError = null
            val dir = File(context.cacheDir, "camera").apply { mkdirs() }
            val file = File(dir, "med_${System.currentTimeMillis()}.jpg")
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            tempCameraUri = uri
            cameraLauncher.launch(uri)
        }
    }
    val cameraPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchCamera()
        else cameraPermissionError = "Permissão da câmera negada. Use a Galeria ou libere a câmera."
    }

    val effectiveTimes = buildList {
        addAll(times)
        val pending = newTimeText.trim()
        if (pending.matches(timeRegex) && pending !in times) add(pending)
    }.sorted()

    val intervalHoursVal = intervalHoursText.toIntOrNull()
    val parsedEndDate = if (endDateText.trim().isEmpty()) null else runCatching { LocalDate.parse(endDateText.trim()) }.getOrNull()
    val parsedTolerance = if (toleranceText.trim().isEmpty()) null else toleranceText.trim().toIntOrNull()

    val validationError: String? = when {
        name.isBlank() -> "Informe o nome do medicamento."
        dosage.isBlank() -> "Informe a dosagem."
        (scheduleType == ScheduleType.DAILY_FIXED || scheduleType == ScheduleType.WEEKLY_DAYS) && effectiveTimes.isEmpty() ->
            "Adicione pelo menos um horário válido (HH:mm)."
        scheduleType == ScheduleType.WEEKLY_DAYS && weekdaysMask == 0 ->
            "Selecione ao menos um dia da semana."
        scheduleType == ScheduleType.INTERVAL_HOURS && (intervalHoursVal == null || intervalHoursVal !in 1..720) ->
            "Informe um intervalo entre 1 e 720 horas."
        scheduleType == ScheduleType.INTERVAL_HOURS && !intervalStartText.trim().matches(timeRegex) ->
            "Horário inicial inválido (use HH:mm, ex.: 06:00)."
        endDateText.trim().isNotEmpty() && parsedEndDate == null ->
            "Data de término inválida (use AAAA-MM-DD)."
        toleranceText.trim().isNotEmpty() && (parsedTolerance == null || parsedTolerance < 5) ->
            "Tolerância deve ser um número >= 5 minutos."
        else -> null
    }

    val dosagePresets = listOf("1 comprimido", "1/2 comprimido", "2 comprimidos", "2 cápsulas", "10 ml", "40 gotas ou 1 comprimido")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Novo Medicamento" else "Editar Medicamento", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val hasPhoto = pickedPhotoUri != null || (!removePhoto && !existing?.photoLocalPath.isNullOrBlank())
                Text("Foto do medicamento", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            val hasCam = androidx.core.content.ContextCompat.checkSelfPermission(
                                context, android.Manifest.permission.CAMERA
                            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                            if (hasCam) launchCamera()
                            else cameraPermLauncher.launch(android.Manifest.permission.CAMERA)
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.PhotoCamera, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text(if (hasPhoto) "Trocar (Câmera)" else "Câmera", fontSize = 13.sp)
                    }
                    OutlinedButton(
                        onClick = {
                            galleryLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.PhotoLibrary, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text(if (hasPhoto) "Trocar (Galeria)" else "Galeria", fontSize = 13.sp)
                    }
                }
                cameraPermissionError?.let {
                    Text(it, color = AppColors.CrimsonAlert, fontSize = 12.sp)
                }
                if (pickedPhotoUri != null) {
                    val uriKey = pickedPhotoUri.toString()
                    val previewReq = remember(uriKey) {
                        ImageRequest.Builder(context)
                            .data(pickedPhotoUri)
                            .memoryCacheKey(uriKey)
                            .crossfade(false)
                            .build()
                    }
                    Image(
                        painter = rememberAsyncImagePainter(model = previewReq),
                        contentDescription = "Prévia da foto",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxWidth().height(120.dp).clip(RoundedCornerShape(12.dp))
                    )
                } else if (!removePhoto && !existing?.photoLocalPath.isNullOrBlank()) {
                    MedicationPhotoImage(
                        localPath = existing?.photoLocalPath,
                        photoUpdatedAtUtcMs = existing?.photoUpdatedAtUtcMs,
                        contentDescription = "Prévia da foto",
                        modifier = Modifier.fillMaxWidth().height(120.dp).clip(RoundedCornerShape(12.dp)),
                        placeholder = {}
                    )
                }
                if (hasPhoto) {
                    TextButton(
                        onClick = {
                            pickedPhotoUri = null
                            removePhoto = true
                        },
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null, tint = AppColors.CrimsonAlert)
                        Spacer(Modifier.width(4.dp))
                        Text("Remover foto", color = AppColors.CrimsonAlert)
                    }
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Nome do medicamento") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = dosage,
                    onValueChange = { dosage = it },
                    label = { Text("Dosagem (aceita alternativa)") },
                    supportingText = { Text("Ex.: 40 gotas ou 1 comprimido") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    dosagePresets.forEach { preset ->
                        FilterChip(selected = dosage == preset, onClick = { dosage = preset }, label = { Text(preset, fontSize = 12.sp) })
                    }
                }
                OutlinedTextField(
                    value = instructions,
                    onValueChange = { instructions = it },
                    label = { Text("Observação / instrução (opcional)") },
                    supportingText = { Text("Ex.: Em jejum, Com água, Após o almoço") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text("Tipo de agenda", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        ScheduleType.DAILY_FIXED to "Horários fixos",
                        ScheduleType.WEEKLY_DAYS to "Dias da semana",
                        ScheduleType.INTERVAL_HOURS to "Intervalo (h)",
                        ScheduleType.PRN to "Se necessário"
                    ).forEach { (type, lbl) ->
                        FilterChip(selected = scheduleType == type, onClick = { scheduleType = type }, label = { Text(lbl, fontSize = 12.sp) })
                    }
                }

                if (scheduleType == ScheduleType.DAILY_FIXED || scheduleType == ScheduleType.WEEKLY_DAYS) {
                    Text("Horários (HH:mm)", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        times.sorted().forEach { t ->
                            InputChip(
                                selected = true,
                                onClick = { times.remove(t) },
                                label = { Text("$t ×") }
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = newTimeText,
                            onValueChange = { newTimeText = it },
                            label = { Text("Ex.: 06:05") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Button(onClick = {
                            val clean = newTimeText.trim()
                            if (clean.matches(timeRegex) && clean !in times) {
                                times.add(clean)
                                newTimeText = ""
                            }
                        }) {
                            Text("Add")
                        }
                    }
                }

                if (scheduleType == ScheduleType.WEEKLY_DAYS) {
                    val days = listOf("Seg", "Ter", "Qua", "Qui", "Sex", "Sáb", "Dom")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        days.forEachIndexed { idx, lbl ->
                            val bit = 1 shl idx
                            val selected = (weekdaysMask and bit) != 0
                            FilterChip(
                                selected = selected,
                                onClick = { weekdaysMask = if (selected) weekdaysMask and bit.inv() else weekdaysMask or bit },
                                label = { Text(lbl, fontSize = 12.sp) }
                            )
                        }
                    }
                }

                if (scheduleType == ScheduleType.INTERVAL_HOURS) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = intervalHoursText,
                            onValueChange = { intervalHoursText = it.filter { ch -> ch.isDigit() } },
                            label = { Text("A cada X h") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = intervalStartText,
                            onValueChange = { intervalStartText = it },
                            label = { Text("Início HH:mm") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                OutlinedTextField(
                    value = endDateText,
                    onValueChange = { endDateText = it },
                    label = { Text("Data de término opcional (AAAA-MM-DD)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = toleranceText,
                    onValueChange = { toleranceText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Tolerância de atraso própria em min (opcional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                validationError?.let {
                    Text(it, color = AppColors.CrimsonAlert, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val med = Medication(
                        id = existing?.id ?: UUID.randomUUID().toString(),
                        familyId = existing?.familyId ?: familyId,
                        name = name.trim(),
                        dosageDisplay = dosage.trim(),
                        instructions = instructions.trim(),
                        photoLocalPath = existing?.photoLocalPath,
                        photoStorageKey = existing?.photoStorageKey,
                        photoUpdatedAtUtcMs = existing?.photoUpdatedAtUtcMs,
                        scheduleType = scheduleType,
                        times = if (scheduleType == ScheduleType.DAILY_FIXED || scheduleType == ScheduleType.WEEKLY_DAYS) effectiveTimes else emptyList(),
                        weekdaysMask = weekdaysMask,
                        intervalHours = if (scheduleType == ScheduleType.INTERVAL_HOURS) intervalHoursVal else null,
                        intervalStartTime = if (scheduleType == ScheduleType.INTERVAL_HOURS) intervalStartText.trim() else null,
                        startDate = existing?.startDate ?: LocalDate.now(zoneId),
                        endDate = parsedEndDate,
                        delayToleranceMinutes = parsedTolerance,
                        isActive = existing?.isActive ?: true
                    )
                    onSave(med, pickedPhotoUri, removePhoto)
                },
                enabled = validationError == null,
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
