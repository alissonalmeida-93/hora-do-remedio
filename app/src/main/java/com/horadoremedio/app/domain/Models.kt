package com.horadoremedio.app.domain

import java.time.LocalDate
import java.time.LocalTime

enum class AppMode {
    UNSET,
    PATIENT,
    CAREGIVER,
    LOCAL_DEMO
}

enum class ScheduleType {
    DAILY_FIXED,
    WEEKLY_DAYS,
    INTERVAL_HOURS,
    PRN
}

enum class DoseStatus {
    PENDING,
    TAKEN,
    SNOOZED,
    SKIPPED
}

enum class SkipReason(val labelPt: String) {
    OUT_OF_STOCK("Acabou"),
    FEELING_UNWELL("Passando mal"),
    DOCTOR_ADVICE("Orientação médica"),
    OTHER("Outro")
}

enum class ActorRole(val labelPt: String) {
    PATIENT("Paciente"),
    CAREGIVER("Cuidador"),
    SYSTEM("Sistema")
}

data class Medication(
    val id: String,
    val familyId: String,
    val name: String,
    val dosageDisplay: String,
    val instructions: String = "",
    val photoLocalPath: String? = null,
    val photoStorageKey: String? = null,
    val photoUpdatedAtUtcMs: Long? = null,
    val scheduleType: ScheduleType = ScheduleType.DAILY_FIXED,
    val times: List<String> = emptyList(), // HH:mm
    val weekdaysMask: Int = 0b1111111,     // bit 0 = Mon .. bit 6 = Sun
    val intervalHours: Int? = null,
    val intervalStartTime: String? = null, // HH:mm
    val startDate: LocalDate,
    val endDate: LocalDate? = null,
    val delayToleranceMinutes: Int? = null,
    val isActive: Boolean = true,
    val archivedAtUtcMs: Long? = null,
    val updatedAtUtcMs: Long = System.currentTimeMillis()
)

data class DoseLog(
    val id: String,
    val familyId: String,
    val medicationId: String,
    val medicationNameSnapshot: String,
    val dosageSnapshot: String,
    val scheduledLocalDate: LocalDate,
    val scheduledLocalTime: LocalTime,
    val scheduledAtUtcMs: Long,
    val status: DoseStatus,
    val takenAtUtcMs: Long? = null,
    val snoozeCount: Int = 0,
    val snoozedUntilUtcMs: Long? = null,
    val skipReason: String? = null,
    val actorRole: ActorRole = ActorRole.SYSTEM,
    val actorUserId: String? = null,
    val delayAlertSentAtUtcMs: Long? = null,
    val updatedAtUtcMs: Long = System.currentTimeMillis()
)

data class PrnLog(
    val id: String,
    val familyId: String,
    val medicationId: String,
    val medicationNameSnapshot: String,
    val dosageSnapshot: String,
    val takenAtUtcMs: Long,
    val note: String? = null,
    val actorRole: ActorRole = ActorRole.PATIENT,
    val actorUserId: String? = null
)

data class PausePeriod(
    val id: String,
    val familyId: String,
    val reason: String? = null,
    val startedAtUtcMs: Long,
    val endedAtUtcMs: Long? = null,
    val createdByUserId: String? = null
)

data class FamilyMember(
    val id: String,
    val familyId: String,
    val userId: String,
    val role: ActorRole,
    val displayName: String,
    val lastSeenAtUtcMs: Long? = null,
    val lastSyncedConfigVersion: Long = 0L,
    val lastSyncedAtUtcMs: Long? = null,
    val fcmTokenPresent: Boolean = false,
    val alertsMuted: Boolean = false
)

data class FamilyConfig(
    val familyId: String = "",
    val familyName: String = "Família",
    val patientName: String = "Mamãe",
    val timezone: String = "America/Sao_Paulo",
    val defaultDelayMinutes: Int = 15,
    val snoozeMinutes: Int = 5,
    val ttsEnabled: Boolean = true,
    val isPaused: Boolean = false,
    val pauseReason: String? = null,
    val pausedAtUtcMs: Long? = null,
    val pausedUntilUtcMs: Long? = null,
    val configVersion: Long = 1L,
    val lastSyncedConfigVersion: Long = 0L
)

data class ScheduledDoseSlot(
    val medication: Medication,
    val scheduledLocalDate: LocalDate,
    val scheduledLocalTime: LocalTime,
    val scheduledAtUtcMs: Long,
    val isEarlyMorningNextDay: Boolean = false
) {
    val naturalKey: String
        get() = "${medication.id}|$scheduledLocalDate|${scheduledLocalTime.toString().take(5)}"
}

data class ActiveAlarmItem(
    val slot: ScheduledDoseSlot,
    val existingLog: DoseLog?,
    val snoozeCount: Int
)

data class ActiveAlarmGroup(
    val scheduledLocalDate: LocalDate,
    val scheduledLocalTime: LocalTime,
    val scheduledAtUtcMs: Long,
    val isOverdue: Boolean,
    val items: List<ActiveAlarmItem>
)

enum class TimelineSlotDisplayStatus {
    TAKEN,
    TAKEN_LATE,
    PENDING,
    SNOOZED,
    DELAYED,
    SKIPPED,
    PAUSED_HOSPITAL
}

data class TimelineSlotItem(
    val slot: ScheduledDoseSlot,
    val log: DoseLog?,
    val displayStatus: TimelineSlotDisplayStatus,
    val delayToleranceMinutes: Int
)

enum class DaySummaryStatus {
    NONE,
    ALL_TAKEN,
    PARTIAL,
    MISSED_OR_SKIPPED,
    PAUSED_HOSPITAL
}
