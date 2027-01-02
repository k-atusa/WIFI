package com.d3vle0.wifi.domain.model

enum class MessageType {
    USER_TEXT,
    SYSTEM_EVENT
}

enum class DeliveryStatus {
    SENDING,
    SENT,
    DELIVERED,
    FAILED
}

data class ChatMessage(
    val messageId: String,
    val sessionId: String,
    val senderEndpointId: String,
    val senderNodeId: String,
    val senderNickname: String,
    val content: String,
    val timestamp: Long,
    val type: MessageType,
    val deliveryStatus: DeliveryStatus,
    val isFromSelf: Boolean
)
