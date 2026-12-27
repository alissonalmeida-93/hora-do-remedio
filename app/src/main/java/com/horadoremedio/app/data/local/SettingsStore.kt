package com.horadoremedio.app.data.local

import android.content.Context
import android.content.SharedPreferences
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.horadoremedio.app.BuildConfig
import com.horadoremedio.app.domain.AppMode
import com.horadoremedio.app.domain.FamilyConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.time.ZoneId

private val Context.appDataStore: DataStore<Preferences> by preferencesDataStore(name = "hora_do_remedio_prefs")

data class StoredSettings(
    val appMode: AppMode = AppMode.UNSET,
    val demoActiveRoleIsCaregiver: Boolean = false,
    val onboardingCompleted: Boolean = false,
    val familyId: String = "",
    val familyName: String = "Remédios da Mãe",
    val patientName: String = "Mamãe",
    val displayName: String = "",
    val timezone: String = ZoneId.systemDefault().id.ifBlank { "America/Sao_Paulo" },
    val defaultDelayMinutes: Int = 15,
    val snoozeMinutes: Int = 5,
    val ttsEnabled: Boolean = true,
    val isPaused: Boolean = false,
    val pauseReason: String? = null,
    val pausedAtUtcMs: Long? = null,
    val pausedUntilUtcMs: Long? = null,
    val pinHash: String = "",
    val configVersion: Long = 1L,
    val lastSyncedConfigVersion: Long = 0L,
    val supabaseUrlOverride: String = "",
    val supabaseAnonKeyOverride: String = "",
    val lastAlarmRingCycle: Int = 0,
    val caregiverAlertsMuted: Boolean = false
) {
    val effectiveSupabaseUrl: String
        get() = supabaseUrlOverride.ifBlank { BuildConfig.SUPABASE_URL }.trimEnd('/')

    val effectiveSupabaseAnonKey: String
        get() = supabaseAnonKeyOverride.ifBlank { BuildConfig.SUPABASE_ANON_KEY }.trim()

    val isCloudConfigured: Boolean
        get() = effectiveSupabaseUrl.isNotBlank() && effectiveSupabaseAnonKey.isNotBlank()

    fun isEffectivelyPaused(nowMs: Long = System.currentTimeMillis()): Boolean =
        isPaused && (pausedUntilUtcMs == null || nowMs < pausedUntilUtcMs)

    fun toFamilyConfig(): FamilyConfig = FamilyConfig(
        familyId = familyId.ifBlank { "demo-family" },
        familyName = familyName,
        patientName = patientName,
        timezone = timezone,
        defaultDelayMinutes = defaultDelayMinutes,
        snoozeMinutes = snoozeMinutes,
        ttsEnabled = ttsEnabled,
        isPaused = isPaused,
        pauseReason = pauseReason,
        pausedAtUtcMs = pausedAtUtcMs,
        pausedUntilUtcMs = pausedUntilUtcMs,
        configVersion = configVersion,
        lastSyncedConfigVersion = lastSyncedConfigVersion
    )
}

class SettingsStore(private val context: Context) {

    private val syncFlagsPrefs: SharedPreferences by lazy {
        context.applicationContext.getSharedPreferences("hora_do_remedio_sync_flags", Context.MODE_PRIVATE)
    }

    private object Keys {
        val APP_MODE = stringPreferencesKey("app_mode")
        val DEMO_CAREGIVER = booleanPreferencesKey("demo_active_caregiver")
        val ONBOARDING_DONE = booleanPreferencesKey("onboarding_completed")
        val FAMILY_ID = stringPreferencesKey("family_id")
        val FAMILY_NAME = stringPreferencesKey("family_name")
        val PATIENT_NAME = stringPreferencesKey("patient_name")
        val DISPLAY_NAME = stringPreferencesKey("display_name")
        val TIMEZONE = stringPreferencesKey("timezone")
        val DELAY_MIN = intPreferencesKey("default_delay_minutes")
        val SNOOZE_MIN = intPreferencesKey("snooze_minutes")
        val TTS_ENABLED = booleanPreferencesKey("tts_enabled")
        val IS_PAUSED = booleanPreferencesKey("is_paused")
        val PAUSE_REASON = stringPreferencesKey("pause_reason")
        val PAUSED_AT = longPreferencesKey("paused_at_utc_ms")
        val PAUSED_UNTIL = longPreferencesKey("paused_until_utc_ms")
        val PIN_HASH = stringPreferencesKey("pin_hash")
        val CONFIG_VERSION = longPreferencesKey("config_version")
        val LAST_SYNCED_VERSION = longPreferencesKey("last_synced_config_version")
        val SUPABASE_URL_OVERRIDE = stringPreferencesKey("supabase_url_override")
        val SUPABASE_KEY_OVERRIDE = stringPreferencesKey("supabase_key_override")
        val RING_CYCLE = intPreferencesKey("last_alarm_ring_cycle")
        val CAREGIVER_ALERTS_MUTED = booleanPreferencesKey("caregiver_alerts_muted")
    }

    fun isCaregiverAlertsMutedSync(): Boolean =
        syncFlagsPrefs.getBoolean("caregiver_alerts_muted", false)

    val settingsFlow: Flow<StoredSettings> = context.appDataStore.data.map { p ->
        StoredSettings(
            appMode = runCatching { AppMode.valueOf(p[Keys.APP_MODE] ?: AppMode.UNSET.name) }
                .getOrDefault(AppMode.UNSET),
            demoActiveRoleIsCaregiver = p[Keys.DEMO_CAREGIVER] ?: false,
            onboardingCompleted = p[Keys.ONBOARDING_DONE] ?: false,
            familyId = p[Keys.FAMILY_ID] ?: "",
            familyName = p[Keys.FAMILY_NAME] ?: "Remédios da Mãe",
            patientName = p[Keys.PATIENT_NAME] ?: "Mamãe",
            displayName = p[Keys.DISPLAY_NAME] ?: "",
            timezone = p[Keys.TIMEZONE] ?: ZoneId.systemDefault().id.ifBlank { "America/Sao_Paulo" },
            defaultDelayMinutes = p[Keys.DELAY_MIN] ?: 15,
            snoozeMinutes = p[Keys.SNOOZE_MIN] ?: 5,
            ttsEnabled = p[Keys.TTS_ENABLED] ?: true,
            isPaused = p[Keys.IS_PAUSED] ?: false,
            pauseReason = p[Keys.PAUSE_REASON]?.takeIf { it.isNotBlank() },
            pausedAtUtcMs = p[Keys.PAUSED_AT],
            pausedUntilUtcMs = p[Keys.PAUSED_UNTIL],
            pinHash = p[Keys.PIN_HASH] ?: "",
            configVersion = p[Keys.CONFIG_VERSION] ?: 1L,
            lastSyncedConfigVersion = p[Keys.LAST_SYNCED_VERSION] ?: 0L,
            supabaseUrlOverride = p[Keys.SUPABASE_URL_OVERRIDE] ?: "",
            supabaseAnonKeyOverride = p[Keys.SUPABASE_KEY_OVERRIDE] ?: "",
            lastAlarmRingCycle = p[Keys.RING_CYCLE] ?: 0,
            caregiverAlertsMuted = p[Keys.CAREGIVER_ALERTS_MUTED] ?: false
        )
    }

    suspend fun getSnapshot(): StoredSettings = settingsFlow.first()

    suspend fun update(block: (StoredSettings) -> StoredSettings) {
        var writtenMuted = false
        context.appDataStore.edit { p ->
            val current = StoredSettings(
                appMode = runCatching { AppMode.valueOf(p[Keys.APP_MODE] ?: AppMode.UNSET.name) }
                    .getOrDefault(AppMode.UNSET),
                demoActiveRoleIsCaregiver = p[Keys.DEMO_CAREGIVER] ?: false,
                onboardingCompleted = p[Keys.ONBOARDING_DONE] ?: false,
                familyId = p[Keys.FAMILY_ID] ?: "",
                familyName = p[Keys.FAMILY_NAME] ?: "Remédios da Mãe",
                patientName = p[Keys.PATIENT_NAME] ?: "Mamãe",
                displayName = p[Keys.DISPLAY_NAME] ?: "",
                timezone = p[Keys.TIMEZONE] ?: ZoneId.systemDefault().id.ifBlank { "America/Sao_Paulo" },
                defaultDelayMinutes = p[Keys.DELAY_MIN] ?: 15,
                snoozeMinutes = p[Keys.SNOOZE_MIN] ?: 5,
                ttsEnabled = p[Keys.TTS_ENABLED] ?: true,
                isPaused = p[Keys.IS_PAUSED] ?: false,
                pauseReason = p[Keys.PAUSE_REASON]?.takeIf { it.isNotBlank() },
                pausedAtUtcMs = p[Keys.PAUSED_AT],
                pausedUntilUtcMs = p[Keys.PAUSED_UNTIL],
                pinHash = p[Keys.PIN_HASH] ?: "",
                configVersion = p[Keys.CONFIG_VERSION] ?: 1L,
                lastSyncedConfigVersion = p[Keys.LAST_SYNCED_VERSION] ?: 0L,
                supabaseUrlOverride = p[Keys.SUPABASE_URL_OVERRIDE] ?: "",
                supabaseAnonKeyOverride = p[Keys.SUPABASE_KEY_OVERRIDE] ?: "",
                lastAlarmRingCycle = p[Keys.RING_CYCLE] ?: 0,
                caregiverAlertsMuted = p[Keys.CAREGIVER_ALERTS_MUTED] ?: false
            )
            val next = block(current)
            writtenMuted = next.caregiverAlertsMuted
            p[Keys.APP_MODE] = next.appMode.name
            p[Keys.DEMO_CAREGIVER] = next.demoActiveRoleIsCaregiver
            p[Keys.ONBOARDING_DONE] = next.onboardingCompleted
            p[Keys.FAMILY_ID] = next.familyId
            p[Keys.FAMILY_NAME] = next.familyName
            p[Keys.PATIENT_NAME] = next.patientName
            p[Keys.DISPLAY_NAME] = next.displayName
            p[Keys.TIMEZONE] = next.timezone
            p[Keys.DELAY_MIN] = next.defaultDelayMinutes
            p[Keys.SNOOZE_MIN] = next.snoozeMinutes
            p[Keys.TTS_ENABLED] = next.ttsEnabled
            p[Keys.IS_PAUSED] = next.isPaused
            if (next.pauseReason != null) p[Keys.PAUSE_REASON] = next.pauseReason else p.remove(Keys.PAUSE_REASON)
            if (next.pausedAtUtcMs != null) p[Keys.PAUSED_AT] = next.pausedAtUtcMs else p.remove(Keys.PAUSED_AT)
            if (next.pausedUntilUtcMs != null) p[Keys.PAUSED_UNTIL] = next.pausedUntilUtcMs else p.remove(Keys.PAUSED_UNTIL)
            p[Keys.PIN_HASH] = next.pinHash
            p[Keys.CONFIG_VERSION] = next.configVersion
            p[Keys.LAST_SYNCED_VERSION] = next.lastSyncedConfigVersion
            p[Keys.SUPABASE_URL_OVERRIDE] = next.supabaseUrlOverride
            p[Keys.SUPABASE_KEY_OVERRIDE] = next.supabaseAnonKeyOverride
            p[Keys.RING_CYCLE] = next.lastAlarmRingCycle
            p[Keys.CAREGIVER_ALERTS_MUTED] = next.caregiverAlertsMuted
        }
        syncFlagsPrefs.edit().putBoolean("caregiver_alerts_muted", writtenMuted).apply()
    }

    suspend fun clearPairing() {
        update {
            it.copy(
                appMode = AppMode.UNSET,
                onboardingCompleted = false,
                familyId = "",
                isPaused = false,
                pauseReason = null,
                pausedAtUtcMs = null,
                pausedUntilUtcMs = null,
                configVersion = 1L,
                lastSyncedConfigVersion = 0L,
                lastAlarmRingCycle = 0,
                caregiverAlertsMuted = false
            )
        }
    }
}

data class AuthSession(
    val accessToken: String,
    val refreshToken: String,
    val userId: String,
    val expiresAtEpochSec: Long
)

interface TokenStore {
    fun getSession(): AuthSession?
    fun saveSession(session: AuthSession)
    fun clearSession()
    fun getFcmToken(): String?
    fun saveFcmToken(token: String)
}

class EncryptedTokenStore(context: Context) : TokenStore {
    private val prefs: SharedPreferences = runCatching {
        val masterKey = MasterKey.Builder(context.applicationContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context.applicationContext,
            "hora_remedio_secure_auth",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }.getOrElse {
        context.applicationContext.getSharedPreferences("hora_remedio_secure_auth_fallback", Context.MODE_PRIVATE)
    }

    override fun getSession(): AuthSession? {
        val access = prefs.getString("access_token", null) ?: return null
        val refresh = prefs.getString("refresh_token", null) ?: return null
        val userId = prefs.getString("user_id", null) ?: return null
        val expiresAt = prefs.getLong("expires_at", 0L)
        return AuthSession(access, refresh, userId, expiresAt)
    }

    override fun saveSession(session: AuthSession) {
        prefs.edit()
            .putString("access_token", session.accessToken)
            .putString("refresh_token", session.refreshToken)
            .putString("user_id", session.userId)
            .putLong("expires_at", session.expiresAtEpochSec)
            .apply()
    }

    override fun clearSession() {
        prefs.edit()
            .remove("access_token")
            .remove("refresh_token")
            .remove("user_id")
            .remove("expires_at")
            .apply()
    }

    override fun getFcmToken(): String? = prefs.getString("fcm_token", null)

    override fun saveFcmToken(token: String) {
        prefs.edit().putString("fcm_token", token).apply()
    }
}
