package com.d3vle0.wifi.domain.model

enum class SessionConnectionState {
    IDLE,
    STARTING,
    ADVERTISING,
    DISCOVERING,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    DISCONNECTED,
    ERROR
}

enum class ParticipantConnectionStatus {
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    DISCONNECTED
}

data class WifiSession(
    val sessionId: String,
    val sessionName: String,
    val creatorEndpointId: String,
    val creatorNodeId: String,
    val creatorNickname: String,
    val createdAt: Long,
    val isHost: Boolean,
    val connectionState: SessionConnectionState
)

data class DiscoveredSession(
    val endpointId: String,
    val sessionId: String,
    val sessionName: String,
    val hostNodeId: String,
    val hostNickname: String,
    val participantCount: Int,
    val discoveredAt: Long,
    val isConnecting: Boolean = false
)

data class Participant(
    val endpointId: String,
    val nodeId: String,
    val nickname: String,
    val isHost: Boolean,
    val isSelf: Boolean,
    val status: ParticipantConnectionStatus,
    val joinedAt: Long,
    val lastSeenAt: Long
) {
    val isActivelyConnected: Boolean
        get() = status == ParticipantConnectionStatus.CONNECTED
}
