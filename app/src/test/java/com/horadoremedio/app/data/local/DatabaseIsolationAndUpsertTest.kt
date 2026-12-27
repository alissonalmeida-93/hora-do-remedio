package com.horadoremedio.app.data.local

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class DatabaseIsolationAndUpsertTest {

    @Test
    fun cloudAndDemoDatabases_useDistinctIsolatedFiles() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cloudDb = DatabaseProvider.getDatabase(context, isDemo = false)
        val demoDb = DatabaseProvider.getDatabase(context, isDemo = true)

        assertNotSame(cloudDb, demoDb)
        assertEquals("hora_do_remedio.db", DatabaseProvider.CLOUD_DB_NAME)
        assertEquals("demo_meds.db", DatabaseProvider.DEMO_DB_NAME)

        demoDb.medicationDao().upsert(
            MedicationEntity(
                id = "demo-1",
                familyId = "demo-fam",
                name = "Dipirona Demo",
                dosageDisplay = "1 comprimido",
                instructions = "",
                photoLocalPath = null,
                photoStorageKey = null,
                photoUpdatedAtUtcMs = null,
                scheduleType = "DAILY_FIXED",
                timesCsv = "06:00",
                weekdaysMask = 127,
                intervalHours = null,
                intervalStartTime = null,
                startDateIso = "2026-12-26",
                endDateIso = null,
                delayToleranceMinutes = null,
                isActive = true,
                archivedAtUtcMs = null,
                updatedAtUtcMs = 100L
            )
        )

        assertEquals(1, demoDb.medicationDao().getAllOnce().size)
        assertEquals(0, cloudDb.medicationDao().getAllOnce().size)

        DatabaseProvider.closeAll()
    }

    @Test
    fun doseLog_naturalKeyUniqueIndex_deduplicatesAndPreservesSnapshot() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = DatabaseProvider.inMemoryForTesting(context)
        val dao = db.doseLogDao()

        dao.upsertByNaturalKey(
            DoseLogEntity(
                id = "uuid-1",
                familyId = "fam-1",
                medicationId = "med-1",
                medicationNameSnapshot = "Omeprazol 20mg",
                dosageSnapshot = "2 cápsulas",
                scheduledLocalDateIso = "2026-12-26",
                scheduledLocalTime = "06:15",
                scheduledAtUtcMs = 1000L,
                status = "PENDING",
                takenAtUtcMs = null,
                snoozeCount = 0,
                snoozedUntilUtcMs = null,
                skipReason = null,
                actorRole = "SYSTEM",
                actorUserId = null,
                delayAlertSentAtUtcMs = null,
                updatedAtUtcMs = 1000L
            )
        )

        // Second insert with different UUID but SAME natural key (med-1, 2026-12-26, 06:15)
        dao.upsertByNaturalKey(
            DoseLogEntity(
                id = "uuid-2",
                familyId = "fam-1",
                medicationId = "med-1",
                medicationNameSnapshot = "",
                dosageSnapshot = "",
                scheduledLocalDateIso = "2026-12-26",
                scheduledLocalTime = "06:15",
                scheduledAtUtcMs = 1000L,
                status = "TAKEN",
                takenAtUtcMs = 1500L,
                snoozeCount = 0,
                snoozedUntilUtcMs = null,
                skipReason = null,
                actorRole = "PATIENT",
                actorUserId = "u1",
                delayAlertSentAtUtcMs = null,
                updatedAtUtcMs = 1500L
            )
        )

        val rows = dao.getAllOnce()
        assertEquals(1, rows.size)
        assertEquals("TAKEN", rows.first().status)
        assertEquals("Omeprazol 20mg", rows.first().medicationNameSnapshot)
        assertEquals("2 cápsulas", rows.first().dosageSnapshot)
        db.close()
    }

    @Test
    fun familyMember_alertsMutedRoundTrips_andMigration1To2AddsColumn() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = DatabaseProvider.inMemoryForTesting(context)
        db.familyMemberDao().upsertAll(
            listOf(
                FamilyMemberEntity(
                    id = "m-1",
                    familyId = "fam-1",
                    userId = "u-1",
                    role = "CAREGIVER",
                    displayName = "Carlos",
                    lastSeenAtUtcMs = 123L,
                    lastSyncedConfigVersion = 2L,
                    lastSyncedAtUtcMs = 123L,
                    fcmTokenPresent = true,
                    alertsMuted = true
                )
            )
        )
        val stored = db.familyMemberDao().getAllOnce().first()
        assertEquals(true, stored.alertsMuted)
        assertEquals(true, stored.toDomain().alertsMuted)
        db.close()

        // Verify MIGRATION_1_2 adds alertsMuted INTEGER NOT NULL DEFAULT 0 on a v1 table
        val helper = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(null)
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(s: androidx.sqlite.db.SupportSQLiteDatabase) {
                        s.execSQL(
                            "CREATE TABLE IF NOT EXISTS `family_members` (" +
                                "`id` TEXT NOT NULL, `familyId` TEXT NOT NULL, `userId` TEXT NOT NULL, " +
                                "`role` TEXT NOT NULL, `displayName` TEXT NOT NULL, `lastSeenAtUtcMs` INTEGER, " +
                                "`lastSyncedConfigVersion` INTEGER NOT NULL, `lastSyncedAtUtcMs` INTEGER, " +
                                "`fcmTokenPresent` INTEGER NOT NULL, PRIMARY KEY(`id`))"
                        )
                        s.execSQL(
                            "INSERT INTO `family_members` VALUES ('m1','f1','u1','CAREGIVER','Ana',NULL,1,NULL,1)"
                        )
                    }
                    override fun onUpgrade(s: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                })
                .build()
        )
        val rawDb = helper.writableDatabase
        DatabaseProvider.MIGRATION_1_2.migrate(rawDb)
        rawDb.query("SELECT alertsMuted FROM family_members WHERE id = 'm1'").use { cursor ->
            assertEquals(true, cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }
        helper.close()
    }
}
