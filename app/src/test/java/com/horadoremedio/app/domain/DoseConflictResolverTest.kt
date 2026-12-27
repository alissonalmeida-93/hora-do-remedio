package com.horadoremedio.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class DoseConflictResolverTest {

    private fun log(
        status: DoseStatus,
        updatedAt: Long,
        takenAt: Long? = null,
        actorRole: ActorRole = ActorRole.PATIENT,
        nameSnapshot: String = "Dipirona",
        dosageSnapshot: String = "1 comprimido"
    ) = DoseLog(
        id = "log-1",
        familyId = "fam-1",
        medicationId = "med-1",
        medicationNameSnapshot = nameSnapshot,
        dosageSnapshot = dosageSnapshot,
        scheduledLocalDate = LocalDate.of(2026, 12, 26),
        scheduledLocalTime = LocalTime.of(6, 0),
        scheduledAtUtcMs = 1_000L,
        status = status,
        takenAtUtcMs = takenAt,
        actorRole = actorRole,
        updatedAtUtcMs = updatedAt
    )

    @Test
    fun offlinePatientTaken_isNeverOverwrittenByStaleRemotePending() {
        val local = log(status = DoseStatus.TAKEN, updatedAt = 5_000L, takenAt = 5_000L)
        val remotePending = log(status = DoseStatus.PENDING, updatedAt = 10_000L, actorRole = ActorRole.SYSTEM)

        val resolved = DoseConflictResolver.resolve(local, remotePending)

        assertEquals(DoseStatus.TAKEN, resolved.status)
        assertEquals(5_000L, resolved.takenAtUtcMs)
        assertEquals("Dipirona", resolved.medicationNameSnapshot)
    }

    @Test
    fun caregiverRemoteTaken_winsAndSignalsActiveAlarmDismissal() {
        val local = log(status = DoseStatus.SNOOZED, updatedAt = 2_000L)
        val remote = log(status = DoseStatus.TAKEN, updatedAt = 3_000L, takenAt = 3_000L, actorRole = ActorRole.CAREGIVER)

        assertTrue(DoseConflictResolver.shouldDismissActiveAlarm(local, remote))
        val resolved = DoseConflictResolver.resolve(local, remote)
        assertEquals(DoseStatus.TAKEN, resolved.status)
        assertEquals(ActorRole.CAREGIVER, resolved.actorRole)
    }

    @Test
    fun caregiverUndoToPending_winsOverOlderTakenWhenExplicitlyUndoneByCaregiver() {
        val local = log(status = DoseStatus.TAKEN, updatedAt = 2_000L, takenAt = 2_000L, actorRole = ActorRole.PATIENT)
        val remoteUndo = log(status = DoseStatus.PENDING, updatedAt = 4_000L, actorRole = ActorRole.CAREGIVER)

        val resolved = DoseConflictResolver.resolve(local, remoteUndo)
        assertEquals(DoseStatus.PENDING, resolved.status)
        assertFalse(DoseConflictResolver.shouldDismissActiveAlarm(local, remoteUndo))
    }

    @Test
    fun snapshotsFromOlderLocalRecord_preservedWhenRemoteLacksSnapshot() {
        val local = log(status = DoseStatus.PENDING, updatedAt = 1_000L, nameSnapshot = "Omeprazol 20mg", dosageSnapshot = "2 cápsulas")
        val remote = log(status = DoseStatus.SKIPPED, updatedAt = 2_000L, actorRole = ActorRole.CAREGIVER, nameSnapshot = "", dosageSnapshot = "")

        val resolved = DoseConflictResolver.resolve(local, remote)
        assertEquals("Omeprazol 20mg", resolved.medicationNameSnapshot)
        assertEquals("2 cápsulas", resolved.dosageSnapshot)
    }
}
