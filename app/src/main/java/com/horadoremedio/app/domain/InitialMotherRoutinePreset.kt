package com.horadoremedio.app.domain

import java.time.LocalDate
import java.util.UUID

/**
 * Exact 14-medication routine (23 daily time slots, 29 daily doses, 06:00 → 00:05)
 * matching the user's attached schedule ("Remédios da Mãe").
 */
object InitialMotherRoutinePreset {

    fun createMedications(
        familyId: String,
        startDate: LocalDate,
        deterministicIds: Boolean = false
    ): List<Medication> {
        fun idFor(slug: String): String =
            if (deterministicIds) "preset-$slug" else UUID.randomUUID().toString()

        val now = System.currentTimeMillis()
        return listOf(
            Medication(
                id = idFor("dipirona"),
                familyId = familyId,
                name = "Dipirona",
                dosageDisplay = "1 comprimido",
                instructions = "Com água",
                scheduleType = ScheduleType.DAILY_FIXED,
                times = listOf("06:00", "12:00", "18:00", "00:00"),
                startDate = startDate,
                updatedAtUtcMs = now
            ),
            Medication(
                id = idFor("tramadol"),
                familyId = familyId,
                name = "Tramadol",
                dosageDisplay = "1 comprimido",
                instructions = "Com água",
                scheduleType = ScheduleType.DAILY_FIXED,
                times = listOf("06:00", "12:00", "18:00", "00:00"),
                startDate = startDate,
                updatedAtUtcMs = now
            ),
            Medication(
                id = idFor("simeticona"),
                familyId = familyId,
                name = "Simeticona",
                dosageDisplay = "40 gotas ou 1 comprimido",
                instructions = "Com água",
                scheduleType = ScheduleType.DAILY_FIXED,
                times = listOf("06:05", "12:05", "18:05", "00:05"),
                startDate = startDate,
                updatedAtUtcMs = now
            ),
            Medication(
                id = idFor("omeprazol"),
                familyId = familyId,
                name = "Omeprazol",
                dosageDisplay = "2 cápsulas",
                instructions = "Em jejum",
                scheduleType = ScheduleType.DAILY_FIXED,
                times = listOf("06:15"),
                startDate = startDate,
                updatedAtUtcMs = now
            ),
            Medication(
                id = idFor("metronidazol"),
                familyId = familyId,
                name = "Metronidazol",
                dosageDisplay = "2 comprimidos",
                instructions = "Com água",
                scheduleType = ScheduleType.DAILY_FIXED,
                times = listOf("07:00", "15:00", "23:00"),
                startDate = startDate,
                updatedAtUtcMs = now
            ),
            Medication(
                id = idFor("cilostazol"),
                familyId = familyId,
                name = "Cilostazol",
                dosageDisplay = "1 comprimido",
                instructions = "Antes da refeição",
                scheduleType = ScheduleType.DAILY_FIXED,
                times = listOf("07:05", "19:00"),
                startDate = startDate,
                updatedAtUtcMs = now
            ),
            Medication(
                id = idFor("lactulose"),
                familyId = familyId,
                name = "Lactulose",
                dosageDisplay = "10 ml",
                instructions = "Medir no copinho",
                scheduleType = ScheduleType.DAILY_FIXED,
                times = listOf("07:15", "15:15", "23:15"),
                startDate = startDate,
                updatedAtUtcMs = now
            ),
            Medication(
                id = idFor("bromoprida"),
                familyId = familyId,
                name = "Bromoprida",
                dosageDisplay = "1 comprimido",
                instructions = "Antes do café",
                scheduleType = ScheduleType.DAILY_FIXED,
                times = listOf("07:30"),
                startDate = startDate,
                updatedAtUtcMs = now
            ),
            Medication(
                id = idFor("ciprofloxacino"),
                familyId = familyId,
                name = "Ciprofloxacino",
                dosageDisplay = "1 comprimido",
                instructions = "Com bastante água",
                scheduleType = ScheduleType.DAILY_FIXED,
                times = listOf("08:00", "20:00"),
                startDate = startDate,
                updatedAtUtcMs = now
            ),
            Medication(
                id = idFor("hidroclorotiazida"),
                familyId = familyId,
                name = "Hidroclorotiazida",
                dosageDisplay = "1 comprimido",
                instructions = "Pela manhã",
                scheduleType = ScheduleType.DAILY_FIXED,
                times = listOf("09:00"),
                startDate = startDate,
                updatedAtUtcMs = now
            ),
            Medication(
                id = idFor("aas"),
                familyId = familyId,
                name = "AAS",
                dosageDisplay = "1 comprimido",
                instructions = "Após o almoço",
                scheduleType = ScheduleType.DAILY_FIXED,
                times = listOf("13:00"),
                startDate = startDate,
                updatedAtUtcMs = now
            ),
            Medication(
                id = idFor("diosmina"),
                familyId = familyId,
                name = "Diosmina",
                dosageDisplay = "1 comprimido",
                instructions = "Após o almoço",
                scheduleType = ScheduleType.DAILY_FIXED,
                times = listOf("13:00"),
                startDate = startDate,
                updatedAtUtcMs = now
            ),
            Medication(
                id = idFor("xafac"),
                familyId = familyId,
                name = "Xafac",
                dosageDisplay = "1 comprimido",
                instructions = "Com água",
                scheduleType = ScheduleType.DAILY_FIXED,
                times = listOf("19:00"),
                startDate = startDate,
                updatedAtUtcMs = now
            ),
            Medication(
                id = idFor("trezete"),
                familyId = familyId,
                name = "Trezete",
                dosageDisplay = "1 comprimido",
                instructions = "À noite",
                scheduleType = ScheduleType.DAILY_FIXED,
                times = listOf("21:00"),
                startDate = startDate,
                updatedAtUtcMs = now
            )
        )
    }
}
