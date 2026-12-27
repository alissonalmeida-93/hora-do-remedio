package com.horadoremedio.app.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.horadoremedio.app.domain.ActorRole
import com.horadoremedio.app.domain.DoseLog
import com.horadoremedio.app.domain.DoseStatus
import com.horadoremedio.app.domain.FamilyMember
import com.horadoremedio.app.domain.Medication
import com.horadoremedio.app.domain.PausePeriod
import com.horadoremedio.app.domain.PrnLog
import com.horadoremedio.app.domain.ScheduleCalculator
import com.horadoremedio.app.domain.ScheduleType
import java.time.LocalDate

@Entity(tableName = "medications")
data class MedicationEntity(
    @PrimaryKey val id: String,
    val familyId: String,
    val name: String,
    val dosageDisplay: String,
    val instructions: String,
    val photoLocalPath: String?,
    val photoStorageKey: String?,
    val photoUpdatedAtUtcMs: Long?,
    val scheduleType: String,
    val timesCsv: String,
    val weekdaysMask: Int,
    val intervalHours: Int?,
    val intervalStartTime: String?,
    val startDateIso: String,
    val endDateIso: String?,
    val delayToleranceMinutes: Int?,
    val isActive: Boolean,
    val archivedAtUtcMs: Long?,
    val updatedAtUtcMs: Long
)

@Entity(
    tableName = "dose_logs",
    indices = [
        Index(
            value = ["medicationId", "scheduledLocalDateIso", "scheduledLocalTime"],
            unique = true
        ),
        Index(value = ["scheduledLocalDateIso"]),
        Index(value = ["familyId"])
    ]
)
data class DoseLogEntity(
    @PrimaryKey val id: String,
    val familyId: String,
    val medicationId: String,
    val medicationNameSnapshot: String,
    val dosageSnapshot: String,
    val scheduledLocalDateIso: String,
    val scheduledLocalTime: String,
    val scheduledAtUtcMs: Long,
    val status: String,
    val takenAtUtcMs: Long?,
    val snoozeCount: Int,
    val snoozedUntilUtcMs: Long?,
    val skipReason: String?,
    val actorRole: String,
    val actorUserId: String?,
    val delayAlertSentAtUtcMs: Long?,
    val updatedAtUtcMs: Long
)

@Entity(
    tableName = "prn_logs",
    indices = [Index(value = ["medicationId"]), Index(value = ["takenAtUtcMs"])]
)
data class PrnLogEntity(
    @PrimaryKey val id: String,
    val familyId: String,
    val medicationId: String,
    val medicationNameSnapshot: String,
    val dosageSnapshot: String,
    val takenAtUtcMs: Long,
    val note: String?,
    val actorRole: String,
    val actorUserId: String?
)

@Entity(tableName = "pause_periods")
data class PausePeriodEntity(
    @PrimaryKey val id: String,
    val familyId: String,
    val reason: String?,
    val startedAtUtcMs: Long,
    val endedAtUtcMs: Long?,
    val createdByUserId: String?
)

@Entity(tableName = "family_members")
data class FamilyMemberEntity(
    @PrimaryKey val id: String,
    val familyId: String,
    val userId: String,
    val role: String,
    val displayName: String,
    val lastSeenAtUtcMs: Long?,
    val lastSyncedConfigVersion: Long,
    val lastSyncedAtUtcMs: Long?,
    val fcmTokenPresent: Boolean,
    val alertsMuted: Boolean = false
)

@Entity(tableName = "pending_sync_ops")
data class PendingSyncOpEntity(
    @PrimaryKey(autoGenerate = true) val seq: Long = 0L,
    val opType: String,   // UPSERT_MED, ARCHIVE_MED, UPSERT_DOSE, INSERT_PRN, UPDATE_FAMILY_CONFIG, PAUSE_STATE
    val entityId: String,
    val payloadJson: String,
    val createdAtUtcMs: Long = System.currentTimeMillis(),
    val attempts: Int = 0
)

// Domain <-> Entity mappers

fun MedicationEntity.toDomain(): Medication = Medication(
    id = id,
    familyId = familyId,
    name = name,
    dosageDisplay = dosageDisplay,
    instructions = instructions,
    photoLocalPath = photoLocalPath,
    photoStorageKey = photoStorageKey,
    photoUpdatedAtUtcMs = photoUpdatedAtUtcMs,
    scheduleType = runCatching { ScheduleType.valueOf(scheduleType) }.getOrDefault(ScheduleType.DAILY_FIXED),
    times = timesCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() },
    weekdaysMask = weekdaysMask,
    intervalHours = intervalHours,
    intervalStartTime = intervalStartTime,
    startDate = LocalDate.parse(startDateIso),
    endDate = endDateIso?.takeIf { it.isNotBlank() }?.let(LocalDate::parse),
    delayToleranceMinutes = delayToleranceMinutes,
    isActive = isActive,
    archivedAtUtcMs = archivedAtUtcMs,
    updatedAtUtcMs = updatedAtUtcMs
)

fun Medication.toEntity(): MedicationEntity = MedicationEntity(
    id = id,
    familyId = familyId,
    name = name,
    dosageDisplay = dosageDisplay,
    instructions = instructions,
    photoLocalPath = photoLocalPath,
    photoStorageKey = photoStorageKey,
    photoUpdatedAtUtcMs = photoUpdatedAtUtcMs,
    scheduleType = scheduleType.name,
    timesCsv = times.joinToString(","),
    weekdaysMask = weekdaysMask,
    intervalHours = intervalHours,
    intervalStartTime = intervalStartTime,
    startDateIso = startDate.toString(),
    endDateIso = endDate?.toString(),
    delayToleranceMinutes = delayToleranceMinutes,
    isActive = isActive,
    archivedAtUtcMs = archivedAtUtcMs,
    updatedAtUtcMs = updatedAtUtcMs
)

fun DoseLogEntity.toDomain(): DoseLog = DoseLog(
    id = id,
    familyId = familyId,
    medicationId = medicationId,
    medicationNameSnapshot = medicationNameSnapshot,
    dosageSnapshot = dosageSnapshot,
    scheduledLocalDate = LocalDate.parse(scheduledLocalDateIso),
    scheduledLocalTime = ScheduleCalculator.parseLocalTime(scheduledLocalTime) ?: java.time.LocalTime.MIDNIGHT,
    scheduledAtUtcMs = scheduledAtUtcMs,
    status = runCatching { DoseStatus.valueOf(status) }.getOrDefault(DoseStatus.PENDING),
    takenAtUtcMs = takenAtUtcMs,
    snoozeCount = snoozeCount,
    snoozedUntilUtcMs = snoozedUntilUtcMs,
    skipReason = skipReason,
    actorRole = runCatching { ActorRole.valueOf(actorRole) }.getOrDefault(ActorRole.SYSTEM),
    actorUserId = actorUserId,
    delayAlertSentAtUtcMs = delayAlertSentAtUtcMs,
    updatedAtUtcMs = updatedAtUtcMs
)

fun DoseLog.toEntity(): DoseLogEntity = DoseLogEntity(
    id = id,
    familyId = familyId,
    medicationId = medicationId,
    medicationNameSnapshot = medicationNameSnapshot,
    dosageSnapshot = dosageSnapshot,
    scheduledLocalDateIso = scheduledLocalDate.toString(),
    scheduledLocalTime = ScheduleCalculator.formatLocalTime(scheduledLocalTime),
    scheduledAtUtcMs = scheduledAtUtcMs,
    status = status.name,
    takenAtUtcMs = takenAtUtcMs,
    snoozeCount = snoozeCount,
    snoozedUntilUtcMs = snoozedUntilUtcMs,
    skipReason = skipReason,
    actorRole = actorRole.name,
    actorUserId = actorUserId,
    delayAlertSentAtUtcMs = delayAlertSentAtUtcMs,
    updatedAtUtcMs = updatedAtUtcMs
)

fun PrnLogEntity.toDomain(): PrnLog = PrnLog(
    id = id,
    familyId = familyId,
    medicationId = medicationId,
    medicationNameSnapshot = medicationNameSnapshot,
    dosageSnapshot = dosageSnapshot,
    takenAtUtcMs = takenAtUtcMs,
    note = note,
    actorRole = runCatching { ActorRole.valueOf(actorRole) }.getOrDefault(ActorRole.PATIENT),
    actorUserId = actorUserId
)

fun PrnLog.toEntity(): PrnLogEntity = PrnLogEntity(
    id = id,
    familyId = familyId,
    medicationId = medicationId,
    medicationNameSnapshot = medicationNameSnapshot,
    dosageSnapshot = dosageSnapshot,
    takenAtUtcMs = takenAtUtcMs,
    note = note,
    actorRole = actorRole.name,
    actorUserId = actorUserId
)

fun PausePeriodEntity.toDomain(): PausePeriod = PausePeriod(
    id = id,
    familyId = familyId,
    reason = reason,
    startedAtUtcMs = startedAtUtcMs,
    endedAtUtcMs = endedAtUtcMs,
    createdByUserId = createdByUserId
)

fun PausePeriod.toEntity(): PausePeriodEntity = PausePeriodEntity(
    id = id,
    familyId = familyId,
    reason = reason,
    startedAtUtcMs = startedAtUtcMs,
    endedAtUtcMs = endedAtUtcMs,
    createdByUserId = createdByUserId
)

fun FamilyMemberEntity.toDomain(): FamilyMember = FamilyMember(
    id = id,
    familyId = familyId,
    userId = userId,
    role = runCatching { ActorRole.valueOf(role) }.getOrDefault(ActorRole.CAREGIVER),
    displayName = displayName,
    lastSeenAtUtcMs = lastSeenAtUtcMs,
    lastSyncedConfigVersion = lastSyncedConfigVersion,
    lastSyncedAtUtcMs = lastSyncedAtUtcMs,
    fcmTokenPresent = fcmTokenPresent,
    alertsMuted = alertsMuted
)

fun FamilyMember.toEntity(): FamilyMemberEntity = FamilyMemberEntity(
    id = id,
    familyId = familyId,
    userId = userId,
    role = role.name,
    displayName = displayName,
    lastSeenAtUtcMs = lastSeenAtUtcMs,
    lastSyncedConfigVersion = lastSyncedConfigVersion,
    lastSyncedAtUtcMs = lastSyncedAtUtcMs,
    fcmTokenPresent = fcmTokenPresent,
    alertsMuted = alertsMuted
)
