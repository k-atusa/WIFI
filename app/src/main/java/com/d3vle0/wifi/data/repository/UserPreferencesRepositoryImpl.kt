package com.d3vle0.wifi.data.repository

import com.d3vle0.wifi.data.local.preferences.UserPreferencesDataSource
import com.d3vle0.wifi.domain.model.ActiveSessionSnapshot
import com.d3vle0.wifi.domain.model.ThemeMode
import com.d3vle0.wifi.domain.model.UserPreferences
import com.d3vle0.wifi.domain.repository.UserPreferencesRepository
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class UserPreferencesRepositoryImpl @Inject constructor(
    private val dataSource: UserPreferencesDataSource
) : UserPreferencesRepository {

    override val userPreferences: Flow<UserPreferences> = dataSource.userPreferencesFlow
    override val activeSessionSnapshot: Flow<ActiveSessionSnapshot?> = dataSource.activeSessionSnapshotFlow

    override suspend fun ensureNodeId(): String = dataSource.ensureNodeIdInitialized()

    override suspend fun updateNickname(nickname: String) = dataSource.updateNickname(nickname)

    override suspend fun updateThemeMode(themeMode: ThemeMode) = dataSource.updateThemeMode(themeMode)

    override suspend fun updateDynamicColor(enabled: Boolean) = dataSource.updateDynamicColor(enabled)

    override suspend fun updateAutoAcceptSmallFiles(enabled: Boolean) =
        dataSource.updateAutoAcceptSmallFiles(enabled)

    override suspend fun saveActiveSessionSnapshot(snapshot: ActiveSessionSnapshot) =
        dataSource.saveActiveSessionSnapshot(snapshot)

    override suspend fun clearActiveSessionSnapshot() = dataSource.clearActiveSessionSnapshot()
}
