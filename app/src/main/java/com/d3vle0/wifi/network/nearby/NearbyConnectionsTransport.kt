package com.d3vle0.wifi.network.nearby

import android.content.Context
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionsClient
import com.google.android.gms.nearby.connection.ConnectionsStatusCodes
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy
import com.d3vle0.wifi.network.protocol.ProtocolCodec
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.tasks.await
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Production Google Play Services Nearby Connections implementation using [Strategy.P2P_CLUSTER].
 *
 * `P2P_CLUSTER` supports simultaneous advertising and discovery over Bluetooth Classic, BLE,
 * and local Wi-Fi Direct / Hotspot upgrades without requiring any internet access or router.
 */
@Singleton
class NearbyConnectionsTransport @Inject constructor(
    @ApplicationContext context: Context
) : NearbyTransport {

    private val connectionsClient: ConnectionsClient = Nearby.getConnectionsClient(context)
    private val strategy: Strategy = Strategy.P2P_CLUSTER

    private val _events = MutableSharedFlow<NearbyTransportEvent>(
        replay = 0,
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.SUSPEND
    )
    override val events: SharedFlow<NearbyTransportEvent> = _events.asSharedFlow()

    private val payloadCallback = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            when (payload.type) {
                Payload.Type.BYTES -> {
                    val bytes = payload.asBytes() ?: return
                    _events.tryEmit(
                        NearbyTransportEvent.BytesPayloadReceived(
                            endpointId = endpointId,
                            payloadId = payload.id,
                            bytes = bytes
                        )
                    )
                }
                Payload.Type.FILE -> {
                    val payloadFile = payload.asFile()
                    @Suppress("DEPRECATION")
                    val legacyJavaFile = runCatching { payloadFile?.asJavaFile() }.getOrNull()
                    _events.tryEmit(
                        NearbyTransportEvent.FilePayloadReceived(
                            endpointId = endpointId,
                            payloadId = payload.id,
                            parcelFileDescriptor = payloadFile?.asParcelFileDescriptor(),
                            javaFile = legacyJavaFile
                        )
                    )
                }
                else -> Unit
            }
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) {
            val mappedStatus = when (update.status) {
                PayloadTransferUpdate.Status.IN_PROGRESS -> TransferUpdateStatus.IN_PROGRESS
                PayloadTransferUpdate.Status.SUCCESS -> TransferUpdateStatus.SUCCESS
                PayloadTransferUpdate.Status.CANCELED -> TransferUpdateStatus.CANCELED
                else -> TransferUpdateStatus.FAILURE
            }
            _events.tryEmit(
                NearbyTransportEvent.PayloadTransferUpdated(
                    endpointId = endpointId,
                    payloadId = update.payloadId,
                    status = mappedStatus,
                    bytesTransferred = update.bytesTransferred,
                    totalBytes = update.totalBytes
                )
            )
        }
    }

    private val connectionLifecycleCallback = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
            _events.tryEmit(
                NearbyTransportEvent.ConnectionInitiated(
                    endpointId = endpointId,
                    endpointName = info.endpointName,
                    isIncomingConnection = info.isIncomingConnection,
                    authenticationDigits = info.authenticationDigits
                )
            )
        }

        override fun onConnectionResult(endpointId: String, resolution: ConnectionResolution) {
            if (resolution.status.isSuccess ||
                resolution.status.statusCode == ConnectionsStatusCodes.STATUS_OK
            ) {
                _events.tryEmit(NearbyTransportEvent.ConnectionEstablished(endpointId))
            } else {
                _events.tryEmit(
                    NearbyTransportEvent.ConnectionFailed(
                        endpointId = endpointId,
                        statusCode = resolution.status.statusCode,
                        statusMessage = ConnectionsStatusCodes.getStatusCodeString(
                            resolution.status.statusCode
                        )
                    )
                )
            }
        }

        override fun onDisconnected(endpointId: String) {
            _events.tryEmit(NearbyTransportEvent.EndpointDisconnected(endpointId))
        }
    }

    private val endpointDiscoveryCallback = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            _events.tryEmit(
                NearbyTransportEvent.EndpointFound(
                    endpointId = endpointId,
                    endpointName = info.endpointName,
                    serviceId = info.serviceId
                )
            )
        }

        override fun onEndpointLost(endpointId: String) {
            _events.tryEmit(NearbyTransportEvent.EndpointLost(endpointId))
        }
    }

    override suspend fun startAdvertising(localEndpointName: String): Result<Unit> {
        val options = AdvertisingOptions.Builder()
            .setStrategy(strategy)
            .build()
        return runCatching {
            try {
                connectionsClient.startAdvertising(
                    localEndpointName,
                    ProtocolCodec.SERVICE_ID,
                    connectionLifecycleCallback,
                    options
                ).await()
            } catch (e: ApiException) {
                if (e.statusCode == ConnectionsStatusCodes.STATUS_ALREADY_ADVERTISING) {
                    connectionsClient.stopAdvertising()
                    connectionsClient.startAdvertising(
                        localEndpointName,
                        ProtocolCodec.SERVICE_ID,
                        connectionLifecycleCallback,
                        options
                    ).await()
                } else {
                    throw e
                }
            }
            Unit
        }
    }

    override fun stopAdvertising() {
        runCatching { connectionsClient.stopAdvertising() }
    }

    override suspend fun startDiscovery(): Result<Unit> {
        val options = DiscoveryOptions.Builder()
            .setStrategy(strategy)
            .build()
        return runCatching {
            try {
                connectionsClient.startDiscovery(
                    ProtocolCodec.SERVICE_ID,
                    endpointDiscoveryCallback,
                    options
                ).await()
            } catch (e: ApiException) {
                if (e.statusCode != ConnectionsStatusCodes.STATUS_ALREADY_DISCOVERING) {
                    throw e
                }
            }
            Unit
        }
    }

    override fun stopDiscovery() {
        runCatching { connectionsClient.stopDiscovery() }
    }

    override suspend fun requestConnection(
        localEndpointName: String,
        remoteEndpointId: String
    ): Result<Unit> = runCatching {
        try {
            connectionsClient.requestConnection(
                localEndpointName,
                remoteEndpointId,
                connectionLifecycleCallback
            ).await()
        } catch (e: ApiException) {
            if (e.statusCode != ConnectionsStatusCodes.STATUS_ALREADY_CONNECTED_TO_ENDPOINT) {
                throw e
            }
        }
        Unit
    }

    override suspend fun acceptConnection(endpointId: String): Result<Unit> = runCatching {
        connectionsClient.acceptConnection(endpointId, payloadCallback).await()
        Unit
    }

    override suspend fun rejectConnection(endpointId: String): Result<Unit> = runCatching {
        connectionsClient.rejectConnection(endpointId).await()
        Unit
    }

    override suspend fun sendBytes(endpointIds: List<String>, bytes: ByteArray): Result<Long> =
        runCatching {
            if (endpointIds.isEmpty()) return@runCatching -1L
            val payload = Payload.fromBytes(bytes)
            connectionsClient.sendPayload(endpointIds, payload).await()
            payload.id
        }

    override fun prepareFilePayload(endpointId: String, file: File): Result<OutgoingFileHandle> =
        runCatching {
            val payload = Payload.fromFile(file)
            OutgoingFileHandle(
                payloadId = payload.id,
                sendAction = {
                    runCatching {
                        connectionsClient.sendPayload(endpointId, payload).await()
                        Unit
                    }
                }
            )
        }

    override suspend fun cancelPayload(payloadId: Long): Result<Unit> = runCatching {
        connectionsClient.cancelPayload(payloadId).await()
        Unit
    }

    override fun disconnectFromEndpoint(endpointId: String) {
        runCatching { connectionsClient.disconnectFromEndpoint(endpointId) }
    }

    override fun stopAllEndpoints() {
        runCatching { connectionsClient.stopAllEndpoints() }
    }
}
