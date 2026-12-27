package com.horadoremedio.app.domain

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

object ScheduleCalculator {

    const val DEFAULT_DAY_START_HOUR = 5
    private val TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

    fun parseLocalTime(raw: String): LocalTime? = runCatching {
        val trimmed = raw.trim()
        val normalized = if (trimmed.length >= 5) trimmed.substring(0, 5) else trimmed
        LocalTime.parse(normalized, TIME_FMT)
    }.getOrNull()

    fun formatLocalTime(time: LocalTime): String = time.format(TIME_FMT)

    /**
     * Clinical day window runs 05:00 → 04:59 next civil morning so 00:00 and 00:05
     * stay at the bottom of the same day's routine.
     */
    fun clinicalDayFor(dateTime: ZonedDateTime, dayStartHour: Int = DEFAULT_DAY_START_HOUR): LocalDate {
        return if (dateTime.hour < dayStartHour) {
            dateTime.toLocalDate().minusDays(1)
        } else {
            dateTime.toLocalDate()
        }
    }

    fun expandSlotsForCivilDate(
        medications: List<Medication>,
        civilDate: LocalDate,
        zoneId: ZoneId
    ): List<ScheduledDoseSlot> {
        val result = mutableListOf<ScheduledDoseSlot>()
        for (med in medications) {
            if (!med.isActive || med.archivedAtUtcMs != null) continue
            if (med.scheduleType == ScheduleType.PRN) continue
            if (civilDate.isBefore(med.startDate)) continue
            if (med.endDate != null && civilDate.isAfter(med.endDate)) continue

            val times = when (med.scheduleType) {
                ScheduleType.DAILY_FIXED -> med.times.mapNotNull(::parseLocalTime).distinct()
                ScheduleType.WEEKLY_DAYS -> {
                    val bit = 1 shl (civilDate.dayOfWeek.value - 1) // Mon=1 -> bit 0 .. Sun=7 -> bit 6
                    if ((med.weekdaysMask and bit) == 0) emptyList()
                    else med.times.mapNotNull(::parseLocalTime).distinct()
                }
                ScheduleType.INTERVAL_HOURS -> expandIntervalHoursForDate(med, civilDate)
                ScheduleType.PRN -> emptyList()
            }

            for (time in times) {
                val epochMs = ZonedDateTime.of(civilDate, time, zoneId).toInstant().toEpochMilli()
                result.add(
                    ScheduledDoseSlot(
                        medication = med,
                        scheduledLocalDate = civilDate,
                        scheduledLocalTime = time,
                        scheduledAtUtcMs = epochMs,
                        isEarlyMorningNextDay = false
                    )
                )
            }
        }
        return result.sortedWith(compareBy<ScheduledDoseSlot> { it.scheduledAtUtcMs }.thenBy { it.medication.name })
    }

    private fun expandIntervalHoursForDate(med: Medication, civilDate: LocalDate): List<LocalTime> {
        val interval = med.intervalHours ?: return emptyList()
        if (interval <= 0 || interval > 720) return emptyList()
        val startTime = med.intervalStartTime?.let(::parseLocalTime)
            ?: med.times.firstOrNull()?.let(::parseLocalTime)
            ?: return emptyList()

        val anchor = LocalDateTime.of(med.startDate, startTime)
        val dayStart = LocalDateTime.of(civilDate, LocalTime.MIN)
        val dayEnd = dayStart.plusDays(1)
        if (anchor.isAfter(dayEnd)) return emptyList()

        val hoursSinceAnchor = Duration.between(anchor, dayStart).toHours()
        var k = if (hoursSinceAnchor <= 0) 0L else (hoursSinceAnchor + interval - 1) / interval
        // Backstep once in case minute precision puts k-1 inside civilDate
        while (k > 0 && !anchor.plusHours((k - 1) * interval).isBefore(dayStart)) {
            k--
        }

        val out = mutableListOf<LocalTime>()
        while (true) {
            val candidate = anchor.plusHours(k * interval)
            if (!candidate.isBefore(dayEnd)) break
            if (!candidate.isBefore(dayStart)) {
                out.add(candidate.toLocalTime())
            }
            k++
        }
        return out.distinct()
    }

    fun slotsForClinicalDay(
        medications: List<Medication>,
        clinicalDate: LocalDate,
        zoneId: ZoneId,
        dayStartHour: Int = DEFAULT_DAY_START_HOUR
    ): List<ScheduledDoseSlot> {
        val cutoff = LocalTime.of(dayStartHour, 0)
        val sameDay = expandSlotsForCivilDate(medications, clinicalDate, zoneId)
            .filter { !it.scheduledLocalTime.isBefore(cutoff) }
            .map { it.copy(isEarlyMorningNextDay = false) }
        val nextMorning = expandSlotsForCivilDate(medications, clinicalDate.plusDays(1), zoneId)
            .filter { it.scheduledLocalTime.isBefore(cutoff) }
            .map { it.copy(isEarlyMorningNextDay = true) }
        return (sameDay + nextMorning).sortedWith(
            compareBy<ScheduledDoseSlot> { it.scheduledAtUtcMs }.thenBy { it.medication.name }
        )
    }

    fun isInPausePeriod(instantMs: Long, pausePeriods: List<PausePeriod>): Boolean {
        return pausePeriods.any { period ->
            instantMs >= period.startedAtUtcMs && (period.endedAtUtcMs == null || instantMs <= period.endedAtUtcMs)
        }
    }

    private fun logKey(medId: String, date: LocalDate, time: LocalTime): String =
        "$medId|$date|${formatLocalTime(time)}"

    fun findNextAlarmEpochMs(
        medications: List<Medication>,
        logs: List<DoseLog>,
        pausePeriods: List<PausePeriod>,
        isPaused: Boolean,
        pausedUntilUtcMs: Long?,
        nowEpochMs: Long,
        zoneId: ZoneId,
        lookaheadDays: Int = 7
    ): Long? {
        if (isPaused && pausedUntilUtcMs == null) return null
        val effectiveStartMs = if (isPaused && pausedUntilUtcMs != null) {
            maxOf(nowEpochMs, pausedUntilUtcMs)
        } else {
            nowEpochMs
        }

        val logsByKey = logs.associateBy { logKey(it.medicationId, it.scheduledLocalDate, it.scheduledLocalTime) }
        val today = Instant.ofEpochMilli(nowEpochMs).atZone(zoneId).toLocalDate()
        var best: Long? = null

        for (offset in -1..lookaheadDays) {
            val civilDate = today.plusDays(offset.toLong())
            val slots = expandSlotsForCivilDate(medications, civilDate, zoneId)
            for (slot in slots) {
                if (isPaused && pausedUntilUtcMs != null && slot.scheduledAtUtcMs < pausedUntilUtcMs) continue
                if (isInPausePeriod(slot.scheduledAtUtcMs, pausePeriods)) continue

                val existing = logsByKey[slot.naturalKey]
                if (existing?.status == DoseStatus.TAKEN || existing?.status == DoseStatus.SKIPPED) continue

                val candidateMs = if (existing?.status == DoseStatus.SNOOZED && existing.snoozedUntilUtcMs != null) {
                    existing.snoozedUntilUtcMs
                } else {
                    slot.scheduledAtUtcMs
                }

                if (candidateMs >= effectiveStartMs) {
                    if (best == null || candidateMs < best) {
                        best = candidateMs
                    }
                }
            }
        }
        return best
    }

    fun buildActiveAlarmGroups(
        slots: List<ScheduledDoseSlot>,
        logs: List<DoseLog>,
        nowEpochMs: Long,
        pausePeriods: List<PausePeriod>,
        overdueThresholdMs: Long = 60_000L
    ): List<ActiveAlarmGroup> {
        val logsByKey = logs.associateBy { logKey(it.medicationId, it.scheduledLocalDate, it.scheduledLocalTime) }
        val dueItems = mutableListOf<ActiveAlarmItem>()

        for (slot in slots) {
            if (slot.scheduledAtUtcMs > nowEpochMs) continue
            if (isInPausePeriod(slot.scheduledAtUtcMs, pausePeriods)) continue

            val existing = logsByKey[slot.naturalKey]
            when (existing?.status) {
                DoseStatus.TAKEN, DoseStatus.SKIPPED -> continue
                DoseStatus.SNOOZED -> {
                    val snoozeUntil = existing.snoozedUntilUtcMs ?: continue
                    if (snoozeUntil > nowEpochMs) continue
                    dueItems.add(ActiveAlarmItem(slot, existing, existing.snoozeCount))
                }
                DoseStatus.PENDING, null -> {
                    dueItems.add(ActiveAlarmItem(slot, existing, existing?.snoozeCount ?: 0))
                }
            }
        }

        return dueItems
            .groupBy { Triple(it.slot.scheduledLocalDate, it.slot.scheduledLocalTime, it.slot.scheduledAtUtcMs) }
            .entries
            .sortedBy { it.key.third }
            .map { (key, items) ->
                val isOverdue = (nowEpochMs - key.third) >= overdueThresholdMs
                ActiveAlarmGroup(
                    scheduledLocalDate = key.first,
                    scheduledLocalTime = key.second,
                    scheduledAtUtcMs = key.third,
                    isOverdue = isOverdue,
                    items = items.sortedBy { it.slot.medication.name }
                )
            }
    }

    fun buildTimelineItems(
        slots: List<ScheduledDoseSlot>,
        logs: List<DoseLog>,
        pausePeriods: List<PausePeriod>,
        defaultDelayMinutes: Int,
        nowEpochMs: Long,
        isCurrentlyPaused: Boolean = false
    ): List<TimelineSlotItem> {
        val logsByKey = logs.associateBy { logKey(it.medicationId, it.scheduledLocalDate, it.scheduledLocalTime) }
        return slots.map { slot ->
            val log = logsByKey[slot.naturalKey]
            val tolerance = slot.medication.delayToleranceMinutes ?: defaultDelayMinutes
            val toleranceMs = tolerance * 60_000L
            val inPause = isInPausePeriod(slot.scheduledAtUtcMs, pausePeriods) ||
                (isCurrentlyPaused && slot.scheduledAtUtcMs >= nowEpochMs)

            val displayStatus = when {
                log?.status == DoseStatus.TAKEN -> {
                    val takenAt = log.takenAtUtcMs ?: slot.scheduledAtUtcMs
                    if (takenAt - slot.scheduledAtUtcMs > toleranceMs) TimelineSlotDisplayStatus.TAKEN_LATE
                    else TimelineSlotDisplayStatus.TAKEN
                }
                log?.status == DoseStatus.SKIPPED -> TimelineSlotDisplayStatus.SKIPPED
                inPause -> TimelineSlotDisplayStatus.PAUSED_HOSPITAL
                log?.status == DoseStatus.SNOOZED -> {
                    if (nowEpochMs - slot.scheduledAtUtcMs >= toleranceMs) TimelineSlotDisplayStatus.DELAYED
                    else TimelineSlotDisplayStatus.SNOOZED
                }
                nowEpochMs - slot.scheduledAtUtcMs >= toleranceMs -> TimelineSlotDisplayStatus.DELAYED
                else -> TimelineSlotDisplayStatus.PENDING
            }
            TimelineSlotItem(
                slot = slot,
                log = log,
                displayStatus = displayStatus,
                delayToleranceMinutes = tolerance
            )
        }
    }

    /**
     * Builds a historical clinical-day timeline preserving medications that were archived AFTER
     * clinicalDate as well as any recorded doseLogs using their immutable snapshots.
     */
    fun buildHistoricalTimelineItems(
        allMedications: List<Medication>,
        logs: List<DoseLog>,
        clinicalDate: LocalDate,
        zoneId: ZoneId,
        pausePeriods: List<PausePeriod>,
        defaultDelayMinutes: Int,
        nowEpochMs: Long,
        dayStartHour: Int = DEFAULT_DAY_START_HOUR
    ): List<TimelineSlotItem> {
        val cutoff = LocalTime.of(dayStartHour, 0)
        val dayEndMs = ZonedDateTime.of(clinicalDate.plusDays(1), cutoff, zoneId).toInstant().toEpochMilli()
        val dayStartMs = ZonedDateTime.of(clinicalDate, cutoff, zoneId).toInstant().toEpochMilli()

        // Include meds not yet archived during this clinical day
        val eligibleMeds = allMedications.filter { med ->
            med.archivedAtUtcMs == null || med.archivedAtUtcMs >= dayStartMs
        }.map { med ->
            // Temporarily clear archivedAtUtcMs/isActive if it was active on this historical day
            if (med.archivedAtUtcMs != null && med.archivedAtUtcMs >= dayStartMs) med.copy(archivedAtUtcMs = null, isActive = true)
            else med
        }
        val activeSlots = slotsForClinicalDay(eligibleMeds, clinicalDate, zoneId, dayStartHour)
        val slotKeys = activeSlots.map { it.naturalKey }.toMutableSet()

        val logsInDay = logs.filter { log ->
            val zdt = Instant.ofEpochMilli(log.scheduledAtUtcMs).atZone(zoneId)
            clinicalDayFor(zdt, dayStartHour) == clinicalDate
        }
        val medsById = allMedications.associateBy { it.id }
        val extraSlots = logsInDay.mapNotNull { log ->
            val key = "${log.medicationId}|${log.scheduledLocalDate}|${formatLocalTime(log.scheduledLocalTime)}"
            if (!slotKeys.add(key)) return@mapNotNull null
            val fallbackMed = medsById[log.medicationId] ?: Medication(
                id = log.medicationId,
                familyId = log.familyId,
                name = log.medicationNameSnapshot.ifBlank { "Medicamento" },
                dosageDisplay = log.dosageSnapshot,
                startDate = log.scheduledLocalDate
            )
            ScheduledDoseSlot(
                medication = fallbackMed.copy(
                    name = log.medicationNameSnapshot.ifBlank { fallbackMed.name },
                    dosageDisplay = log.dosageSnapshot.ifBlank { fallbackMed.dosageDisplay }
                ),
                scheduledLocalDate = log.scheduledLocalDate,
                scheduledLocalTime = log.scheduledLocalTime,
                scheduledAtUtcMs = log.scheduledAtUtcMs,
                isEarlyMorningNextDay = log.scheduledLocalTime.isBefore(cutoff)
            )
        }

        val combined = (activeSlots + extraSlots).sortedWith(
            compareBy<ScheduledDoseSlot> { it.scheduledAtUtcMs }.thenBy { it.medication.name }
        )
        return buildTimelineItems(
            slots = combined,
            logs = logs,
            pausePeriods = pausePeriods,
            defaultDelayMinutes = defaultDelayMinutes,
            nowEpochMs = minOf(nowEpochMs, dayEndMs).takeIf { clinicalDate.isBefore(clinicalDayFor(Instant.ofEpochMilli(nowEpochMs).atZone(zoneId), dayStartHour)) } ?: nowEpochMs
        )
    }

    fun summarizeDay(items: List<TimelineSlotItem>): DaySummaryStatus {
        if (items.isEmpty()) return DaySummaryStatus.NONE
        val onlyPaused = items.all { it.displayStatus == TimelineSlotDisplayStatus.PAUSED_HOSPITAL }
        if (onlyPaused) return DaySummaryStatus.PAUSED_HOSPITAL
        val nonPaused = items.filter { it.displayStatus != TimelineSlotDisplayStatus.PAUSED_HOSPITAL }
        if (nonPaused.any { it.displayStatus == TimelineSlotDisplayStatus.DELAYED || it.displayStatus == TimelineSlotDisplayStatus.SKIPPED }) {
            return DaySummaryStatus.MISSED_OR_SKIPPED
        }
        val allTaken = nonPaused.all {
            it.displayStatus == TimelineSlotDisplayStatus.TAKEN || it.displayStatus == TimelineSlotDisplayStatus.TAKEN_LATE
        }
        if (allTaken) return DaySummaryStatus.ALL_TAKEN
        if (nonPaused.any { it.displayStatus == TimelineSlotDisplayStatus.TAKEN || it.displayStatus == TimelineSlotDisplayStatus.TAKEN_LATE }) {
            return DaySummaryStatus.PARTIAL
        }
        return DaySummaryStatus.NONE
    }
}
