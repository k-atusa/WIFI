package com.d3vle0.wifi.data.repository

import com.d3vle0.wifi.domain.model.DiscoveredSession
import com.d3vle0.wifi.domain.model.Participant
import com.d3vle0.wifi.domain.model.RadioStatus
import com.d3vle0.wifi.domain.model.WifiAppError
import com.d3vle0.wifi.domain.model.WifiSession
import com.d3vle0.wifi.domain.repository.SessionRepository
import com.d3vle0.wifi.network.connection.SessionCoordinator
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SessionRepositoryImpl @Inject constructor(
    private val coordinator: SessionCoordinator
) : SessionRepository {

    override val activeSession: StateFlow<WifiSession?> = coordinator.activeSession
    override val participants: StateFlow<List<Participant>> = coordinator.participants
    override val discoveredSessions: StateFlow<List<DiscoveredSession>> = coordinator.discoveredSessions
    override val isDiscovering: StateFlow<Boolean> = coordinator.isDiscovering
    override val radioStatus: StateFlow<RadioStatus> = coordinator.radioStatus
    override val errors: SharedFlow<WifiAppError> = coordinator.errors
    override val latestBannerError: StateFlow<WifiAppError?> = coordinator.latestBannerError

    override fun dismissBannerError() = coordinator.dismissBannerError()

    override suspend fun startDiscovery() = coordinator.startDiscovery()

    override suspend fun refreshDiscovery() = coordinator.refreshDiscovery()

    override suspend fun stopDiscovery() = coordinator.stopDiscovery()

    override suspend fun createSession(sessionName: String): Result<WifiSession> =
        coordinator.createSession(sessionName)

    override suspend fun joinSession(discoveredSession: DiscoveredSession): Result<Unit> =
        coordinator.joinSession(discoveredSession)

    override suspend fun leaveSession() = coordinator.leaveSession()

    override suspend fun broadcastNicknameChange(newNickname: String) =
        coordinator.broadcastNicknameChange(newNickname)

    override suspend fun triggerManualReconnect() = coordinator.triggerManualReconnect()

    override suspend fun attemptSessionRecoveryIfNeeded() =
        coordinator.attemptSessionRecoveryIfNeeded()
}
