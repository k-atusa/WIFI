package com.d3vle0.wifi.network.protocol

import java.nio.charset.StandardCharsets

data class AdvertisedSessionMeta(
    val sessionId: String,
    val hostNodeId: String,
    val participantCount: Int,
    val hostNickname: String,
    val sessionName: String
)

data class JoinRequestMeta(
    val nodeId: String,
    val nickname: String
)

/**
 * Encodes and decodes compact session discovery metadata inside Nearby Connections'
 * endpointName field, keeping the total UTF-8 byte footprint strictly under the
 * 131-byte BLE/Wi-Fi Direct advertisement ceiling (target <= 116 bytes).
 */
object EndpointMetadataCodec {
    private const val SESSION_PREFIX = "WF1"
    private const val JOIN_PREFIX = "WFJ1"
    private const val DELIMITER = '|'

    fun encodeSessionAdvertisement(meta: AdvertisedSessionMeta): String {
        val cleanSessionId = sanitizeToken(meta.sessionId, maxBytes = 16)
        val cleanHostNodeId = sanitizeToken(meta.hostNodeId, maxBytes = 16)
        val count = meta.participantCount.coerceAtLeast(1)
        val cleanNickname = sanitizeToken(meta.hostNickname, maxBytes = 24)
        val cleanSessionName = sanitizeToken(meta.sessionName, maxBytes = 44)
        return listOf(
            SESSION_PREFIX,
            cleanSessionId,
            cleanHostNodeId,
            count.toString(),
            cleanNickname,
            cleanSessionName
        ).joinToString(DELIMITER.toString())
    }

    fun decodeSessionAdvertisement(endpointName: String): AdvertisedSessionMeta? {
        val parts = endpointName.split(DELIMITER, limit = 6)
        if (parts.size != 6 || parts[0] != SESSION_PREFIX) return null
        val sessionId = parts[1].trim()
        val hostNodeId = parts[2].trim()
        val count = parts[3].toIntOrNull()?.coerceAtLeast(1) ?: 1
        val hostNickname = parts[4].trim()
        val sessionName = parts[5].trim()
        if (sessionId.isEmpty() || hostNickname.isEmpty() || sessionName.isEmpty()) return null
        return AdvertisedSessionMeta(
            sessionId = sessionId,
            hostNodeId = hostNodeId.ifEmpty { sessionId },
            participantCount = count,
            hostNickname = hostNickname,
            sessionName = sessionName
        )
    }

    fun encodeJoinRequest(meta: JoinRequestMeta): String {
        val cleanNodeId = sanitizeToken(meta.nodeId, maxBytes = 16)
        val cleanNickname = sanitizeToken(meta.nickname, maxBytes = 32)
        return listOf(JOIN_PREFIX, cleanNodeId, cleanNickname).joinToString(DELIMITER.toString())
    }

    fun decodeJoinRequest(endpointName: String): JoinRequestMeta {
        val parts = endpointName.split(DELIMITER, limit = 3)
        if (parts.size == 3 && parts[0] == JOIN_PREFIX) {
            return JoinRequestMeta(
                nodeId = parts[1].trim().ifEmpty { "peer" },
                nickname = parts[2].trim().ifEmpty { "Guest" }
            )
        }
        return JoinRequestMeta(
            nodeId = "peer",
            nickname = sanitizeToken(endpointName, maxBytes = 24).ifEmpty { "Guest" }
        )
    }

    fun sanitizeToken(raw: String, maxBytes: Int): String {
        val cleaned = raw
            .replace(DELIMITER, ' ')
            .replace(Regex("[\\r\\n\\t]"), " ")
            .trim()
        return truncateUtf8Bytes(cleaned, maxBytes)
    }

    /**
     * Truncates a string so its UTF-8 byte length never exceeds [maxBytes],
     * without splitting multi-byte characters or surrogate pairs.
     */
    fun truncateUtf8Bytes(input: String, maxBytes: Int): String {
        if (maxBytes <= 0 || input.isEmpty()) return ""
        val fullBytes = input.toByteArray(StandardCharsets.UTF_8)
        if (fullBytes.size <= maxBytes) return input

        val builder = StringBuilder()
        var usedBytes = 0
        var index = 0
        while (index < input.length) {
            val codePoint = input.codePointAt(index)
            val charCount = Character.charCount(codePoint)
            val chunk = input.substring(index, index + charCount)
            val chunkBytes = chunk.toByteArray(StandardCharsets.UTF_8).size
            if (usedBytes + chunkBytes > maxBytes) break
            builder.append(chunk)
            usedBytes += chunkBytes
            index += charCount
        }
        return builder.toString().trim()
    }
}
