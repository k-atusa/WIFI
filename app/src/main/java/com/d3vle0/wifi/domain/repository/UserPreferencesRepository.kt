package com.d3vle0.wifi.domain.repository

import com.d3vle0.wifi.domain.model.ActiveSessionSnapshot
import com.d3vle0.wifi.domain.model.ThemeMode
import com.d3vle0.wifi.domain.model.UserPreferences
import kotlinx.coroutines.flow.Flow

interface UserPreferencesRepository {
    val userPreferences: Flow<UserPreferences>
    val activeSessionSnapshot: Flow<ActiveSessionSnapshot?>

    suspend fun ensureNodeId(): String
    suspend fun updateNickname(nickname: String)
    suspend fun updateThemeMode(themeMode: ThemeMode)
    suspend fun updateDynamicColor(enabled: Boolean)
    suspend fun updateAutoAcceptSmallFiles(enabled: Boolean)
    suspend fun saveActiveSessionSnapshot(snapshot: ActiveSessionSnapshot)
    suspend fun clearActiveSessionSnapshot()
}
