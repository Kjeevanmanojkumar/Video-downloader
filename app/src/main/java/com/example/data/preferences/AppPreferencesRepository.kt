package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.download.VideoQuality
import com.example.domain.licensing.AccountTier
import com.example.domain.licensing.KeystoreLicenseManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "uhdvd_preferences")

data class UserPreferencesState(
    val onboardingCompleted: Boolean = false,
    val accountTier: AccountTier = AccountTier.DEVELOPER,
    val signedEntitlementToken: String = "",
    val licenseSummary: String = "Verified Developer Entitlement",
    val preferredQuality: VideoQuality = VideoQuality.P1080,
    val concurrentDownloadLimit: Int = 3,
    val bandwidthLimitKbps: Int = 0, // 0 = Unlimited
    val wifiOnlyDownloads: Boolean = false,
    val allowCellularDownloads: Boolean = true,
    val maxRetryAttempts: Int = 3,
    val notificationsEnabled: Boolean = true,
    val completionAlertsEnabled: Boolean = true,
    val scheduledDownloadsEnabled: Boolean = false,
    val scheduleStartHour: Int = 1,
    val scheduleEndHour: Int = 6,
    val selectedStorageMode: String = "APP_STORAGE", // APP_STORAGE, MEDIASTORE_DOWNLOADS, SAF_CUSTOM
    val customSafTreeUri: String = "",
    val customFolderDisplayName: String = "App Downloads (/files/downloads)",
    val neonGlowAnimationsEnabled: Boolean = true,
    val privacyRedactUrlsInLogs: Boolean = true,
    val authorizedCloudAccountName: String = ""
)

class AppPreferencesRepository(
    private val context: Context,
    private val licenseManager: KeystoreLicenseManager
) {
    private object Keys {
        val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
        val REQUESTED_ACCOUNT_TIER = stringPreferencesKey("requested_account_tier")
        val SIGNED_ENTITLEMENT_TOKEN = stringPreferencesKey("signed_entitlement_token")
        val PREFERRED_QUALITY = stringPreferencesKey("preferred_quality")
        val CONCURRENT_LIMIT = intPreferencesKey("concurrent_limit")
        val BANDWIDTH_LIMIT_KBPS = intPreferencesKey("bandwidth_limit_kbps")
        val WIFI_ONLY = booleanPreferencesKey("wifi_only")
        val ALLOW_CELLULAR = booleanPreferencesKey("allow_cellular")
        val MAX_RETRIES = intPreferencesKey("max_retries")
        val NOTIFICATIONS_ENABLED = booleanPreferencesKey("notifications_enabled")
        val COMPLETION_ALERTS = booleanPreferencesKey("completion_alerts")
        val SCHEDULE_ENABLED = booleanPreferencesKey("schedule_enabled")
        val SCHEDULE_START_HOUR = intPreferencesKey("schedule_start_hour")
        val SCHEDULE_END_HOUR = intPreferencesKey("schedule_end_hour")
        val STORAGE_MODE = stringPreferencesKey("storage_mode")
        val CUSTOM_SAF_URI = stringPreferencesKey("custom_saf_uri")
        val CUSTOM_FOLDER_NAME = stringPreferencesKey("custom_folder_name")
        val NEON_ANIMATIONS = booleanPreferencesKey("neon_animations")
        val PRIVACY_REDACT_LOGS = booleanPreferencesKey("privacy_redact_logs")
        val AUTHORIZED_ACCOUNT = stringPreferencesKey("authorized_account")
        val LAST_UPDATED_MS = longPreferencesKey("last_updated_ms")
    }

    // Issue a valid developer token on initial developer install so the developer receives
    // all premium features immediately while still verifying through Android Keystore HMAC.
    private val defaultDevToken: String by lazy {
        licenseManager.issueDeveloperEntitlementToken()
    }

    val preferencesFlow: Flow<UserPreferencesState> = context.dataStore.data.map { prefs ->
        val rawTier = prefs[Keys.REQUESTED_ACCOUNT_TIER] ?: AccountTier.DEVELOPER.name
        val storedToken = prefs[Keys.SIGNED_ENTITLEMENT_TOKEN] ?: defaultDevToken
        val verification = licenseManager.verifyEntitlementToken(rawTier, storedToken)

        val rawQuality = VideoQuality.fromNameOrDefault(prefs[Keys.PREFERRED_QUALITY])
        val effectiveQuality = if (verification.effectiveTier == AccountTier.STANDARD && rawQuality.isPremiumOnly) {
            VideoQuality.P1080
        } else {
            rawQuality
        }

        UserPreferencesState(
            onboardingCompleted = prefs[Keys.ONBOARDING_COMPLETED] ?: false,
            accountTier = verification.effectiveTier,
            signedEntitlementToken = storedToken,
            licenseSummary = verification.statusSummary,
            preferredQuality = effectiveQuality,
            concurrentDownloadLimit = (prefs[Keys.CONCURRENT_LIMIT] ?: 3).coerceIn(1, 6),
            bandwidthLimitKbps = (prefs[Keys.BANDWIDTH_LIMIT_KBPS] ?: 0).coerceAtLeast(0),
            wifiOnlyDownloads = prefs[Keys.WIFI_ONLY] ?: false,
            allowCellularDownloads = prefs[Keys.ALLOW_CELLULAR] ?: true,
            maxRetryAttempts = (prefs[Keys.MAX_RETRIES] ?: 3).coerceIn(0, 5),
            notificationsEnabled = prefs[Keys.NOTIFICATIONS_ENABLED] ?: true,
            completionAlertsEnabled = prefs[Keys.COMPLETION_ALERTS] ?: true,
            scheduledDownloadsEnabled = prefs[Keys.SCHEDULE_ENABLED] ?: false,
            scheduleStartHour = prefs[Keys.SCHEDULE_START_HOUR] ?: 1,
            scheduleEndHour = prefs[Keys.SCHEDULE_END_HOUR] ?: 6,
            selectedStorageMode = prefs[Keys.STORAGE_MODE] ?: "APP_STORAGE",
            customSafTreeUri = prefs[Keys.CUSTOM_SAF_URI] ?: "",
            customFolderDisplayName = prefs[Keys.CUSTOM_FOLDER_NAME] ?: "App Downloads (/files/downloads)",
            neonGlowAnimationsEnabled = prefs[Keys.NEON_ANIMATIONS] ?: true,
            privacyRedactUrlsInLogs = prefs[Keys.PRIVACY_REDACT_LOGS] ?: true,
            authorizedCloudAccountName = prefs[Keys.AUTHORIZED_ACCOUNT] ?: ""
        )
    }

    suspend fun setOnboardingCompleted(completed: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[Keys.ONBOARDING_COMPLETED] = completed
            if (prefs[Keys.SIGNED_ENTITLEMENT_TOKEN].isNullOrBlank()) {
                prefs[Keys.SIGNED_ENTITLEMENT_TOKEN] = defaultDevToken
                prefs[Keys.REQUESTED_ACCOUNT_TIER] = AccountTier.DEVELOPER.name
            }
        }
    }

    suspend fun activateDeveloperEntitlement() {
        val signedToken = licenseManager.issueDeveloperEntitlementToken()
        context.dataStore.edit { prefs ->
            prefs[Keys.REQUESTED_ACCOUNT_TIER] = AccountTier.DEVELOPER.name
            prefs[Keys.SIGNED_ENTITLEMENT_TOKEN] = signedToken
            prefs[Keys.LAST_UPDATED_MS] = System.currentTimeMillis()
        }
    }

    suspend fun switchToStandardMode() {
        context.dataStore.edit { prefs ->
            prefs[Keys.REQUESTED_ACCOUNT_TIER] = AccountTier.STANDARD.name
            prefs[Keys.SIGNED_ENTITLEMENT_TOKEN] = ""
            val currentQuality = VideoQuality.fromNameOrDefault(prefs[Keys.PREFERRED_QUALITY])
            if (currentQuality.isPremiumOnly) {
                prefs[Keys.PREFERRED_QUALITY] = VideoQuality.P1080.name
            }
            prefs[Keys.LAST_UPDATED_MS] = System.currentTimeMillis()
        }
    }

    suspend fun setPreferredQuality(quality: VideoQuality) {
        context.dataStore.edit { prefs ->
            prefs[Keys.PREFERRED_QUALITY] = quality.name
        }
    }

    suspend fun setConcurrentLimit(limit: Int) {
        context.dataStore.edit { prefs ->
            prefs[Keys.CONCURRENT_LIMIT] = limit.coerceIn(1, 6)
        }
    }

    suspend fun setBandwidthLimitKbps(kbps: Int) {
        context.dataStore.edit { prefs ->
            prefs[Keys.BANDWIDTH_LIMIT_KBPS] = kbps.coerceAtLeast(0)
        }
    }

    suspend fun setNetworkConstraints(wifiOnly: Boolean, allowCellular: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[Keys.WIFI_ONLY] = wifiOnly
            prefs[Keys.ALLOW_CELLULAR] = allowCellular
        }
    }

    suspend fun setRetryAttempts(maxRetries: Int) {
        context.dataStore.edit { prefs ->
            prefs[Keys.MAX_RETRIES] = maxRetries.coerceIn(0, 5)
        }
    }

    suspend fun setNotificationPreferences(enabled: Boolean, completionAlerts: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[Keys.NOTIFICATIONS_ENABLED] = enabled
            prefs[Keys.COMPLETION_ALERTS] = completionAlerts
        }
    }

    suspend fun setSchedulePreferences(enabled: Boolean, startHour: Int, endHour: Int) {
        context.dataStore.edit { prefs ->
            prefs[Keys.SCHEDULE_ENABLED] = enabled
            prefs[Keys.SCHEDULE_START_HOUR] = startHour.coerceIn(0, 23)
            prefs[Keys.SCHEDULE_END_HOUR] = endHour.coerceIn(0, 23)
        }
    }

    suspend fun setStorageDestination(mode: String, safTreeUri: String, displayName: String) {
        context.dataStore.edit { prefs ->
            prefs[Keys.STORAGE_MODE] = mode
            prefs[Keys.CUSTOM_SAF_URI] = safTreeUri
            prefs[Keys.CUSTOM_FOLDER_NAME] = displayName
        }
    }

    suspend fun setNeonAnimations(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[Keys.NEON_ANIMATIONS] = enabled
        }
    }

    suspend fun setAuthorizedCloudAccount(accountLabel: String) {
        context.dataStore.edit { prefs ->
            prefs[Keys.AUTHORIZED_ACCOUNT] = accountLabel.trim()
        }
    }
}
