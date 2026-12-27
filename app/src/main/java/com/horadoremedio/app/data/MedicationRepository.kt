package com.horadoremedio.app.data

import android.content.Context
import android.net.Uri
import com.horadoremedio.app.alarm.AlarmForegroundService
import com.horadoremedio.app.alarm.AlarmScheduler
import com.horadoremedio.app.data.local.AppDatabase
import com.horadoremedio.app.data.local.DatabaseProvider
import com.horadoremedio.app.data.local.LocalPhotoStore
import com.horadoremedio.app.data.local.PendingSyncOpEntity
import com.horadoremedio.app.data.local.PinHasher
import com.horadoremedio.app.data.local.SettingsStore
import com.horadoremedio.app.data.local.TokenStore
import com.horadoremedio.app.data.local.toDomain
import com.horadoremedio.app.data.local.toEntity
import com.horadoremedio.app.data.remote.DoseLogDto
import com.horadoremedio.app.data.remote.JoinFamilyResponse
import com.horadoremedio.app.data.remote.MedicationDto
import com.horadoremedio.app.data.remote.PairingCodeResponse
import com.horadoremedio.app.data.remote.PausePeriodDto
import com.horadoremedio.app.data.remote.PrnLogDto
import com.horadoremedio.app.data.remote.SupabaseApiClient
import com.horadoremedio.app.data.remote.SupabaseAuthClient
import com.horadoremedio.app.data.remote.SupabaseRealtimeClient
import com.horadoremedio.app.data.remote.formatIsoMs
import com.horadoremedio.app.data.remote.parseIsoMs
import com.horadoremedio.app.domain.ActorRole
import com.horadoremedio.app.domain.AppMode
import com.horadoremedio.app.domain.DoseConflictResolver
import com.horadoremedio.app.domain.DoseLog
import com.horadoremedio.app.domain.DoseStatus
import com.horadoremedio.app.domain.FamilyMember
import com.horadoremedio.app.domain.InitialMotherRoutinePreset
import com.horadoremedio.app.domain.Medication
import com.horadoremedio.app.domain.PausePeriod
import com.horadoremedio.app.domain.PrnLog
import com.horadoremedio.app.domain.ScheduleCalculator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.TimeUnit

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class MedicationRepository(
    private val context: Context,
    val settingsStore: SettingsStore,
    private val tokenStore: TokenStore,
    private val photoStore: LocalPhotoStore,
    httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build(),
    private val onDismissActiveAlarm: () -> Unit = { AlarmForegroundService.stopService(context) }
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val syncMutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val alarmScheduler = AlarmScheduler(context)

    private val authClient = SupabaseAuthClient(
        httpClient = httpClient,
        tokenStore = tokenStore,
        baseUrlProvider = { cachedUrl },
        anonKeyProvider = { cachedAnonKey }
    )

    private val apiClient = SupabaseApiClient(
        httpClient = httpClient,
        authClient = authClient,
        baseUrlProvider = { cachedUrl },
        anonKeyProvider = { cachedAnonKey }
    )

    val realtimeClient = SupabaseRealtimeClient(
        httpClient = httpClient,
        authClient = authClient,
        baseUrlProvider = { cachedUrl },
        anonKeyProvider = { cachedAnonKey },
        scope = scope
    )

    @Volatile private var cachedUrl: String = ""
    @Volatile private var cachedAnonKey: String = ""

    init {
        scope.launch {
            settingsStore.settingsFlow.collect { s ->
                cachedUrl = s.effectiveSupabaseUrl
                cachedAnonKey = s.effectiveSupabaseAnonKey
            }
        }
        scope.launch {
            realtimeClient.changes.collect {
                runCatching { syncNow() }
            }
        }
    }

    private suspend fun refreshCachedCloudConfig() {
        val s = settingsStore.getSnapshot()
        cachedUrl = s.effectiveSupabaseUrl
        cachedAnonKey = s.effectiveSupabaseAnonKey
    }

    private suspend fun dbForCurrentMode(): Pair<AppDatabase, Boolean> {
        val s = settingsStore.getSnapshot()
        val isDemo = s.appMode == AppMode.LOCAL_DEMO
        return DatabaseProvider.getDatabase(context, isDemo) to isDemo
    }

    fun observeMedications(): Flow<List<Medication>> =
        settingsStore.settingsFlow
            .map { it.appMode == AppMode.LOCAL_DEMO }
            .flatMapLatest { isDemo ->
                DatabaseProvider.getDatabase(context, isDemo).medicationDao().observeActive()
            }
            .map { list -> list.map { it.toDomain() } }

    fun observeAllMedicationsIncludingArchived(): Flow<List<Medication>> =
        settingsStore.settingsFlow
            .map { it.appMode == AppMode.LOCAL_DEMO }
            .flatMapLatest { isDemo ->
                DatabaseProvider.getDatabase(context, isDemo).medicationDao().observeAll()
            }
            .map { list -> list.map { it.toDomain() } }

    fun observeDoseLogs(): Flow<List<DoseLog>> =
        settingsStore.settingsFlow
            .map { it.appMode == AppMode.LOCAL_DEMO }
            .flatMapLatest { isDemo ->
                DatabaseProvider.getDatabase(context, isDemo).doseLogDao().observeAll()
            }
            .map { list -> list.map { it.toDomain() } }

    fun observePrnLogs(): Flow<List<PrnLog>> =
        settingsStore.settingsFlow
            .map { it.appMode == AppMode.LOCAL_DEMO }
            .flatMapLatest { isDemo ->
                DatabaseProvider.getDatabase(context, isDemo).prnLogDao().observeAll()
            }
            .map { list -> list.map { it.toDomain() } }

    fun observePausePeriods(): Flow<List<PausePeriod>> =
        settingsStore.settingsFlow
            .map { it.appMode == AppMode.LOCAL_DEMO }
            .flatMapLatest { isDemo ->
                DatabaseProvider.getDatabase(context, isDemo).pausePeriodDao().observeAll()
            }
            .map { list -> list.map { it.toDomain() } }

    fun observeFamilyMembers(): Flow<List<FamilyMember>> =
        settingsStore.settingsFlow
            .map { it.appMode == AppMode.LOCAL_DEMO }
            .flatMapLatest { isDemo ->
                DatabaseProvider.getDatabase(context, isDemo).familyMemberDao().observeAll()
            }
            .map { list -> list.map { it.toDomain() } }

    suspend fun getAllMedicationsOnce(): List<Medication> =
        dbForCurrentMode().first.medicationDao().getAllOnce().map { it.toDomain() }

    suspend fun getLatestPrnLog(medicationId: String): PrnLog? =
        dbForCurrentMode().first.prnLogDao().getLatestForMedication(medicationId)?.toDomain()

    // --- Onboarding & Pairing ---

    suspend fun startLocalDemoMode() {
        settingsStore.update {
            it.copy(
                appMode = AppMode.LOCAL_DEMO,
                demoActiveRoleIsCaregiver = false,
                onboardingCompleted = true,
                familyId = "demo-family",
                familyName = "Demonstração Local",
                patientName = "Mamãe",
                pinHash = PinHasher.hash("1234")
            )
        }
        val db = DatabaseProvider.getDatabase(context, isDemo = true)
        if (db.medicationDao().getAllOnce().isEmpty()) {
            importInitialMotherRoutinePreset()
        } else {
            rescheduleLocalAlarms()
        }
    }

    suspend fun setupPatientCloud(
        patientName: String,
        familyName: String,
        pin: String
    ): Result<PairingCodeResponse> = runCatching {
        refreshCachedCloudConfig()
        val s = settingsStore.getSnapshot()
        require(s.isCloudConfigured) { "Configure a URL e a chave pública do Supabase antes de vincular." }
        val tz = ZoneId.systemDefault().id.ifBlank { "America/Sao_Paulo" }
        val pinHash = PinHasher.hash(pin)
        val fcmToken = tokenStore.getFcmToken()
        val familyId = apiClient.createFamily(familyName, patientName, tz, pinHash, fcmToken)
        settingsStore.update {
            it.copy(
                appMode = AppMode.PATIENT,
                onboardingCompleted = true,
                familyId = familyId,
                familyName = familyName,
                patientName = patientName,
                displayName = patientName,
                timezone = tz,
                pinHash = pinHash
            )
        }
        realtimeClient.start(familyId)
        SyncWorker.schedulePeriodic(context)
        apiClient.generatePairingCode(familyId)
    }

    suspend fun joinAsCaregiver(
        codeOrToken: String,
        displayName: String
    ): Result<JoinFamilyResponse> = runCatching {
        refreshCachedCloudConfig()
        val s = settingsStore.getSnapshot()
        require(s.isCloudConfigured) { "Configure a URL e a chave pública do Supabase antes de vincular." }
        val joined = apiClient.joinFamilyByCode(codeOrToken.trim(), displayName.trim().ifBlank { "Cuidador" }, tokenStore.getFcmToken())
        settingsStore.update {
            it.copy(
                appMode = AppMode.CAREGIVER,
                onboardingCompleted = true,
                familyId = joined.familyId,
                familyName = joined.familyName.ifBlank { "Família" },
                patientName = joined.patientName.ifBlank { "Mamãe" },
                displayName = displayName.trim().ifBlank { "Cuidador" }
            )
        }
        alarmScheduler.cancelAllAlarms()
        realtimeClient.start(joined.familyId)
        SyncWorker.schedulePeriodic(context)
        syncNow()
        joined
    }

    suspend fun reclaimPatientDevice(codeOrToken: String): Result<JoinFamilyResponse> = runCatching {
        refreshCachedCloudConfig()
        val joined = apiClient.claimPatientTransfer(codeOrToken.trim(), tokenStore.getFcmToken())
        settingsStore.update {
            it.copy(
                appMode = AppMode.PATIENT,
                onboardingCompleted = true,
                familyId = joined.familyId,
                familyName = joined.familyName.ifBlank { "Família" },
                patientName = joined.patientName.ifBlank { "Mamãe" }
            )
        }
        realtimeClient.start(joined.familyId)
        SyncWorker.schedulePeriodic(context)
        syncNow()
        joined
    }

    suspend fun generatePairingCode(): Result<PairingCodeResponse> = runCatching {
        refreshCachedCloudConfig()
        val s = settingsStore.getSnapshot()
        require(s.appMode != AppMode.LOCAL_DEMO && s.isCloudConfigured && s.familyId.isNotBlank()) {
            "Disponível apenas no modo conectado à nuvem Supabase."
        }
        apiClient.generatePairingCode(s.familyId)
    }

    suspend fun createPatientTransferCode(): Result<PairingCodeResponse> = runCatching {
        refreshCachedCloudConfig()
        val s = settingsStore.getSnapshot()
        apiClient.createPatientTransferCode(s.familyId)
    }

    suspend fun revokeMember(memberId: String): Result<Unit> = runCatching {
        refreshCachedCloudConfig()
        apiClient.revokeFamilyMember(memberId)
        syncNow()
    }

    suspend fun unpairDevice() {
        realtimeClient.stop()
        alarmScheduler.cancelAllAlarms()
        onDismissActiveAlarm()
        val (db, isDemo) = dbForCurrentMode()
        if (!isDemo) {
            db.medicationDao().clearAll()
            db.doseLogDao().clearAll()
            db.prnLogDao().clearAll()
            db.pausePeriodDao().clearAll()
            db.familyMemberDao().clearAll()
            db.pendingSyncOpDao().clearAll()
            tokenStore.clearSession()
        }
        settingsStore.clearPairing()
    }

    // --- Medications CRUD ---

    suspend fun saveMedication(med: Medication, pickedPhotoUri: Uri? = null) {
        val (db, isDemo) = dbForCurrentMode()
        val s = settingsStore.getSnapshot()
        val now = System.currentTimeMillis()
        val familyId = s.familyId.ifBlank { "demo-family" }

        var localPhotoPath = med.photoLocalPath
        var storageKey = med.photoStorageKey
        var photoUpdatedAt = med.photoUpdatedAtUtcMs

        if (pickedPhotoUri != null) {
            val saved = photoStore.saveFromUri(med.id, pickedPhotoUri)
            if (saved != null) {
                localPhotoPath = saved
                storageKey = "$familyId/${med.id}.jpg"
                photoUpdatedAt = now
            }
        }

        val finalMed = med.copy(
            familyId = familyId,
            photoLocalPath = localPhotoPath,
            photoStorageKey = storageKey,
            photoUpdatedAtUtcMs = photoUpdatedAt,
            updatedAtUtcMs = now
        )
        db.medicationDao().upsert(finalMed.toEntity())

        if (!isDemo && s.isCloudConfigured) {
            val dto = MedicationDto.fromDomain(finalMed)
            db.pendingSyncOpDao().enqueue(
                PendingSyncOpEntity(
                    opType = OP_UPSERT_MED,
                    entityId = finalMed.id,
                    payloadJson = json.encodeToString(MedicationDto.serializer(), dto)
                )
            )
            scope.launch {
                if (pickedPhotoUri != null && storageKey != null) {
                    val bytes = photoStore.readBytes(finalMed.id)
                    if (bytes != null) runCatching { apiClient.uploadMedicationPhoto(storageKey, bytes) }
                }
                runCatching { syncNow() }
            }
        }
        rescheduleLocalAlarms()
    }

    suspend fun toggleMedicationActive(med: Medication, active: Boolean) {
        saveMedication(med.copy(isActive = active))
    }

    suspend fun archiveMedication(medicationId: String) {
        val (db, isDemo) = dbForCurrentMode()
        val existing = db.medicationDao().getById(medicationId)?.toDomain() ?: return
        val now = System.currentTimeMillis()
        db.medicationDao().softDelete(medicationId, now)
        if (!isDemo) {
            val archived = existing.copy(isActive = false, archivedAtUtcMs = now, updatedAtUtcMs = now)
            db.pendingSyncOpDao().enqueue(
                PendingSyncOpEntity(
                    opType = OP_UPSERT_MED,
                    entityId = archived.id,
                    payloadJson = json.encodeToString(MedicationDto.serializer(), MedicationDto.fromDomain(archived))
                )
            )
            scope.launch { runCatching { syncNow() } }
        }
        rescheduleLocalAlarms()
    }

    suspend fun importInitialMotherRoutinePreset() {
        val s = settingsStore.getSnapshot()
        val (db, isDemo) = dbForCurrentMode()
        val zoneId = runCatching { ZoneId.of(s.timezone) }.getOrDefault(ZoneId.systemDefault())
        val today = LocalDate.now(zoneId)
        val preset = InitialMotherRoutinePreset.createMedications(
            familyId = s.familyId.ifBlank { "demo-family" },
            startDate = today,
            deterministicIds = isDemo
        )
        db.medicationDao().upsertAll(preset.map { it.toEntity() })
        if (!isDemo && s.isCloudConfigured) {
            preset.forEach { med ->
                db.pendingSyncOpDao().enqueue(
                    PendingSyncOpEntity(
                        opType = OP_UPSERT_MED,
                        entityId = med.id,
                        payloadJson = json.encodeToString(MedicationDto.serializer(), MedicationDto.fromDomain(med))
                    )
                )
            }
            scope.launch { runCatching { syncNow() } }
        }
        rescheduleLocalAlarms()
    }

    // --- Dose & PRN Actions ---

    suspend fun recordDoseLog(log: DoseLog) {
        val (db, isDemo) = dbForCurrentMode()
        val s = settingsStore.getSnapshot()
        val enriched = log.copy(
            familyId = log.familyId.ifBlank { s.familyId.ifBlank { "demo-family" } },
            actorUserId = log.actorUserId ?: authClient.currentUserId(),
            updatedAtUtcMs = System.currentTimeMillis()
        )
        db.doseLogDao().upsertByNaturalKey(enriched.toEntity())

        if (!isDemo && s.isCloudConfigured) {
            db.pendingSyncOpDao().enqueue(
                PendingSyncOpEntity(
                    opType = OP_UPSERT_DOSE,
                    entityId = enriched.id,
                    payloadJson = json.encodeToString(DoseLogDto.serializer(), DoseLogDto.fromDomain(enriched))
                )
            )
            scope.launch { runCatching { flushOutbox() } }
        }
        rescheduleLocalAlarms()
    }

    suspend fun recordManualDose(
        medication: Medication,
        scheduledLocalDate: LocalDate,
        scheduledLocalTime: LocalTime,
        scheduledAtUtcMs: Long,
        status: DoseStatus,
        skipReason: String? = null,
        actorRole: ActorRole = ActorRole.CAREGIVER
    ) {
        val now = System.currentTimeMillis()
        val (db, _) = dbForCurrentMode()
        val existing = db.doseLogDao().findByNaturalKey(
            medication.id,
            scheduledLocalDate.toString(),
            ScheduleCalculator.formatLocalTime(scheduledLocalTime)
        )?.toDomain()

        val log = DoseLog(
            id = existing?.id ?: UUID.randomUUID().toString(),
            familyId = medication.familyId,
            medicationId = medication.id,
            medicationNameSnapshot = medication.name,
            dosageSnapshot = medication.dosageDisplay,
            scheduledLocalDate = scheduledLocalDate,
            scheduledLocalTime = scheduledLocalTime,
            scheduledAtUtcMs = scheduledAtUtcMs,
            status = status,
            takenAtUtcMs = if (status == DoseStatus.TAKEN) now else null,
            snoozeCount = existing?.snoozeCount ?: 0,
            snoozedUntilUtcMs = null,
            skipReason = if (status == DoseStatus.SKIPPED) skipReason else null,
            actorRole = actorRole,
            updatedAtUtcMs = now
        )
        recordDoseLog(log)
    }

    suspend fun recordPrnTaken(
        medication: Medication,
        note: String? = null,
        actorRole: ActorRole = ActorRole.PATIENT
    ) {
        val (db, isDemo) = dbForCurrentMode()
        val s = settingsStore.getSnapshot()
        val now = System.currentTimeMillis()
        val prn = PrnLog(
            id = UUID.randomUUID().toString(),
            familyId = s.familyId.ifBlank { "demo-family" },
            medicationId = medication.id,
            medicationNameSnapshot = medication.name,
            dosageSnapshot = medication.dosageDisplay,
            takenAtUtcMs = now,
            note = note?.trim()?.takeIf { it.isNotEmpty() },
            actorRole = actorRole,
            actorUserId = authClient.currentUserId()
        )
        db.prnLogDao().upsert(prn.toEntity())
        if (!isDemo && s.isCloudConfigured) {
            db.pendingSyncOpDao().enqueue(
                PendingSyncOpEntity(
                    opType = OP_INSERT_PRN,
                    entityId = prn.id,
                    payloadJson = json.encodeToString(PrnLogDto.serializer(), PrnLogDto.fromDomain(prn))
                )
            )
            scope.launch { runCatching { flushOutbox() } }
        }
    }

    // --- Hospital Pause & Settings ---

    suspend fun activateHospitalPause(reason: String?, pausedUntilUtcMs: Long?) {
        val now = System.currentTimeMillis()
        val (db, isDemo) = dbForCurrentMode()
        val s = settingsStore.getSnapshot()
        val cleanReason = reason?.trim()?.takeIf { it.isNotEmpty() } ?: "Internação / Hospital"
        val familyId = s.familyId.ifBlank { "demo-family" }

        val period = PausePeriod(
            id = UUID.randomUUID().toString(),
            familyId = familyId,
            reason = cleanReason,
            startedAtUtcMs = now,
            endedAtUtcMs = pausedUntilUtcMs,
            createdByUserId = authClient.currentUserId()
        )
        db.pausePeriodDao().upsert(period.toEntity())
        settingsStore.update {
            it.copy(
                isPaused = true,
                pauseReason = cleanReason,
                pausedAtUtcMs = now,
                pausedUntilUtcMs = pausedUntilUtcMs
            )
        }
        alarmScheduler.cancelAllAlarms()
        onDismissActiveAlarm()

        if (!isDemo && s.isCloudConfigured) {
            db.pendingSyncOpDao().enqueue(
                PendingSyncOpEntity(
                    opType = OP_UPSERT_PAUSE,
                    entityId = period.id,
                    payloadJson = json.encodeToString(PausePeriodDto.serializer(), PausePeriodDto.fromDomain(period))
                )
            )
            scope.launch {
                runCatching {
                    apiClient.patchFamilySettings(
                        familyId = familyId,
                        isPaused = true,
                        pauseReason = cleanReason,
                        pausedAtUtc = formatIsoMs(now),
                        pausedUntilUtc = pausedUntilUtcMs?.let(::formatIsoMs)
                    )
                }
                runCatching { flushOutbox() }
            }
        }
        rescheduleLocalAlarms()
    }

    suspend fun resumeFromHospitalPause() {
        val now = System.currentTimeMillis()
        val (db, isDemo) = dbForCurrentMode()
        val s = settingsStore.getSnapshot()
        val open = db.pausePeriodDao().getActivePause()?.toDomain()
        db.pausePeriodDao().closeOpenPauses(now)
        settingsStore.update {
            it.copy(
                isPaused = false,
                pauseReason = null,
                pausedAtUtcMs = null,
                pausedUntilUtcMs = null
            )
        }
        if (!isDemo && s.isCloudConfigured) {
            if (open != null) {
                val closed = open.copy(endedAtUtcMs = now)
                db.pendingSyncOpDao().enqueue(
                    PendingSyncOpEntity(
                        opType = OP_UPSERT_PAUSE,
                        entityId = closed.id,
                        payloadJson = json.encodeToString(PausePeriodDto.serializer(), PausePeriodDto.fromDomain(closed))
                    )
                )
            }
            scope.launch {
                runCatching {
                    apiClient.patchFamilySettings(
                        familyId = s.familyId,
                        isPaused = false,
                        clearPauseFields = true
                    )
                }
                runCatching { flushOutbox() }
            }
        }
        rescheduleLocalAlarms()
    }

    suspend fun setTtsEnabled(enabled: Boolean) {
        val s = settingsStore.getSnapshot()
        settingsStore.update { it.copy(ttsEnabled = enabled) }
        if (s.appMode != AppMode.LOCAL_DEMO && s.isCloudConfigured && s.familyId.isNotBlank()) {
            scope.launch { runCatching { apiClient.patchFamilySettings(s.familyId, ttsEnabled = enabled) } }
        }
    }

    suspend fun setSnoozeMinutes(minutes: Int) {
        val valid = minutes.coerceIn(5, 30)
        val s = settingsStore.getSnapshot()
        settingsStore.update { it.copy(snoozeMinutes = valid) }
        if (s.appMode != AppMode.LOCAL_DEMO && s.isCloudConfigured && s.familyId.isNotBlank()) {
            scope.launch { runCatching { apiClient.patchFamilySettings(s.familyId, snoozeMinutes = valid) } }
        }
    }

    suspend fun setDefaultDelayMinutes(minutes: Int) {
        val valid = minutes.coerceIn(5, 120)
        val s = settingsStore.getSnapshot()
        settingsStore.update { it.copy(defaultDelayMinutes = valid) }
        if (s.appMode != AppMode.LOCAL_DEMO && s.isCloudConfigured && s.familyId.isNotBlank()) {
            scope.launch { runCatching { apiClient.patchFamilySettings(s.familyId, defaultDelayMinutes = valid) } }
        }
    }

    suspend fun resetPatientPin(newPin: String): Result<Unit> = runCatching {
        require(newPin.length == 4 && newPin.all { it.isDigit() }) { "O PIN deve ter 4 dígitos." }
        val hash = PinHasher.hash(newPin)
        val s = settingsStore.getSnapshot()
        settingsStore.update { it.copy(pinHash = hash) }
        if (s.appMode != AppMode.LOCAL_DEMO && s.isCloudConfigured && s.familyId.isNotBlank()) {
            refreshCachedCloudConfig()
            apiClient.resetPatientPin(s.familyId, hash)
        }
    }

    suspend fun updateTimezone(tz: String) {
        val s = settingsStore.getSnapshot()
        settingsStore.update { it.copy(timezone = tz) }
        if (s.appMode == AppMode.PATIENT && s.isCloudConfigured && s.familyId.isNotBlank()) {
            runCatching { apiClient.patchFamilySettings(s.familyId, timezone = tz) }
        }
        rescheduleLocalAlarms()
    }

    suspend fun sendHeartbeat() {
        refreshCachedCloudConfig()
        val s = settingsStore.getSnapshot()
        if (s.appMode == AppMode.LOCAL_DEMO || !s.isCloudConfigured || s.familyId.isBlank()) return
        runCatching {
            apiClient.sendHeartbeat(
                familyId = s.familyId,
                syncedConfigVersion = s.lastSyncedConfigVersion,
                fcmToken = tokenStore.getFcmToken(),
                timezone = s.timezone
            )
        }
    }

    suspend fun rescheduleLocalAlarms() {
        val s = settingsStore.getSnapshot()
        if (s.appMode == AppMode.CAREGIVER || s.appMode == AppMode.UNSET) {
            alarmScheduler.cancelAllAlarms()
            return
        }
        val (db, _) = dbForCurrentMode()
        val meds = db.medicationDao().getAllOnce().map { it.toDomain() }
        val logs = db.doseLogDao().getAllOnce().map { it.toDomain() }
        val pauses = db.pausePeriodDao().getAllOnce().map { it.toDomain() }
        val zoneId = runCatching { ZoneId.of(s.timezone) }.getOrDefault(ZoneId.systemDefault())
        val next = ScheduleCalculator.findNextAlarmEpochMs(
            medications = meds,
            logs = logs,
            pausePeriods = pauses,
            isPaused = s.isPaused,
            pausedUntilUtcMs = s.pausedUntilUtcMs,
            nowEpochMs = System.currentTimeMillis(),
            zoneId = zoneId
        )
        alarmScheduler.scheduleNextAlarm(next, s.isPaused)
    }

    suspend fun syncNow() = syncMutex.withLock {
        refreshCachedCloudConfig()
        val s = settingsStore.getSnapshot()
        if (s.appMode == AppMode.LOCAL_DEMO || s.appMode == AppMode.UNSET) return@withLock
        if (!s.isCloudConfigured || s.familyId.isBlank()) return@withLock

        val db = DatabaseProvider.getDatabase(context, isDemo = false)
        flushOutboxInternal(db)

        val familyDto = apiClient.fetchFamily(s.familyId)
        val medDtos = apiClient.fetchMedications(s.familyId)
        val fromDate = LocalDate.now(ZoneId.of(familyDto?.timezone ?: s.timezone)).minusDays(60).toString()
        val logDtos = apiClient.fetchDoseLogs(s.familyId, fromDate)
        val prnDtos = apiClient.fetchPrnLogs(s.familyId)
        val pauseDtos = apiClient.fetchPausePeriods(s.familyId)
        val memberDtos = apiClient.fetchFamilyMembers(s.familyId)

        var shouldDismiss = false

        if (familyDto != null) {
            if (familyDto.isPaused && !s.isPaused) shouldDismiss = true
            settingsStore.update {
                it.copy(
                    familyName = familyDto.name,
                    patientName = familyDto.patientName,
                    timezone = familyDto.timezone,
                    defaultDelayMinutes = familyDto.defaultDelayMinutes,
                    snoozeMinutes = familyDto.snoozeMinutes,
                    ttsEnabled = familyDto.ttsEnabled,
                    isPaused = familyDto.isPaused,
                    pauseReason = familyDto.pauseReason,
                    pausedAtUtcMs = parseIsoMs(familyDto.pausedAtUtc),
                    pausedUntilUtcMs = parseIsoMs(familyDto.pausedUntilUtc),
                    pinHash = familyDto.pinHash ?: it.pinHash,
                    configVersion = familyDto.configVersion,
                    lastSyncedConfigVersion = familyDto.configVersion
                )
            }
        }

        // Merge medications and cache private photos locally for offline AlarmActivity
        val localMedsById = db.medicationDao().getAllOnce().associateBy { it.id }
        val mergedMeds = medDtos.map { dto ->
            val existing = localMedsById[dto.id]
            var localPath = existing?.photoLocalPath
            val remoteUpdated = parseIsoMs(dto.photoUpdatedAtUtc)
            val needsPhotoDownload = !dto.photoStorageKey.isNullOrBlank() &&
                (localPath.isNullOrBlank() || existing?.photoUpdatedAtUtcMs != remoteUpdated || !java.io.File(localPath).exists())
            if (needsPhotoDownload) {
                val bytes = runCatching { apiClient.downloadMedicationPhoto(dto.photoStorageKey!!) }.getOrNull()
                if (bytes != null) {
                    localPath = photoStore.saveFromBytes(dto.id, bytes)
                }
            }
            dto.toDomain(localPath).toEntity()
        }
        if (mergedMeds.isNotEmpty()) {
            db.medicationDao().upsertAll(mergedMeds)
        }

        // Reconcile dose_logs using DoseConflictResolver
        for (dto in logDtos) {
            val remote = dto.toDomain()
            val local = db.doseLogDao().findByNaturalKey(
                remote.medicationId,
                remote.scheduledLocalDate.toString(),
                ScheduleCalculator.formatLocalTime(remote.scheduledLocalTime)
            )?.toDomain()

            if (remote.actorRole == ActorRole.CAREGIVER && DoseConflictResolver.shouldDismissActiveAlarm(local, remote)) {
                shouldDismiss = true
            }
            val winner = DoseConflictResolver.resolve(local, remote)
            db.doseLogDao().upsertByNaturalKey(winner.toEntity())
        }

        if (prnDtos.isNotEmpty()) db.prnLogDao().upsertAll(prnDtos.map { it.toDomain().toEntity() })
        if (pauseDtos.isNotEmpty()) db.pausePeriodDao().upsertAll(pauseDtos.map { it.toDomain().toEntity() })
        if (memberDtos.isNotEmpty()) {
            val entities = memberDtos.map { it.toDomain().toEntity() }
            db.familyMemberDao().upsertAll(entities)
            db.familyMemberDao().deleteNotIn(entities.map { it.id })
        }

        if (shouldDismiss) {
            onDismissActiveAlarm()
        }

        val updatedSettings = settingsStore.getSnapshot()
        if (updatedSettings.appMode == AppMode.PATIENT) {
            runCatching {
                apiClient.sendHeartbeat(
                    familyId = updatedSettings.familyId,
                    syncedConfigVersion = updatedSettings.lastSyncedConfigVersion,
                    fcmToken = tokenStore.getFcmToken(),
                    timezone = updatedSettings.timezone
                )
            }
        }
        rescheduleLocalAlarms()
    }

    suspend fun flushOutbox() {
        val (db, isDemo) = dbForCurrentMode()
        if (isDemo) return
        syncMutex.withLock {
            refreshCachedCloudConfig()
            flushOutboxInternal(db)
        }
    }

    private suspend fun flushOutboxInternal(db: AppDatabase) {
        val ops = db.pendingSyncOpDao().getAllOrdered()
        for (op in ops) {
            val result = runCatching {
                when (op.opType) {
                    OP_UPSERT_MED -> apiClient.upsertMedication(json.decodeFromString(MedicationDto.serializer(), op.payloadJson))
                    OP_UPSERT_DOSE -> apiClient.upsertDoseLog(json.decodeFromString(DoseLogDto.serializer(), op.payloadJson))
                    OP_INSERT_PRN -> apiClient.insertPrnLog(json.decodeFromString(PrnLogDto.serializer(), op.payloadJson))
                    OP_UPSERT_PAUSE -> apiClient.upsertPausePeriod(json.decodeFromString(PausePeriodDto.serializer(), op.payloadJson))
                }
            }
            if (result.isSuccess) {
                db.pendingSyncOpDao().deleteBySeq(op.seq)
            } else {
                db.pendingSyncOpDao().incrementAttempts(op.seq)
            }
        }
    }

    companion object {
        private const val OP_UPSERT_MED = "UPSERT_MED"
        private const val OP_UPSERT_DOSE = "UPSERT_DOSE"
        private const val OP_INSERT_PRN = "INSERT_PRN"
        private const val OP_UPSERT_PAUSE = "UPSERT_PAUSE"
    }
}
