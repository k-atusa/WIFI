package com.d3vle0.wifi.domain.model

enum class TransferDirection {
    OUTGOING,
    INCOMING
}

enum class TransferStatus {
    AWAITING_ACCEPTANCE,
    QUEUED,
    IN_PROGRESS,
    COMPLETED,
    FAILED,
    CANCELED,
    REJECTED
}

data class SharedFileTransfer(
    val transferId: String,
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
    val direction: TransferDirection,
    val status: TransferStatus,
    val bytesTransferred: Long,
    val recipientCount: Int = 0,
    val completedRecipients: Int = 0,
    val timestamp: Long,
    val errorMessage: String? = null
) {
    val progressFraction: Float
        get() = when {
            status == TransferStatus.COMPLETED -> 1f
            sizeBytes <= 0L -> 0f
            else -> (bytesTransferred.toFloat() / sizeBytes.toFloat()).coerceIn(0f, 1f)
        }

    val isAwaitingUserReview: Boolean
        get() = direction == TransferDirection.INCOMING && status == TransferStatus.AWAITING_ACCEPTANCE

    val canCancel: Boolean
        get() = status == TransferStatus.QUEUED || status == TransferStatus.IN_PROGRESS

    val canRetry: Boolean
        get() = status == TransferStatus.FAILED || status == TransferStatus.CANCELED

    val canOpenOrShare: Boolean
        get() = status == TransferStatus.COMPLETED && !localFilePath.isNullOrBlank()
}
