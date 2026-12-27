package com.horadoremedio.app.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

class SupabaseApiClient(
    private val httpClient: OkHttpClient,
    private val authClient: SupabaseAuthClient,
    private val baseUrlProvider: () -> String,
    private val anonKeyProvider: () -> String
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val doseJson = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val jpegMedia = "image/jpeg".toMediaType()

    class SupabaseHttpException(val statusCode: Int, message: String) : IOException(message) {
        val isPermanentClientError: Boolean
            get() = statusCode in 400..499 && statusCode != 401 && statusCode != 408 && statusCode != 429
    }

    private suspend fun authorizedBuilder(path: String): Request.Builder {
        val token = authClient.ensureValidAccessToken()
        val baseUrl = baseUrlProvider().trimEnd('/')
        return Request.Builder()
            .url("$baseUrl$path")
            .header("apikey", anonKeyProvider())
            .header("Authorization", "Bearer $token")
    }

    suspend fun fetchFamily(familyId: String): FamilyDto? = withContext(Dispatchers.IO) {
        val req = authorizedBuilder("/rest/v1/families?id=eq.$familyId&select=*").get().build()
        executeJson(req) { body ->
            json.decodeFromString(ListSerializer(FamilyDto.serializer()), body).firstOrNull()
        }
    }

    suspend fun fetchMedications(familyId: String): List<MedicationDto> = withContext(Dispatchers.IO) {
        val req = authorizedBuilder("/rest/v1/medications?family_id=eq.$familyId&select=*").get().build()
        executeJson(req) { body ->
            json.decodeFromString(ListSerializer(MedicationDto.serializer()), body)
        }
    }

    suspend fun fetchDoseLogs(familyId: String, fromDateIso: String): List<DoseLogDto> = withContext(Dispatchers.IO) {
        val req = authorizedBuilder(
            "/rest/v1/dose_logs?family_id=eq.$familyId&scheduled_local_date=gte.$fromDateIso&select=*"
        ).get().build()
        executeJson(req) { body ->
            json.decodeFromString(ListSerializer(DoseLogDto.serializer()), body)
        }
    }

    suspend fun fetchPrnLogs(familyId: String): List<PrnLogDto> = withContext(Dispatchers.IO) {
        val req = authorizedBuilder("/rest/v1/prn_logs?family_id=eq.$familyId&select=*&order=taken_at_utc.desc&limit=200")
            .get().build()
        executeJson(req) { body ->
            json.decodeFromString(ListSerializer(PrnLogDto.serializer()), body)
        }
    }

    suspend fun fetchPausePeriods(familyId: String): List<PausePeriodDto> = withContext(Dispatchers.IO) {
        val req = authorizedBuilder("/rest/v1/pause_periods?family_id=eq.$familyId&select=*&order=started_at_utc.desc")
            .get().build()
        executeJson(req) { body ->
            json.decodeFromString(ListSerializer(PausePeriodDto.serializer()), body)
        }
    }

    suspend fun fetchFamilyMembers(familyId: String): List<FamilyMemberDto> = withContext(Dispatchers.IO) {
        val req = authorizedBuilder("/rest/v1/family_members?family_id=eq.$familyId&select=*").get().build()
        executeJson(req) { body ->
            json.decodeFromString(ListSerializer(FamilyMemberDto.serializer()), body)
        }
    }

    suspend fun upsertMedication(dto: MedicationDto) = withContext(Dispatchers.IO) {
        val body = json.encodeToString(MedicationDto.serializer(), dto)
        val req = authorizedBuilder("/rest/v1/medications?on_conflict=id")
            .header("Prefer", "resolution=merge-duplicates,return=minimal")
            .post(body.toRequestBody(jsonMedia))
            .build()
        executeEmpty(req)
    }

    suspend fun upsertDoseLog(dto: DoseLogDto) = withContext(Dispatchers.IO) {
        val body = doseJson.encodeToString(DoseLogDto.serializer(), dto)
        val req = authorizedBuilder(
            "/rest/v1/dose_logs?on_conflict=medication_id,scheduled_local_date,scheduled_local_time"
        )
            .header("Prefer", "resolution=merge-duplicates,return=minimal")
            .post(body.toRequestBody(jsonMedia))
            .build()
        executeEmpty(req)
    }

    suspend fun insertPrnLog(dto: PrnLogDto) = withContext(Dispatchers.IO) {
        val body = json.encodeToString(PrnLogDto.serializer(), dto)
        val req = authorizedBuilder("/rest/v1/prn_logs?on_conflict=id")
            .header("Prefer", "resolution=merge-duplicates,return=minimal")
            .post(body.toRequestBody(jsonMedia))
            .build()
        executeEmpty(req)
    }

    suspend fun upsertPausePeriod(dto: PausePeriodDto) = withContext(Dispatchers.IO) {
        val body = json.encodeToString(PausePeriodDto.serializer(), dto)
        val req = authorizedBuilder("/rest/v1/pause_periods?on_conflict=id")
            .header("Prefer", "resolution=merge-duplicates,return=minimal")
            .post(body.toRequestBody(jsonMedia))
            .build()
        executeEmpty(req)
    }

    suspend fun patchFamilySettings(
        familyId: String,
        patientName: String? = null,
        ttsEnabled: Boolean? = null,
        snoozeMinutes: Int? = null,
        defaultDelayMinutes: Int? = null,
        timezone: String? = null,
        isPaused: Boolean? = null,
        pauseReason: String? = null,
        pausedAtUtc: String? = null,
        pausedUntilUtc: String? = null,
        clearPauseFields: Boolean = false
    ) = withContext(Dispatchers.IO) {
        val payload = buildJsonObject {
            patientName?.let { put("patient_name", it) }
            ttsEnabled?.let { put("tts_enabled", it) }
            snoozeMinutes?.let { put("snooze_minutes", it) }
            defaultDelayMinutes?.let { put("default_delay_minutes", it) }
            timezone?.let { put("timezone", it) }
            isPaused?.let { put("is_paused", it) }
            if (clearPauseFields) {
                put("pause_reason", kotlinx.serialization.json.JsonNull)
                put("paused_at_utc", kotlinx.serialization.json.JsonNull)
                put("paused_until_utc", kotlinx.serialization.json.JsonNull)
            } else {
                pauseReason?.let { put("pause_reason", it) }
                pausedAtUtc?.let { put("paused_at_utc", it) }
                pausedUntilUtc?.let { put("paused_until_utc", it) }
            }
        }.toString()

        val req = authorizedBuilder("/rest/v1/families?id=eq.$familyId")
            .header("Prefer", "return=minimal")
            .patch(payload.toRequestBody(jsonMedia))
            .build()
        executeEmpty(req)
    }

    suspend fun createFamily(
        familyName: String,
        patientName: String,
        timezone: String,
        pinHash: String,
        fcmToken: String?
    ): String = withContext(Dispatchers.IO) {
        val payload = buildJsonObject {
            put("p_family_name", familyName)
            put("p_patient_name", patientName)
            put("p_timezone", timezone)
            put("p_pin_hash", pinHash)
            fcmToken?.let { put("p_fcm_token", it) }
        }.toString()
        val req = authorizedBuilder("/rest/v1/rpc/create_family")
            .post(payload.toRequestBody(jsonMedia))
            .build()
        executeJson(req) { body ->
            json.decodeFromString(CreateFamilyResponse.serializer(), body).familyId
        }
    }

    suspend fun generatePairingCode(familyId: String): PairingCodeResponse = withContext(Dispatchers.IO) {
        val payload = buildJsonObject { put("p_family_id", familyId) }.toString()
        val req = authorizedBuilder("/rest/v1/rpc/generate_pairing_code")
            .post(payload.toRequestBody(jsonMedia))
            .build()
        executeJson(req) { body ->
            json.decodeFromString(PairingCodeResponse.serializer(), body)
        }
    }

    suspend fun joinFamilyByCode(
        codeOrToken: String,
        displayName: String,
        fcmToken: String?
    ): JoinFamilyResponse = withContext(Dispatchers.IO) {
        val payload = buildJsonObject {
            put("p_code_or_token", codeOrToken)
            put("p_display_name", displayName)
            fcmToken?.let { put("p_fcm_token", it) }
        }.toString()
        val req = authorizedBuilder("/rest/v1/rpc/join_family_by_code")
            .post(payload.toRequestBody(jsonMedia))
            .build()
        executeJson(req) { body ->
            json.decodeFromString(JoinFamilyResponse.serializer(), body)
        }
    }

    suspend fun createPatientTransferCode(familyId: String): PairingCodeResponse = withContext(Dispatchers.IO) {
        val payload = buildJsonObject { put("p_family_id", familyId) }.toString()
        val req = authorizedBuilder("/rest/v1/rpc/create_patient_transfer_code")
            .post(payload.toRequestBody(jsonMedia))
            .build()
        executeJson(req) { body ->
            json.decodeFromString(PairingCodeResponse.serializer(), body)
        }
    }

    suspend fun claimPatientTransfer(codeOrToken: String, fcmToken: String?): JoinFamilyResponse = withContext(Dispatchers.IO) {
        val payload = buildJsonObject {
            put("p_code_or_token", codeOrToken)
            fcmToken?.let { put("p_fcm_token", it) }
        }.toString()
        val req = authorizedBuilder("/rest/v1/rpc/claim_patient_transfer")
            .post(payload.toRequestBody(jsonMedia))
            .build()
        executeJson(req) { body ->
            json.decodeFromString(JoinFamilyResponse.serializer(), body)
        }
    }

    suspend fun sendHeartbeat(
        familyId: String,
        syncedConfigVersion: Long,
        fcmToken: String?,
        timezone: String,
        alertsMuted: Boolean? = null
    ) = withContext(Dispatchers.IO) {
        val payload = buildJsonObject {
            put("p_family_id", familyId)
            put("p_synced_config_version", syncedConfigVersion)
            put("p_timezone", timezone)
            fcmToken?.let { put("p_fcm_token", it) }
            alertsMuted?.let { put("p_alerts_muted", it) }
        }.toString()
        val req = authorizedBuilder("/rest/v1/rpc/heartbeat")
            .post(payload.toRequestBody(jsonMedia))
            .build()
        executeEmpty(req)
    }

    suspend fun resetPatientPin(familyId: String, newPinHash: String) = withContext(Dispatchers.IO) {
        val payload = buildJsonObject {
            put("p_family_id", familyId)
            put("p_new_pin_hash", newPinHash)
        }.toString()
        val req = authorizedBuilder("/rest/v1/rpc/reset_patient_pin")
            .post(payload.toRequestBody(jsonMedia))
            .build()
        executeEmpty(req)
    }

    suspend fun revokeFamilyMember(memberId: String) = withContext(Dispatchers.IO) {
        val payload = buildJsonObject { put("p_member_id", memberId) }.toString()
        val req = authorizedBuilder("/rest/v1/rpc/revoke_family_member")
            .post(payload.toRequestBody(jsonMedia))
            .build()
        executeEmpty(req)
    }

    suspend fun renameFamilyMember(memberId: String, displayName: String) = withContext(Dispatchers.IO) {
        val payload = buildJsonObject {
            put("p_member_id", memberId)
            put("p_display_name", displayName)
        }.toString()
        val req = authorizedBuilder("/rest/v1/rpc/rename_family_member")
            .post(payload.toRequestBody(jsonMedia))
            .build()
        executeEmpty(req)
    }

    suspend fun updateMyDisplayName(familyId: String, displayName: String) = withContext(Dispatchers.IO) {
        val payload = buildJsonObject {
            put("p_family_id", familyId)
            put("p_display_name", displayName)
        }.toString()
        val req = authorizedBuilder("/rest/v1/rpc/update_my_display_name")
            .post(payload.toRequestBody(jsonMedia))
            .build()
        executeEmpty(req)
    }

    suspend fun setMyAlertsMuted(familyId: String, muted: Boolean) = withContext(Dispatchers.IO) {
        val payload = buildJsonObject {
            put("p_family_id", familyId)
            put("p_muted", muted)
        }.toString()
        val req = authorizedBuilder("/rest/v1/rpc/set_my_alerts_muted")
            .post(payload.toRequestBody(jsonMedia))
            .build()
        executeEmpty(req)
    }

    suspend fun uploadMedicationPhoto(storageKey: String, jpegBytes: ByteArray) = withContext(Dispatchers.IO) {
        val req = authorizedBuilder("/storage/v1/object/medication-photos/$storageKey")
            .header("x-upsert", "true")
            .post(jpegBytes.toRequestBody(jpegMedia))
            .build()
        executeEmpty(req)
    }

    suspend fun deleteMedicationPhoto(storageKey: String) = withContext(Dispatchers.IO) {
        val req = authorizedBuilder("/storage/v1/object/medication-photos/$storageKey")
            .delete()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful && resp.code != 404) {
                val body = resp.body?.string().orEmpty()
                throw SupabaseHttpException(resp.code, "Supabase HTTP ${resp.code}: $body")
            }
        }
    }

    suspend fun downloadMedicationPhoto(storageKey: String): ByteArray? = withContext(Dispatchers.IO) {
        val req = authorizedBuilder("/storage/v1/object/authenticated/medication-photos/$storageKey")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) null else resp.body?.bytes()
        }
    }

    private fun <T> executeJson(request: Request, parse: (String) -> T): T {
        httpClient.newCall(request).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw SupabaseHttpException(resp.code, "Supabase HTTP ${resp.code}: $body")
            }
            return parse(body)
        }
    }

    private fun executeEmpty(request: Request) {
        httpClient.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) {
                val body = resp.body?.string().orEmpty()
                throw SupabaseHttpException(resp.code, "Supabase HTTP ${resp.code}: $body")
            }
        }
    }
}
