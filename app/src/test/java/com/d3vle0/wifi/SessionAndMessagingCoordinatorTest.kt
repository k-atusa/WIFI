package com.d3vle0.wifi

import com.d3vle0.wifi.data.local.db.ChatMessageDao
import com.d3vle0.wifi.data.local.db.SharedFileDao
import com.d3vle0.wifi.data.model.ChatMessageEntity
import com.d3vle0.wifi.data.model.SharedFileEntity
import com.d3vle0.wifi.domain.model.ActiveSessionSnapshot
import com.d3vle0.wifi.domain.model.DeliveryStatus
import com.d3vle0.wifi.domain.model.MessageType
import com.d3vle0.wifi.domain.model.RadioStatus
import com.d3vle0.wifi.domain.model.SessionConnectionState
import com.d3vle0.wifi.domain.model.ThemeMode
import com.d3vle0.wifi.domain.model.UserPreferences
import com.d3vle0.wifi.domain.repository.UserPreferencesRepository
import com.d3vle0.wifi.network.connection.SessionCoordinator
import com.d3vle0.wifi.network.nearby.NearbyTransport
import com.d3vle0.wifi.network.nearby.NearbyTransportEvent
import com.d3vle0.wifi.network.nearby.OutgoingFileHandle
import com.d3vle0.wifi.network.protocol.EndpointMetadataCodec
import com.d3vle0.wifi.network.protocol.JoinRequestMeta
import com.d3vle0.wifi.network.protocol.PacketEnvelope
import com.d3vle0.wifi.network.protocol.ProtocolCodec
import com.d3vle0.wifi.network.protocol.ProtocolPayload
import com.d3vle0.wifi.service.SessionServiceController
import com.d3vle0.wifi.util.RadioStatusProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class SessionAndMessagingCoordinatorTest {

    @Test
    fun `host creates session, accepts multiple participants, relays group chat, deduplicates, and removes disconnected peers`() =
        runTest {
            val testDispatcher = UnconfinedTestDispatcher(testScheduler)
            val transport = FakeNearbyTransport()
            val prefsRepo = FakeUserPreferencesRepository(nickname = "HostAlex", nodeId = "node_host")
            val chatDao = FakeChatMessageDao()
            val fileDao = FakeSharedFileDao()
            val radioProvider = FakeRadioStatusProvider()
            val serviceController = FakeSessionServiceController()

            val coordinator = SessionCoordinator(
                nearbyTransport = transport,
                userPreferencesRepository = prefsRepo,
                chatMessageDao = chatDao,
                sharedFileDao = fileDao,
                radioStateMonitor = radioProvider,
                serviceController = serviceController,
                ioDispatcher = testDispatcher
            )

            // 1. Host creates session
            val created = coordinator.createSession("Cabin 14A").getOrThrow()
            assertEquals("Cabin 14A", created.sessionName)
            assertTrue(created.isHost)
            assertEquals(SessionConnectionState.ADVERTISING, coordinator.activeSession.value?.connectionState)
            assertTrue(serviceController.isRunning)
            assertNotNull(prefsRepo.activeSessionSnapshot.first())

            // 2. Peer B and Peer C join the session
            val joinMetaB = EndpointMetadataCodec.encodeJoinRequest(JoinRequestMeta("node_b", "Sam"))
            val joinMetaC = EndpointMetadataCodec.encodeJoinRequest(JoinRequestMeta("node_c", "Jordan"))

            transport.emit(NearbyTransportEvent.ConnectionInitiated("ep_b", joinMetaB, isIncomingConnection = true, "1234"))
            transport.emit(NearbyTransportEvent.ConnectionEstablished("ep_b"))
            transport.emit(NearbyTransportEvent.ConnectionInitiated("ep_c", joinMetaC, isIncomingConnection = true, "5678"))
            transport.emit(NearbyTransportEvent.ConnectionEstablished("ep_c"))

            assertTrue(transport.acceptedEndpoints.containsAll(listOf("ep_b", "ep_c")))
            assertEquals(3, coordinator.participants.value.size)
            assertEquals(
                setOf("node_host", "node_b", "node_c"),
                coordinator.participants.value.map { it.nodeId }.toSet()
            )

            // 3. Peer B sends a group chat message (plus a duplicate and an out-of-order older message)
            val msgLater = PacketEnvelope(
                packetId = "pkt_msg_2",
                sessionId = created.sessionId,
                originNodeId = "node_b",
                ttl = 3,
                timestamp = 2000L,
                payload = ProtocolPayload.ChatText(
                    messageId = "msg_2",
                    senderNodeId = "node_b",
                    senderNickname = "Sam",
                    content = "Second chronologically",
                    timestamp = 2000L
                )
            )
            val msgEarlier = PacketEnvelope(
                packetId = "pkt_msg_1",
                sessionId = created.sessionId,
                originNodeId = "node_c",
                ttl = 3,
                timestamp = 1500L,
                payload = ProtocolPayload.ChatText(
                    messageId = "msg_1",
                    senderNodeId = "node_c",
                    senderNickname = "Jordan",
                    content = "First chronologically",
                    timestamp = 1500L
                )
            )

            transport.sentPayloads.clear()
            transport.emit(
                NearbyTransportEvent.BytesPayloadReceived("ep_b", 10L, ProtocolCodec.encode(msgLater))
            )
            // Re-emit exact same packetId -> must be deduplicated and NOT relayed twice!
            transport.emit(
                NearbyTransportEvent.BytesPayloadReceived("ep_b", 11L, ProtocolCodec.encode(msgLater))
            )
            // Emit out-of-order earlier message from Peer C
            transport.emit(
                NearbyTransportEvent.BytesPayloadReceived("ep_c", 12L, ProtocolCodec.encode(msgEarlier))
            )

            val userMessages = chatDao.observeMessagesForSession(created.sessionId).first()
                .filter { it.type == MessageType.USER_TEXT.name }

            assertEquals("Duplicate message must be stored once", 2, userMessages.size)
            assertEquals("Out-of-order messages must sort chronologically", "msg_1", userMessages[0].messageId)
            assertEquals("msg_2", userMessages[1].messageId)

            // Verify Host relayed Sam's message to Jordan ("ep_c") with decremented TTL = 2
            val relayedToC = transport.sentPayloads
                .filter { "ep_c" in it.first }
                .mapNotNull { ProtocolCodec.decode(it.second).getOrNull() }
                .filter { (it.payload as? ProtocolPayload.ChatText)?.messageId == "msg_2" }

            assertEquals("Sam's message must be relayed once to Jordan", 1, relayedToC.size)
            assertEquals(2, relayedToC.first().ttl)

            // 4. Host sends message and receives delivery acknowledgment
            val hostSent = coordinator.sendGroupChatMessage("Hello everyone on flight!").getOrThrow()
            val ackFromB = PacketEnvelope(
                packetId = "pkt_ack_1",
                sessionId = created.sessionId,
                originNodeId = "node_b",
                ttl = 3,
                timestamp = 2500L,
                payload = ProtocolPayload.ChatDeliveryAck(
                    messageId = hostSent.messageId,
                    ackFromNodeId = "node_b"
                )
            )
            transport.emit(
                NearbyTransportEvent.BytesPayloadReceived("ep_b", 13L, ProtocolCodec.encode(ackFromB))
            )
            val updatedHostEntity = chatDao.observeMessagesForSession(created.sessionId).first()
                .first { it.messageId == hostSent.messageId }
            assertEquals(DeliveryStatus.DELIVERED.name, updatedHostEntity.deliveryStatus)

            // 5. Peer C disconnects -> immediately removed from active participants list
            transport.emit(NearbyTransportEvent.EndpointDisconnected("ep_c"))
            assertEquals(2, coordinator.participants.value.size)
            assertFalse(coordinator.participants.value.any { it.nodeId == "node_c" })

            // 6. Explicit Leave Session tears down everything cleanly
            coordinator.leaveSession()
            assertNull(coordinator.activeSession.value)
            assertTrue(coordinator.participants.value.isEmpty())
            assertNull(prefsRepo.activeSessionSnapshot.first())
            assertFalse(serviceController.isRunning)
        }
}

// --- Lightweight In-Memory Test Doubles ---

private class FakeNearbyTransport : NearbyTransport {
    private val _events = MutableSharedFlow<NearbyTransportEvent>(extraBufferCapacity = 64)
    override val events: SharedFlow<NearbyTransportEvent> = _events

    val acceptedEndpoints = mutableListOf<String>()
    val sentPayloads = mutableListOf<Pair<List<String>, ByteArray>>()
    private var nextPayloadId = 100L

    fun emit(event: NearbyTransportEvent) {
        _events.tryEmit(event)
    }

    override suspend fun startAdvertising(localEndpointName: String): Result<Unit> = Result.success(Unit)
    override fun stopAdvertising() = Unit
    override suspend fun startDiscovery(): Result<Unit> = Result.success(Unit)
    override fun stopDiscovery() = Unit
    override suspend fun requestConnection(localEndpointName: String, remoteEndpointId: String): Result<Unit> =
        Result.success(Unit)

    override suspend fun acceptConnection(endpointId: String): Result<Unit> {
        acceptedEndpoints += endpointId
        return Result.success(Unit)
    }

    override suspend fun rejectConnection(endpointId: String): Result<Unit> = Result.success(Unit)

    override suspend fun sendBytes(endpointIds: List<String>, bytes: ByteArray): Result<Long> {
        sentPayloads += endpointIds to bytes
        return Result.success(nextPayloadId++)
    }

    override fun prepareFilePayload(endpointId: String, file: File): Result<OutgoingFileHandle> =
        Result.success(OutgoingFileHandle(nextPayloadId++) { Result.success(Unit) })

    override suspend fun cancelPayload(payloadId: Long): Result<Unit> = Result.success(Unit)
    override fun disconnectFromEndpoint(endpointId: String) = Unit
    override fun stopAllEndpoints() = Unit
}

private class FakeUserPreferencesRepository(
    nickname: String,
    nodeId: String
) : UserPreferencesRepository {
    private val prefsState = MutableStateFlow(UserPreferences(nickname = nickname, nodeId = nodeId))
    private val snapshotState = MutableStateFlow<ActiveSessionSnapshot?>(null)

    override val userPreferences: Flow<UserPreferences> = prefsState
    override val activeSessionSnapshot: Flow<ActiveSessionSnapshot?> = snapshotState

    override suspend fun ensureNodeId(): String = prefsState.value.nodeId
    override suspend fun updateNickname(nickname: String) {
        prefsState.update { it.copy(nickname = nickname) }
    }
    override suspend fun updateThemeMode(themeMode: ThemeMode) {
        prefsState.update { it.copy(themeMode = themeMode) }
    }
    override suspend fun updateDynamicColor(enabled: Boolean) {
        prefsState.update { it.copy(dynamicColor = enabled) }
    }
    override suspend fun updateAutoAcceptSmallFiles(enabled: Boolean) {
        prefsState.update { it.copy(autoAcceptSmallFiles = enabled) }
    }
    override suspend fun saveActiveSessionSnapshot(snapshot: ActiveSessionSnapshot) {
        snapshotState.value = snapshot
    }
    override suspend fun clearActiveSessionSnapshot() {
        snapshotState.value = null
    }
}

private class FakeChatMessageDao : ChatMessageDao {
    private val store = MutableStateFlow<Map<String, ChatMessageEntity>>(emptyMap())

    override fun observeMessagesForSession(sessionId: String): Flow<List<ChatMessageEntity>> =
        store.map { map ->
            map.values
                .filter { it.sessionId == sessionId }
                .sortedWith(compareBy<ChatMessageEntity> { it.timestamp }.thenBy { it.messageId })
        }

    override suspend fun insertMessageIgnoreDuplicate(message: ChatMessageEntity): Long {
        if (store.value.containsKey(message.messageId)) return -1L
        store.update { it + (message.messageId to message) }
        return 1L
    }

    override suspend fun insertMessagesIgnoreDuplicates(messages: List<ChatMessageEntity>): List<Long> =
        messages.map { insertMessageIgnoreDuplicate(it) }

    override suspend fun updateDeliveryStatus(messageId: String, status: String) {
        store.update { map ->
            val current = map[messageId] ?: return@update map
            map + (messageId to current.copy(deliveryStatus = status))
        }
    }

    override suspend fun getMessagesForSync(
        sessionId: String,
        sinceTimestamp: Long,
        limit: Int
    ): List<ChatMessageEntity> = store.value.values
        .filter { it.sessionId == sessionId && it.type == "USER_TEXT" && it.timestamp >= sinceTimestamp }
        .sortedWith(compareBy<ChatMessageEntity> { it.timestamp }.thenBy { it.messageId })
        .take(limit)

    override suspend fun getLatestUserMessageTimestamp(sessionId: String): Long =
        store.value.values
            .filter { it.sessionId == sessionId && it.type == "USER_TEXT" }
            .maxOfOrNull { it.timestamp } ?: 0L

    override suspend fun pruneOldMessages(sessionId: String, keepCount: Int) = Unit
}

private class FakeSharedFileDao : SharedFileDao {
    private val store = MutableStateFlow<Map<String, SharedFileEntity>>(emptyMap())

    override fun observeTransfersForSession(sessionId: String): Flow<List<SharedFileEntity>> =
        store.map { map -> map.values.filter { it.sessionId == sessionId } }

    override suspend fun getTransferById(transferId: String): SharedFileEntity? = store.value[transferId]
    override suspend fun getTransferByPayloadId(payloadId: Long): SharedFileEntity? =
        store.value.values.firstOrNull { it.payloadId == payloadId }

    override suspend fun upsertTransfer(transfer: SharedFileEntity) {
        store.update { it + (transfer.transferId to transfer) }
    }

    override suspend fun bindPayloadId(transferId: String, payloadId: Long, status: String) = Unit
    override suspend fun updateProgress(
        transferId: String,
        status: String,
        bytesTransferred: Long,
        recipientCount: Int,
        completedRecipients: Int
    ) = Unit

    override suspend fun updateFinalState(
        transferId: String,
        status: String,
        localFilePath: String?,
        bytesTransferred: Long,
        errorMessage: String?
    ) = Unit

    override suspend fun failInterruptedTransfers(sessionId: String, reason: String) = Unit
}

private class FakeRadioStatusProvider : RadioStatusProvider {
    override val radioStatus: StateFlow<RadioStatus> = MutableStateFlow(RadioStatus())
    override fun refresh(): RadioStatus = radioStatus.value
}

private class FakeSessionServiceController : SessionServiceController {
    var isRunning = false
    override fun ensureForegroundSessionRunning(sessionName: String, statusText: String) {
        isRunning = true
    }
    override fun updateSessionNotification(sessionName: String, statusText: String) = Unit
    override fun notifyFileReceived(senderNickname: String, fileName: String, sessionId: String) = Unit
    override fun notifyIncomingFileOffer(senderNickname: String, fileName: String, sizeLabel: String) = Unit
    override fun stopForegroundSession() {
        isRunning = false
    }
}
