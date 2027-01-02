package com.d3vle0.wifi.network.protocol

import kotlinx.serialization.json.Json
import java.nio.charset.StandardCharsets

object ProtocolCodec {
    const val SERVICE_ID = "com.d3vle0.wifi.nearby.cluster.v1"

    val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
        classDiscriminator = "packet_type"
    }

    fun encode(envelope: PacketEnvelope): ByteArray {
        val rawJson = json.encodeToString(PacketEnvelope.serializer(), envelope)
        return rawJson.toByteArray(StandardCharsets.UTF_8)
    }

    fun decode(bytes: ByteArray): Result<PacketEnvelope> = runCatching {
        val rawJson = String(bytes, StandardCharsets.UTF_8)
        json.decodeFromString(PacketEnvelope.serializer(), rawJson)
    }
}
