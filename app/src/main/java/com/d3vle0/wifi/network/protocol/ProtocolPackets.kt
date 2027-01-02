package com.d3vle0.wifi.network.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Transport-agnostic packet envelope transmitted over Nearby Connections BYTES payloads.
 *
 * Includes [packetId] and [ttl] so the protocol natively operates over a coordinator-relayed
 * cluster today while supporting multi-hop mesh forwarding without duplicate delivery loops.
 */
@Serializable
data class PacketEnvelope(
    val packetId: String,
    val sessionId: String,
    val originNodeId: String,
    val ttl: Int = DEFAULT_TTL,
    val timestamp: Long,
    val payload: ProtocolPayload
) {
    companion object {
        const val DEFAULT_TTL = 3
    }
}

@Serializable
sealed interface ProtocolPayload {

    @Serializable
    @SerialName("hello")
    data class Hello(
        val nodeId: String,
        val nickname: String,
        val lastMessageTimestamp: Long
    ) : ProtocolPayload

    @Serializable
    @SerialName("nickname_updated")
    data class NicknameUpdated(
        val nodeId: String,
        val nickname: String
    ) : ProtocolPayload

    @Serializable
    @SerialName("roster_sync")
    data class RosterSync(
        val sessionId: String,
        val sessionName: String,
        val hostNodeId: String,
        val hostNickname: String,
        val createdAt: Long,
        val participants: List<ParticipantDto>
    ) : ProtocolPayload

    @Serializable
    @SerialName("chat_text")
    data class ChatText(
        val messageId: String,
        val senderNodeId: String,
        val senderNickname: String,
        val content: String,
        val timestamp: Long
    ) : ProtocolPayload

    @Serializable
    @SerialName("chat_ack")
    data class ChatDeliveryAck(
        val messageId: String,
        val ackFromNodeId: String
    ) : ProtocolPayload

    @Serializable
    @SerialName("history_sync")
    data class HistorySync(
        val messages: List<ChatText>,
        val recentFileOffers: List<FileOffer> = emptyList()
    ) : ProtocolPayload

    @Serializable
    @SerialName("file_offer")
    data class FileOffer(
        val transferId: String,
        val senderNodeId: String,
        val senderNickname: String,
        val fileName: String,
        val mimeType: String,
        val sizeBytes: Long,
        val timestamp: Long
    ) : ProtocolPayload

    @Serializable
    @SerialName("file_accept")
    data class FileAcceptRequest(
        val transferId: String,
        val requesterNodeId: String,
        val requesterNickname: String,
        val forRelayOnly: Boolean = false
    ) : ProtocolPayload

    @Serializable
    @SerialName("file_reject")
    data class FileRejection(
        val transferId: String,
        val responderNodeId: String
    ) : ProtocolPayload

    @Serializable
    @SerialName("file_stream_header")
    data class FileStreamHeader(
        val transferId: String,
        val filePayloadId: Long,
        val senderNodeId: String,
        val targetNodeId: String,
        val fileName: String,
        val mimeType: String,
        val sizeBytes: Long,
        val isRelayHop: Boolean = false
    ) : ProtocolPayload

    @Serializable
    @SerialName("leave_notice")
    data class LeaveNotice(
        val nodeId: String,
        val nickname: String,
        val isHostClosing: Boolean = false
    ) : ProtocolPayload
}

@Serializable
data class ParticipantDto(
    val endpointId: String,
    val nodeId: String,
    val nickname: String,
    val isHost: Boolean,
    val joinedAt: Long
)
