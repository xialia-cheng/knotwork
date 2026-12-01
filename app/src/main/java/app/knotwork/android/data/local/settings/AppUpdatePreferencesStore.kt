package app.knotwork.android.data.local.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.knotwork.android.BuildConfig
import app.knotwork.android.domain.models.AppUpdateChannel
import app.knotwork.android.domain.repositories.AppUpdatePreferences
import app.knotwork.android.domain.repositories.AppUpdatePreferencesRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Persists user preferences and check state for the in-app updater in the shared
 * preferences DataStore.
 */
@Singleton
class AppUpdatePreferencesStore @Inject constructor(private val dataStore: DataStore<Preferences>) :
    AppUpdatePreferencesRepository {

    private object Keys {
        val AUTO_CHECK_ENABLED = booleanPreferencesKey("app_update_auto_check_enabled")
        val CHANNEL = stringPreferencesKey("app_update_channel")
        val DISMISSED_VERSION = stringPreferencesKey("app_update_dismissed_version")
        val LAST_CHECKED_AT = longPreferencesKey("app_update_last_checked_at")
        val USE_MIRROR_PROXY = booleanPreferencesKey("app_update_use_mirror_proxy")
        val MIRROR_PROXY_PREFIX = stringPreferencesKey("app_update_mirror_proxy_prefix")
    }

    override val preferences: Flow<AppUpdatePreferences> = dataStore.preferencesOrEmpty().map { prefs ->
        val defaultChannel = AppUpdateChannel.defaultForBuild(isDebugBuild = BuildConfig.DEBUG)
        val savedPrefix = prefs[Keys.MIRROR_PROXY_PREFIX]?.trim().orEmpty()
        AppUpdatePreferences(
            autoCheckEnabled = prefs[Keys.AUTO_CHECK_ENABLED] ?: true,
            channel = AppUpdateChannel.fromWireName(prefs[Keys.CHANNEL], fallback = defaultChannel),
            lastCheckedAtEpochMs = prefs[Keys.LAST_CHECKED_AT] ?: 0L,
            dismissedVersionKey = prefs[Keys.DISMISSED_VERSION],
            useMirrorProxy = prefs[Keys.USE_MIRROR_PROXY] ?: false,
            mirrorProxyPrefix = savedPrefix.ifBlank { AppUpdatePreferences.DEFAULT_MIRROR_PROXY_PREFIX },
        )
    }

    override suspend fun setAutoCheckEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.AUTO_CHECK_ENABLED] = enabled
        }
    }

    override suspend fun setChannel(channel: AppUpdateChannel) {
        dataStore.edit { prefs ->
            prefs[Keys.CHANNEL] = channel.wireName
        }
    }

    override suspend fun setLastCheckedAtEpochMs(epochMs: Long) {
        dataStore.edit { prefs ->
            prefs[Keys.LAST_CHECKED_AT] = epochMs
        }
    }

    override suspend fun setDismissedVersionKey(versionKey: String?) {
        dataStore.edit { prefs ->
            if (versionKey.isNullOrBlank()) {
                prefs.remove(Keys.DISMISSED_VERSION)
            } else {
                prefs[Keys.DISMISSED_VERSION] = versionKey
            }
        }
    }

    override suspend fun setUseMirrorProxy(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.USE_MIRROR_PROXY] = enabled
        }
    }

    override suspend fun setMirrorProxyPrefix(prefix: String) {
        dataStore.edit { prefs ->
            val trimmed = prefix.trim()
            if (trimmed.isEmpty()) {
                prefs.remove(Keys.MIRROR_PROXY_PREFIX)
            } else {
                prefs[Keys.MIRROR_PROXY_PREFIX] = trimmed
            }
        }
    }

    companion object {
        /** Resets user-tunable update preferences while keeping transient check timestamps. */
        internal fun reset(preferences: MutablePreferences) {
            preferences[Keys.AUTO_CHECK_ENABLED] = true
            preferences[Keys.CHANNEL] = AppUpdateChannel.defaultForBuild(isDebugBuild = BuildConfig.DEBUG).wireName
            preferences[Keys.USE_MIRROR_PROXY] = false
            preferences[Keys.MIRROR_PROXY_PREFIX] = AppUpdatePreferences.DEFAULT_MIRROR_PROXY_PREFIX
        }
    }
}
