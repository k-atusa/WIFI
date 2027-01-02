package com.d3vle0.wifi.network.connection

import com.d3vle0.wifi.data.local.db.ChatMessageDao
import com.d3vle0.wifi.data.local.db.SharedFileDao
import com.d3vle0.wifi.data.model.ChatMessageEntity
import com.d3vle0.wifi.di.IoDispatcher
import com.d3vle0.wifi.domain.repository.UserPreferencesRepository
import com.d3vle0.wifi.domain.model.ActiveSessionSnapshot
import com.d3vle0.wifi.domain.model.ChatMessage
import com.d3vle0.wifi.domain.model.DeliveryStatus
import com.d3vle0.wifi.domain.model.DiscoveredSession
import com.d3vle0.wifi.domain.model.ErrorActionType
import com.d3vle0.wifi.domain.model.MessageType
import com.d3vle0.wifi.domain.model.Participant
import com.d3vle0.wifi.domain.model.ParticipantConnectionStatus
import com.d3vle0.wifi.domain.model.RadioStatus
import com.d3vle0.wifi.domain.model.SessionConnectionState
import com.d3vle0.wifi.domain.model.WifiAppError
import com.d3vle0.wifi.domain.model.WifiSession
import com.d3vle0.wifi.network.nearby.NearbyStatusMapper
import com.d3vle0.wifi.network.nearby.NearbyTransport
import com.d3vle0.wifi.network.nearby.NearbyTransportEvent
import com.d3vle0.wifi.network.protocol.AdvertisedSessionMeta
import com.d3vle0.wifi.network.protocol.EndpointMetadataCodec
import com.d3vle0.wifi.network.protocol.JoinRequestMeta
import com.d3vle0.wifi.network.protocol.PacketDeduplicator
import com.d3vle0.wifi.network.protocol.PacketEnvelope
import com.d3vle0.wifi.network.protocol.ParticipantDto
import com.d3vle0.wifi.network.protocol.ProtocolCodec
import com.d3vle0.wifi.network.protocol.ProtocolPayload
import com.d3vle0.wifi.service.SessionServiceController
import com.d3vle0.wifi.util.RadioStatusProvider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

sealed interface FileProtocolEvent {
    data class OfferReceived(
        val fromEndpointId: String,
        val sessionId: String,
        val offer: ProtocolPayload.FileOffer
    ) : FileProtocolEvent

    data class AcceptReceived(
        val fromEndpointId: String,
        val sessionId: String,
        val request: ProtocolPayload.FileAcceptRequest
    ) : FileProtocolEvent

    data class RejectionReceived(
        val fromEndpointId: String,
        val sessionId: String,
        val rejection: ProtocolPayload.FileRejection
    ) : FileProtocolEvent

    data class StreamHeaderReceived(
        val fromEndpointId: String,
        val sessionId: String,
        val header: ProtocolPayload.FileStreamHeader
    ) : FileProtocolEvent

    data class EndpointDisconnected(
        val endpointId: String,
        val nodeId: String?
    ) : FileProtocolEvent

    data class SessionTerminated(
        val sessionId: String
    ) : FileProtocolEvent
}

/**
 * Process-scoped coordinator owning the Nearby Connections session topology, participant roster,
 * group chat synchronization, automatic reconnection, and Foreground Service lifecycle signals.
 *
 * ### Supported Connection Topology
 * Nearby Connections `P2P_CLUSTER` provides multi-peer direct wireless links over Bluetooth, BLE,
 * and Wi-Fi Direct/Hotspot, but does NOT automatically perform multi-hop routing or group state
 * synchronization. [SessionCoordinator] implements a **Coordinator-Relayed Cluster** topology:
 * - The session creator advertises session metadata (`WF1|...`) and acts as the roster coordinator
 *   and multi-peer packet relay.
 * - Every wire packet carries a unique [PacketEnvelope.packetId] and [PacketEnvelope.ttl] processed
 *   through [PacketDeduplicator], allowing seamless operation across direct peers, star relays,
 *   or future mesh links without duplicate delivery loops.
 */
@Singleton
class SessionCoordinator @Inject constructor(
    private val nearbyTransport: NearbyTransport,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val chatMessageDao: ChatMessageDao,
    private val sharedFileDao: SharedFileDao,
    private val radioStateMonitor: RadioStatusProvider,
    private val serviceController: SessionServiceController,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val stateMutex = Mutex()
    private val deduplicator = PacketDeduplicator()

    private val _activeSession = MutableStateFlow<WifiSession?>(null)
    val activeSession: StateFlow<WifiSession?> = _activeSession.asStateFlow()

    private val _participants = MutableStateFlow<List<Participant>>(emptyList())
    val participants: StateFlow<List<Participant>> = _participants.asStateFlow()

    private val _discoveredSessions = MutableStateFlow<List<DiscoveredSession>>(emptyList())
    val discoveredSessions: StateFlow<List<DiscoveredSession>> = _discoveredSessions.asStateFlow()

    private val _isDiscovering = MutableStateFlow(false)
    val isDiscovering: StateFlow<Boolean> = _isDiscovering.asStateFlow()

    val radioStatus: StateFlow<RadioStatus> = radioStateMonitor.radioStatus

    private val _errors = MutableSharedFlow<WifiAppError>(
        replay = 0,
        extraBufferCapacity = 32,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val errors: SharedFlow<WifiAppError> = _errors.asSharedFlow()

    private val _latestBannerError = MutableStateFlow<WifiAppError?>(null)
    val latestBannerError: StateFlow<WifiAppError?> = _latestBannerError.asStateFlow()

    private val _fileProtocolEvents = MutableSharedFlow<FileProtocolEvent>(
        replay = 0,
        extraBufferCapacity = 128,
        onBufferOverflow = BufferOverflow.SUSPEND
    )
    val fileProtocolEvents: SharedFlow<FileProtocolEvent> = _fileProtocolEvents.asSharedFlow()

    // Direct physical Nearby connections: endpointId -> DirectPeerRecord
    private data class DirectPeerRecord(
        val endpointId: String,
        val nodeId: String,
        val nickname: String,
        val joinedAt: Long
    )

    private val pendingHandshakes = ConcurrentHashMap<String, JoinRequestMeta>()
    private val directPeers = ConcurrentHashMap<String, DirectPeerRecord>()
    private val gracefulLeaveNodeIds = ConcurrentHashMap.newKeySet<String>()

    private var hostEndpointIdForClient: String? = null
    private var pendingJoinTarget: DiscoveredSession? = null
    private var joinTimeoutJob: Job? = null
    private var reconnectJob: Job? = null
    private var advertiseRefreshJob: Job? = null
    private var explicitLeaveInProgress = false
    private var hostExplicitlyClosed = false

    init {
        observeTransportEvents()
        observeRadioChanges()
    }

    fun dismissBannerError() {
        _latestBannerError.value = null
    }

    private fun emitError(error: WifiAppError, showBanner: Boolean = true) {
        if (showBanner) {
            _latestBannerError.value = error
        }
        _errors.tryEmit(error)
    }

    private fun observeTransportEvents() {
        scope.launch {
            nearbyTransport.events.collect { event ->
                when (event) {
                    is NearbyTransportEvent.EndpointFound -> handleEndpointFound(event)
                    is NearbyTransportEvent.EndpointLost -> handleEndpointLost(event)
                    is NearbyTransportEvent.ConnectionInitiated -> handleConnectionInitiated(event)
                    is NearbyTransportEvent.ConnectionEstablished -> handleConnectionEstablished(event)
                    is NearbyTransportEvent.ConnectionFailed -> handleConnectionFailed(event)
                    is NearbyTransportEvent.EndpointDisconnected -> handleEndpointDisconnected(event)
                    is NearbyTransportEvent.BytesPayloadReceived -> handleBytesReceived(event)
                    else -> Unit // File payloads handled by FileTransferCoordinator
                }
            }
        }
    }

    private fun observeRadioChanges() {
        scope.launch {
            radioStateMonitor.radioStatus.collect { status ->
                val session = _activeSession.value
                if (!status.isBluetoothEnabled && status.isBluetoothSupported) {
                    if (session != null || _isDiscovering.value) {
                        emitError(
                            WifiAppError(
                                id = "bt_disabled",
                                title = "Bluetooth is Turned Off",
                                message = "WIFI uses Bluetooth and Wi-Fi Direct for local discovery. Turn on Bluetooth to stay connected.",
                                actionType = ErrorActionType.ENABLE_BLUETOOTH,
                                actionLabel = "Enable Bluetooth"
                            )
                        )
                    }
                } else if (!status.isWifiEnabled && status.isWifiSupported) {
                    if (session != null || _isDiscovering.value) {
                        emitError(
                            WifiAppError(
                                id = "wifi_disabled",
                                title = "Wi-Fi is Turned Off",
                                message = "Turning on Wi-Fi dramatically increases offline message range and file transfer speed (no internet router needed).",
                                actionType = ErrorActionType.ENABLE_WIFI,
                                actionLabel = "Wi-Fi Settings"
                            )
                        )
                    }
                } else {
                    // Radios restored: clear stale radio banners and trigger reconnect if needed
                    val currentErr = _latestBannerError.value
                    if (currentErr?.id == "bt_disabled" || currentErr?.id == "wifi_disabled") {
                        _latestBannerError.value = null
                    }
                    if (session != null && session.connectionState == SessionConnectionState.RECONNECTING) {
                        triggerManualReconnect()
                    }
                }
            }
        }
    }

    suspend fun startDiscovery() {
        if (_activeSession.value != null) return
        val radio = radioStateMonitor.refresh()
        if (radio.isBluetoothSupported && !radio.isBluetoothEnabled) {
            emitError(
                WifiAppError(
                    id = "bt_disabled",
                    title = "Turn On Bluetooth",
                    message = "Enable Bluetooth so WIFI can scan for nearby offline sessions.",
                    actionType = ErrorActionType.ENABLE_BLUETOOTH,
                    actionLabel = "Bluetooth Settings"
                )
            )
        }
        _isDiscovering.value = true
        nearbyTransport.startDiscovery()
            .onFailure { err ->
                _isDiscovering.value = false
                emitError(NearbyStatusMapper.mapException(err, "Unable to Scan Nearby"))
            }
    }

    suspend fun refreshDiscovery() {
        if (_activeSession.value != null) return
        nearbyTransport.stopDiscovery()
        _discoveredSessions.value = emptyList()
        delay(200)
        startDiscovery()
    }

    suspend fun stopDiscovery() {
        nearbyTransport.stopDiscovery()
        _isDiscovering.value = false
    }

    suspend fun createSession(rawSessionName: String): Result<WifiSession> = stateMutex.withLock {
        val prefs = userPreferencesRepository.userPreferences.first()
        val myNodeId = userPreferencesRepository.ensureNodeId()
        val myNickname = prefs.nickname.ifBlank { "Host" }
        val cleanName = rawSessionName.trim().ifBlank { "$myNickname's Lounge" }.take(40)

        // Tear down any lingering discovery or previous session
        tearDownTransportInternal()

        val sessionId = UUID.randomUUID().toString().replace("-", "").take(12)
        val now = System.currentTimeMillis()
        explicitLeaveInProgress = false
        hostExplicitlyClosed = false
        deduplicator.clear()

        val encodedAd = EndpointMetadataCodec.encodeSessionAdvertisement(
            AdvertisedSessionMeta(
                sessionId = sessionId,
                hostNodeId = myNodeId,
                participantCount = 1,
                hostNickname = myNickname,
                sessionName = cleanName
            )
        )

        val adResult = nearbyTransport.startAdvertising(encodedAd)
        if (adResult.isFailure) {
            val exception = adResult.exceptionOrNull() ?: IllegalStateException("Failed to start Nearby advertising.")
            emitError(NearbyStatusMapper.mapException(exception, "Could Not Create Session"))
            return Result.failure(exception)
        }

        val session = WifiSession(
            sessionId = sessionId,
            sessionName = cleanName,
            creatorEndpointId = LOCAL_HOST_ENDPOINT_ID,
            creatorNodeId = myNodeId,
            creatorNickname = myNickname,
            createdAt = now,
            isHost = true,
            connectionState = SessionConnectionState.ADVERTISING
        )
        _activeSession.value = session
        _participants.value = listOf(
            Participant(
                endpointId = LOCAL_HOST_ENDPOINT_ID,
                nodeId = myNodeId,
                nickname = myNickname,
                isHost = true,
                isSelf = true,
                status = ParticipantConnectionStatus.CONNECTED,
                joinedAt = now,
                lastSeenAt = now
            )
        )

        userPreferencesRepository.saveActiveSessionSnapshot(
            ActiveSessionSnapshot(
                sessionId = sessionId,
                sessionName = cleanName,
                isHost = true,
                hostNodeId = myNodeId,
                hostNickname = myNickname,
                createdAt = now
            )
        )

        recordSystemMessageInternal(sessionId, "Session \"$cleanName\" created. Waiting for nearby friends.")
        serviceController.ensureForegroundSessionRunning(
            sessionName = cleanName,
            statusText = "Hosting (1 participant)"
        )
        dismissBannerError()
        return Result.success(session)
    }

    suspend fun joinSession(discovered: DiscoveredSession): Result<Unit> = stateMutex.withLock {
        val prefs = userPreferencesRepository.userPreferences.first()
        val myNodeId = userPreferencesRepository.ensureNodeId()
        val myNickname = prefs.nickname.ifBlank { "Traveler" }

        explicitLeaveInProgress = false
        hostExplicitlyClosed = false
        deduplicator.clear()

        pendingJoinTarget = discovered
        _discoveredSessions.update { list ->
            list.map {
                if (it.endpointId == discovered.endpointId) it.copy(isConnecting = true)
                else it.copy(isConnecting = false)
            }
        }

        val joinMeta = EndpointMetadataCodec.encodeJoinRequest(
            JoinRequestMeta(nodeId = myNodeId, nickname = myNickname)
        )

        val reqResult = nearbyTransport.requestConnection(joinMeta, discovered.endpointId)
        if (reqResult.isFailure) {
            pendingJoinTarget = null
            _discoveredSessions.update { list ->
                list.map { it.copy(isConnecting = false) }
            }
            val ex = reqResult.exceptionOrNull() ?: IllegalStateException("Connection request failed.")
            emitError(NearbyStatusMapper.mapException(ex, "Could Not Join Session"))
            return Result.failure(ex)
        }

        startJoinTimeoutTimer(discovered)
        return Result.success(Unit)
    }

    private fun startJoinTimeoutTimer(target: DiscoveredSession) {
        joinTimeoutJob?.cancel()
        joinTimeoutJob = scope.launch {
            delay(JOIN_TIMEOUT_MS)
            stateMutex.withLock {
                if (pendingJoinTarget?.endpointId == target.endpointId &&
                    _activeSession.value?.connectionState != SessionConnectionState.CONNECTED
                ) {
                    nearbyTransport.disconnectFromEndpoint(target.endpointId)
                    pendingJoinTarget = null
                    _discoveredSessions.update { list ->
                        list.map { it.copy(isConnecting = false) }
                    }
                    emitError(
                        WifiAppError(
                            id = "join_timeout_${target.sessionId}",
                            title = "Connection Timed Out",
                            message = "Could not establish a direct link with \"${target.sessionName}\". Move closer to ${target.hostNickname} and try again.",
                            actionType = ErrorActionType.RETRY_DISCOVERY,
                            actionLabel = "Refresh"
                        )
                    )
                }
            }
        }
    }

    suspend fun leaveSession() = stateMutex.withLock {
        explicitLeaveInProgress = true
        joinTimeoutJob?.cancel()
        reconnectJob?.cancel()
        advertiseRefreshJob?.cancel()

        val currentSession = _activeSession.value
        val prefs = userPreferencesRepository.userPreferences.first()
        val myNodeId = prefs.nodeId
        val myNickname = prefs.nickname.ifBlank { "Participant" }

        if (currentSession != null) {
            // Best-effort graceful LeaveNotice before tearing down radio links
            val notice = ProtocolPayload.LeaveNotice(
                nodeId = myNodeId,
                nickname = myNickname,
                isHostClosing = currentSession.isHost
            )
            val targets = directPeers.keys().toList()
            if (targets.isNotEmpty()) {
                val bytes = ProtocolCodec.encode(
                    createEnvelope(currentSession.sessionId, myNodeId, notice)
                )
                nearbyTransport.sendBytes(targets, bytes)
                delay(120)
            }
            sharedFileDao.failInterruptedTransfers(
                currentSession.sessionId,
                "Session ended before transfer completed."
            )
            _fileProtocolEvents.tryEmit(FileProtocolEvent.SessionTerminated(currentSession.sessionId))
        }

        tearDownTransportInternal()
        userPreferencesRepository.clearActiveSessionSnapshot()
        _activeSession.value = null
        _participants.value = emptyList()
        hostEndpointIdForClient = null
        pendingJoinTarget = null
        dismissBannerError()
        serviceController.stopForegroundSession()
    }

    suspend fun broadcastNicknameChange(newNickname: String) {
        val session = _activeSession.value ?: return
        val myNodeId = userPreferencesRepository.ensureNodeId()

        _participants.update { list ->
            list.map { p ->
                if (p.nodeId == myNodeId) p.copy(nickname = newNickname) else p
            }
        }

        if (session.isHost) {
            _activeSession.update { it?.copy(creatorNickname = newNickname) }
            userPreferencesRepository.saveActiveSessionSnapshot(
                ActiveSessionSnapshot(
                    sessionId = session.sessionId,
                    sessionName = session.sessionName,
                    isHost = true,
                    hostNodeId = myNodeId,
                    hostNickname = newNickname,
                    createdAt = session.createdAt
                )
            )
            broadcastAuthoritativeRoster()
            scheduleHostAdvertisingRefresh()
        } else {
            sendProtocolPayloadToAllPeers(
                ProtocolPayload.NicknameUpdated(nodeId = myNodeId, nickname = newNickname)
            )
        }
    }

    suspend fun sendGroupChatMessage(content: String): Result<ChatMessage> {
        val session = _activeSession.value
            ?: return Result.failure(IllegalStateException("No active session."))
        if (!session.isHost && session.connectionState != SessionConnectionState.CONNECTED) {
            return Result.failure(IllegalStateException("Currently disconnected from session host. Waiting to reconnect..."))
        }

        val prefs = userPreferencesRepository.userPreferences.first()
        val myNodeId = userPreferencesRepository.ensureNodeId()
        val myNickname = prefs.nickname.ifBlank { "Me" }
        val now = System.currentTimeMillis()
        val messageId = UUID.randomUUID().toString()

        val targets = directPeers.keys().toList()
        val initialStatus = if (targets.isEmpty()) DeliveryStatus.SENT else DeliveryStatus.SENDING

        val entity = ChatMessageEntity(
            messageId = messageId,
            sessionId = session.sessionId,
            senderEndpointId = if (session.isHost) LOCAL_HOST_ENDPOINT_ID else (hostEndpointIdForClient ?: "local"),
            senderNodeId = myNodeId,
            senderNickname = myNickname,
            content = content,
            timestamp = now,
            type = MessageType.USER_TEXT.name,
            deliveryStatus = initialStatus.name,
            isFromSelf = true
        )
        deduplicator.markIfNew("msg:$messageId")
        chatMessageDao.insertMessageIgnoreDuplicate(entity)
        chatMessageDao.pruneOldMessages(session.sessionId)

        if (targets.isNotEmpty()) {
            val payload = ProtocolPayload.ChatText(
                messageId = messageId,
                senderNodeId = myNodeId,
                senderNickname = myNickname,
                content = content,
                timestamp = now
            )
            val sendRes = sendProtocolPayloadInternal(targets, payload)
            if (sendRes.isSuccess) {
                chatMessageDao.updateDeliveryStatus(messageId, DeliveryStatus.SENT.name)
            } else {
                chatMessageDao.updateDeliveryStatus(messageId, DeliveryStatus.FAILED.name)
                return Result.failure(
                    sendRes.exceptionOrNull() ?: IllegalStateException("Failed to transmit message.")
                )
            }
        }

        return Result.success(entity.copy(deliveryStatus = DeliveryStatus.SENT.name).toDomain())
    }

    suspend fun recordSystemEvent(sessionId: String, text: String) {
        recordSystemMessageInternal(sessionId, text)
    }

    suspend fun triggerManualReconnect() {
        val session = _activeSession.value ?: return
        if (!session.isHost &&
            (session.connectionState == SessionConnectionState.RECONNECTING ||
                session.connectionState == SessionConnectionState.DISCONNECTED)
        ) {
            hostExplicitlyClosed = false
            startAutoReconnectLoop(session)
        }
    }

    /**
     * Restores an active session after Android OS process death if the user had not
     * explicitly left the session prior to termination.
     */
    suspend fun attemptSessionRecoveryIfNeeded() = stateMutex.withLock {
        if (_activeSession.value != null) return@withLock
        val snapshot = userPreferencesRepository.activeSessionSnapshot.first() ?: return@withLock
        val prefs = userPreferencesRepository.userPreferences.first()
        val myNodeId = userPreferencesRepository.ensureNodeId()
        val myNickname = prefs.nickname.ifBlank { "Traveler" }

        explicitLeaveInProgress = false
        hostExplicitlyClosed = false

        if (snapshot.isHost) {
            val encodedAd = EndpointMetadataCodec.encodeSessionAdvertisement(
                AdvertisedSessionMeta(
                    sessionId = snapshot.sessionId,
                    hostNodeId = myNodeId,
                    participantCount = 1,
                    hostNickname = myNickname,
                    sessionName = snapshot.sessionName
                )
            )
            val res = nearbyTransport.startAdvertising(encodedAd)
            val recoveredState = if (res.isSuccess) {
                SessionConnectionState.ADVERTISING
            } else {
                SessionConnectionState.ERROR
            }
            val recovered = WifiSession(
                sessionId = snapshot.sessionId,
                sessionName = snapshot.sessionName,
                creatorEndpointId = LOCAL_HOST_ENDPOINT_ID,
                creatorNodeId = myNodeId,
                creatorNickname = myNickname,
                createdAt = snapshot.createdAt,
                isHost = true,
                connectionState = recoveredState
            )
            _activeSession.value = recovered
            _participants.value = listOf(
                Participant(
                    endpointId = LOCAL_HOST_ENDPOINT_ID,
                    nodeId = myNodeId,
                    nickname = myNickname,
                    isHost = true,
                    isSelf = true,
                    status = ParticipantConnectionStatus.CONNECTED,
                    joinedAt = snapshot.createdAt,
                    lastSeenAt = System.currentTimeMillis()
                )
            )
            serviceController.ensureForegroundSessionRunning(
                sessionName = snapshot.sessionName,
                statusText = "Session restored, waiting for peers"
            )
        } else {
            val recovered = WifiSession(
                sessionId = snapshot.sessionId,
                sessionName = snapshot.sessionName,
                creatorEndpointId = "",
                creatorNodeId = snapshot.hostNodeId,
                creatorNickname = snapshot.hostNickname,
                createdAt = snapshot.createdAt,
                isHost = false,
                connectionState = SessionConnectionState.RECONNECTING
            )
            _activeSession.value = recovered
            _participants.value = listOf(
                Participant(
                    endpointId = "local",
                    nodeId = myNodeId,
                    nickname = myNickname,
                    isHost = false,
                    isSelf = true,
                    status = ParticipantConnectionStatus.RECONNECTING,
                    joinedAt = System.currentTimeMillis(),
                    lastSeenAt = System.currentTimeMillis()
                )
            )
            serviceController.ensureForegroundSessionRunning(
                sessionName = snapshot.sessionName,
                statusText = "Reconnecting to ${snapshot.sessionName}..."
            )
            startAutoReconnectLoop(recovered)
        }
    }

    // --- Transport & Packet Helpers Used by FileTransferCoordinator ---

    fun getDirectConnectedEndpoints(): List<String> = directPeers.keys().toList()

    /**
     * Resolves which direct Nearby `endpointId` should receive a payload intended for [targetNodeId].
     * - If [targetNodeId] is directly connected, returns its `endpointId`.
     * - Otherwise (e.g., Joiner B reaching Joiner C in a coordinator topology), routes through the Host endpoint.
     */
    fun resolveNextHopEndpoint(targetNodeId: String): String? {
        val directMatch = directPeers.values.firstOrNull { it.nodeId == targetNodeId }
        if (directMatch != null) return directMatch.endpointId
        return hostEndpointIdForClient
    }

    fun isDirectlyConnectedToNode(targetNodeId: String): Boolean {
        return directPeers.values.any { it.nodeId == targetNodeId }
    }

    suspend fun sendProtocolPayloadToAllPeers(payload: ProtocolPayload): Result<Unit> {
        val targets = directPeers.keys().toList()
        if (targets.isEmpty()) return Result.success(Unit)
        return sendProtocolPayloadInternal(targets, payload)
    }

    suspend fun sendProtocolPayloadToEndpoints(
        endpointIds: List<String>,
        payload: ProtocolPayload
    ): Result<Unit> {
        if (endpointIds.isEmpty()) return Result.success(Unit)
        return sendProtocolPayloadInternal(endpointIds, payload)
    }

    private suspend fun sendProtocolPayloadInternal(
        endpointIds: List<String>,
        payload: ProtocolPayload
    ): Result<Unit> {
        val session = _activeSession.value
            ?: return Result.failure(IllegalStateException("No active session."))
        val myNodeId = userPreferencesRepository.ensureNodeId()
        val envelope = createEnvelope(session.sessionId, myNodeId, payload)
        deduplicator.markIfNew(envelope.packetId)
        val encoded = ProtocolCodec.encode(envelope)
        return nearbyTransport.sendBytes(endpointIds, encoded).map { Unit }
    }

    // --- Event Handlers ---

    private suspend fun handleEndpointFound(event: NearbyTransportEvent.EndpointFound) {
        val meta = EndpointMetadataCodec.decodeSessionAdvertisement(event.endpointName) ?: return
        val now = System.currentTimeMillis()
        val discovered = DiscoveredSession(
            endpointId = event.endpointId,
            sessionId = meta.sessionId,
            sessionName = meta.sessionName,
            hostNodeId = meta.hostNodeId,
            hostNickname = meta.hostNickname,
            participantCount = meta.participantCount,
            discoveredAt = now
        )

        _discoveredSessions.update { existing ->
            val filtered = existing.filterNot {
                it.endpointId == event.endpointId || it.sessionId == meta.sessionId
            }
            (filtered + discovered).sortedByDescending { it.discoveredAt }
        }

        // Check if we are a client currently auto-reconnecting to this exact sessionId!
        val currentSession = _activeSession.value
        if (currentSession != null &&
            !currentSession.isHost &&
            currentSession.sessionId == meta.sessionId &&
            currentSession.connectionState == SessionConnectionState.RECONNECTING &&
            !hostExplicitlyClosed &&
            pendingJoinTarget == null
        ) {
            attemptSilentReconnectToHost(discovered)
        }
    }

    private fun handleEndpointLost(event: NearbyTransportEvent.EndpointLost) {
        _discoveredSessions.update { existing ->
            existing.filterNot { it.endpointId == event.endpointId }
        }
    }

    private suspend fun handleConnectionInitiated(event: NearbyTransportEvent.ConnectionInitiated) {
        val currentSession = _activeSession.value
        if (event.isIncomingConnection) {
            // Host accepting an incoming participant join request
            if (currentSession == null || !currentSession.isHost) {
                nearbyTransport.rejectConnection(event.endpointId)
                return
            }
            val joinMeta = EndpointMetadataCodec.decodeJoinRequest(event.endpointName)
            pendingHandshakes[event.endpointId] = joinMeta
            nearbyTransport.acceptConnection(event.endpointId)
        } else {
            // Outgoing join or auto-reconnect initiated by us as Client
            if (pendingJoinTarget?.endpointId == event.endpointId ||
                (currentSession != null && !currentSession.isHost)
            ) {
                nearbyTransport.acceptConnection(event.endpointId)
            } else {
                nearbyTransport.rejectConnection(event.endpointId)
            }
        }
    }

    private suspend fun handleConnectionEstablished(event: NearbyTransportEvent.ConnectionEstablished) {
        joinTimeoutJob?.cancel()
        val prefs = userPreferencesRepository.userPreferences.first()
        val myNodeId = userPreferencesRepository.ensureNodeId()
        val myNickname = prefs.nickname.ifBlank { "Traveler" }
        val now = System.currentTimeMillis()

        val currentSession = _activeSession.value
        if (currentSession != null && currentSession.isHost) {
            val joinMeta = pendingHandshakes.remove(event.endpointId)
                ?: JoinRequestMeta(nodeId = "peer_${event.endpointId}", nickname = "Guest")

            // Evict any stale direct link for the same nodeId (e.g., fast reconnect with new endpointId)
            directPeers.entries.removeIf { (oldEp, rec) ->
                if (rec.nodeId == joinMeta.nodeId && oldEp != event.endpointId) {
                    nearbyTransport.disconnectFromEndpoint(oldEp)
                    true
                } else {
                    false
                }
            }
            gracefulLeaveNodeIds.remove(joinMeta.nodeId)

            directPeers[event.endpointId] = DirectPeerRecord(
                endpointId = event.endpointId,
                nodeId = joinMeta.nodeId,
                nickname = joinMeta.nickname,
                joinedAt = now
            )

            _activeSession.update { it?.copy(connectionState = SessionConnectionState.CONNECTED) }
            rebuildHostParticipantsAndNotify()
            broadcastAuthoritativeRoster()
            scheduleHostAdvertisingRefresh()
            recordSystemMessageInternal(
                currentSession.sessionId,
                "${joinMeta.nickname} joined the session."
            )
            return
        }

        // Client side: we just connected (or reconnected) to the Host!
        val target = pendingJoinTarget
        pendingJoinTarget = null
        reconnectJob?.cancel()
        nearbyTransport.stopDiscovery()
        _isDiscovering.value = false
        _discoveredSessions.update { list -> list.map { it.copy(isConnecting = false) } }

        hostEndpointIdForClient = event.endpointId
        val sessionId = target?.sessionId ?: currentSession?.sessionId ?: return
        val sessionName = target?.sessionName ?: currentSession?.sessionName ?: "WIFI Session"
        val hostNodeId = target?.hostNodeId ?: currentSession?.creatorNodeId.orEmpty()
        val hostNickname = target?.hostNickname ?: currentSession?.creatorNickname ?: "Host"
        val createdAt = currentSession?.createdAt ?: now
        val wasReconnecting = currentSession?.connectionState == SessionConnectionState.RECONNECTING

        directPeers.clear()
        directPeers[event.endpointId] = DirectPeerRecord(
            endpointId = event.endpointId,
            nodeId = hostNodeId,
            nickname = hostNickname,
            joinedAt = now
        )

        val active = WifiSession(
            sessionId = sessionId,
            sessionName = sessionName,
            creatorEndpointId = event.endpointId,
            creatorNodeId = hostNodeId,
            creatorNickname = hostNickname,
            createdAt = createdAt,
            isHost = false,
            connectionState = SessionConnectionState.CONNECTED
        )
        _activeSession.value = active

        // Provisional participant list until RosterSync arrives within milliseconds
        _participants.value = listOf(
            Participant(
                endpointId = event.endpointId,
                nodeId = hostNodeId,
                nickname = hostNickname,
                isHost = true,
                isSelf = false,
                status = ParticipantConnectionStatus.CONNECTED,
                joinedAt = createdAt,
                lastSeenAt = now
            ),
            Participant(
                endpointId = "local",
                nodeId = myNodeId,
                nickname = myNickname,
                isHost = false,
                isSelf = true,
                status = ParticipantConnectionStatus.CONNECTED,
                joinedAt = now,
                lastSeenAt = now
            )
        )

        userPreferencesRepository.saveActiveSessionSnapshot(
            ActiveSessionSnapshot(
                sessionId = sessionId,
                sessionName = sessionName,
                isHost = false,
                hostNodeId = hostNodeId,
                hostNickname = hostNickname,
                createdAt = createdAt
            )
        )

        dismissBannerError()
        serviceController.ensureForegroundSessionRunning(
            sessionName = sessionName,
            statusText = "Connected to $hostNickname"
        )

        if (wasReconnecting) {
            recordSystemMessageInternal(sessionId, "Reconnected to \"$sessionName\".")
        } else {
            recordSystemMessageInternal(sessionId, "Joined \"$sessionName\" hosted by $hostNickname.")
        }

        // Send Hello with our latest message timestamp so Host synchronizes chat & file history
        val lastTimestamp = chatMessageDao.getLatestUserMessageTimestamp(sessionId)
        sendProtocolPayloadInternal(
            listOf(event.endpointId),
            ProtocolPayload.Hello(
                nodeId = myNodeId,
                nickname = myNickname,
                lastMessageTimestamp = lastTimestamp
            )
        )
    }

    private fun handleConnectionFailed(event: NearbyTransportEvent.ConnectionFailed) {
        joinTimeoutJob?.cancel()
        pendingHandshakes.remove(event.endpointId)

        if (pendingJoinTarget?.endpointId == event.endpointId) {
            pendingJoinTarget = null
            _discoveredSessions.update { list -> list.map { it.copy(isConnecting = false) } }
            val session = _activeSession.value
            if (session != null && !session.isHost && session.connectionState == SessionConnectionState.RECONNECTING) {
                // Keep auto-reconnecting quietly in background
                return
            }
            emitError(NearbyStatusMapper.mapStatusCode(event.statusCode, "Failed to Join Session"))
        }
    }

    private suspend fun handleEndpointDisconnected(event: NearbyTransportEvent.EndpointDisconnected) {
        pendingHandshakes.remove(event.endpointId)
        val removedPeer = directPeers.remove(event.endpointId)
        _fileProtocolEvents.tryEmit(
            FileProtocolEvent.EndpointDisconnected(
                endpointId = event.endpointId,
                nodeId = removedPeer?.nodeId
            )
        )

        if (explicitLeaveInProgress) return
        val currentSession = _activeSession.value ?: return

        if (currentSession.isHost) {
            if (removedPeer != null) {
                val wasGraceful = gracefulLeaveNodeIds.remove(removedPeer.nodeId)
                val nextState = if (directPeers.isEmpty()) {
                    SessionConnectionState.ADVERTISING
                } else {
                    SessionConnectionState.CONNECTED
                }
                _activeSession.update { it?.copy(connectionState = nextState) }
                rebuildHostParticipantsAndNotify()
                broadcastAuthoritativeRoster()
                scheduleHostAdvertisingRefresh()

                val msg = if (wasGraceful) {
                    "${removedPeer.nickname} left the session."
                } else {
                    "${removedPeer.nickname} disconnected."
                }
                recordSystemMessageInternal(currentSession.sessionId, msg)
            }
        } else if (event.endpointId == hostEndpointIdForClient || directPeers.isEmpty()) {
            hostEndpointIdForClient = null
            val myNodeId = userPreferencesRepository.ensureNodeId()
            val myNickname = userPreferencesRepository.userPreferences.first().nickname.ifBlank { "Me" }

            // Do not display disconnected users as actively connected!
            _participants.value = listOf(
                Participant(
                    endpointId = "local",
                    nodeId = myNodeId,
                    nickname = myNickname,
                    isHost = false,
                    isSelf = true,
                    status = if (hostExplicitlyClosed) {
                        ParticipantConnectionStatus.DISCONNECTED
                    } else {
                        ParticipantConnectionStatus.RECONNECTING
                    },
                    joinedAt = System.currentTimeMillis(),
                    lastSeenAt = System.currentTimeMillis()
                )
            )

            sharedFileDao.failInterruptedTransfers(
                currentSession.sessionId,
                "Connection interrupted during transfer."
            )

            if (hostExplicitlyClosed) {
                _activeSession.update { it?.copy(connectionState = SessionConnectionState.DISCONNECTED) }
                serviceController.updateSessionNotification(
                    sessionName = currentSession.sessionName,
                    statusText = "Host ended this session"
                )
                emitError(
                    WifiAppError(
                        id = "host_closed_${currentSession.sessionId}",
                        title = "Host Closed Session",
                        message = "${currentSession.creatorNickname} ended \"${currentSession.sessionName}\". Your chat history and received files remain saved locally.",
                        actionType = ErrorActionType.LEAVE_SESSION,
                        actionLabel = "Leave Session"
                    )
                )
            } else {
                val updated = currentSession.copy(connectionState = SessionConnectionState.RECONNECTING)
                _activeSession.value = updated
                recordSystemMessageInternal(
                    currentSession.sessionId,
                    "Lost connection to host. Searching nearby to reconnect automatically..."
                )
                serviceController.updateSessionNotification(
                    sessionName = currentSession.sessionName,
                    statusText = "Reconnecting..."
                )
                emitError(
                    WifiAppError(
                        id = "host_reconnecting_${currentSession.sessionId}",
                        title = "Connection Interrupted",
                        message = "Lost link with ${currentSession.creatorNickname}. Automatically scanning nearby to reconnect...",
                        actionType = ErrorActionType.RETRY_RECONNECT,
                        actionLabel = "Retry Now"
                    )
                )
                startAutoReconnectLoop(updated)
            }
        }
    }

    private suspend fun handleBytesReceived(event: NearbyTransportEvent.BytesPayloadReceived) {
        val envelope = ProtocolCodec.decode(event.bytes).getOrNull() ?: return
        val currentSession = _activeSession.value ?: return
        if (envelope.sessionId != currentSession.sessionId) return

        // Drop duplicate packets immediately
        if (!deduplicator.markIfNew(envelope.packetId)) return

        val myNodeId = userPreferencesRepository.ensureNodeId()

        when (val payload = envelope.payload) {
            is ProtocolPayload.Hello -> {
                if (currentSession.isHost) {
                    val existing = directPeers[event.endpointId]
                    directPeers[event.endpointId] = DirectPeerRecord(
                        endpointId = event.endpointId,
                        nodeId = payload.nodeId,
                        nickname = payload.nickname,
                        joinedAt = existing?.joinedAt ?: System.currentTimeMillis()
                    )
                    rebuildHostParticipantsAndNotify()
                    broadcastAuthoritativeRoster()
                    scheduleHostAdvertisingRefresh()
                    sendSessionHistoryToPeer(event.endpointId, currentSession.sessionId, payload.lastMessageTimestamp)
                }
            }

            is ProtocolPayload.NicknameUpdated -> {
                directPeers.computeIfPresent(event.endpointId) { _, rec ->
                    if (rec.nodeId == payload.nodeId) rec.copy(nickname = payload.nickname) else rec
                }
                _participants.update { list ->
                    list.map { p ->
                        if (p.nodeId == payload.nodeId) p.copy(nickname = payload.nickname) else p
                    }
                }
                if (currentSession.isHost) {
                    broadcastAuthoritativeRoster()
                } else {
                    relayEnvelopeToOtherPeers(event.endpointId, envelope)
                }
            }

            is ProtocolPayload.RosterSync -> {
                if (!currentSession.isHost) {
                    val now = System.currentTimeMillis()
                    _activeSession.update { existing ->
                        existing?.copy(
                            sessionName = payload.sessionName,
                            creatorNodeId = payload.hostNodeId,
                            creatorNickname = payload.hostNickname,
                            connectionState = SessionConnectionState.CONNECTED
                        )
                    }
                    val mapped = payload.participants.map { dto ->
                        Participant(
                            endpointId = if (dto.nodeId == myNodeId) "local" else dto.endpointId,
                            nodeId = dto.nodeId,
                            nickname = dto.nickname,
                            isHost = dto.isHost,
                            isSelf = dto.nodeId == myNodeId,
                            status = ParticipantConnectionStatus.CONNECTED,
                            joinedAt = dto.joinedAt,
                            lastSeenAt = now
                        )
                    }
                    _participants.value = mapped
                    serviceController.updateSessionNotification(
                        sessionName = payload.sessionName,
                        statusText = "Connected (${mapped.size} participant${if (mapped.size == 1) "" else "s"})"
                    )
                }
            }

            is ProtocolPayload.ChatText -> {
                if (deduplicator.markIfNew("msg:${payload.messageId}")) {
                    val entity = ChatMessageEntity(
                        messageId = payload.messageId,
                        sessionId = currentSession.sessionId,
                        senderEndpointId = event.endpointId,
                        senderNodeId = payload.senderNodeId,
                        senderNickname = payload.senderNickname,
                        content = payload.content,
                        timestamp = payload.timestamp,
                        type = MessageType.USER_TEXT.name,
                        deliveryStatus = DeliveryStatus.DELIVERED.name,
                        isFromSelf = payload.senderNodeId == myNodeId
                    )
                    chatMessageDao.insertMessageIgnoreDuplicate(entity)
                    chatMessageDao.pruneOldMessages(currentSession.sessionId)
                }

                // Relay to all other connected peers (Host relays B -> C, D)
                relayEnvelopeToOtherPeers(event.endpointId, envelope)

                // Send delivery ack back toward sender
                if (payload.senderNodeId != myNodeId) {
                    sendProtocolPayloadInternal(
                        listOf(event.endpointId),
                        ProtocolPayload.ChatDeliveryAck(
                            messageId = payload.messageId,
                            ackFromNodeId = myNodeId
                        )
                    )
                }
            }

            is ProtocolPayload.ChatDeliveryAck -> {
                chatMessageDao.updateDeliveryStatus(
                    payload.messageId,
                    DeliveryStatus.DELIVERED.name
                )
                relayEnvelopeToOtherPeers(event.endpointId, envelope)
            }

            is ProtocolPayload.HistorySync -> {
                if (payload.messages.isNotEmpty()) {
                    val entities = payload.messages.map { msg ->
                        deduplicator.markIfNew("msg:${msg.messageId}")
                        ChatMessageEntity(
                            messageId = msg.messageId,
                            sessionId = currentSession.sessionId,
                            senderEndpointId = event.endpointId,
                            senderNodeId = msg.senderNodeId,
                            senderNickname = msg.senderNickname,
                            content = msg.content,
                            timestamp = msg.timestamp,
                            type = MessageType.USER_TEXT.name,
                            deliveryStatus = DeliveryStatus.DELIVERED.name,
                            isFromSelf = msg.senderNodeId == myNodeId
                        )
                    }
                    chatMessageDao.insertMessagesIgnoreDuplicates(entities)
                    chatMessageDao.pruneOldMessages(currentSession.sessionId)
                }
                payload.recentFileOffers.forEach { offer ->
                    if (offer.senderNodeId != myNodeId) {
                        _fileProtocolEvents.tryEmit(
                            FileProtocolEvent.OfferReceived(
                                fromEndpointId = event.endpointId,
                                sessionId = currentSession.sessionId,
                                offer = offer
                            )
                        )
                    }
                }
            }

            is ProtocolPayload.FileOffer -> {
                if (payload.senderNodeId != myNodeId) {
                    _fileProtocolEvents.tryEmit(
                        FileProtocolEvent.OfferReceived(
                            fromEndpointId = event.endpointId,
                            sessionId = currentSession.sessionId,
                            offer = payload
                        )
                    )
                }
                relayEnvelopeToOtherPeers(event.endpointId, envelope)
            }

            is ProtocolPayload.FileAcceptRequest -> {
                _fileProtocolEvents.tryEmit(
                    FileProtocolEvent.AcceptReceived(
                        fromEndpointId = event.endpointId,
                        sessionId = currentSession.sessionId,
                        request = payload
                    )
                )
            }

            is ProtocolPayload.FileRejection -> {
                _fileProtocolEvents.tryEmit(
                    FileProtocolEvent.RejectionReceived(
                        fromEndpointId = event.endpointId,
                        sessionId = currentSession.sessionId,
                        rejection = payload
                    )
                )
                relayEnvelopeToOtherPeers(event.endpointId, envelope)
            }

            is ProtocolPayload.FileStreamHeader -> {
                _fileProtocolEvents.tryEmit(
                    FileProtocolEvent.StreamHeaderReceived(
                        fromEndpointId = event.endpointId,
                        sessionId = currentSession.sessionId,
                        header = payload
                    )
                )
            }

            is ProtocolPayload.LeaveNotice -> {
                gracefulLeaveNodeIds.add(payload.nodeId)
                if (payload.isHostClosing && !currentSession.isHost) {
                    hostExplicitlyClosed = true
                    recordSystemMessageInternal(
                        currentSession.sessionId,
                        "${payload.nickname} closed the session."
                    )
                    nearbyTransport.disconnectFromEndpoint(event.endpointId)
                } else if (currentSession.isHost) {
                    nearbyTransport.disconnectFromEndpoint(event.endpointId)
                }
            }
        }
    }

    private suspend fun relayEnvelopeToOtherPeers(
        incomingEndpointId: String,
        envelope: PacketEnvelope
    ) {
        val currentSession = _activeSession.value ?: return
        if (!currentSession.isHost && directPeers.size <= 1) return
        val forwarded = deduplicator.prepareForRelay(envelope) ?: return
        val otherEndpoints = directPeers.keys().toList().filter { it != incomingEndpointId }
        if (otherEndpoints.isNotEmpty()) {
            nearbyTransport.sendBytes(otherEndpoints, ProtocolCodec.encode(forwarded))
        }
    }

    private suspend fun sendSessionHistoryToPeer(
        targetEndpointId: String,
        sessionId: String,
        sinceTimestamp: Long
    ) {
        val safeSince = (sinceTimestamp - 5_000L).coerceAtLeast(0L)
        val recentMessages = chatMessageDao.getMessagesForSync(
            sessionId = sessionId,
            sinceTimestamp = safeSince,
            limit = 150
        ).map { entity ->
            ProtocolPayload.ChatText(
                messageId = entity.messageId,
                senderNodeId = entity.senderNodeId,
                senderNickname = entity.senderNickname,
                content = entity.content,
                timestamp = entity.timestamp
            )
        }

        if (recentMessages.isNotEmpty()) {
            sendProtocolPayloadInternal(
                listOf(targetEndpointId),
                ProtocolPayload.HistorySync(messages = recentMessages)
            )
        }
    }

    private suspend fun rebuildHostParticipantsAndNotify() {
        val session = _activeSession.value ?: return
        if (!session.isHost) return
        val prefs = userPreferencesRepository.userPreferences.first()
        val myNodeId = userPreferencesRepository.ensureNodeId()
        val myNickname = prefs.nickname.ifBlank { session.creatorNickname }
        val now = System.currentTimeMillis()

        val selfParticipant = Participant(
            endpointId = LOCAL_HOST_ENDPOINT_ID,
            nodeId = myNodeId,
            nickname = myNickname,
            isHost = true,
            isSelf = true,
            status = ParticipantConnectionStatus.CONNECTED,
            joinedAt = session.createdAt,
            lastSeenAt = now
        )

        val peerParticipants = directPeers.values
            .sortedBy { it.joinedAt }
            .map { rec ->
                Participant(
                    endpointId = rec.endpointId,
                    nodeId = rec.nodeId,
                    nickname = rec.nickname,
                    isHost = false,
                    isSelf = false,
                    status = ParticipantConnectionStatus.CONNECTED,
                    joinedAt = rec.joinedAt,
                    lastSeenAt = now
                )
            }

        val all = listOf(selfParticipant) + peerParticipants
        _participants.value = all

        val statusLabel = if (peerParticipants.isEmpty()) {
            "Hosting, waiting for participants"
        } else {
            "Hosting (${all.size} connected)"
        }
        serviceController.updateSessionNotification(
            sessionName = session.sessionName,
            statusText = statusLabel
        )
    }

    private suspend fun broadcastAuthoritativeRoster() {
        val session = _activeSession.value ?: return
        if (!session.isHost) return
        val targets = directPeers.keys().toList()
        if (targets.isEmpty()) return

        val dtos = _participants.value.map { p ->
            ParticipantDto(
                endpointId = p.endpointId,
                nodeId = p.nodeId,
                nickname = p.nickname,
                isHost = p.isHost,
                joinedAt = p.joinedAt
            )
        }

        sendProtocolPayloadInternal(
            targets,
            ProtocolPayload.RosterSync(
                sessionId = session.sessionId,
                sessionName = session.sessionName,
                hostNodeId = session.creatorNodeId,
                hostNickname = session.creatorNickname,
                createdAt = session.createdAt,
                participants = dtos
            )
        )
    }

    private fun scheduleHostAdvertisingRefresh() {
        advertiseRefreshJob?.cancel()
        advertiseRefreshJob = scope.launch {
            delay(650)
            val session = _activeSession.value ?: return@launch
            if (!session.isHost || pendingHandshakes.isNotEmpty()) return@launch
            val prefs = userPreferencesRepository.userPreferences.first()
            val myNodeId = userPreferencesRepository.ensureNodeId()
            val myNickname = prefs.nickname.ifBlank { session.creatorNickname }
            val count = _participants.value.count { it.isActivelyConnected }.coerceAtLeast(1)

            val updatedAd = EndpointMetadataCodec.encodeSessionAdvertisement(
                AdvertisedSessionMeta(
                    sessionId = session.sessionId,
                    hostNodeId = myNodeId,
                    participantCount = count,
                    hostNickname = myNickname,
                    sessionName = session.sessionName
                )
            )
            nearbyTransport.stopAdvertising()
            nearbyTransport.startAdvertising(updatedAd)
        }
    }

    private fun startAutoReconnectLoop(session: WifiSession) {
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            var attempt = 0
            while (isActive && !explicitLeaveInProgress && !hostExplicitlyClosed) {
                val latest = _activeSession.value ?: break
                if (latest.isHost || latest.connectionState == SessionConnectionState.CONNECTED) break

                _discoveredSessions.value = emptyList()
                nearbyTransport.stopDiscovery()
                delay(250)
                nearbyTransport.startDiscovery()

                val backoffMs = (4_000L + attempt * 2_000L).coerceAtMost(14_000L)
                delay(backoffMs)

                // If host endpoint is already visible in discoveredSessions and we aren't mid-join, retry
                val match = _discoveredSessions.value.firstOrNull { it.sessionId == session.sessionId }
                if (match != null && pendingJoinTarget == null &&
                    _activeSession.value?.connectionState == SessionConnectionState.RECONNECTING
                ) {
                    attemptSilentReconnectToHost(match)
                }
                attempt++
            }
        }
    }

    private suspend fun attemptSilentReconnectToHost(discovered: DiscoveredSession) {
        val prefs = userPreferencesRepository.userPreferences.first()
        val myNodeId = userPreferencesRepository.ensureNodeId()
        val myNickname = prefs.nickname.ifBlank { "Traveler" }
        pendingJoinTarget = discovered
        val joinMeta = EndpointMetadataCodec.encodeJoinRequest(
            JoinRequestMeta(nodeId = myNodeId, nickname = myNickname)
        )
        val result = nearbyTransport.requestConnection(joinMeta, discovered.endpointId)
        if (result.isFailure) {
            pendingJoinTarget = null
        } else {
            startJoinTimeoutTimer(discovered)
        }
    }

    private suspend fun recordSystemMessageInternal(sessionId: String, content: String) {
        val now = System.currentTimeMillis()
        val entity = ChatMessageEntity(
            messageId = "sys_${UUID.randomUUID()}",
            sessionId = sessionId,
            senderEndpointId = "system",
            senderNodeId = "system",
            senderNickname = "WIFI",
            content = content,
            timestamp = now,
            type = MessageType.SYSTEM_EVENT.name,
            deliveryStatus = DeliveryStatus.DELIVERED.name,
            isFromSelf = false
        )
        chatMessageDao.insertMessageIgnoreDuplicate(entity)
    }

    private fun tearDownTransportInternal() {
        pendingHandshakes.clear()
        directPeers.clear()
        gracefulLeaveNodeIds.clear()
        nearbyTransport.stopAdvertising()
        nearbyTransport.stopDiscovery()
        nearbyTransport.stopAllEndpoints()
        _isDiscovering.value = false
    }

    private fun createEnvelope(
        sessionId: String,
        originNodeId: String,
        payload: ProtocolPayload
    ): PacketEnvelope = PacketEnvelope(
        packetId = UUID.randomUUID().toString(),
        sessionId = sessionId,
        originNodeId = originNodeId,
        ttl = PacketEnvelope.DEFAULT_TTL,
        timestamp = System.currentTimeMillis(),
        payload = payload
    )

    companion object {
        const val LOCAL_HOST_ENDPOINT_ID = "local_host"
        private const val JOIN_TIMEOUT_MS = 20_000L
    }
}
