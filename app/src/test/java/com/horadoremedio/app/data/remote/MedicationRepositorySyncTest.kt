package com.horadoremedio.app.data.remote

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.horadoremedio.app.data.MedicationRepository
import com.horadoremedio.app.data.local.AuthSession
import com.horadoremedio.app.data.local.DatabaseProvider
import com.horadoremedio.app.data.local.LocalPhotoStore
import com.horadoremedio.app.data.local.SettingsStore
import com.horadoremedio.app.data.local.TokenStore
import com.horadoremedio.app.data.local.toEntity
import com.horadoremedio.app.domain.ActorRole
import com.horadoremedio.app.domain.AppMode
import com.horadoremedio.app.domain.DoseLog
import com.horadoremedio.app.domain.DoseStatus
import com.horadoremedio.app.domain.Medication
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MedicationRepositorySyncTest {

    private lateinit var server: MockWebServer

    private class FakeTokenStore : TokenStore {
        private var session: AuthSession? = AuthSession(
            accessToken = "valid-token",
            refreshToken = "refresh",
            userId = "patient-uid",
            expiresAtEpochSec = Instant.now().epochSecond + 3600
        )
        private var fcm: String? = null
        override fun getSession(): AuthSession? = session
        override fun saveSession(session: AuthSession) { this.session = session }
        override fun clearSession() { session = null }
        override fun getFcmToken(): String? = fcm
        override fun saveFcmToken(token: String) { fcm = token }
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        DatabaseProvider.closeAll()
        server.shutdown()
    }

    @Test
    fun localDemoMode_makesZeroHttpRequests() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val settings = SettingsStore(ctx)
        settings.update {
            it.copy(
                appMode = AppMode.LOCAL_DEMO,
                onboardingCompleted = true,
                familyId = "demo-fam",
                supabaseUrlOverride = server.url("/").toString().trimEnd('/'),
                supabaseAnonKeyOverride = "anon"
            )
        }
        val repo = MedicationRepository(
            context = ctx,
            settingsStore = settings,
            tokenStore = FakeTokenStore(),
            photoStore = LocalPhotoStore(ctx),
            httpClient = OkHttpClient(),
            onDismissActiveAlarm = {}
        )

        repo.importInitialMotherRoutinePreset()
        repo.syncNow()

        assertEquals(0, server.requestCount)
        assertEquals(14, repo.getAllMedicationsOnce().size)
    }

    @Test
    fun cloudSync_preservesOfflinePatientTaken_andDismissesAlarmOnCaregiverTaken() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val settings = SettingsStore(ctx)
        val baseUrl = server.url("/").toString().trimEnd('/')
        settings.update {
            it.copy(
                appMode = AppMode.PATIENT,
                onboardingCompleted = true,
                familyId = "fam-1",
                timezone = "America/Sao_Paulo",
                supabaseUrlOverride = baseUrl,
                supabaseAnonKeyOverride = "anon"
            )
        }

        val db = DatabaseProvider.getDatabase(ctx, isDemo = false)
        db.medicationDao().clearAll()
        db.doseLogDao().clearAll()
        db.pausePeriodDao().clearAll()
        db.pendingSyncOpDao().clearAll()

        val day = LocalDate.of(2026, 12, 26)
        val zone = ZoneId.of("America/Sao_Paulo")
        val t0600 = ZonedDateTime.of(day, LocalTime.of(6, 0), zone).toInstant().toEpochMilli()
        val t1200 = ZonedDateTime.of(day, LocalTime.of(12, 0), zone).toInstant().toEpochMilli()

        db.medicationDao().upsert(
            Medication(
                id = "med-1",
                familyId = "fam-1",
                name = "Dipirona",
                dosageDisplay = "1 comprimido",
                startDate = day,
                times = listOf("06:00", "12:00")
            ).toEntity()
        )
        // Offline Patient TAKEN for 06:00
        db.doseLogDao().upsertByNaturalKey(
            DoseLog(
                id = "log-0600",
                familyId = "fam-1",
                medicationId = "med-1",
                medicationNameSnapshot = "Dipirona",
                dosageSnapshot = "1 comprimido",
                scheduledLocalDate = day,
                scheduledLocalTime = LocalTime.of(6, 0),
                scheduledAtUtcMs = t0600,
                status = DoseStatus.TAKEN,
                takenAtUtcMs = t0600 + 60_000L,
                actorRole = ActorRole.PATIENT,
                updatedAtUtcMs = t0600 + 60_000L
            ).toEntity()
        )

        var alarmDismissed = false
        val repo = MedicationRepository(
            context = ctx,
            settingsStore = settings,
            tokenStore = FakeTokenStore(),
            photoStore = LocalPhotoStore(ctx),
            httpClient = OkHttpClient(),
            onDismissActiveAlarm = { alarmDismissed = true }
        )

        val t0600Iso = Instant.ofEpochMilli(t0600).toString()
        val t1200Iso = Instant.ofEpochMilli(t1200).toString()
        val newerIso = Instant.ofEpochMilli(t1200 + 120_000L).toString()

        // Dispatcher matches Supabase REST endpoints requested during syncNow()
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                val path = request.path ?: ""
                return when {
                    path.contains("/rest/v1/families") -> MockResponse().setResponseCode(200).setBody(
                        """[{"id":"fam-1","name":"Família","patient_name":"Mamãe","timezone":"America/Sao_Paulo","default_delay_minutes":15,"snooze_minutes":5,"tts_enabled":true,"is_paused":false,"config_version":2}]"""
                    )
                    path.contains("/rest/v1/medications") -> MockResponse().setResponseCode(200).setBody("[]")
                    path.contains("/rest/v1/dose_logs") -> MockResponse().setResponseCode(200).setBody(
                        """[
                          {"id":"srv-0600","family_id":"fam-1","medication_id":"med-1","medication_name_snapshot":"Dipirona","dosage_snapshot":"1 comprimido","scheduled_local_date":"2026-12-26","scheduled_local_time":"06:00:00","scheduled_at_utc":"$t0600Iso","status":"PENDING","actor_role":"SYSTEM","snooze_count":0,"updated_at":"$newerIso"},
                          {"id":"srv-1200","family_id":"fam-1","medication_id":"med-1","medication_name_snapshot":"Dipirona","dosage_snapshot":"1 comprimido","scheduled_local_date":"2026-12-26","scheduled_local_time":"12:00:00","scheduled_at_utc":"$t1200Iso","status":"TAKEN","taken_at_utc":"$newerIso","actor_role":"CAREGIVER","snooze_count":0,"updated_at":"$newerIso"}
                        ]"""
                    )
                    path.contains("/rest/v1/prn_logs") -> MockResponse().setResponseCode(200).setBody("[]")
                    path.contains("/rest/v1/pause_periods") -> MockResponse().setResponseCode(200).setBody("[]")
                    path.contains("/rest/v1/family_members") -> MockResponse().setResponseCode(200).setBody("[]")
                    path.contains("/rest/v1/rpc/heartbeat") -> MockResponse().setResponseCode(200).setBody("{}")
                    else -> MockResponse().setResponseCode(200).setBody("[]")
                }
            }
        }

        repo.syncNow()

        val log0600 = db.doseLogDao().findByNaturalKey("med-1", "2026-12-26", "06:00")
        val log1200 = db.doseLogDao().findByNaturalKey("med-1", "2026-12-26", "12:00")

        assertEquals("TAKEN", log0600?.status)
        assertEquals("TAKEN", log1200?.status)
        assertEquals("CAREGIVER", log1200?.actorRole)
        assertTrue("Caregiver remote TAKEN must dismiss active alarm", alarmDismissed)
    }

    @Test
    fun hospitalPause_cancelsAlarmsAndCreatesOpenPausePeriod() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val settings = SettingsStore(ctx)
        settings.update {
            it.copy(
                appMode = AppMode.LOCAL_DEMO,
                onboardingCompleted = true,
                familyId = "demo-fam",
                isPaused = false
            )
        }
        val db = DatabaseProvider.getDatabase(ctx, isDemo = true)
        db.pausePeriodDao().clearAll()

        var dismissed = false
        val repo = MedicationRepository(
            context = ctx,
            settingsStore = settings,
            tokenStore = FakeTokenStore(),
            photoStore = LocalPhotoStore(ctx),
            httpClient = OkHttpClient(),
            onDismissActiveAlarm = { dismissed = true }
        )

        repo.activateHospitalPause(reason = "No hospital", pausedUntilUtcMs = null)
        assertTrue(settings.getSnapshot().isPaused)
        assertEquals("No hospital", settings.getSnapshot().pauseReason)
        assertTrue(dismissed)
        assertTrue(db.pausePeriodDao().getActivePause() != null)

        repo.resumeFromHospitalPause()
        assertEquals(false, settings.getSnapshot().isPaused)
        assertEquals(null, db.pausePeriodDao().getActivePause())
    }
}
