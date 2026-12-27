package com.horadoremedio.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class InitialMotherRoutinePresetTest {

    @Test
    fun presetMatchesExact14Medications_23TimeSlots_29DailyDoses() {
        val start = LocalDate.of(2026, 12, 26)
        val meds = InitialMotherRoutinePreset.createMedications("fam-demo", start)

        assertEquals(14, meds.size)
        assertTrue("Preset must not invent instructions not in the original list", meds.all { it.instructions.isEmpty() })

        val slots = ScheduleCalculator.slotsForClinicalDay(
            medications = meds,
            clinicalDate = start,
            zoneId = ZoneId.of("America/Sao_Paulo")
        )

        assertEquals(29, slots.size)
        val distinctTimes = slots.map { it.scheduledLocalTime.toString() }.distinct()
        assertEquals(23, distinctTimes.size)
        assertEquals("06:00", distinctTimes.first())
        assertEquals("00:05", distinctTimes.last())

        val simeticona = meds.find { it.name == "Simeticona" }
        assertNotNull(simeticona)
        assertEquals("40 gotas ou 1 comprimido", simeticona!!.dosageDisplay)
        assertEquals(listOf("06:05", "12:05", "18:05", "00:05"), simeticona.times)

        val cilostazol = meds.find { it.name == "Cilostazol" }
        assertEquals(listOf("07:05", "19:00"), cilostazol!!.times)

        val slot0600 = slots.filter { it.scheduledLocalTime.toString() == "06:00" }.map { it.medication.name }
        assertEquals(listOf("Dipirona", "Tramadol"), slot0600)

        val slot0000 = slots.filter { it.scheduledLocalTime.toString() == "00:00" }.map { it.medication.name }
        assertEquals(listOf("Dipirona", "Tramadol"), slot0000)

        val slot1300 = slots.filter { it.scheduledLocalTime.toString() == "13:00" }.map { it.medication.name }
        assertEquals(listOf("AAS", "Diosmina"), slot1300)

        val slot1900 = slots.filter { it.scheduledLocalTime.toString() == "19:00" }.map { it.medication.name }
        assertEquals(listOf("Cilostazol", "Xafac"), slot1900)
    }
}
