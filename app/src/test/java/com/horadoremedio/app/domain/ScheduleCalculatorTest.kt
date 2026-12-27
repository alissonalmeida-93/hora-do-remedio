package com.horadoremedio.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class ScheduleCalculatorTest {

    private val spZone: ZoneId = ZoneId.of("America/Sao_Paulo")

    private fun med(
        id: String,
        name: String,
        dosage: String = "1 comprimido",
        scheduleType: ScheduleType = ScheduleType.DAILY_FIXED,
        times: List<String> = listOf("08:00"),
        weekdaysMask: Int = 0b1111111,
        intervalHours: Int? = null,
        intervalStartTime: String? = null,
        startDate: LocalDate = LocalDate.of(2026, 12, 1),
        endDate: LocalDate? = null,
        isActive: Boolean = true,
        archivedAtUtcMs: Long? = null,
        delayToleranceMinutes: Int? = null
    ) = Medication(
        id = id,
        familyId = "fam-1",
        name = name,
        dosageDisplay = dosage,
        instructions = "",
        scheduleType = scheduleType,
        times = times,
        weekdaysMask = weekdaysMask,
        intervalHours = intervalHours,
        intervalStartTime = intervalStartTime,
        startDate = startDate,
        endDate = endDate,
        delayToleranceMinutes = delayToleranceMinutes,
        isActive = isActive,
        archivedAtUtcMs = archivedAtUtcMs
    )

    @Test
    fun clinicalDay_putsMidnightAnd0005AtEndOfPreviousClinicalDay() {
        val t0459 = ZonedDateTime.of(2026, 12, 27, 4, 59, 0, 0, spZone)
        val t0500 = ZonedDateTime.of(2026, 12, 27, 5, 0, 0, 0, spZone)
        val t0005 = ZonedDateTime.of(2026, 12, 27, 0, 5, 0, 0, spZone)

        assertEquals(LocalDate.of(2026, 12, 26), ScheduleCalculator.clinicalDayFor(t0459))
        assertEquals(LocalDate.of(2026, 12, 26), ScheduleCalculator.clinicalDayFor(t0005))
        assertEquals(LocalDate.of(2026, 12, 27), ScheduleCalculator.clinicalDayFor(t0500))

        val dipirona = med("m1", "Dipirona", times = listOf("06:00", "12:00", "18:00", "00:00"))
        val simeticona = med("m2", "Simeticona", "40 gotas ou 1 comprimido", times = listOf("06:05", "00:05"))

        val slots = ScheduleCalculator.slotsForClinicalDay(
            medications = listOf(dipirona, simeticona),
            clinicalDate = LocalDate.of(2026, 12, 26),
            zoneId = spZone
        )

        val orderedKeys = slots.map { "${it.scheduledLocalDate} ${it.scheduledLocalTime}" }
        assertEquals(
            listOf(
                "2026-12-26 06:00",
                "2026-12-26 06:05",
                "2026-12-26 12:00",
                "2026-12-26 18:00",
                "2026-12-27 00:00",
                "2026-12-27 00:05"
            ),
            orderedKeys
        )
        assertTrue(slots.last().isEarlyMorningNextDay)
        assertFalse(slots.first().isEarlyMorningNextDay)
    }

    @Test
    fun activeAlarmGroups_preserves0600OverdueWhen0605Fires() {
        val dipirona = med("m1", "Dipirona", times = listOf("06:00"))
        val tramadol = med("m2", "Tramadol", times = listOf("06:00"))
        val simeticona = med("m3", "Simeticona", "40 gotas ou 1 comprimido", times = listOf("06:05"))

        val day = LocalDate.of(2026, 12, 26)
        val slots = ScheduleCalculator.slotsForClinicalDay(listOf(dipirona, tramadol, simeticona), day, spZone)
        val at0605 = ZonedDateTime.of(day, LocalTime.of(6, 5), spZone).toInstant().toEpochMilli()

        // Dipirona at 06:00 was snoozed to 06:05; Tramadol at 06:00 is still unconfirmed (overdue).
        val dipironaSnoozed = DoseLog(
            id = "l1",
            familyId = "fam-1",
            medicationId = "m1",
            medicationNameSnapshot = "Dipirona",
            dosageSnapshot = "1 comprimido",
            scheduledLocalDate = day,
            scheduledLocalTime = LocalTime.of(6, 0),
            scheduledAtUtcMs = ZonedDateTime.of(day, LocalTime.of(6, 0), spZone).toInstant().toEpochMilli(),
            status = DoseStatus.SNOOZED,
            snoozeCount = 1,
            snoozedUntilUtcMs = at0605,
            updatedAtUtcMs = at0605 - 60_000
        )

        val groups = ScheduleCalculator.buildActiveAlarmGroups(
            slots = slots,
            logs = listOf(dipironaSnoozed),
            nowEpochMs = at0605,
            pausePeriods = emptyList()
        )

        assertEquals(2, groups.size)
        assertEquals(LocalTime.of(6, 0), groups[0].scheduledLocalTime)
        assertTrue(groups[0].isOverdue)
        assertEquals(listOf("Dipirona", "Tramadol"), groups[0].items.map { it.slot.medication.name })

        assertEquals(LocalTime.of(6, 5), groups[1].scheduledLocalTime)
        assertFalse(groups[1].isOverdue)
        assertEquals(listOf("Simeticona"), groups[1].items.map { it.slot.medication.name })
    }

    @Test
    fun intervalHours_keepsFixedTimesAndSupports48hAcrossMidnight() {
        val q8h = med(
            id = "m-8h",
            name = "Antibiótico",
            scheduleType = ScheduleType.INTERVAL_HOURS,
            times = emptyList(),
            intervalHours = 8,
            intervalStartTime = "07:00",
            startDate = LocalDate.of(2026, 12, 26)
        )
        val q48h = med(
            id = "m-48h",
            name = "Vitamina D",
            scheduleType = ScheduleType.INTERVAL_HOURS,
            times = emptyList(),
            intervalHours = 48,
            intervalStartTime = "10:00",
            startDate = LocalDate.of(2026, 12, 26)
        )

        val day1Slots = ScheduleCalculator.expandSlotsForCivilDate(listOf(q8h, q48h), LocalDate.of(2026, 12, 26), spZone)
        assertEquals(listOf("07:00", "10:00", "15:00", "23:00"), day1Slots.map { it.scheduledLocalTime.toString() })

        val day2Slots = ScheduleCalculator.expandSlotsForCivilDate(listOf(q8h, q48h), LocalDate.of(2026, 12, 27), spZone)
        assertEquals(listOf("07:00", "15:00", "23:00"), day2Slots.map { it.scheduledLocalTime.toString() })

        val day3Slots = ScheduleCalculator.expandSlotsForCivilDate(listOf(q8h, q48h), LocalDate.of(2026, 12, 28), spZone)
        assertEquals(listOf("07:00", "10:00", "15:00", "23:00"), day3Slots.map { it.scheduledLocalTime.toString() })
    }

    @Test
    fun weeklyDays_endDate_archived_and_prn_areFilteredProperly() {
        // 2026-12-26 is Saturday (DayOfWeek = 6 -> bit 1 shl 5 = 32)
        val satOnly = med(
            id = "m-sat",
            name = "Sábado",
            scheduleType = ScheduleType.WEEKLY_DAYS,
            times = listOf("09:00"),
            weekdaysMask = 1 shl 5
        )
        val ended = med(
            id = "m-ended",
            name = "Encerrado",
            times = listOf("10:00"),
            endDate = LocalDate.of(2026, 12, 25)
        )
        val archived = med(
            id = "m-arch",
            name = "Arquivado",
            times = listOf("11:00"),
            archivedAtUtcMs = 1000L
        )
        val prn = med(
            id = "m-prn",
            name = "Dor",
            scheduleType = ScheduleType.PRN,
            times = listOf("12:00")
        )

        val satSlots = ScheduleCalculator.expandSlotsForCivilDate(
            listOf(satOnly, ended, archived, prn),
            LocalDate.of(2026, 12, 26),
            spZone
        )
        assertEquals(listOf("Sábado"), satSlots.map { it.medication.name })

        val sunSlots = ScheduleCalculator.expandSlotsForCivilDate(
            listOf(satOnly),
            LocalDate.of(2026, 12, 27),
            spZone
        )
        assertTrue(sunSlots.isEmpty())
    }

    @Test
    fun hospitalPause_returnsNullWhenIndefinite_andOnlyFutureAfterResume() {
        val m = med("m1", "Dipirona", times = listOf("06:00", "12:00", "18:00"))
        val day = LocalDate.of(2026, 12, 26)
        val at1000 = ZonedDateTime.of(day, LocalTime.of(10, 0), spZone).toInstant().toEpochMilli()
        val at1400 = ZonedDateTime.of(day, LocalTime.of(14, 0), spZone).toInstant().toEpochMilli()
        val at1800 = ZonedDateTime.of(day, LocalTime.of(18, 0), spZone).toInstant().toEpochMilli()

        // Indefinite pause -> no alarm scheduled
        val indefinite = ScheduleCalculator.findNextAlarmEpochMs(
            medications = listOf(m),
            logs = emptyList(),
            pausePeriods = emptyList(),
            isPaused = true,
            pausedUntilUtcMs = null,
            nowEpochMs = at1000,
            zoneId = spZone
        )
        assertNull(indefinite)

        // Timed pause until 14:00 -> next alarm is 18:00 (12:00 inside hospital pause skipped!)
        val timed = ScheduleCalculator.findNextAlarmEpochMs(
            medications = listOf(m),
            logs = emptyList(),
            pausePeriods = emptyList(),
            isPaused = true,
            pausedUntilUtcMs = at1400,
            nowEpochMs = at1000,
            zoneId = spZone
        )
        assertNotNull(timed)
        assertEquals(at1800, timed)

        // After resuming at 14:00 (with 06:00 already taken), 12:00 must NOT ring; active queue is empty, next alarm is 18:00
        val at0600 = ZonedDateTime.of(day, LocalTime.of(6, 0), spZone).toInstant().toEpochMilli()
        val taken0600 = DoseLog(
            id = "l-0600",
            familyId = "fam-1",
            medicationId = "m1",
            medicationNameSnapshot = "Dipirona",
            dosageSnapshot = "1 comprimido",
            scheduledLocalDate = day,
            scheduledLocalTime = LocalTime.of(6, 0),
            scheduledAtUtcMs = at0600,
            status = DoseStatus.TAKEN,
            takenAtUtcMs = at0600,
            actorRole = ActorRole.PATIENT,
            updatedAtUtcMs = at0600
        )
        val hospitalPeriod = PausePeriod(
            id = "p1",
            familyId = "fam-1",
            reason = "No hospital",
            startedAtUtcMs = at1000 - 3_600_000L,
            endedAtUtcMs = at1400
        )
        val slots = ScheduleCalculator.slotsForClinicalDay(listOf(m), day, spZone)
        val activeAfterResume = ScheduleCalculator.buildActiveAlarmGroups(
            slots = slots,
            logs = listOf(taken0600),
            nowEpochMs = at1400,
            pausePeriods = listOf(hospitalPeriod)
        )
        assertTrue(activeAfterResume.isEmpty())

        val timeline = ScheduleCalculator.buildTimelineItems(
            slots = slots,
            logs = listOf(taken0600),
            pausePeriods = listOf(hospitalPeriod),
            defaultDelayMinutes = 15,
            nowEpochMs = at1400
        )
        assertEquals(TimelineSlotDisplayStatus.PAUSED_HOSPITAL, timeline[1].displayStatus)
    }

    @Test
    fun findNextAlarm_returnsEarlierSnoozeTimeWhenActive() {
        val m = med("m1", "Dipirona", times = listOf("06:00", "12:00"))
        val day = LocalDate.of(2026, 12, 26)
        val at0600 = ZonedDateTime.of(day, LocalTime.of(6, 0), spZone).toInstant().toEpochMilli()
        val at0605 = ZonedDateTime.of(day, LocalTime.of(6, 5), spZone).toInstant().toEpochMilli()
        val snoozedLog = DoseLog(
            id = "l1",
            familyId = "fam-1",
            medicationId = "m1",
            medicationNameSnapshot = "Dipirona",
            dosageSnapshot = "1 comprimido",
            scheduledLocalDate = day,
            scheduledLocalTime = LocalTime.of(6, 0),
            scheduledAtUtcMs = at0600,
            status = DoseStatus.SNOOZED,
            snoozeCount = 1,
            snoozedUntilUtcMs = at0605,
            updatedAtUtcMs = at0600
        )

        val next = ScheduleCalculator.findNextAlarmEpochMs(
            medications = listOf(m),
            logs = listOf(snoozedLog),
            pausePeriods = emptyList(),
            isPaused = false,
            pausedUntilUtcMs = null,
            nowEpochMs = at0600 + 30_000L,
            zoneId = spZone
        )
        assertEquals(at0605, next)
    }
}
