package com.horadoremedio.app.alarm

import com.horadoremedio.app.domain.ActiveAlarmGroup
import com.horadoremedio.app.domain.ActiveAlarmItem
import com.horadoremedio.app.domain.Medication
import com.horadoremedio.app.domain.ScheduledDoseSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class AlarmAnnouncementFormatterTest {

    private fun group(time: String, overdue: Boolean, items: List<Triple<String, String, String>>): ActiveAlarmGroup {
        val localTime = LocalTime.parse(time)
        val date = LocalDate.of(2026, 12, 26)
        return ActiveAlarmGroup(
            scheduledLocalDate = date,
            scheduledLocalTime = localTime,
            scheduledAtUtcMs = 1000L,
            isOverdue = overdue,
            items = items.mapIndexed { idx, (name, dosage, instr) ->
                val med = Medication(
                    id = "m-$idx",
                    familyId = "fam-1",
                    name = name,
                    dosageDisplay = dosage,
                    instructions = instr,
                    startDate = date
                )
                ActiveAlarmItem(
                    slot = ScheduledDoseSlot(med, date, localTime, 1000L),
                    existingLog = null,
                    snoozeCount = 0
                )
            }
        )
    }

    @Test
    fun formatAnnouncementText_readsGroupedMedsAlternativeDosageAndInstructions() {
        val groups = listOf(
            group(
                time = "06:00",
                overdue = true,
                items = listOf(
                    Triple("Dipirona", "1 comprimido", "Com água"),
                    Triple("Tramadol", "1 comprimido", "")
                )
            ),
            group(
                time = "06:05",
                overdue = false,
                items = listOf(
                    Triple("Simeticona", "40 gotas ou 1 comprimido", "Com água")
                )
            )
        )

        val text = AlarmAnnouncementFormatter.format(groups)

        assertTrue(text.contains("Hora do remédio"))
        assertTrue(text.contains("06:00"))
        assertTrue(text.contains("atraso"))
        assertTrue(text.contains("Dipirona, 1 comprimido. Com água."))
        assertTrue(text.contains("Tramadol, 1 comprimido."))
        assertTrue(text.contains("06:05"))
        assertTrue(text.contains("Simeticona, 40 gotas ou 1 comprimido. Com água."))
    }

    @Test
    fun formatAnnouncementText_emptyReturnsEmpty() {
        assertEquals("", AlarmAnnouncementFormatter.format(emptyList()))
    }
}
