package com.horadoremedio.app.data.remote

import com.horadoremedio.app.domain.ActorRole
import com.horadoremedio.app.domain.DoseLog
import com.horadoremedio.app.domain.DoseStatus
import com.horadoremedio.app.domain.FamilyMember
import com.horadoremedio.app.domain.Medication
import com.horadoremedio.app.domain.PausePeriod
import com.horadoremedio.app.domain.PrnLog
import com.horadoremedio.app.domain.ScheduleCalculator
import com.horadoremedio.app.domain.ScheduleType
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

@Serializable
data class SupabaseAuthResponse(
    @SerialName("access_token") val accessToken: String = "",
    @SerialName("refresh_token") val refreshToken: String = "",
    @SerialName("expires_in") val expiresIn: Long = 3600L,
    val user: SupabaseAuthUser? = null
)

@Serializable
data class SupabaseAuthUser(
    val id: String = ""
)

@Serializable
data class FamilyDto(
    val id: String,
    val name: String = "Família",
    @SerialName("patient_name") val patientName: String = "Mamãe",
    val timezone: String = "America/Sao_Paulo",
    @SerialName("default_delay_minutes") val defaultDelayMinutes: Int = 15,
    @SerialName("snooze_minutes") val snoozeMinutes: Int = 5,
    @SerialName("tts_enabled") val ttsEnabled: Boolean = true,
    @SerialName("is_paused") val isPaused: Boolean = false,
    @SerialName("pause_reason") val pauseReason: String? = null,
    @SerialName("paused_at_utc") val pausedAtUtc: String? = null,
    @SerialName("paused_until_utc") val pausedUntilUtc: String? = null,
    @SerialName("pin_hash") val pinHash: String? = null,
    @SerialName("config_version") val configVersion: Long = 1L
)

@Serializable
data class FamilyMemberDto(
    val id: String,
    @SerialName("family_id") val familyId: String,
    @SerialName("user_id") val userId: String,
    val role: String,
    @SerialName("display_name") val displayName: String = "",
    @SerialName("fcm_token") val fcmToken: String? = null,
    @SerialName("alerts_muted") val alertsMuted: Boolean = false,
    @SerialName("last_seen_at") val lastSeenAt: String? = null,
    @SerialName("last_synced_config_version") val lastSyncedConfigVersion: Long = 0L,
    @SerialName("last_synced_at") val lastSyncedAt: String? = null
) {
    fun toDomain(): FamilyMember = FamilyMember(
        id = id,
        familyId = familyId,
        userId = userId,
        role = when (role.lowercase()) {
            "patient" -> ActorRole.PATIENT
            "caregiver" -> ActorRole.CAREGIVER
            else -> ActorRole.SYSTEM
        },
        displayName = displayName.ifBlank { if (role.lowercase() == "patient") "Paciente" else "Cuidador" },
        lastSeenAtUtcMs = parseIsoMs(lastSeenAt),
        lastSyncedConfigVersion = lastSyncedConfigVersion,
        lastSyncedAtUtcMs = parseIsoMs(lastSyncedAt),
        fcmTokenPresent = !fcmToken.isNullOrBlank(),
        alertsMuted = alertsMuted
    )
}

@Serializable
data class MedicationDto(
    val id: String,
    @SerialName("family_id") val familyId: String,
    val name: String,
    @SerialName("dosage_display") val dosageDisplay: String,
    val instructions: String = "",
    @SerialName("photo_storage_key") val photoStorageKey: String? = null,
    @SerialName("photo_updated_at_utc") val photoUpdatedAtUtc: String? = null,
    @SerialName("schedule_type") val scheduleType: String = "DAILY_FIXED",
    val times: List<String> = emptyList(),
    @SerialName("weekdays_mask") val weekdaysMask: Int = 127,
    @SerialName("interval_hours") val intervalHours: Int? = null,
    @SerialName("interval_start_time") val intervalStartTime: String? = null,
    @SerialName("start_date") val startDate: String,
    @SerialName("end_date") val endDate: String? = null,
    @SerialName("delay_tolerance_minutes") val delayToleranceMinutes: Int? = null,
    @SerialName("is_active") val isActive: Boolean = true,
    @SerialName("archived_at") val archivedAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null
) {
    fun toDomain(localPhotoPath: String? = null): Medication = Medication(
        id = id,
        familyId = familyId,
        name = name,
        dosageDisplay = dosageDisplay,
        instructions = instructions,
        photoLocalPath = localPhotoPath,
        photoStorageKey = photoStorageKey,
        photoUpdatedAtUtcMs = parseIsoMs(photoUpdatedAtUtc),
        scheduleType = runCatching { ScheduleType.valueOf(scheduleType) }.getOrDefault(ScheduleType.DAILY_FIXED),
        times = times,
        weekdaysMask = weekdaysMask,
        intervalHours = intervalHours,
        intervalStartTime = intervalStartTime,
        startDate = LocalDate.parse(startDate),
        endDate = endDate?.takeIf { it.isNotBlank() }?.let(LocalDate::parse),
        delayToleranceMinutes = delayToleranceMinutes,
        isActive = isActive,
        archivedAtUtcMs = parseIsoMs(archivedAt),
        updatedAtUtcMs = parseIsoMs(updatedAt) ?: System.currentTimeMillis()
    )

    companion object {
        fun fromDomain(med: Medication): MedicationDto = MedicationDto(
            id = med.id,
            familyId = med.familyId,
            name = med.name,
            dosageDisplay = med.dosageDisplay,
            instructions = med.instructions,
            photoStorageKey = med.photoStorageKey,
            photoUpdatedAtUtc = med.photoUpdatedAtUtcMs?.let(::formatIsoMs),
            scheduleType = med.scheduleType.name,
            times = med.times,
            weekdaysMask = med.weekdaysMask,
            intervalHours = med.intervalHours,
            intervalStartTime = med.intervalStartTime,
            startDate = med.startDate.toString(),
            endDate = med.endDate?.toString(),
            delayToleranceMinutes = med.delayToleranceMinutes,
            isActive = med.isActive,
            archivedAt = med.archivedAtUtcMs?.let(::formatIsoMs),
            updatedAt = formatIsoMs(med.updatedAtUtcMs)
        )
    }
}

@Serializable
data class DoseLogDto(
    val id: String,
    @SerialName("family_id") val familyId: String,
    @SerialName("medication_id") val medicationId: String,
    @SerialName("medication_name_snapshot") val medicationNameSnapshot: String = "",
    @SerialName("dosage_snapshot") val dosageSnapshot: String = "",
    @SerialName("scheduled_local_date") val scheduledLocalDate: String,
    @SerialName("scheduled_local_time") val scheduledLocalTime: String,
    @SerialName("scheduled_at_utc") val scheduledAtUtc: String,
    val status: String,
    @SerialName("taken_at_utc") val takenAtUtc: String? = null,
    @SerialName("snooze_count") val snoozeCount: Int = 0,
    @SerialName("snoozed_until_utc") val snoozedUntilUtc: String? = null,
    @SerialName("skip_reason") val skipReason: String? = null,
    @SerialName("actor_role") val actorRole: String = "SYSTEM",
    @SerialName("actor_user_id") val actorUserId: String? = null,
    @SerialName("delay_alert_sent_at") val delayAlertSentAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null
) {
    fun toDomain(): DoseLog = DoseLog(
        id = id,
        familyId = familyId,
        medicationId = medicationId,
        medicationNameSnapshot = medicationNameSnapshot,
        dosageSnapshot = dosageSnapshot,
        scheduledLocalDate = LocalDate.parse(scheduledLocalDate),
        scheduledLocalTime = ScheduleCalculator.parseLocalTime(scheduledLocalTime) ?: LocalTime.MIDNIGHT,
        scheduledAtUtcMs = parseIsoMs(scheduledAtUtc) ?: 0L,
        status = runCatching { DoseStatus.valueOf(status.uppercase()) }.getOrDefault(DoseStatus.PENDING),
        takenAtUtcMs = parseIsoMs(takenAtUtc),
        snoozeCount = snoozeCount,
        snoozedUntilUtcMs = parseIsoMs(snoozedUntilUtc),
        skipReason = skipReason,
        actorRole = runCatching { ActorRole.valueOf(actorRole.uppercase()) }.getOrDefault(ActorRole.SYSTEM),
        actorUserId = actorUserId,
        delayAlertSentAtUtcMs = parseIsoMs(delayAlertSentAt),
        updatedAtUtcMs = parseIsoMs(updatedAt) ?: System.currentTimeMillis()
    )

    companion object {
        fun fromDomain(log: DoseLog): DoseLogDto = DoseLogDto(
            id = log.id,
            familyId = log.familyId,
            medicationId = log.medicationId,
            medicationNameSnapshot = log.medicationNameSnapshot,
            dosageSnapshot = log.dosageSnapshot,
            scheduledLocalDate = log.scheduledLocalDate.toString(),
            scheduledLocalTime = ScheduleCalculator.formatLocalTime(log.scheduledLocalTime) + ":00",
            scheduledAtUtc = formatIsoMs(log.scheduledAtUtcMs),
            status = log.status.name,
            takenAtUtc = log.takenAtUtcMs?.let(::formatIsoMs),
            snoozeCount = log.snoozeCount,
            snoozedUntilUtc = log.snoozedUntilUtcMs?.let(::formatIsoMs),
            skipReason = log.skipReason,
            actorRole = log.actorRole.name,
            actorUserId = log.actorUserId,
            delayAlertSentAt = log.delayAlertSentAtUtcMs?.let(::formatIsoMs),
            updatedAt = formatIsoMs(log.updatedAtUtcMs)
        )
    }
}

@Serializable
data class PrnLogDto(
    val id: String,
    @SerialName("family_id") val familyId: String,
    @SerialName("medication_id") val medicationId: String,
    @SerialName("medication_name_snapshot") val medicationNameSnapshot: String = "",
    @SerialName("dosage_snapshot") val dosageSnapshot: String = "",
    @SerialName("taken_at_utc") val takenAtUtc: String,
    val note: String? = null,
    @SerialName("actor_role") val actorRole: String = "PATIENT",
    @SerialName("actor_user_id") val actorUserId: String? = null
) {
    fun toDomain(): PrnLog = PrnLog(
        id = id,
        familyId = familyId,
        medicationId = medicationId,
        medicationNameSnapshot = medicationNameSnapshot,
        dosageSnapshot = dosageSnapshot,
        takenAtUtcMs = parseIsoMs(takenAtUtc) ?: System.currentTimeMillis(),
        note = note,
        actorRole = runCatching { ActorRole.valueOf(actorRole.uppercase()) }.getOrDefault(ActorRole.PATIENT),
        actorUserId = actorUserId
    )

    companion object {
        fun fromDomain(log: PrnLog): PrnLogDto = PrnLogDto(
            id = log.id,
            familyId = log.familyId,
            medicationId = log.medicationId,
            medicationNameSnapshot = log.medicationNameSnapshot,
            dosageSnapshot = log.dosageSnapshot,
            takenAtUtc = formatIsoMs(log.takenAtUtcMs),
            note = log.note,
            actorRole = log.actorRole.name,
            actorUserId = log.actorUserId
        )
    }
}

@Serializable
data class PausePeriodDto(
    val id: String,
    @SerialName("family_id") val familyId: String,
    val reason: String? = null,
    @SerialName("started_at_utc") val startedAtUtc: String,
    @SerialName("ended_at_utc") val endedAtUtc: String? = null,
    @SerialName("created_by_user_id") val createdByUserId: String? = null
) {
    fun toDomain(): PausePeriod = PausePeriod(
        id = id,
        familyId = familyId,
        reason = reason,
        startedAtUtcMs = parseIsoMs(startedAtUtc) ?: System.currentTimeMillis(),
        endedAtUtcMs = parseIsoMs(endedAtUtc),
        createdByUserId = createdByUserId
    )

    companion object {
        fun fromDomain(p: PausePeriod): PausePeriodDto = PausePeriodDto(
            id = p.id,
            familyId = p.familyId,
            reason = p.reason,
            startedAtUtc = formatIsoMs(p.startedAtUtcMs),
            endedAtUtc = p.endedAtUtcMs?.let(::formatIsoMs),
            createdByUserId = p.createdByUserId
        )
    }
}

@Serializable
data class PairingCodeResponse(
    val code: String,
    @SerialName("qr_token") val qrToken: String = "",
    @SerialName("expires_at") val expiresAt: String = ""
)

@Serializable
data class CreateFamilyResponse(
    @SerialName("family_id") val familyId: String
)

@Serializable
data class JoinFamilyResponse(
    @SerialName("family_id") val familyId: String,
    @SerialName("family_name") val familyName: String = "",
    @SerialName("patient_name") val patientName: String = "Mamãe"
)

fun parseIsoMs(iso: String?): Long? {
    if (iso.isNullOrBlank()) return null
    return runCatching { Instant.parse(iso).toEpochMilli() }.getOrElse {
        runCatching { java.time.OffsetDateTime.parse(iso).toInstant().toEpochMilli() }.getOrNull()
    }
}

fun formatIsoMs(epochMs: Long): String = Instant.ofEpochMilli(epochMs).toString()
