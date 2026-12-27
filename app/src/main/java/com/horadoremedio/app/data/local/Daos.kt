package com.horadoremedio.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface MedicationDao {
    @Query("SELECT * FROM medications WHERE archivedAtUtcMs IS NULL ORDER BY name ASC")
    fun observeActive(): Flow<List<MedicationEntity>>

    @Query("SELECT * FROM medications ORDER BY name ASC")
    fun observeAll(): Flow<List<MedicationEntity>>

    @Query("SELECT * FROM medications")
    suspend fun getAllOnce(): List<MedicationEntity>

    @Query("SELECT * FROM medications WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): MedicationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: MedicationEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<MedicationEntity>)

    @Query("UPDATE medications SET archivedAtUtcMs = :archivedAt, isActive = 0, updatedAtUtcMs = :archivedAt WHERE id = :id")
    suspend fun softDelete(id: String, archivedAt: Long)

    @Query("DELETE FROM medications")
    suspend fun clearAll()
}

@Dao
interface DoseLogDao {
    @Query("SELECT * FROM dose_logs ORDER BY scheduledAtUtcMs ASC")
    fun observeAll(): Flow<List<DoseLogEntity>>

    @Query("SELECT * FROM dose_logs WHERE scheduledLocalDateIso BETWEEN :fromIso AND :toIso ORDER BY scheduledAtUtcMs ASC")
    fun observeRange(fromIso: String, toIso: String): Flow<List<DoseLogEntity>>

    @Query("SELECT * FROM dose_logs WHERE scheduledLocalDateIso BETWEEN :fromIso AND :toIso ORDER BY scheduledAtUtcMs ASC")
    suspend fun getRangeOnce(fromIso: String, toIso: String): List<DoseLogEntity>

    @Query("SELECT * FROM dose_logs ORDER BY scheduledAtUtcMs ASC")
    suspend fun getAllOnce(): List<DoseLogEntity>

    @Query(
        "SELECT * FROM dose_logs WHERE medicationId = :medId " +
            "AND scheduledLocalDateIso = :dateIso AND scheduledLocalTime = :time LIMIT 1"
    )
    suspend fun findByNaturalKey(medId: String, dateIso: String, time: String): DoseLogEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertReplace(entity: DoseLogEntity)

    @Transaction
    suspend fun upsertByNaturalKey(incoming: DoseLogEntity) {
        val existing = findByNaturalKey(
            incoming.medicationId,
            incoming.scheduledLocalDateIso,
            incoming.scheduledLocalTime
        )
        if (existing == null) {
            insertReplace(incoming)
        } else {
            val merged = incoming.copy(
                id = existing.id,
                medicationNameSnapshot = incoming.medicationNameSnapshot.ifBlank { existing.medicationNameSnapshot },
                dosageSnapshot = incoming.dosageSnapshot.ifBlank { existing.dosageSnapshot },
                delayAlertSentAtUtcMs = incoming.delayAlertSentAtUtcMs ?: existing.delayAlertSentAtUtcMs
            )
            insertReplace(merged)
        }
    }

    @Query("DELETE FROM dose_logs")
    suspend fun clearAll()
}

@Dao
interface PrnLogDao {
    @Query("SELECT * FROM prn_logs ORDER BY takenAtUtcMs DESC")
    fun observeAll(): Flow<List<PrnLogEntity>>

    @Query("SELECT * FROM prn_logs WHERE medicationId = :medicationId ORDER BY takenAtUtcMs DESC LIMIT 1")
    suspend fun getLatestForMedication(medicationId: String): PrnLogEntity?

    @Query("SELECT * FROM prn_logs WHERE takenAtUtcMs BETWEEN :fromMs AND :toMs ORDER BY takenAtUtcMs DESC")
    fun observeRange(fromMs: Long, toMs: Long): Flow<List<PrnLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: PrnLogEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<PrnLogEntity>)

    @Query("DELETE FROM prn_logs")
    suspend fun clearAll()
}

@Dao
interface PausePeriodDao {
    @Query("SELECT * FROM pause_periods ORDER BY startedAtUtcMs DESC")
    fun observeAll(): Flow<List<PausePeriodEntity>>

    @Query("SELECT * FROM pause_periods ORDER BY startedAtUtcMs DESC")
    suspend fun getAllOnce(): List<PausePeriodEntity>

    @Query("SELECT * FROM pause_periods WHERE endedAtUtcMs IS NULL OR endedAtUtcMs > :nowMs ORDER BY startedAtUtcMs DESC LIMIT 1")
    suspend fun getActivePause(nowMs: Long = System.currentTimeMillis()): PausePeriodEntity?

    @Query("SELECT * FROM pause_periods WHERE endedAtUtcMs IS NULL OR endedAtUtcMs > :nowMs")
    suspend fun getOpenOrFuturePauses(nowMs: Long = System.currentTimeMillis()): List<PausePeriodEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: PausePeriodEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<PausePeriodEntity>)

    @Query("UPDATE pause_periods SET endedAtUtcMs = :endedAtMs WHERE endedAtUtcMs IS NULL OR endedAtUtcMs > :endedAtMs")
    suspend fun closeOpenPauses(endedAtMs: Long)

    @Query("DELETE FROM pause_periods")
    suspend fun clearAll()
}

@Dao
interface FamilyMemberDao {
    @Query("SELECT * FROM family_members ORDER BY role DESC, displayName ASC")
    fun observeAll(): Flow<List<FamilyMemberEntity>>

    @Query("SELECT * FROM family_members")
    suspend fun getAllOnce(): List<FamilyMemberEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<FamilyMemberEntity>)

    @Query("UPDATE family_members SET displayName = :newName WHERE id = :memberId")
    suspend fun updateDisplayName(memberId: String, newName: String)

    @Query("UPDATE family_members SET displayName = :newName WHERE role = 'PATIENT'")
    suspend fun updatePatientDisplayName(newName: String)

    @Query("UPDATE family_members SET displayName = :newName WHERE userId = :userId")
    suspend fun updateDisplayNameByUserId(userId: String, newName: String)

    @Query("UPDATE family_members SET alertsMuted = :muted WHERE userId = :userId")
    suspend fun updateAlertsMutedByUserId(userId: String, muted: Boolean)

    @Query("DELETE FROM family_members WHERE id NOT IN (:keepIds)")
    suspend fun deleteNotIn(keepIds: List<String>)

    @Query("DELETE FROM family_members")
    suspend fun clearAll()
}

@Dao
interface PendingSyncOpDao {
    @Query("SELECT * FROM pending_sync_ops ORDER BY seq ASC")
    suspend fun getAllOrdered(): List<PendingSyncOpEntity>

    @Query("SELECT COUNT(*) FROM pending_sync_ops")
    fun observeCount(): Flow<Int>

    @Insert
    suspend fun enqueue(op: PendingSyncOpEntity): Long

    @Query("DELETE FROM pending_sync_ops WHERE seq = :seq")
    suspend fun deleteBySeq(seq: Long)

    @Query("UPDATE pending_sync_ops SET attempts = attempts + 1 WHERE seq = :seq")
    suspend fun incrementAttempts(seq: Long)

    @Query("DELETE FROM pending_sync_ops")
    suspend fun clearAll()
}
