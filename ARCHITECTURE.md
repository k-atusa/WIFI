# WIFI Networking Architecture & Known Limitations

## 1. Transport Layer: Google Nearby Connections (`Strategy.P2P_CLUSTER`)

WIFI uses Google Play Services **Nearby Connections** with `Strategy.P2P_CLUSTER`:

- **Radio Negotiation:** `P2P_CLUSTER` discovers peers using Bluetooth Low Energy (BLE) and Bluetooth Classic beacons, establishes an initial encrypted peer link, and automatically upgrades high-volume transfers (such as `Payload.fromFile`) to local high-bandwidth Wi-Fi Direct / Hotspot transports without requiring an external Wi-Fi router or internet access.
- **Strict Offline Isolation:** WIFI does not declare `android.permission.INTERNET`, uses no cloud services, and performs all peer discovery, framing, and storage locally on the device.

---

## 2. Actual Connection Topology: Coordinator-Relayed Cluster (Mesh-Ready Packet Layer)

### Why Nearby Connections Is Not an Automatic Full Mesh
Although `Strategy.P2P_CLUSTER` permits M-to-N physical connections (simultaneous advertising and discovery), Nearby Connections itself **only delivers payloads across direct 1-hop endpoints**:
- `sendPayload(endpointIds, payload)` does **not** route packets across multi-hop peers.
- Nearby Connections does **not** maintain a shared group participant roster, assign stable identities across reconnections, deduplicate broadcast packets, or synchronize chat history.

### WIFI's Topology Design
WIFI implements a **Coordinator-Relayed Cluster** over `P2P_CLUSTER`, paired with a **Mesh-Compatible Packet Envelope**:

```text
          [ Joiner B ]
               │  (Direct Nearby P2P_CLUSTER link)
               ▼
          [ Host A ]  ◄────►  [ Joiner C ]
               ▲
               │
          [ Joiner D ]
```

1. **Compact Session Advertisement (`EndpointMetadataCodec`):**
   - Host A advertises under service ID `com.d3vle0.wifi.nearby.cluster.v1` using a UTF-8 byte-bounded `endpointName` (`<= 116 bytes`, safely under the 131-byte BLE/Wi-Fi Direct ceiling):
     `WF1|<sessionId>|<hostNodeId>|<participantCount>|<hostNickname>|<sessionName>`
   - Multi-byte Unicode characters (emojis, CJK) are truncated on code-point boundaries so advertisements never fail or corrupt UTF-8 sequences.
2. **Device Identification (`endpointId` + `nodeId`, Never Nickname):**
   - Physical links are addressed by Nearby's internal `endpointId`.
   - Logical session participants are identified by a randomly generated 12-character device `nodeId` persisted locally in DataStore.
   - Two participants can use identical nicknames without any collision in roster state, chat attribution, or file transfers. When a peer reconnects with a newly rotated Nearby `endpointId`, its `nodeId` cleanly replaces any stale direct link.
3. **Mesh-Ready Packet Envelope (`PacketEnvelope` + `PacketDeduplicator`):**
   - Every control and chat payload is serialized via `kotlinx.serialization` JSON inside `Payload.fromBytes`:
     - `packetId` (UUID), `sessionId`, `originNodeId`, `ttl` (default `3`), `timestamp`, and polymorphic `ProtocolPayload`.
   - Every node runs an LRU `PacketDeduplicator` (`maxEntries = 4096`) and decrements `ttl` before relaying packets to adjacent peers (`E_out != E_in`).
   - Today, Host A relays packets between Joiners B, C, and D (`ttl: 3 -> 2`). Because loop prevention (`packetId` LRU) and TTL bounding are already built into the envelope processor, migrating to opportunistic peer-to-peer mesh links in the future requires only initiating additional inter-peer `requestConnection` links without changing the message or deduplication protocol.

---

## 3. Group Chat Synchronization Protocol

1. **Real-Time Broadcast & Relay:**
   - Outgoing messages generate a UUID `messageId`, persist immediately in Room (`chat_messages`), and transmit `ProtocolPayload.ChatText` to connected peers.
   - The Host persists the message (`OnConflictStrategy.IGNORE` on primary key `messageId`) and relays the envelope to all other connected endpoints.
   - Recipients return `ProtocolPayload.ChatDeliveryAck`, upgrading the sender's local delivery state from `SENT` to `DELIVERED`.
2. **Out-of-Order & Duplicate Handling:**
   - Duplicate packets are dropped at both the in-memory `PacketDeduplicator` layer and Room's primary-key `IGNORE` constraint.
   - Messages are queried with `ORDER BY timestamp ASC, messageId ASC`, ensuring deterministic chronological display even if packets arrive out of order.
3. **Join & Reconnect History Synchronization:**
   - Upon establishing or re-establishing a connection, a client sends `ProtocolPayload.Hello(nodeId, nickname, lastMessageTimestamp)`.
   - The Host responds with `RosterSync` (authoritative connected participant list) and `HistorySync` containing up to 150 recent user messages since `(lastMessageTimestamp - 5s)` (allowing clock skew overlap safely absorbed by `messageId` deduplication).

---

## 4. Group File Sharing & Multi-Hop File Relay

Nearby Connections transfers large files efficiently via `Payload.fromFile`, which streams chunks directly from a `ParcelFileDescriptor` without loading the entire file into heap memory.

WIFI implements true **any-to-all group file sharing**:

1. **Offer & User Review:**
   - When any participant picks a file via SAF (`OpenDocument`), `FileStorageHelper` inspects metadata, checks free disk space (`StatFs` + 10 MB safety reserve), stages the file in `filesDir/shared_staging/`, and broadcasts a lightweight `FileOffer` packet to all session participants.
   - Recipients see the file name, size, category, and sender nickname and must explicitly tap **Accept** (unless they opted into *Auto-Accept Files Under 10 MB* in Settings). Received files are **never** automatically opened or executed.
2. **One-to-Many Direct Streaming:**
   - For each accepting direct peer, the sender prepares an independent `Payload.fromFile` handle, sends `FileStreamHeader(transferId, filePayloadId, ...)` so the receiver deterministically binds `payloadId -> transferId` before bytes arrive, and streams the file payload.
3. **Coordinator Store-and-Forward Relay (Joiner -> Joiner):**
   - If Joiner B shares a file and Joiner C (connected via Host A) accepts it, Host A checks whether it already holds a local or cached copy of `transferId`.
   - If not yet cached, Host A pulls the `Payload.fromFile` stream once from Joiner B into `cacheDir/relay_files/` and automatically fans out `Payload.fromFile` streams to every subscribed downstream joiner.
4. **Scoped Storage Safety:**
   - Incoming `Payload.Type.FILE` payloads are copied from `payload.asFile()?.asParcelFileDescriptor()` into `filesDir/received_files/` with automatic duplicate-name resolution (`report.pdf` -> `report (1).pdf`), avoiding Android 11+ Scoped Storage path restrictions on deprecated `asJavaFile()` paths.

---

## 5. Persistent Session Lifecycle & Background Execution

- **Independent Foreground Service (`WifiSessionService`):**
  - Declared with `android:foregroundServiceType="connectedDevice"` and `FOREGROUND_SERVICE_CONNECTED_DEVICE` + `CHANGE_WIFI_STATE` + runtime Bluetooth permissions per Android 14+ requirements.
  - Holds a bounded `PARTIAL_WAKE_LOCK` while a session is active so incoming messages and file transfers continue while the screen is off or locked.
  - `SessionCoordinator` is `@Singleton`-scoped in the application process rather than tied to `MainActivity` or any `ViewModel`. Activity rotation, theme changes, pressing Back (`moveTaskToBack(true)`), or switching apps never disconnects the session.
- **Explicit Shutdown vs. Process-Death Recovery:**
  - Normal shutdown occurs **only** when the user explicitly taps **Leave Session** (in the top bar, Settings, or persistent notification action), which broadcasts `LeaveNotice`, clears the persisted `ActiveSessionSnapshot`, disconnects all Nearby endpoints, and stops the Foreground Service.
  - If Android reclaims the process under extreme memory pressure (`START_STICKY` or next app launch), `attemptSessionRecoveryIfNeeded()` reads `ActiveSessionSnapshot` from DataStore, restores local Room chat/file history, and resumes advertising (if Host) or exponential-backoff discovery/reconnection (if Client).

---

## 6. Permissions Matrix by Android Version

| Android Version | Runtime Permissions Requested | Notes |
|---|---|---|
| **Android 13+ (API 33+)** | `BLUETOOTH_SCAN`, `BLUETOOTH_ADVERTISE`, `BLUETOOTH_CONNECT`, `NEARBY_WIFI_DEVICES`, `POST_NOTIFICATIONS` | `neverForLocation` asserted on `BLUETOOTH_SCAN` and `NEARBY_WIFI_DEVICES`; **no location permission requested**. |
| **Android 12 / 12L (API 31–32)** | `BLUETOOTH_SCAN`, `BLUETOOTH_ADVERTISE`, `BLUETOOTH_CONNECT`, `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION` | Location is required by Android 12 OS policy for peer radio discovery; never used for GPS tracking. |
| **Android 8.0–11 (API 26–30)** | `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION` (+ install-time `BLUETOOTH`, `BLUETOOTH_ADMIN`) | Required by legacy Android BLE/Wi-Fi scanning APIs. |

---

## 7. Known Limitations

1. **Google Play Services Requirement:** Nearby Connections requires devices with Google Play Services installed (standard on commercial GMS Android devices; not available on AOSP/Huawei-only ROMs lacking GMS).
2. **Host Departure Behaviour:** Because the session creator coordinates discovery advertisements and multi-hop relays, if the Host explicitly ends the session, the group session closes (all participants keep their local chat history and downloaded files). If the Host temporarily drops out of radio range or restarts, clients automatically enter `RECONNECTING` mode and resynchronize once the Host reappears. Automatic host-election migration to another peer is a future enhancement enabled by the existing `nodeId` + `PacketDeduplicator` packet layer.
3. **Physical Radio Range & Throughput:** Typical indoor/cabin range is ~10–30 meters over BLE/Bluetooth Classic (~100 KB/s) and ~30–60 meters when upgraded to Wi-Fi Direct (~5–25 MB/s depending on OEM radio chipsets and 2.4/5 GHz coexistence). Simultaneous multi-gigabyte transfers to many peers share the device's single Wi-Fi radio time-slice.
4. **Android OS Background Process Reclamation:** While a `connectedDevice` Foreground Service with a persistent notification has the highest background priority available to third-party communication apps on Android, Android does not guarantee infinite uninterrupted execution under severe OS memory exhaustion or aggressive OEM battery-killer firmware. WIFI mitigates this via `START_STICKY` and `ActiveSessionSnapshot` recovery rather than claiming impossible OS guarantees.
5. **System Location Toggle on Older Android Versions:** On Android 12 and below (and certain OEM implementations), the system-wide Location switch must be enabled in Quick Settings for BLE/Wi-Fi scanning callbacks to return results, even offline in Airplane Mode.
