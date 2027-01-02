package com.d3vle0.wifi.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.d3vle0.wifi.domain.model.ChatMessage
import com.d3vle0.wifi.domain.model.DeliveryStatus
import com.d3vle0.wifi.domain.model.MessageType

@Entity(
    tableName = "chat_messages",
    indices = [
        Index(value = ["sessionId", "timestamp"])
    ]
)
data class ChatMessageEntity(
    @PrimaryKey val messageId: String,
    val sessionId: String,
    val senderEndpointId: String,
    val senderNodeId: String,
    val senderNickname: String,
    val content: String,
    val timestamp: Long,
    val type: String,
    val deliveryStatus: String,
    val isFromSelf: Boolean
) {
    fun toDomain(): ChatMessage = ChatMessage(
        messageId = messageId,
        sessionId = sessionId,
        senderEndpointId = senderEndpointId,
        senderNodeId = senderNodeId,
        senderNickname = senderNickname,
        content = content,
        timestamp = timestamp,
        type = runCatching { MessageType.valueOf(type) }.getOrDefault(MessageType.USER_TEXT),
        deliveryStatus = runCatching { DeliveryStatus.valueOf(deliveryStatus) }.getOrDefault(DeliveryStatus.SENT),
        isFromSelf = isFromSelf
    )
}

fun ChatMessage.toEntity(): ChatMessageEntity = ChatMessageEntity(
    messageId = messageId,
    sessionId = sessionId,
    senderEndpointId = senderEndpointId,
    senderNodeId = senderNodeId,
    senderNickname = senderNickname,
    content = content,
    timestamp = timestamp,
    type = type.name,
    deliveryStatus = deliveryStatus.name,
    isFromSelf = isFromSelf
)
