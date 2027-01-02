package com.d3vle0.wifi.domain.repository

import com.d3vle0.wifi.domain.model.DiscoveredSession
import com.d3vle0.wifi.domain.model.Participant
import com.d3vle0.wifi.domain.model.RadioStatus
import com.d3vle0.wifi.domain.model.WifiAppError
import com.d3vle0.wifi.domain.model.WifiSession
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

interface SessionRepository {
    val activeSession: StateFlow<WifiSession?>
    val participants: StateFlow<List<Participant>>
    val discoveredSessions: StateFlow<List<DiscoveredSession>>
    val isDiscovering: StateFlow<Boolean>
    val radioStatus: StateFlow<RadioStatus>
    val errors: SharedFlow<WifiAppError>
    val latestBannerError: StateFlow<WifiAppError?>

    fun dismissBannerError()
    suspend fun startDiscovery()
    suspend fun refreshDiscovery()
    suspend fun stopDiscovery()
    suspend fun createSession(sessionName: String): Result<WifiSession>
    suspend fun joinSession(discoveredSession: DiscoveredSession): Result<Unit>
    suspend fun leaveSession()
    suspend fun broadcastNicknameChange(newNickname: String)
    suspend fun triggerManualReconnect()
    suspend fun attemptSessionRecoveryIfNeeded()
}
