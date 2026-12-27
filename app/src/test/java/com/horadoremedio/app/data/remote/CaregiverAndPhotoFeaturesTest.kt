package com.horadoremedio.app.data.remote

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.horadoremedio.app.data.MedicationRepository
import com.horadoremedio.app.data.local.AuthSession
import com.horadoremedio.app.data.local.DatabaseProvider
import com.horadoremedio.app.data.local.FamilyMemberEntity
import com.horadoremedio.app.data.local.LocalPhotoStore
import com.horadoremedio.app.data.local.SettingsStore
import com.horadoremedio.app.data.local.TokenStore
import com.horadoremedio.app.data.local.toDomain
import com.horadoremedio.app.data.local.toEntity
import com.horadoremedio.app.domain.ActorRole
import com.horadoremedio.app.domain.AppMode
import com.horadoremedio.app.domain.FamilyMember
import com.horadoremedio.app.domain.Medication
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CaregiverAndPhotoFeaturesTest {

    private lateinit var server: MockWebServer
    private lateinit var httpClient: OkHttpClient

    private class FakeTokenStore(userId: String = "cg-uid-1") : TokenStore {
        private var session: AuthSession? = AuthSession(
            accessToken = "valid-token",
            refreshToken = "refresh",
            userId = userId,
            expiresAtEpochSec = Instant.now().epochSecond + 3600
        )
        private var fcm: String? = "fcm-token-123"
        override fun getSession(): AuthSession? = session
        override fun saveSession(session: AuthSession) { this.session = session }
        override fun clearSession() { session = null }
        override fun getFcmToken(): String? = fcm
        override fun saveFcmToken(token: String) { fcm = token }
    }

    private fun createTempJpeg(context: Context, color: Int): Uri {
        val file = File(context.cacheDir, "test_photo_${System.nanoTime()}.jpg")
        val bmp = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(color)
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.JPEG, 90, out)
        }
        bmp.recycle()
        return Uri.fromFile(file)
    }

    private fun jpegBytes(color: Int): ByteArray {
        val bmp = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(color)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 90, out)
        bmp.recycle()
        return out.toByteArray()
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        httpClient = OkHttpClient.Builder()
            .connectionPool(okhttp3.ConnectionPool(0, 1, java.util.concurrent.TimeUnit.MILLISECONDS))
            .addNetworkInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().header("Connection", "close").build())
            }
            .build()
    }

    @After
    fun tearDown() {
        httpClient.dispatcher.cancelAll()
        httpClient.connectionPool.evictAll()
        httpClient.dispatcher.executorService.shutdownNow()
        DatabaseProvider.closeAll()
        runCatching { server.shutdown() }
    }

    @Test
    fun updatePatientName_updatesLocalSettingsAndMemberAndPatchesSupabase() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val settings = SettingsStore(ctx)
        val baseUrl = server.url("/").toString().trimEnd('/')
        settings.update {
            it.copy(
                appMode = AppMode.CAREGIVER,
                onboardingCompleted = true,
                familyId = "fam-1",
                patientName = "Mamãe",
                supabaseUrlOverride = baseUrl,
                supabaseAnonKeyOverride = "anon"
            )
        }

        val db = DatabaseProvider.getDatabase(ctx, isDemo = false)
        db.familyMemberDao().clearAll()
        db.pendingSyncOpDao().clearAll()
        db.familyMemberDao().upsertAll(
            listOf(
                FamilyMemberEntity(
                    id = "mem-patient",
                    familyId = "fam-1",
                    userId = "pat-uid",
                    role = "PATIENT",
                    displayName = "Mamãe",
                    lastSeenAtUtcMs = null,
                    lastSyncedConfigVersion = 1L,
                    lastSyncedAtUtcMs = null,
                    fcmTokenPresent = false,
                    alertsMuted = false
                )
            )
        )

        var patchedBody = ""
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path ?: ""
                return when {
                    request.method == "PATCH" && path.contains("/rest/v1/families") -> {
                        patchedBody = request.body.readUtf8()
                        MockResponse().setResponseCode(204)
                    }
                    else -> MockResponse().setResponseCode(200).setBody("[]")
                }
            }
        }

        val repo = MedicationRepository(
            context = ctx,
            settingsStore = settings,
            tokenStore = FakeTokenStore(),
            photoStore = LocalPhotoStore(ctx),
            httpClient = httpClient,
            onDismissActiveAlarm = {}
        )

        repo.updatePatientName("  Dona Maria  ")
        repo.flushOutbox()

        assertEquals("Dona Maria", settings.getSnapshot().patientName)
        assertEquals("Dona Maria", db.familyMemberDao().getAllOnce().first { it.id == "mem-patient" }.displayName)
        assertTrue("Expected patient_name in PATCH body, got: $patchedBody", patchedBody.contains("\"patient_name\":\"Dona Maria\""))
    }

    @Test
    fun renameFamilyMember_andUpdateMyCaregiverName_callSecurityDefinerRpcs() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val settings = SettingsStore(ctx)
        val baseUrl = server.url("/").toString().trimEnd('/')
        settings.update {
            it.copy(
                appMode = AppMode.CAREGIVER,
                onboardingCompleted = true,
                familyId = "fam-1",
                displayName = "Filho",
                supabaseUrlOverride = baseUrl,
                supabaseAnonKeyOverride = "anon"
            )
        }

        val db = DatabaseProvider.getDatabase(ctx, isDemo = false)
        db.familyMemberDao().clearAll()
        db.pendingSyncOpDao().clearAll()

        val selfMember = FamilyMember(
            id = "mem-cg-1",
            familyId = "fam-1",
            userId = "cg-uid-1",
            role = ActorRole.CAREGIVER,
            displayName = "Filho"
        )
        val otherMember = FamilyMember(
            id = "mem-cg-2",
            familyId = "fam-1",
            userId = "cg-uid-2",
            role = ActorRole.CAREGIVER,
            displayName = "Filha"
        )
        db.familyMemberDao().upsertAll(listOf(selfMember.toEntity(), otherMember.toEntity()))

        var renameSelfBody = ""
        var renameMemberBody = ""
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path ?: ""
                return when {
                    path.contains("/rest/v1/rpc/update_my_display_name") -> {
                        renameSelfBody = request.body.readUtf8()
                        MockResponse().setResponseCode(204)
                    }
                    path.contains("/rest/v1/rpc/rename_family_member") -> {
                        renameMemberBody = request.body.readUtf8()
                        MockResponse().setResponseCode(204)
                    }
                    else -> MockResponse().setResponseCode(200).setBody("[]")
                }
            }
        }

        val repo = MedicationRepository(
            context = ctx,
            settingsStore = settings,
            tokenStore = FakeTokenStore("cg-uid-1"),
            photoStore = LocalPhotoStore(ctx),
            httpClient = httpClient,
            onDismissActiveAlarm = {}
        )

        repo.updateMyCaregiverName("Carlos")
        repo.renameFamilyMember(otherMember, "Ana")
        repo.flushOutbox()

        assertEquals("Carlos", settings.getSnapshot().displayName)
        val members = db.familyMemberDao().getAllOnce().associateBy { it.id }
        assertEquals("Carlos", members["mem-cg-1"]?.displayName)
        assertEquals("Ana", members["mem-cg-2"]?.displayName)
        assertTrue("Expected update_my_display_name payload, got: $renameSelfBody", renameSelfBody.contains("\"p_display_name\":\"Carlos\""))
        assertTrue("Expected p_family_id in update_my_display_name payload, got: $renameSelfBody", renameSelfBody.contains("\"p_family_id\":\"fam-1\""))
        assertTrue("Expected rename_family_member id, got: $renameMemberBody", renameMemberBody.contains("\"p_member_id\":\"mem-cg-2\""))
        assertTrue("Expected rename_family_member name, got: $renameMemberBody", renameMemberBody.contains("\"p_display_name\":\"Ana\""))
    }

    @Test
    fun saveMedication_replaceAndRemovePhoto_updatesTimestampAndClearsRemoteAndLocal() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val settings = SettingsStore(ctx)
        val baseUrl = server.url("/").toString().trimEnd('/')
        settings.update {
            it.copy(
                appMode = AppMode.CAREGIVER,
                onboardingCompleted = true,
                familyId = "fam-1",
                timezone = "America/Sao_Paulo",
                supabaseUrlOverride = baseUrl,
                supabaseAnonKeyOverride = "anon"
            )
        }

        val db = DatabaseProvider.getDatabase(ctx, isDemo = false)
        db.medicationDao().clearAll()
        db.pendingSyncOpDao().clearAll()

        val photoStore = LocalPhotoStore(ctx)
        var uploadCount = 0
        var deleteCount = 0
        val upsertBodies = mutableListOf<String>()
        var remoteMedJson = "[]"

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path ?: ""
                return when {
                    request.method == "POST" && path.contains("/storage/v1/object/medication-photos/") -> {
                        uploadCount++
                        MockResponse().setResponseCode(200).setBody("{}")
                    }
                    request.method == "DELETE" && path.contains("/storage/v1/object/medication-photos/") -> {
                        deleteCount++
                        MockResponse().setResponseCode(200).setBody("{}")
                    }
                    request.method == "POST" && path.contains("/rest/v1/medications") -> {
                        upsertBodies.add(request.body.readUtf8())
                        MockResponse().setResponseCode(204)
                    }
                    path.contains("/rest/v1/families") -> MockResponse().setResponseCode(200).setBody(
                        """[{"id":"fam-1","name":"Família","patient_name":"Mamãe","timezone":"America/Sao_Paulo","default_delay_minutes":15,"snooze_minutes":5,"tts_enabled":true,"is_paused":false,"config_version":1}]"""
                    )
                    request.method == "GET" && path.contains("/rest/v1/medications") -> MockResponse().setResponseCode(200).setBody(remoteMedJson)
                    path.contains("/rest/v1/rpc/heartbeat") -> MockResponse().setResponseCode(200).setBody("{}")
                    else -> MockResponse().setResponseCode(200).setBody("[]")
                }
            }
        }

        val repo = MedicationRepository(
            context = ctx,
            settingsStore = settings,
            tokenStore = FakeTokenStore(),
            photoStore = photoStore,
            httpClient = httpClient,
            onDismissActiveAlarm = {}
        )

        val baseMed = Medication(
            id = "med-photo-1",
            familyId = "fam-1",
            name = "Losartana",
            dosageDisplay = "1 comprimido",
            startDate = LocalDate.of(2026, 12, 26),
            times = listOf("08:00")
        )

        val uri1 = createTempJpeg(ctx, Color.RED)
        repo.saveMedication(baseMed, pickedPhotoUri = uri1, removePhoto = false)
        repo.flushOutbox()

        val saved1 = db.medicationDao().getById("med-photo-1")!!.toDomain()
        assertNotNull(saved1.photoLocalPath)
        assertTrue(File(saved1.photoLocalPath!!).exists())
        assertEquals("fam-1/med-photo-1.jpg", saved1.photoStorageKey)
        assertNotNull(saved1.photoUpdatedAtUtcMs)
        assertEquals(1, uploadCount)

        Thread.sleep(10)
        val uri2 = createTempJpeg(ctx, Color.BLUE)
        repo.saveMedication(saved1, pickedPhotoUri = uri2, removePhoto = false)
        repo.flushOutbox()

        val saved2 = db.medicationDao().getById("med-photo-1")!!.toDomain()
        assertTrue(saved2.photoUpdatedAtUtcMs!! > saved1.photoUpdatedAtUtcMs!!)
        assertEquals(2, uploadCount)

        // Remove photo locally and remotely
        repo.saveMedication(saved2, pickedPhotoUri = null, removePhoto = true)
        repo.flushOutbox()

        val saved3 = db.medicationDao().getById("med-photo-1")!!.toDomain()
        assertNull(saved3.photoLocalPath)
        assertNull(saved3.photoStorageKey)
        assertNull(saved3.photoUpdatedAtUtcMs)
        assertFalse(photoStore.fileFor("med-photo-1").exists())
        assertEquals(1, deleteCount)
        assertTrue(
            "Expected explicit null photo_storage_key in upsert body, got: ${upsertBodies.last()}",
            upsertBodies.last().contains("\"photo_storage_key\":null")
        )

        // Verify remote sync deletes local photo when server clears photo_storage_key
        photoStore.saveFromBytes("med-photo-1", jpegBytes(Color.GREEN))
        db.medicationDao().upsert(
            saved2.copy(
                photoLocalPath = photoStore.fileFor("med-photo-1").absolutePath,
                photoStorageKey = "fam-1/med-photo-1.jpg"
            ).toEntity()
        )
        remoteMedJson = """[{"id":"med-photo-1","family_id":"fam-1","name":"Losartana","dosage_display":"1 comprimido","instructions":"","photo_storage_key":null,"photo_updated_at_utc":null,"schedule_type":"DAILY_FIXED","times":["08:00"],"weekdays_mask":127,"start_date":"2026-12-26","is_active":true}]"""
        repo.syncNow()

        val synced = db.medicationDao().getById("med-photo-1")!!.toDomain()
        assertNull(synced.photoLocalPath)
        assertNull(synced.photoStorageKey)
        assertFalse(photoStore.fileFor("med-photo-1").exists())
    }

    @Test
    fun setCaregiverAlertsMuted_persistsLocallySyncsRpcAndIncludesInHeartbeat() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val settings = SettingsStore(ctx)
        val baseUrl = server.url("/").toString().trimEnd('/')
        settings.update {
            it.copy(
                appMode = AppMode.CAREGIVER,
                onboardingCompleted = true,
                familyId = "fam-1",
                caregiverAlertsMuted = false,
                supabaseUrlOverride = baseUrl,
                supabaseAnonKeyOverride = "anon"
            )
        }

        val db = DatabaseProvider.getDatabase(ctx, isDemo = false)
        db.familyMemberDao().clearAll()
        db.pendingSyncOpDao().clearAll()
        db.familyMemberDao().upsertAll(
            listOf(
                FamilyMemberEntity(
                    id = "mem-cg-1",
                    familyId = "fam-1",
                    userId = "cg-uid-1",
                    role = "CAREGIVER",
                    displayName = "Filho",
                    lastSeenAtUtcMs = null,
                    lastSyncedConfigVersion = 1L,
                    lastSyncedAtUtcMs = null,
                    fcmTokenPresent = true,
                    alertsMuted = false
                )
            )
        )

        var muteRpcBody = ""
        var heartbeatBody = ""
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path ?: ""
                return when {
                    path.contains("/rest/v1/rpc/set_my_alerts_muted") -> {
                        muteRpcBody = request.body.readUtf8()
                        MockResponse().setResponseCode(204)
                    }
                    path.contains("/rest/v1/rpc/heartbeat") -> {
                        heartbeatBody = request.body.readUtf8()
                        MockResponse().setResponseCode(200).setBody("{}")
                    }
                    else -> MockResponse().setResponseCode(200).setBody("[]")
                }
            }
        }

        val repo = MedicationRepository(
            context = ctx,
            settingsStore = settings,
            tokenStore = FakeTokenStore("cg-uid-1"),
            photoStore = LocalPhotoStore(ctx),
            httpClient = httpClient,
            onDismissActiveAlarm = {}
        )

        repo.setCaregiverAlertsMuted(true)
        repo.flushOutbox()
        repo.sendHeartbeat()

        assertTrue(settings.getSnapshot().caregiverAlertsMuted)
        assertTrue(settings.isCaregiverAlertsMutedSync())
        assertTrue(db.familyMemberDao().getAllOnce().first().alertsMuted)
        assertTrue("Expected p_muted:true in RPC body, got: $muteRpcBody", muteRpcBody.contains("\"p_muted\":true"))
        assertTrue("Expected p_alerts_muted:true in heartbeat body, got: $heartbeatBody", heartbeatBody.contains("\"p_alerts_muted\":true"))
    }
}
