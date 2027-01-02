package com.d3vle0.wifi.data.local.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.d3vle0.wifi.domain.model.ActiveSessionSnapshot
import com.d3vle0.wifi.domain.model.ThemeMode
import com.d3vle0.wifi.domain.model.UserPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

private val Context.wifiDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "wifi_user_preferences"
)

@Singleton
class UserPreferencesDataSource @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val dataStore: DataStore<Preferences> = context.wifiDataStore

    private object Keys {
        val NICKNAME = stringPreferencesKey("nickname")
        val NODE_ID = stringPreferencesKey("device_node_id")
        val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val AUTO_ACCEPT_SMALL_FILES = booleanPreferencesKey("auto_accept_small_files")

        val ACTIVE_SESSION_ID = stringPreferencesKey("active_session_id")
        val ACTIVE_SESSION_NAME = stringPreferencesKey("active_session_name")
        val ACTIVE_SESSION_IS_HOST = booleanPreferencesKey("active_session_is_host")
        val ACTIVE_SESSION_HOST_NODE_ID = stringPreferencesKey("active_session_host_node_id")
        val ACTIVE_SESSION_HOST_NICKNAME = stringPreferencesKey("active_session_host_nickname")
        val ACTIVE_SESSION_CREATED_AT = longPreferencesKey("active_session_created_at")
    }

    val userPreferencesFlow: Flow<UserPreferences> = dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            val themeMode = prefs[Keys.THEME_MODE]?.let {
                runCatching { ThemeMode.valueOf(it) }.getOrNull()
            } ?: ThemeMode.SYSTEM

            UserPreferences(
                nickname = prefs[Keys.NICKNAME].orEmpty(),
                nodeId = prefs[Keys.NODE_ID].orEmpty(),
                hasCompletedOnboarding = prefs[Keys.ONBOARDING_COMPLETED] ?: false,
                themeMode = themeMode,
                dynamicColor = prefs[Keys.DYNAMIC_COLOR] ?: true,
                autoAcceptSmallFiles = prefs[Keys.AUTO_ACCEPT_SMALL_FILES] ?: false
            )
        }

    val activeSessionSnapshotFlow: Flow<ActiveSessionSnapshot?> = dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            val sessionId = prefs[Keys.ACTIVE_SESSION_ID]
            val sessionName = prefs[Keys.ACTIVE_SESSION_NAME]
            if (sessionId.isNullOrBlank() || sessionName.isNullOrBlank()) {
                null
            } else {
                ActiveSessionSnapshot(
                    sessionId = sessionId,
                    sessionName = sessionName,
                    isHost = prefs[Keys.ACTIVE_SESSION_IS_HOST] ?: false,
                    hostNodeId = prefs[Keys.ACTIVE_SESSION_HOST_NODE_ID].orEmpty(),
                    hostNickname = prefs[Keys.ACTIVE_SESSION_HOST_NICKNAME].orEmpty(),
                    createdAt = prefs[Keys.ACTIVE_SESSION_CREATED_AT] ?: System.currentTimeMillis()
                )
            }
        }

    suspend fun ensureNodeIdInitialized(): String {
        var finalNodeId = ""
        dataStore.edit { prefs ->
            val existingNodeId = prefs[Keys.NODE_ID]
            finalNodeId = if (existingNodeId.isNullOrBlank()) {
                UUID.randomUUID().toString().replace("-", "").take(12).also {
                    prefs[Keys.NODE_ID] = it
                }
            } else {
                existingNodeId
            }

            val existingNickname = prefs[Keys.NICKNAME]
            val existingOnboarding = prefs[Keys.ONBOARDING_COMPLETED]
            if (existingNickname.isNullOrBlank()) {
                // Default nickname on first install: 8-character lowercase hex device ID
                prefs[Keys.NICKNAME] = finalNodeId.take(8)
                if (existingOnboarding == null) {
                    prefs[Keys.ONBOARDING_COMPLETED] = false
                }
            } else if (existingOnboarding == null) {
                prefs[Keys.ONBOARDING_COMPLETED] = true
            }
        }
        return finalNodeId
    }

    suspend fun updateNickname(nickname: String) {
        val sanitized = nickname.trim()
        ensureNodeIdInitialized()
        dataStore.edit { prefs ->
            prefs[Keys.NICKNAME] = sanitized
            prefs[Keys.ONBOARDING_COMPLETED] = true
        }
    }

    suspend fun updateThemeMode(themeMode: ThemeMode) {
        dataStore.edit { prefs ->
            prefs[Keys.THEME_MODE] = themeMode.name
        }
    }

    suspend fun updateDynamicColor(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.DYNAMIC_COLOR] = enabled
        }
    }

    suspend fun updateAutoAcceptSmallFiles(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.AUTO_ACCEPT_SMALL_FILES] = enabled
        }
    }

    suspend fun saveActiveSessionSnapshot(snapshot: ActiveSessionSnapshot) {
        dataStore.edit { prefs ->
            prefs[Keys.ACTIVE_SESSION_ID] = snapshot.sessionId
            prefs[Keys.ACTIVE_SESSION_NAME] = snapshot.sessionName
            prefs[Keys.ACTIVE_SESSION_IS_HOST] = snapshot.isHost
            prefs[Keys.ACTIVE_SESSION_HOST_NODE_ID] = snapshot.hostNodeId
            prefs[Keys.ACTIVE_SESSION_HOST_NICKNAME] = snapshot.hostNickname
            prefs[Keys.ACTIVE_SESSION_CREATED_AT] = snapshot.createdAt
        }
    }

    suspend fun clearActiveSessionSnapshot() {
        dataStore.edit { prefs ->
            prefs.remove(Keys.ACTIVE_SESSION_ID)
            prefs.remove(Keys.ACTIVE_SESSION_NAME)
            prefs.remove(Keys.ACTIVE_SESSION_IS_HOST)
            prefs.remove(Keys.ACTIVE_SESSION_HOST_NODE_ID)
            prefs.remove(Keys.ACTIVE_SESSION_HOST_NICKNAME)
            prefs.remove(Keys.ACTIVE_SESSION_CREATED_AT)
        }
    }
}
