package com.d3vle0.wifi.network.nearby

import android.os.ParcelFileDescriptor
import kotlinx.coroutines.flow.SharedFlow
import java.io.File

data class OutgoingFileHandle(
    val payloadId: Long,
    val sendAction: suspend () -> Result<Unit>
)

sealed interface NearbyTransportEvent {
    data class EndpointFound(
        val endpointId: String,
        val endpointName: String,
        val serviceId: String
    ) : NearbyTransportEvent

    data class EndpointLost(
        val endpointId: String
    ) : NearbyTransportEvent

    data class ConnectionInitiated(
        val endpointId: String,
        val endpointName: String,
        val isIncomingConnection: Boolean,
        val authenticationDigits: String
    ) : NearbyTransportEvent

    data class ConnectionEstablished(
        val endpointId: String
    ) : NearbyTransportEvent

    data class ConnectionFailed(
        val endpointId: String,
        val statusCode: Int,
        val statusMessage: String
    ) : NearbyTransportEvent

    data class EndpointDisconnected(
        val endpointId: String
    ) : NearbyTransportEvent

    data class BytesPayloadReceived(
        val endpointId: String,
        val payloadId: Long,
        val bytes: ByteArray
    ) : NearbyTransportEvent

    data class FilePayloadReceived(
        val endpointId: String,
        val payloadId: Long,
        val parcelFileDescriptor: ParcelFileDescriptor?,
        val javaFile: File?
    ) : NearbyTransportEvent

    data class PayloadTransferUpdated(
        val endpointId: String,
        val payloadId: Long,
        val status: TransferUpdateStatus,
        val bytesTransferred: Long,
        val totalBytes: Long
    ) : NearbyTransportEvent
}

enum class TransferUpdateStatus {
    IN_PROGRESS,
    SUCCESS,
    FAILURE,
    CANCELED
}

interface NearbyTransport {
    val events: SharedFlow<NearbyTransportEvent>

    suspend fun startAdvertising(localEndpointName: String): Result<Unit>
    fun stopAdvertising()

    suspend fun startDiscovery(): Result<Unit>
    fun stopDiscovery()

    suspend fun requestConnection(localEndpointName: String, remoteEndpointId: String): Result<Unit>
    suspend fun acceptConnection(endpointId: String): Result<Unit>
    suspend fun rejectConnection(endpointId: String): Result<Unit>

    suspend fun sendBytes(endpointIds: List<String>, bytes: ByteArray): Result<Long>
    fun prepareFilePayload(endpointId: String, file: File): Result<OutgoingFileHandle>
    suspend fun cancelPayload(payloadId: Long): Result<Unit>

    fun disconnectFromEndpoint(endpointId: String)
    fun stopAllEndpoints()
}
