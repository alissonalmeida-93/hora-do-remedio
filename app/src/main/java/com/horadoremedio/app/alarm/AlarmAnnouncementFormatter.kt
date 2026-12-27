package com.horadoremedio.app.alarm

import com.horadoremedio.app.domain.ActiveAlarmGroup
import com.horadoremedio.app.domain.ScheduleCalculator

object AlarmAnnouncementFormatter {

    fun format(groups: List<ActiveAlarmGroup>): String {
        if (groups.isEmpty()) return ""
        val sb = StringBuilder("Hora do remédio. ")
        for (group in groups) {
            val timeStr = ScheduleCalculator.formatLocalTime(group.scheduledLocalTime)
            if (group.isOverdue) {
                sb.append("Em atraso, das $timeStr: ")
            } else {
                sb.append("Às $timeStr: ")
            }
            for (item in group.items) {
                val med = item.slot.medication
                sb.append("${med.name}, ${med.dosageDisplay}.")
                val instr = med.instructions.trim()
                if (instr.isNotEmpty()) {
                    sb.append(" $instr.")
                }
                sb.append(" ")
            }
        }
        return sb.toString().trim()
    }
}
