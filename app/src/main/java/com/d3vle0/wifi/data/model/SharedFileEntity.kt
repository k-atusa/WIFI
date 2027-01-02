package com.d3vle0.wifi.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.d3vle0.wifi.domain.model.SharedFileTransfer
import com.d3vle0.wifi.domain.model.TransferDirection
import com.d3vle0.wifi.domain.model.TransferStatus

@Entity(
    tableName = "shared_files",
    indices = [
        Index(value = ["sessionId", "timestamp"]),
        Index(value = ["payloadId"])
    ]
)
data class SharedFileEntity(
    @PrimaryKey val transferId: String,
    val payloadId: Long?,
    val sessionId: String,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val senderEndpointId: String,
    val senderNodeId: String,
    val senderNickname: String,
    val localFilePath: String?,
    val sourceUri: String?,
    val direction: String,
    val status: String,
    val bytesTransferred: Long,
    val recipientCount: Int,
    val completedRecipients: Int,
    val timestamp: Long,
    val errorMessage: String?
) {
    fun toDomain(): SharedFileTransfer = SharedFileTransfer(
        transferId = transferId,
        payloadId = payloadId,
        sessionId = sessionId,
        fileName = fileName,
        mimeType = mimeType,
        sizeBytes = sizeBytes,
        senderEndpointId = senderEndpointId,
        senderNodeId = senderNodeId,
        senderNickname = senderNickname,
        localFilePath = localFilePath,
        sourceUri = sourceUri,
        direction = runCatching { TransferDirection.valueOf(direction) }.getOrDefault(TransferDirection.INCOMING),
        status = runCatching { TransferStatus.valueOf(status) }.getOrDefault(TransferStatus.FAILED),
        bytesTransferred = bytesTransferred,
        recipientCount = recipientCount,
        completedRecipients = completedRecipients,
        timestamp = timestamp,
        errorMessage = errorMessage
    )
}

fun SharedFileTransfer.toEntity(): SharedFileEntity = SharedFileEntity(
    transferId = transferId,
    payloadId = payloadId,
    sessionId = sessionId,
    fileName = fileName,
    mimeType = mimeType,
    sizeBytes = sizeBytes,
    senderEndpointId = senderEndpointId,
    senderNodeId = senderNodeId,
    senderNickname = senderNickname,
    localFilePath = localFilePath,
    sourceUri = sourceUri,
    direction = direction.name,
    status = status.name,
    bytesTransferred = bytesTransferred,
    recipientCount = recipientCount,
    completedRecipients = completedRecipients,
    timestamp = timestamp,
    errorMessage = errorMessage
)
