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
        scope = scope,
        ensureConfig = { refreshCachedCloudConfig() }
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

    fun currentUserId(): String? = authClient.currentUserId()

    // --- Onboarding & Pairing ---

    suspend fun startLocalDemoMode() {
        settingsStore.update {
            it.copy(
                appMode = AppMode.LOCAL_DEMO,
                demoActiveRoleIsCaregiver = false,
                onboardingCompleted = true,
                familyId = "demo-family",
                familyName = "Demonstração Local",
                patientName = it.patientName.ifBlank { "Mamãe" },
                displayName = it.displayName.ifBlank { "Você (Cuidador)" },
                pinHash = PinHasher.hash("1234")
            )
        }
        val db = DatabaseProvider.getDatabase(context, isDemo = true)
        if (db.familyMemberDao().getAllOnce().isEmpty()) {
            val now = System.currentTimeMillis()
            val curSettings = settingsStore.getSnapshot()
            db.familyMemberDao().upsertAll(
                listOf(
                    com.horadoremedio.app.data.local.FamilyMemberEntity(
                        id = "demo-patient",
                        familyId = "demo-family",
                        userId = "demo-patient-uid",
                        role = ActorRole.PATIENT.name,
                        displayName = curSettings.patientName.ifBlank { "Mamãe" },
                        lastSeenAtUtcMs = now,
                        lastSyncedConfigVersion = 1L,
                        lastSyncedAtUtcMs = now,
                        fcmTokenPresent = false,
                        alertsMuted = false
                    ),
                    com.horadoremedio.app.data.local.FamilyMemberEntity(
                        id = "demo-caregiver-1",
                        familyId = "demo-family",
                        userId = "demo-self-uid",
                        role = ActorRole.CAREGIVER.name,
                        displayName = curSettings.displayName.ifBlank { "Você (Cuidador)" },
                        lastSeenAtUtcMs = now,
                        lastSyncedConfigVersion = 1L,
                        lastSyncedAtUtcMs = now,
                        fcmTokenPresent = true,
                        alertsMuted = curSettings.caregiverAlertsMuted
                    ),
                    com.horadoremedio.app.data.local.FamilyMemberEntity(
                        id = "demo-caregiver-2",
                        familyId = "demo-family",
                        userId = "demo-other-uid",
                        role = ActorRole.CAREGIVER.name,
                        displayName = "Outro familiar",
                        lastSeenAtUtcMs = now - 600_000L,
                        lastSyncedConfigVersion = 1L,
                        lastSyncedAtUtcMs = now - 600_000L,
                        fcmTokenPresent = true,
                        alertsMuted = false
                    )
                )
            )
        }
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

    suspend fun saveMedication(
        med: Medication,
        pickedPhotoUri: Uri? = null,
        removePhoto: Boolean = false
    ) {
        val (db, isDemo) = dbForCurrentMode()
        val s = settingsStore.getSnapshot()
        val now = System.currentTimeMillis()
        val familyId = s.familyId.ifBlank { "demo-family" }

        val oldStorageKey = med.photoStorageKey
        var localPhotoPath = med.photoLocalPath
        var storageKey = med.photoStorageKey
        var photoUpdatedAt = med.photoUpdatedAtUtcMs
        var photoDeleted = false

        if (pickedPhotoUri != null) {
            val saved = photoStore.saveFromUri(med.id, pickedPhotoUri)
            if (saved != null) {
                localPhotoPath = saved
                storageKey = "$familyId/${med.id}.jpg"
                photoUpdatedAt = now
            }
        } else if (removePhoto) {
            photoStore.delete(med.id)
            localPhotoPath = null
            storageKey = null
            photoUpdatedAt = null
            photoDeleted = true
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
            if (pickedPhotoUri != null && storageKey != null) {
                db.pendingSyncOpDao().enqueue(
                    PendingSyncOpEntity(
                        opType = OP_UPLOAD_PHOTO,
                        entityId = finalMed.id,
                        payloadJson = storageKey
                    )
                )
            } else if (photoDeleted && !oldStorageKey.isNullOrBlank()) {
                db.pendingSyncOpDao().enqueue(
                    PendingSyncOpEntity(
                        opType = OP_DELETE_PHOTO,
                        entityId = finalMed.id,
                        payloadJson = oldStorageKey
                    )
                )
            }
            val dto = MedicationDto.fromDomain(finalMed)
            db.pendingSyncOpDao().enqueue(
                PendingSyncOpEntity(
                    opType = OP_UPSERT_MED,
                    entityId = finalMed.id,
                    payloadJson = json.encodeToString(MedicationDto.serializer(), dto)
                )
            )
            scope.launch { runCatching { syncNow() } }
        }
        rescheduleLocalAlarms()
    }

    suspend fun toggleMedicationActive(med: Medication, active: Boolean) {
        saveMedication(med.copy(isActive = active))
    }

    suspend fun archiveMedication(medicationId: String) {
        val (db, isDemo) = dbForCurrentMode()
        val s = settingsStore.getSnapshot()
        val existing = db.medicationDao().getById(medicationId)?.toDomain() ?: return
        val now = System.currentTimeMillis()
        db.medicationDao().softDelete(medicationId, now)
        if (!isDemo && s.isCloudConfigured) {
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

        // Keep endedAtUtcMs = null while pause is active so early manual resume closes it cleanly;
        // scheduled auto-resume timestamp is tracked via pausedUntilUtcMs on families/settings.
        val period = PausePeriod(
            id = UUID.randomUUID().toString(),
            familyId = familyId,
            reason = cleanReason,
            startedAtUtcMs = now,
            endedAtUtcMs = null,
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
        onDismissActiveAlarm()

        if (!isDemo && s.isCloudConfigured) {
            db.pendingSyncOpDao().enqueue(
                PendingSyncOpEntity(
                    opType = OP_UPSERT_PAUSE,
                    entityId = period.id,
                    payloadJson = json.encodeToString(PausePeriodDto.serializer(), PausePeriodDto.fromDomain(period))
                )
            )
            enqueueFamilyPatch(
                db = db,
                familyId = familyId,
                patch = FamilyPatchPayload(
                    isPaused = true,
                    pauseReason = cleanReason,
                    pausedAtUtc = formatIsoMs(now),
                    pausedUntilUtc = pausedUntilUtcMs?.let(::formatIsoMs)
                )
            )
            scope.launch { runCatching { flushOutbox() } }
        }
        rescheduleLocalAlarms()
    }

    suspend fun resumeFromHospitalPause() {
        val now = System.currentTimeMillis()
        val (db, isDemo) = dbForCurrentMode()
        val s = settingsStore.getSnapshot()
        val openPeriods = db.pausePeriodDao().getOpenOrFuturePauses(now).map { it.toDomain() }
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
            openPeriods.forEach { open ->
                val closed = open.copy(endedAtUtcMs = now)
                db.pendingSyncOpDao().enqueue(
                    PendingSyncOpEntity(
                        opType = OP_UPSERT_PAUSE,
                        entityId = closed.id,
                        payloadJson = json.encodeToString(PausePeriodDto.serializer(), PausePeriodDto.fromDomain(closed))
                    )
                )
            }
            enqueueFamilyPatch(
                db = db,
                familyId = s.familyId,
                patch = FamilyPatchPayload(isPaused = false, clearPauseFields = true)
            )
            scope.launch { runCatching { flushOutbox() } }
        }
        rescheduleLocalAlarms()
    }

    suspend fun setTtsEnabled(enabled: Boolean) {
        val (db, isDemo) = dbForCurrentMode()
        val s = settingsStore.getSnapshot()
        settingsStore.update { it.copy(ttsEnabled = enabled) }
        if (!isDemo && s.isCloudConfigured && s.familyId.isNotBlank()) {
            enqueueFamilyPatch(db, s.familyId, FamilyPatchPayload(ttsEnabled = enabled))
            scope.launch { runCatching { flushOutbox() } }
        }
    }

    suspend fun setSnoozeMinutes(minutes: Int) {
        val valid = minutes.coerceIn(5, 30)
        val (db, isDemo) = dbForCurrentMode()
        val s = settingsStore.getSnapshot()
        settingsStore.update { it.copy(snoozeMinutes = valid) }
        if (!isDemo && s.isCloudConfigured && s.familyId.isNotBlank()) {
            enqueueFamilyPatch(db, s.familyId, FamilyPatchPayload(snoozeMinutes = valid))
            scope.launch { runCatching { flushOutbox() } }
        }
    }

    suspend fun setDefaultDelayMinutes(minutes: Int) {
        val valid = minutes.coerceIn(5, 120)
        val (db, isDemo) = dbForCurrentMode()
        val s = settingsStore.getSnapshot()
        settingsStore.update { it.copy(defaultDelayMinutes = valid) }
        if (!isDemo && s.isCloudConfigured && s.familyId.isNotBlank()) {
            enqueueFamilyPatch(db, s.familyId, FamilyPatchPayload(defaultDelayMinutes = valid))
            scope.launch { runCatching { flushOutbox() } }
        }
    }

    suspend fun resetPatientPin(newPin: String): Result<Unit> = runCatching {
        require(newPin.length == 4 && newPin.all { it.isDigit() }) { "O PIN deve ter 4 dígitos." }
        val hash = PinHasher.hash(newPin)
        val s = settingsStore.getSnapshot()
        if (s.appMode != AppMode.LOCAL_DEMO && s.isCloudConfigured && s.familyId.isNotBlank()) {
            refreshCachedCloudConfig()
            apiClient.resetPatientPin(s.familyId, hash)
        }
        settingsStore.update { it.copy(pinHash = hash) }
    }

    suspend fun updateTimezone(tz: String) {
        val (db, isDemo) = dbForCurrentMode()
        val s = settingsStore.getSnapshot()
        settingsStore.update { it.copy(timezone = tz) }
        if (!isDemo && s.appMode == AppMode.PATIENT && s.isCloudConfigured && s.familyId.isNotBlank()) {
            enqueueFamilyPatch(db, s.familyId, FamilyPatchPayload(timezone = tz))
            scope.launch { runCatching { flushOutbox() } }
        }
        rescheduleLocalAlarms()
    }

    suspend fun updatePatientName(newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty()) return
        val (db, isDemo) = dbForCurrentMode()
        val s = settingsStore.getSnapshot()
        settingsStore.update {
            it.copy(
                patientName = clean,
                displayName = if (it.appMode == AppMode.PATIENT) clean else it.displayName
            )
        }
        db.familyMemberDao().updatePatientDisplayName(clean)
        if (!isDemo && s.isCloudConfigured && s.familyId.isNotBlank()) {
            enqueueFamilyPatch(db, s.familyId, FamilyPatchPayload(patientName = clean))
            scope.launch { runCatching { flushOutbox() } }
        }
    }

    suspend fun updateMyCaregiverName(newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty()) return
        val (db, isDemo) = dbForCurrentMode()
        val s = settingsStore.getSnapshot()
        settingsStore.update { it.copy(displayName = clean) }
        val localUid = if (isDemo) "demo-self-uid" else authClient.currentUserId()
        if (!localUid.isNullOrBlank()) {
            db.familyMemberDao().updateDisplayNameByUserId(localUid, clean)
        }
        if (!isDemo && s.isCloudConfigured && s.familyId.isNotBlank()) {
            db.pendingSyncOpDao().enqueue(
                PendingSyncOpEntity(
                    opType = OP_RENAME_SELF,
                    entityId = s.familyId,
                    payloadJson = json.encodeToString(
                        RenameSelfPayload.serializer(),
                        RenameSelfPayload(familyId = s.familyId, displayName = clean)
                    )
                )
            )
            scope.launch { runCatching { flushOutbox() } }
        }
    }

    suspend fun renameFamilyMember(member: FamilyMember, newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty()) return
        val (db, isDemo) = dbForCurrentMode()
        val s = settingsStore.getSnapshot()
        db.familyMemberDao().updateDisplayName(member.id, clean)
        val selfUid = authClient.currentUserId()
        val isSelf = (isDemo && member.id == "demo-caregiver-1") ||
            (!selfUid.isNullOrBlank() && member.userId == selfUid)
        if (member.role == ActorRole.PATIENT || isSelf) {
            settingsStore.update {
                it.copy(
                    patientName = if (member.role == ActorRole.PATIENT) clean else it.patientName,
                    displayName = if (isSelf) clean else it.displayName
                )
            }
        }
        if (!isDemo && s.isCloudConfigured && s.familyId.isNotBlank()) {
            db.pendingSyncOpDao().enqueue(
                PendingSyncOpEntity(
                    opType = OP_RENAME_MEMBER,
                    entityId = member.id,
                    payloadJson = json.encodeToString(
                        RenameMemberPayload.serializer(),
                        RenameMemberPayload(memberId = member.id, displayName = clean)
                    )
                )
            )
            scope.launch { runCatching { flushOutbox() } }
        }
    }

    suspend fun setCaregiverAlertsMuted(muted: Boolean) {
        val (db, isDemo) = dbForCurrentMode()
        val s = settingsStore.getSnapshot()
        settingsStore.update { it.copy(caregiverAlertsMuted = muted) }
        val localUid = if (isDemo) "demo-self-uid" else authClient.currentUserId()
        if (!localUid.isNullOrBlank()) {
            db.familyMemberDao().updateAlertsMutedByUserId(localUid, muted)
        }
        if (!isDemo && s.isCloudConfigured && s.familyId.isNotBlank()) {
            db.pendingSyncOpDao().enqueue(
                PendingSyncOpEntity(
                    opType = OP_SET_ALERTS_MUTED,
                    entityId = s.familyId,
                    payloadJson = json.encodeToString(
                        AlertsMutedPayload.serializer(),
                        AlertsMutedPayload(familyId = s.familyId, muted = muted)
                    )
                )
            )
            scope.launch { runCatching { flushOutbox() } }
        }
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
                timezone = s.timezone,
                alertsMuted = if (s.appMode == AppMode.CAREGIVER) s.caregiverAlertsMuted else null
            )
        }
    }

    suspend fun rescheduleLocalAlarms() {
        var s = settingsStore.getSnapshot()
        if (s.appMode == AppMode.CAREGIVER || s.appMode == AppMode.UNSET) {
            alarmScheduler.cancelAllAlarms()
            return
        }
        val (db, _) = dbForCurrentMode()
        val nowMs = System.currentTimeMillis()

        // Auto-resume timed Hospital Pause locally once pausedUntilUtcMs passes
        if (s.isPaused && s.pausedUntilUtcMs != null && nowMs >= s.pausedUntilUtcMs!!) {
            val endAt = s.pausedUntilUtcMs!!
            db.pausePeriodDao().closeOpenPauses(endAt)
            settingsStore.update {
                it.copy(isPaused = false, pauseReason = null, pausedAtUtcMs = null, pausedUntilUtcMs = null)
            }
            s = settingsStore.getSnapshot()
        }

        val meds = db.medicationDao().getAllOnce().map { it.toDomain() }
        val logs = db.doseLogDao().getAllOnce().map { it.toDomain() }
        val pauses = db.pausePeriodDao().getAllOnce().map { it.toDomain() }
        val zoneId = runCatching { ZoneId.of(s.timezone) }.getOrDefault(ZoneId.systemDefault())
        val isIndefinitePause = s.isPaused && s.pausedUntilUtcMs == null
        val next = ScheduleCalculator.findNextAlarmEpochMs(
            medications = meds,
            logs = logs,
            pausePeriods = pauses,
            isPaused = s.isPaused,
            pausedUntilUtcMs = s.pausedUntilUtcMs,
            nowEpochMs = nowMs,
            zoneId = zoneId
        )
        alarmScheduler.scheduleNextAlarm(
            nextTriggerEpochMs = next,
            isPaused = s.isEffectivelyPaused(nowMs),
            isIndefinitePause = isIndefinitePause
        )
    }

    suspend fun syncNow() = syncMutex.withLock {
        refreshCachedCloudConfig()
        val s = settingsStore.getSnapshot()
        if (s.appMode == AppMode.LOCAL_DEMO || s.appMode == AppMode.UNSET) return@withLock
        if (!s.isCloudConfigured || s.familyId.isBlank()) return@withLock

        val db = DatabaseProvider.getDatabase(context, isDemo = false)
        val nowMs = System.currentTimeMillis()

        // 1. PULL dose_logs FIRST so queued offline dose ops reconcile against server truth
        //    before flushing (prevents stale offline SNOOZED overwriting Caregiver TAKEN).
        val initialZone = runCatching { ZoneId.of(s.timezone) }.getOrDefault(ZoneId.systemDefault())
        val fromDate = LocalDate.now(initialZone).minusDays(60).toString()
        val logDtos = apiClient.fetchDoseLogs(s.familyId, fromDate)

        val remoteLogsByKey = logDtos.associate { dto ->
            val d = dto.toDomain()
            "${d.medicationId}|${d.scheduledLocalDate}|${ScheduleCalculator.formatLocalTime(d.scheduledLocalTime)}" to d
        }

        // 2. Reconcile and flush pending outbox ops against fetched remote dose state
        flushOutboxInternal(db, remoteLogsByKey)

        // 3. PULL remaining tables AFTER flush so newly flushed renames, mutes, patches,
        //    and photo removals are not clobbered by pre-flush snapshots.
        val familyDto = apiClient.fetchFamily(s.familyId)
        val medDtos = apiClient.fetchMedications(s.familyId)
        val prnDtos = apiClient.fetchPrnLogs(s.familyId)
        val pauseDtos = apiClient.fetchPausePeriods(s.familyId)
        val memberDtos = apiClient.fetchFamilyMembers(s.familyId)
        val remainingOps = db.pendingSyncOpDao().getAllOrdered()
        val hasPendingFamilyPatch = remainingOps.any { it.opType == OP_PATCH_FAMILY }
        val pendingMedIds = remainingOps.filter { it.opType == OP_UPSERT_MED }.map { it.entityId }.toSet()
        val hasPendingMemberEdit = remainingOps.any {
            it.opType == OP_RENAME_SELF || it.opType == OP_RENAME_MEMBER || it.opType == OP_SET_ALERTS_MUTED
        }

        var sawPauseActivated = false
        var sawRemoteClose = false

        if (familyDto != null && !hasPendingFamilyPatch) {
            if (familyDto.isPaused && !s.isPaused) sawPauseActivated = true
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

        // Merge medications and cache/clear private photos locally for offline AlarmActivity
        val localMedsById = db.medicationDao().getAllOnce().associateBy { it.id }
        val mergedMeds = medDtos.mapNotNull { dto ->
            if (dto.id in pendingMedIds) return@mapNotNull null
            val existing = localMedsById[dto.id]
            var localPath = existing?.photoLocalPath
            if (dto.photoStorageKey.isNullOrBlank()) {
                if (!localPath.isNullOrBlank() || photoStore.fileFor(dto.id).exists()) {
                    photoStore.delete(dto.id)
                }
                localPath = null
            } else {
                val remoteUpdated = parseIsoMs(dto.photoUpdatedAtUtc)
                val needsPhotoDownload = localPath.isNullOrBlank() ||
                    existing?.photoUpdatedAtUtcMs != remoteUpdated ||
                    !java.io.File(localPath).exists()
                if (needsPhotoDownload) {
                    val bytes = runCatching { apiClient.downloadMedicationPhoto(dto.photoStorageKey) }.getOrNull()
                    if (bytes != null) {
                        localPath = photoStore.saveFromBytes(dto.id, bytes)
                    }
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
                sawRemoteClose = true
            }
            val winner = DoseConflictResolver.resolve(local, remote)
            db.doseLogDao().upsertByNaturalKey(winner.toEntity())
        }

        if (prnDtos.isNotEmpty()) db.prnLogDao().upsertAll(prnDtos.map { it.toDomain().toEntity() })
        if (pauseDtos.isNotEmpty()) db.pausePeriodDao().upsertAll(pauseDtos.map { it.toDomain().toEntity() })
        if (memberDtos.isNotEmpty() && !hasPendingMemberEdit) {
            val entities = memberDtos.map { it.toDomain().toEntity() }
            db.familyMemberDao().upsertAll(entities)
            db.familyMemberDao().deleteNotIn(entities.map { it.id })
            val currentUid = authClient.currentUserId()
            val selfMember = if (!currentUid.isNullOrBlank()) {
                memberDtos.firstOrNull { it.userId == currentUid }
            } else null
            if (selfMember != null) {
                settingsStore.update { cur ->
                    cur.copy(
                        displayName = selfMember.displayName.ifBlank { cur.displayName },
                        caregiverAlertsMuted = if (cur.appMode == AppMode.CAREGIVER) selfMember.alertsMuted else cur.caregiverAlertsMuted
                    )
                }
            }
        }

        val updatedSettings = settingsStore.getSnapshot()
        if (sawPauseActivated || updatedSettings.isEffectivelyPaused(nowMs)) {
            onDismissActiveAlarm()
        } else if (sawRemoteClose) {
            // Only dismiss the foreground alarm when NO other close-spaced due doses remain!
            val zoneId = runCatching { ZoneId.of(updatedSettings.timezone) }.getOrDefault(ZoneId.systemDefault())
            val clinicalDay = ScheduleCalculator.clinicalDayFor(java.time.Instant.ofEpochMilli(nowMs).atZone(zoneId))
            val allMeds = db.medicationDao().getAllOnce().map { it.toDomain() }
            val allLogs = db.doseLogDao().getAllOnce().map { it.toDomain() }
            val allPauses = db.pausePeriodDao().getAllOnce().map { it.toDomain() }
            val slots = ScheduleCalculator.slotsForClinicalDay(allMeds, clinicalDay, zoneId)
            val remainingActive = ScheduleCalculator.buildActiveAlarmGroups(slots, allLogs, nowMs, allPauses)
            if (remainingActive.isEmpty()) {
                onDismissActiveAlarm()
            }
        }

        // Send heartbeat for BOTH Patient and Caregiver so rotated FCM tokens & mute state always sync!
        if (updatedSettings.appMode == AppMode.PATIENT || updatedSettings.appMode == AppMode.CAREGIVER) {
            runCatching {
                apiClient.sendHeartbeat(
                    familyId = updatedSettings.familyId,
                    syncedConfigVersion = updatedSettings.lastSyncedConfigVersion,
                    fcmToken = tokenStore.getFcmToken(),
                    timezone = updatedSettings.timezone,
                    alertsMuted = if (updatedSettings.appMode == AppMode.CAREGIVER) updatedSettings.caregiverAlertsMuted else null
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
            flushOutboxInternal(db, emptyMap())
        }
    }

    private suspend fun flushOutboxInternal(db: AppDatabase, remoteLogsByKey: Map<String, DoseLog>) {
        val ops = db.pendingSyncOpDao().getAllOrdered()
        for (op in ops) {
            if (op.attempts >= MAX_OUTBOX_ATTEMPTS) {
                db.pendingSyncOpDao().deleteBySeq(op.seq)
                continue
            }
            if (op.opType == OP_UPSERT_DOSE && remoteLogsByKey.isNotEmpty()) {
                val queuedDto = runCatching { json.decodeFromString(DoseLogDto.serializer(), op.payloadJson) }.getOrNull()
                if (queuedDto != null) {
                    val queued = queuedDto.toDomain()
                    val key = "${queued.medicationId}|${queued.scheduledLocalDate}|${ScheduleCalculator.formatLocalTime(queued.scheduledLocalTime)}"
                    val remote = remoteLogsByKey[key]
                    if (remote != null) {
                        val winner = DoseConflictResolver.resolve(local = queued, remote = remote)
                        if (winner === remote || (winner.status == remote.status && winner.updatedAtUtcMs == remote.updatedAtUtcMs && winner.actorRole == remote.actorRole)) {
                            // Remote already supersedes this stale queued op; drop without overwriting server
                            db.pendingSyncOpDao().deleteBySeq(op.seq)
                            continue
                        }
                    }
                }
            }

            val result = runCatching {
                when (op.opType) {
                    OP_UPLOAD_PHOTO -> {
                        val bytes = photoStore.readBytes(op.entityId)
                        if (bytes != null) apiClient.uploadMedicationPhoto(op.payloadJson, bytes)
                    }
                    OP_DELETE_PHOTO -> apiClient.deleteMedicationPhoto(op.payloadJson)
                    OP_UPSERT_MED -> apiClient.upsertMedication(json.decodeFromString(MedicationDto.serializer(), op.payloadJson))
                    OP_UPSERT_DOSE -> apiClient.upsertDoseLog(json.decodeFromString(DoseLogDto.serializer(), op.payloadJson))
                    OP_INSERT_PRN -> apiClient.insertPrnLog(json.decodeFromString(PrnLogDto.serializer(), op.payloadJson))
                    OP_UPSERT_PAUSE -> apiClient.upsertPausePeriod(json.decodeFromString(PausePeriodDto.serializer(), op.payloadJson))
                    OP_PATCH_FAMILY -> {
                        val p = json.decodeFromString(FamilyPatchPayload.serializer(), op.payloadJson)
                        apiClient.patchFamilySettings(
                            familyId = op.entityId,
                            patientName = p.patientName,
                            ttsEnabled = p.ttsEnabled,
                            snoozeMinutes = p.snoozeMinutes,
                            defaultDelayMinutes = p.defaultDelayMinutes,
                            timezone = p.timezone,
                            isPaused = p.isPaused,
                            pauseReason = p.pauseReason,
                            pausedAtUtc = p.pausedAtUtc,
                            pausedUntilUtc = p.pausedUntilUtc,
                            clearPauseFields = p.clearPauseFields
                        )
                    }
                    OP_RENAME_MEMBER -> {
                        val p = json.decodeFromString(RenameMemberPayload.serializer(), op.payloadJson)
                        apiClient.renameFamilyMember(p.memberId, p.displayName)
                    }
                    OP_RENAME_SELF -> {
                        val p = json.decodeFromString(RenameSelfPayload.serializer(), op.payloadJson)
                        apiClient.updateMyDisplayName(p.familyId, p.displayName)
                    }
                    OP_SET_ALERTS_MUTED -> {
                        val p = json.decodeFromString(AlertsMutedPayload.serializer(), op.payloadJson)
                        apiClient.setMyAlertsMuted(p.familyId, p.muted)
                    }
                }
            }
            if (result.isSuccess) {
                db.pendingSyncOpDao().deleteBySeq(op.seq)
            } else {
                val err = result.exceptionOrNull()
                if (err is SupabaseApiClient.SupabaseHttpException && err.isPermanentClientError) {
                    db.pendingSyncOpDao().deleteBySeq(op.seq)
                } else {
                    db.pendingSyncOpDao().incrementAttempts(op.seq)
                }
            }
        }
    }

    private suspend fun enqueueFamilyPatch(db: AppDatabase, familyId: String, patch: FamilyPatchPayload) {
        db.pendingSyncOpDao().enqueue(
            PendingSyncOpEntity(
                opType = OP_PATCH_FAMILY,
                entityId = familyId,
                payloadJson = json.encodeToString(FamilyPatchPayload.serializer(), patch)
            )
        )
    }

    @kotlinx.serialization.Serializable
    private data class FamilyPatchPayload(
        val patientName: String? = null,
        val ttsEnabled: Boolean? = null,
        val snoozeMinutes: Int? = null,
        val defaultDelayMinutes: Int? = null,
        val timezone: String? = null,
        val isPaused: Boolean? = null,
        val pauseReason: String? = null,
        val pausedAtUtc: String? = null,
        val pausedUntilUtc: String? = null,
        val clearPauseFields: Boolean = false
    )

    @kotlinx.serialization.Serializable
    private data class RenameMemberPayload(
        val memberId: String,
        val displayName: String
    )

    @kotlinx.serialization.Serializable
    private data class RenameSelfPayload(
        val familyId: String,
        val displayName: String
    )

    @kotlinx.serialization.Serializable
    private data class AlertsMutedPayload(
        val familyId: String,
        val muted: Boolean
    )

    companion object {
        private const val MAX_OUTBOX_ATTEMPTS = 5
        private const val OP_UPLOAD_PHOTO = "UPLOAD_PHOTO"
        private const val OP_DELETE_PHOTO = "DELETE_PHOTO"
        private const val OP_UPSERT_MED = "UPSERT_MED"
        private const val OP_UPSERT_DOSE = "UPSERT_DOSE"
        private const val OP_INSERT_PRN = "INSERT_PRN"
        private const val OP_UPSERT_PAUSE = "UPSERT_PAUSE"
        private const val OP_PATCH_FAMILY = "PATCH_FAMILY"
        private const val OP_RENAME_MEMBER = "RENAME_MEMBER"
        private const val OP_RENAME_SELF = "RENAME_SELF"
        private const val OP_SET_ALERTS_MUTED = "SET_ALERTS_MUTED"
    }
}
