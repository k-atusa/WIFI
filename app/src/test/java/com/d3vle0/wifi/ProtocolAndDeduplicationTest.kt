package com.d3vle0.wifi

import com.d3vle0.wifi.network.protocol.AdvertisedSessionMeta
import com.d3vle0.wifi.network.protocol.EndpointMetadataCodec
import com.d3vle0.wifi.network.protocol.JoinRequestMeta
import com.d3vle0.wifi.network.protocol.PacketDeduplicator
import com.d3vle0.wifi.network.protocol.PacketEnvelope
import com.d3vle0.wifi.network.protocol.ParticipantDto
import com.d3vle0.wifi.network.protocol.ProtocolCodec
import com.d3vle0.wifi.network.protocol.ProtocolPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets

class ProtocolAndDeduplicationTest {

    @Test
    fun `session advertisement encodes and decodes metadata accurately`() {
        val original = AdvertisedSessionMeta(
            sessionId = "ab12cd34ef56",
            hostNodeId = "node98765432",
            participantCount = 4,
            hostNickname = "Captain Alex",
            sessionName = "Flight KE081 Cabin"
        )
        val encoded = EndpointMetadataCodec.encodeSessionAdvertisement(original)
        assertTrue(
            "Advertisement must stay well within Nearby 131-byte limit",
            encoded.toByteArray(StandardCharsets.UTF_8).size <= 131
        )

        val decoded = EndpointMetadataCodec.decodeSessionAdvertisement(encoded)
        assertNotNull(decoded)
        assertEquals(original.sessionId, decoded?.sessionId)
        assertEquals(original.hostNodeId, decoded?.hostNodeId)
        assertEquals(4, decoded?.participantCount)
        assertEquals("Captain Alex", decoded?.hostNickname)
        assertEquals("Flight KE081 Cabin", decoded?.sessionName)
    }

    @Test
    fun `utf8 byte truncation preserves multi-byte characters without exceeding limit`() {
        val multiByteInput = "✈️항공편오프라인채팅방🚀🌟🎉친구들과함께하는여행"
        val truncated = EndpointMetadataCodec.truncateUtf8Bytes(multiByteInput, maxBytes = 32)
        val bytes = truncated.toByteArray(StandardCharsets.UTF_8)

        assertTrue("UTF-8 byte size (${bytes.size}) must be <= 32", bytes.size <= 32)
        assertFalse("Must not contain Unicode replacement char", truncated.contains('\uFFFD'))
    }

    @Test
    fun `join request sanitizes delimiter characters safely`() {
        val encoded = EndpointMetadataCodec.encodeJoinRequest(
            JoinRequestMeta(nodeId = "node_01", nickname = "Jordan|Seat12B")
        )
        val decoded = EndpointMetadataCodec.decodeJoinRequest(encoded)
        assertEquals("node_01", decoded.nodeId)
        assertEquals("Jordan Seat12B", decoded.nickname)
    }

    @Test
    fun `protocol codec round-trips all packet types cleanly`() {
        val payloads = listOf(
            ProtocolPayload.Hello("n1", "Alex", 1000L),
            ProtocolPayload.NicknameUpdated("n1", "Alex 14A"),
            ProtocolPayload.RosterSync(
                sessionId = "s1",
                sessionName = "Cabin",
                hostNodeId = "n1",
                hostNickname = "Alex",
                createdAt = 500L,
                participants = listOf(
                    ParticipantDto("ep1", "n1", "Alex", isHost = true, joinedAt = 500L),
                    ParticipantDto("ep2", "n2", "Sam", isHost = false, joinedAt = 600L)
                )
            ),
            ProtocolPayload.ChatText("m1", "n2", "Sam", "Hello\noffline world!", 700L),
            ProtocolPayload.ChatDeliveryAck("m1", "n1"),
            ProtocolPayload.HistorySync(
                messages = listOf(ProtocolPayload.ChatText("m0", "n1", "Alex", "Welcome!", 550L)),
                recentFileOffers = listOf(
                    ProtocolPayload.FileOffer("t1", "n1", "Alex", "map.pdf", "application/pdf", 2048L, 560L)
                )
            ),
            ProtocolPayload.FileAcceptRequest("t1", "n2", "Sam", forRelayOnly = false),
            ProtocolPayload.FileStreamHeader("t1", 998877L, "n1", "n2", "map.pdf", "application/pdf", 2048L),
            ProtocolPayload.LeaveNotice("n2", "Sam", isHostClosing = false)
        )

        payloads.forEachIndexed { idx, payload ->
            val env = PacketEnvelope(
                packetId = "pkt_$idx",
                sessionId = "sess_1",
                originNodeId = "n1",
                ttl = 3,
                timestamp = 123456789L,
                payload = payload
            )
            val bytes = ProtocolCodec.encode(env)
            val decoded = ProtocolCodec.decode(bytes).getOrThrow()
            assertEquals(env, decoded)
        }
    }

    @Test
    fun `packet deduplicator suppresses duplicates, evicts oldest LRU, and decrements TTL`() {
        val dedup = PacketDeduplicator(maxEntries = 3)

        assertTrue(dedup.markIfNew("p1"))
        assertFalse("Duplicate packet must be rejected", dedup.markIfNew("p1"))
        assertTrue(dedup.markIfNew("p2"))
        assertTrue(dedup.markIfNew("p3"))

        // Touch p1 so p2 becomes least-recently used
        assertTrue(dedup.hasSeen("p1"))
        assertTrue(dedup.markIfNew("p4"))
        assertFalse("p2 should have been evicted by LRU bound", dedup.hasSeen("p2"))

        val ttl2 = PacketEnvelope(
            packetId = "relay1",
            sessionId = "s1",
            originNodeId = "n1",
            ttl = 2,
            timestamp = 100L,
            payload = ProtocolPayload.ChatDeliveryAck("m1", "n2")
        )
        val hop1 = dedup.prepareForRelay(ttl2)
        assertNotNull(hop1)
        assertEquals(1, hop1?.ttl)
        assertNull("TTL=1 packet must not be relayed further", dedup.prepareForRelay(hop1!!))
    }
}
