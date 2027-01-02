# WIFI — Without Internet, Friends Interact

**WIFI** is an offline-first, decentralized local multi-user communication app for Android built with **Kotlin**, **Jetpack Compose**, **Material 3**, and the **Google Nearby Connections API (`P2P_CLUSTER`)**.

Designed for environments without internet connectivity—such as commercial flights in Airplane Mode, trains, tunnels, remote campsites, and crowded venues—WIFI lets nearby Android devices discover each other, form persistent group sessions, exchange real-time group messages, and share files of any type directly device-to-device.

- **Zero Internet Required:** The app does **not** even request `android.permission.INTERNET`.
- **Zero Cloud or Servers:** No Firebase, no WebSockets, no centralized backend, and no external databases.
- **Zero Registration:** Instant nickname-based local entry—no email, password, or account system.
- **Persistent Background Operation:** Powered by an Android `connectedDevice` Foreground Service so sessions remain active while multitasking, switching apps, or locking the screen.

---

## Features

1. **Instant Nickname Onboarding**
   - Validated local display nickname stored via Jetpack DataStore.
   - Changeable anytime in Settings with live roster updates across active sessions.
   - Uses internal Nearby `endpointId`s and generated local `nodeId`s for identity—never nicknames.
2. **Offline Session Discovery & Creation**
   - Create a named group session or discover nearby active sessions with live participant counts.
   - Actionable radio & permission diagnostics when Bluetooth, Wi-Fi, or runtime permissions are disabled.
3. **Global Group Chat & History Sync**
   - Real-time group chat across all connected participants (no private 1:1 silos).
   - Multiline message support, sender avatars/nicknames, timestamps, and delivery status indicators (`Sending`, `Sent`, `Delivered`, `Failed`).
   - Deterministic deduplication, chronological ordering for out-of-order packets, local Room persistence, and automatic `HistorySync` when participants join or reconnect.
4. **One-to-Many Group File Sharing**
   - System Storage Access Framework (SAF) picker supporting images, videos, audio, PDFs/documents, archives, and arbitrary files.
   - Incoming file review (`Accept` / `Decline`) before downloading, with an optional Settings toggle to auto-accept files under 10 MB.
   - Multi-peer `Payload.fromFile` distribution including transparent Host multi-hop relay so any participant can share files with everyone in the group.
   - Live byte progress, cancellation, retry on interruption, collision-safe filenames (`file (1).pdf`), and standard `FileProvider` `Open` / `Share` / `Save Copy` actions (never auto-executes received files).
5. **Persistent Background Session & Recovery**
   - Persistent `WifiSessionService` notification showing session name, live connection state, **Open**, and **Leave Session** actions.
   - Pressing Back or switching apps keeps the session alive; only an explicit **Leave Session** action disconnects normally.
   - Automatic exponential-backoff reconnection and OS process-death session snapshot recovery.

---

## Technology Stack

| Layer | Technology |
|---|---|
| Language | Kotlin 2.3 (JVM 17 target) |
| UI & Design | Jetpack Compose + Material 3 (Dynamic Color + Aviation Slate Light/Dark fallback) |
| Architecture | Clean MVVM + Unidirectional Data Flow (`StateFlow` / `SharedFlow` / `Channel`) |
| Dependency Injection | Dagger Hilt (`@HiltAndroidApp`, `@AndroidEntryPoint`, `@HiltViewModel`) |
| Local Persistence | Room (`chat_messages`, `shared_files`) & Jetpack DataStore Preferences |
| Peer Networking | Google Play Services Nearby Connections (`com.google.android.gms:play-services-nearby`) |
| File Access | Storage Access Framework (`OpenDocument` / `CreateDocument`) + `FileProvider` |
| Background Execution | Android Foreground Service (`foregroundServiceType="connectedDevice"`) |
| Build System | Gradle 9.1 (Kotlin DSL + Version Catalog `gradle/libs.versions.toml`, AGP 9.0) |

---

## Project Structure

```text
app/src/main/java/com/wifi/app/
├── data/
│   ├── local/
│   │   ├── db/            # Room WifiDatabase, ChatMessageDao, SharedFileDao
│   │   └── preferences/   # DataStore UserPreferencesDataSource
│   ├── model/             # Room Entities & domain mappers
│   └── repository/        # Repository implementations
├── di/                    # Hilt modules (Database, Dispatchers, Transport & Repo bindings)
├── domain/
│   ├── model/             # Pure Kotlin domain models (WifiSession, Participant, ChatMessage, etc.)
│   ├── repository/        # Repository interfaces
│   └── usecase/           # Business validation & orchestration use cases
├── network/
│   ├── connection/        # SessionCoordinator (topology, roster, chat sync, auto-reconnect)
│   ├── nearby/            # NearbyTransport interface, NearbyConnectionsTransport, status mapper
│   ├── protocol/          # EndpointMetadataCodec, PacketEnvelope, ProtocolCodec, PacketDeduplicator
│   └── transfer/          # FileTransferCoordinator (1-to-many Payload.fromFile & host relay)
├── service/               # WifiSessionService (Foreground Service) & notification controller
├── ui/
│   ├── components/        # WifiLogoMark, ConnectionStatusPill, ActionableErrorBanner, PermissionGateCard
│   ├── navigation/        # Type-safe WifiRoutes, RootViewModel, WifiNavHost
│   ├── screens/           # welcome/, discovery/, session/ (Chat, Files, Participants), settings/
│   └── theme/             # Material 3 Color, Typography, WifiTheme
└── util/                  # NicknameValidator, FileStorageHelper, PermissionHelper, RadioStateMonitor
```

See [ARCHITECTURE.md](ARCHITECTURE.md) for deep technical details on the P2P wire protocol, topology routing, file relay design, and known platform limitations.

---

## Setup & Build Instructions

### Prerequisites
- **Android Studio** (2025.2+ / 2026.x recommended) with **JDK 17+** (Gradle 9.1 supports up to Java 25).
- **Android SDK** with `compileSdk = 37` (and `build-tools 36.0.0+`).
- **2 or more physical Android devices** running Android 8.0 (API 26) or higher with Google Play Services installed for real radio testing. *(Android Emulators do not support physical Nearby Connections Wi-Fi Direct / BLE peer discovery across separate hosts.)*

### Build via Command Line

```bash
# Run JVM unit tests (protocol, deduplication, storage collision handling, multi-peer session coordinator)
./gradlew testDebugUnitTest

# Assemble Debug APK
./gradlew assembleDebug
```

On Windows PowerShell:
```powershell
.\gradlew.bat testDebugUnitTest assembleDebug
```

The compiled APK is output to `app/build/outputs/apk/debug/app-debug.apk`.

---

## Testing on Multiple Physical Devices (Airplane Mode Workflow)

1. Install the debug APK onto two or more physical Android phones (`adb -s <serial> install -r app/build/outputs/apk/debug/app-debug.apk`).
2. *(Optional Airplane Mode test)* Enable **Airplane Mode**, then manually turn **Bluetooth** and **Wi-Fi** back **ON** (do not connect to any internet Wi-Fi router).
3. Launch **WIFI** on each phone, enter a nickname, and grant the requested Nearby Devices & Notification permissions.
4. On **Device A**, tap **Create Session**, enter a session name (e.g., `Flight 14A`), and tap **Start Session**.
5. On **Device B** (and **Device C**, **D**, ...), wait a few seconds for `Flight 14A` to appear under **Nearby Sessions**, then tap **Join**.
6. Exchange multiline messages in **Chat**, share images/documents/archives in **Files**, verify live roster updates in **People**, lock the screen or switch apps to verify persistent background delivery, and tap **Leave Session** (in-app or from the notification) to disconnect cleanly.
