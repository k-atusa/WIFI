package com.d3vle0.wifi.network.protocol

/**
 * Bounded LRU deduplicator for packet IDs and message IDs.
 *
 * Ensures idempotent packet processing and loop-free multi-hop relaying across
 * coordinator-routed or hybrid P2P_CLUSTER topologies.
 */
class PacketDeduplicator(
    private val maxEntries: Int = 4096
) {
    private val seenIds = object : LinkedHashMap<String, Boolean>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean {
            return size > maxEntries
        }
    }

    /**
     * Marks [id] as seen. Returns `true` if [id] is new and has NOT been seen before,
     * or `false` if [id] is a duplicate (while refreshing its LRU recency via [LinkedHashMap.get]).
     */
    @Synchronized
    fun markIfNew(id: String): Boolean {
        if (id.isBlank()) return false
        if (seenIds[id] != null) return false
        seenIds[id] = true
        return true
    }

    @Synchronized
    fun hasSeen(id: String): Boolean = seenIds[id] != null

    @Synchronized
    fun clear() {
        seenIds.clear()
    }

    /**
     * Prepares an envelope for forwarding to adjacent peers if its TTL permits another hop.
     */
    fun prepareForRelay(envelope: PacketEnvelope): PacketEnvelope? {
        if (envelope.ttl <= 1) return null
        return envelope.copy(ttl = envelope.ttl - 1)
    }
}
