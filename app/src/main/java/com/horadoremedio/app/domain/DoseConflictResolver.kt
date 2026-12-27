package com.horadoremedio.app.domain

object DoseConflictResolver {

    /**
     * Resolves conflicts between a local Room DoseLog and an incoming remote DoseLog.
     * - Preserves medication name/dosage snapshots if the incoming record omits them.
     * - Never overwrites a local timestamped Patient TAKEN confirmation with a stale/system PENDING row.
     * - Allows explicit Caregiver overrides/undo (newer updatedAtUtcMs with CAREGIVER role).
     */
    fun resolve(local: DoseLog?, remote: DoseLog): DoseLog {
        if (local == null) return remote

        val mergedName = remote.medicationNameSnapshot.ifBlank { local.medicationNameSnapshot }
        val mergedDosage = remote.dosageSnapshot.ifBlank { local.dosageSnapshot }

        val localIsConfirmedTaken = local.status == DoseStatus.TAKEN && local.takenAtUtcMs != null
        val remoteIsNonCaregiverPending = remote.status == DoseStatus.PENDING && remote.actorRole != ActorRole.CAREGIVER

        if (localIsConfirmedTaken && remoteIsNonCaregiverPending) {
            return local.copy(
                medicationNameSnapshot = mergedName,
                dosageSnapshot = mergedDosage
            )
        }

        val winner = if (remote.updatedAtUtcMs >= local.updatedAtUtcMs) remote else local
        return winner.copy(
            medicationNameSnapshot = mergedName,
            dosageSnapshot = mergedDosage
        )
    }

    /**
     * Returns true when a remote update transitions a dose to TAKEN or SKIPPED,
     * signaling that any active/snoozed Patient alarm for this slot must be dismissed immediately
     * to prevent accidental double-dosing.
     */
    fun shouldDismissActiveAlarm(local: DoseLog?, remote: DoseLog): Boolean {
        val remoteCloses = remote.status == DoseStatus.TAKEN || remote.status == DoseStatus.SKIPPED
        if (!remoteCloses) return false
        if (local == null) return true
        return local.status != remote.status || remote.updatedAtUtcMs >= local.updatedAtUtcMs
    }
}
