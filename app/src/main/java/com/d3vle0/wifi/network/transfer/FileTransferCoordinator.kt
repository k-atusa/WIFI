package com.d3vle0.wifi.network.transfer

import android.net.Uri
import android.os.ParcelFileDescriptor
import com.d3vle0.wifi.data.local.db.SharedFileDao
import com.d3vle0.wifi.data.local.preferences.UserPreferencesDataSource
import com.d3vle0.wifi.data.model.SharedFileEntity
import com.d3vle0.wifi.di.IoDispatcher
import com.d3vle0.wifi.domain.model.SharedFileTransfer
import com.d3vle0.wifi.domain.model.TransferDirection
import com.d3vle0.wifi.domain.model.TransferStatus
import com.d3vle0.wifi.network.connection.FileProtocolEvent
import com.d3vle0.wifi.network.connection.SessionCoordinator
import com.d3vle0.wifi.network.nearby.NearbyTransport
import com.d3vle0.wifi.network.nearby.NearbyTransportEvent
import com.d3vle0.wifi.network.nearby.TransferUpdateStatus
import com.d3vle0.wifi.network.protocol.ProtocolPayload
import com.d3vle0.wifi.service.SessionServiceController
import com.d3vle0.wifi.util.FileStorageHelper
import com.d3vle0.wifi.util.FormatUtils
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Coordinates one-to-many group file sharing using Nearby Connections `Payload.fromFile`.
 *
 * ### Key Capabilities
 * 1. **Review Before Download:** Broadcasts lightweight [ProtocolPayload.FileOffer] metadata first
 *    so recipients can review sender, filename, and size before accepting (with optional auto-accept
 *    for small files under 10 MB).
 * 2. **One-to-Many Distribution:** Creates an independent `Payload.fromFile` stream per accepting
 *    endpoint, tracking aggregate and per-recipient progress, cancellation, and retries.
 * 3. **Coordinator Multi-Hop Relay:** When Joiner B shares a file and Joiner C (connected through
 *    Host A) accepts it, Host A transparently caches the file stream from B once and forwards
 *    `Payload.fromFile` onward to C so every group participant can share with everyone.
 */
@Singleton
class FileTransferCoordinator @Inject constructor(
    private val sessionCoordinator: SessionCoordinator,
    private val nearbyTransport: NearbyTransport,
    private val sharedFileDao: SharedFileDao,
    private val fileStorageHelper: FileStorageHelper,
    private val userPreferencesDataSource: UserPreferencesDataSource,
    private val serviceController: SessionServiceController,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)

    private data class OutgoingPayloadTrack(
        val transferId: String,
        val payloadId: Long,
        val targetEndpointId: String,
        val targetNodeId: String,
        val totalBytes: Long,
        val isRelayForward: Boolean,
        var bytesSent: Long = 0L
    )

    private data class IncomingPayloadTrack(
        val transferId: String,
        val payloadId: Long,
        val fromEndpointId: String,
        val fileName: String,
        val totalBytes: Long,
        val forRelayOnly: Boolean
    )

    private data class RawIncomingFileDescriptor(
        val parcelFileDescriptor: ParcelFileDescriptor?,
        val javaFile: File?
    )

    private data class RelaySubscriber(
        val endpointId: String,
        val requesterNodeId: String
    )

    private val outgoingTracks = ConcurrentHashMap<Long, OutgoingPayloadTrack>()
    private val incomingTracks = ConcurrentHashMap<Long, IncomingPayloadTrack>()
    private val incomingDescriptors = ConcurrentHashMap<Long, RawIncomingFileDescriptor>()
    private val lastProgressWriteAt = ConcurrentHashMap<String, Long>()

    // Host relay state: transferId -> list of downstream joiners waiting for relayed file
    private val relaySubscribers = ConcurrentHashMap<String, MutableSet<RelaySubscriber>>()
    private val relayCachedFiles = ConcurrentHashMap<String, File>()
    private val relayFetchInFlight = ConcurrentHashMap.newKeySet<String>()
    private val completedRecipientsPerTransfer = ConcurrentHashMap<String, MutableSet<String>>()

    init {
        observeProtocolEvents()
        observeNearbyFilePayloads()
    }

    private fun observeProtocolEvents() {
        scope.launch {
            sessionCoordinator.fileProtocolEvents.collect { event ->
                when (event) {
                    is FileProtocolEvent.OfferReceived -> handleOfferReceived(event)
                    is FileProtocolEvent.AcceptReceived -> handleAcceptReceived(event)
                    is FileProtocolEvent.RejectionReceived -> handleRejectionReceived(event)
                    is FileProtocolEvent.StreamHeaderReceived -> handleStreamHeaderReceived(event)
                    is FileProtocolEvent.EndpointDisconnected -> handleEndpointDisconnected(event)
                    is FileProtocolEvent.SessionTerminated -> cleanupSessionState()
                }
            }
        }
    }

    private fun observeNearbyFilePayloads() {
        scope.launch {
            nearbyTransport.events.collect { event ->
                when (event) {
                    is NearbyTransportEvent.FilePayloadReceived -> {
                        incomingDescriptors[event.payloadId] = RawIncomingFileDescriptor(
                            parcelFileDescriptor = event.parcelFileDescriptor,
                            javaFile = event.javaFile
                        )
                    }
                    is NearbyTransportEvent.PayloadTransferUpdated -> {
                        handlePayloadTransferUpdate(event)
                    }
                    else -> Unit
                }
            }
        }
    }

    suspend fun shareFileWithGroup(documentUri: Uri): Result<SharedFileTransfer> {
        val session = sessionCoordinator.activeSession.value
            ?: return Result.failure(IllegalStateException("Join or create a session before sharing files."))

        val remoteParticipants = sessionCoordinator.participants.value.filter {
            !it.isSelf && it.isActivelyConnected
        }
        if (remoteParticipants.isEmpty()) {
            return Result.failure(
                IllegalStateException("Wait for at least one nearby friend to connect before sharing a file.")
            )
        }

        val docMeta = fileStorageHelper.inspectDocumentUri(documentUri).getOrElse { err ->
            return Result.failure(err)
        }
        if (!fileStorageHelper.hasEnoughStorage(docMeta.sizeBytes)) {
            return Result.failure(
                IOException("Insufficient local storage space to prepare ${docMeta.displayName}.")
            )
        }

        val transferId = UUID.randomUUID().toString()
        val stagedFile = fileStorageHelper.stageOutgoingFile(
            transferId = transferId,
            sourceUri = documentUri,
            fileName = docMeta.displayName
        ).getOrElse { err ->
            return Result.failure(err)
        }

        val prefs = userPreferencesDataSource.userPreferencesFlow.first()
        val myNodeId = userPreferencesDataSource.ensureNodeIdInitialized()
        val myNickname = prefs.nickname.ifBlank { "Me" }
        val now = System.currentTimeMillis()
        val actualSize = stagedFile.length().takeIf { it > 0L } ?: docMeta.sizeBytes

        val entity = SharedFileEntity(
            transferId = transferId,
            payloadId = null,
            sessionId = session.sessionId,
            fileName = docMeta.displayName,
            mimeType = docMeta.mimeType,
            sizeBytes = actualSize,
            senderEndpointId = "local",
            senderNodeId = myNodeId,
            senderNickname = myNickname,
            localFilePath = stagedFile.absolutePath,
            sourceUri = documentUri.toString(),
            direction = TransferDirection.OUTGOING.name,
            status = TransferStatus.QUEUED.name,
            bytesTransferred = 0L,
            recipientCount = remoteParticipants.size,
            completedRecipients = 0,
            timestamp = now,
            errorMessage = null
        )
        completedRecipientsPerTransfer[transferId] = ConcurrentHashMap.newKeySet()
        sharedFileDao.upsertTransfer(entity)

        val offer = ProtocolPayload.FileOffer(
            transferId = transferId,
            senderNodeId = myNodeId,
            senderNickname = myNickname,
            fileName = docMeta.displayName,
            mimeType = docMeta.mimeType,
            sizeBytes = actualSize,
            timestamp = now
        )
        val sendRes = sessionCoordinator.sendProtocolPayloadToAllPeers(offer)
        if (sendRes.isFailure) {
            sharedFileDao.updateFinalState(
                transferId = transferId,
                status = TransferStatus.FAILED.name,
                localFilePath = stagedFile.absolutePath,
                bytesTransferred = 0L,
                errorMessage = "Could not announce file to group."
            )
            return Result.failure(
                sendRes.exceptionOrNull() ?: IOException("Failed to announce shared file.")
            )
        }

        sessionCoordinator.recordSystemEvent(
            session.sessionId,
            "You shared ${docMeta.displayName} (${FormatUtils.formatFileSize(actualSize)})."
        )
        return Result.success(entity.toDomain())
    }

    suspend fun acceptIncomingFile(transferId: String): Result<Unit> {
        val entity = sharedFileDao.getTransferById(transferId)
            ?: return Result.failure(IllegalArgumentException("File transfer record not found."))
        if (entity.direction != TransferDirection.INCOMING.name) {
            return Result.failure(IllegalStateException("Only incoming files can be accepted."))
        }

        if (!fileStorageHelper.hasEnoughStorage(entity.sizeBytes)) {
            sharedFileDao.updateFinalState(
                transferId = transferId,
                status = TransferStatus.FAILED.name,
                localFilePath = null,
                bytesTransferred = 0L,
                errorMessage = "Insufficient storage space (${FormatUtils.formatFileSize(entity.sizeBytes)} required)."
            )
            return Result.failure(IOException("Insufficient storage space on device."))
        }

        // Fast path: if this device is the Host and already cached a relay copy of this file!
        val cachedRelay = relayCachedFiles[transferId]
        if (cachedRelay != null && cachedRelay.exists()) {
            val saved = fileStorageHelper.persistReceivedPayload(
                pfd = null,
                fallbackJavaFile = File(cachedRelay.absolutePath),
                desiredFileName = entity.fileName
            )
            // Keep relay copy if other peers might still need it, or re-copy cleanly
            if (saved.isSuccess) {
                val dest = saved.getOrThrow()
                sharedFileDao.updateFinalState(
                    transferId = transferId,
                    status = TransferStatus.COMPLETED.name,
                    localFilePath = dest.absolutePath,
                    bytesTransferred = dest.length(),
                    errorMessage = null
                )
                return Result.success(Unit)
            }
        }

        val nextHopEndpoint = sessionCoordinator.resolveNextHopEndpoint(entity.senderNodeId)
            ?: return Result.failure(IllegalStateException("Sender is no longer connected."))

        val prefs = userPreferencesDataSource.userPreferencesFlow.first()
        val myNodeId = userPreferencesDataSource.ensureNodeIdInitialized()
        val myNickname = prefs.nickname.ifBlank { "Traveler" }

        sharedFileDao.updateProgress(
            transferId = transferId,
            status = TransferStatus.QUEUED.name,
            bytesTransferred = 0L,
            recipientCount = 1,
            completedRecipients = 0
        )

        return sessionCoordinator.sendProtocolPayloadToEndpoints(
            endpointIds = listOf(nextHopEndpoint),
            payload = ProtocolPayload.FileAcceptRequest(
                transferId = transferId,
                requesterNodeId = myNodeId,
                requesterNickname = myNickname,
                forRelayOnly = false
            )
        )
    }

    suspend fun rejectIncomingFile(transferId: String): Result<Unit> {
        val entity = sharedFileDao.getTransferById(transferId)
            ?: return Result.failure(IllegalArgumentException("Transfer not found."))
        val myNodeId = userPreferencesDataSource.ensureNodeIdInitialized()

        sharedFileDao.updateFinalState(
            transferId = transferId,
            status = TransferStatus.REJECTED.name,
            localFilePath = null,
            bytesTransferred = 0L,
            errorMessage = null
        )

        val nextHop = sessionCoordinator.resolveNextHopEndpoint(entity.senderNodeId)
        if (nextHop != null) {
            sessionCoordinator.sendProtocolPayloadToEndpoints(
                endpointIds = listOf(nextHop),
                payload = ProtocolPayload.FileRejection(
                    transferId = transferId,
                    responderNodeId = myNodeId
                )
            )
        }
        return Result.success(Unit)
    }

    suspend fun cancelTransfer(transferId: String): Result<Unit> {
        val entity = sharedFileDao.getTransferById(transferId)
            ?: return Result.failure(IllegalArgumentException("Transfer not found."))

        // Cancel all matching outgoing or incoming payload IDs
        val matchingOutgoing = outgoingTracks.values.filter { it.transferId == transferId }
        matchingOutgoing.forEach { track ->
            nearbyTransport.cancelPayload(track.payloadId)
            outgoingTracks.remove(track.payloadId)
        }

        val matchingIncoming = incomingTracks.values.filter {
            it.transferId == transferId && !it.forRelayOnly
        }
        matchingIncoming.forEach { track ->
            nearbyTransport.cancelPayload(track.payloadId)
            incomingTracks.remove(track.payloadId)
            incomingDescriptors.remove(track.payloadId)?.parcelFileDescriptor?.closeQuietly()
        }

        entity.payloadId?.let { nearbyTransport.cancelPayload(it) }

        sharedFileDao.updateFinalState(
            transferId = transferId,
            status = TransferStatus.CANCELED.name,
            localFilePath = entity.localFilePath,
            bytesTransferred = entity.bytesTransferred,
            errorMessage = "Canceled by user."
        )
        return Result.success(Unit)
    }

    suspend fun retryTransfer(transferId: String): Result<Unit> {
        val entity = sharedFileDao.getTransferById(transferId)
            ?: return Result.failure(IllegalArgumentException("Transfer not found."))
        val session = sessionCoordinator.activeSession.value
            ?: return Result.failure(IllegalStateException("No active session."))

        return if (entity.direction == TransferDirection.INCOMING.name) {
            acceptIncomingFile(transferId)
        } else {
            val localFile = entity.localFilePath?.let { File(it) }
            if (localFile == null || !localFile.exists()) {
                return Result.failure(IOException("Original staged file is no longer available. Please pick the file again."))
            }
            val remoteCount = sessionCoordinator.participants.value.count {
                !it.isSelf && it.isActivelyConnected
            }
            if (remoteCount == 0) {
                return Result.failure(IllegalStateException("No connected participants to retry transfer."))
            }
            completedRecipientsPerTransfer[transferId] = ConcurrentHashMap.newKeySet()
            sharedFileDao.updateProgress(
                transferId = transferId,
                status = TransferStatus.QUEUED.name,
                bytesTransferred = 0L,
                recipientCount = remoteCount,
                completedRecipients = 0
            )
            sessionCoordinator.sendProtocolPayloadToAllPeers(
                ProtocolPayload.FileOffer(
                    transferId = entity.transferId,
                    senderNodeId = entity.senderNodeId,
                    senderNickname = entity.senderNickname,
                    fileName = entity.fileName,
                    mimeType = entity.mimeType,
                    sizeBytes = entity.sizeBytes,
                    timestamp = System.currentTimeMillis()
                )
            )
        }
    }

    suspend fun exportReceivedFile(transferId: String, destinationUri: Uri): Result<Unit> {
        val entity = sharedFileDao.getTransferById(transferId)
            ?: return Result.failure(IllegalArgumentException("Transfer not found."))
        val path = entity.localFilePath
            ?: return Result.failure(IOException("Received file path is missing."))
        return fileStorageHelper.exportReceivedFileToUri(path, destinationUri)
    }

    // --- Internal Protocol & Payload Stream Handlers ---

    private suspend fun handleOfferReceived(event: FileProtocolEvent.OfferReceived) {
        val existing = sharedFileDao.getTransferById(event.offer.transferId)
        if (existing != null && existing.status == TransferStatus.COMPLETED.name) return

        val entity = SharedFileEntity(
            transferId = event.offer.transferId,
            payloadId = null,
            sessionId = event.sessionId,
            fileName = FileStorageHelper.sanitizeFileName(event.offer.fileName),
            mimeType = event.offer.mimeType,
            sizeBytes = event.offer.sizeBytes,
            senderEndpointId = event.fromEndpointId,
            senderNodeId = event.offer.senderNodeId,
            senderNickname = event.offer.senderNickname,
            localFilePath = null,
            sourceUri = null,
            direction = TransferDirection.INCOMING.name,
            status = TransferStatus.AWAITING_ACCEPTANCE.name,
            bytesTransferred = 0L,
            recipientCount = 1,
            completedRecipients = 0,
            timestamp = event.offer.timestamp,
            errorMessage = null
        )
        sharedFileDao.upsertTransfer(entity)

        val sizeLabel = FormatUtils.formatFileSize(event.offer.sizeBytes)
        sessionCoordinator.recordSystemEvent(
            event.sessionId,
            "${event.offer.senderNickname} shared ${entity.fileName} ($sizeLabel)."
        )
        serviceController.notifyIncomingFileOffer(
            senderNickname = event.offer.senderNickname,
            fileName = entity.fileName,
            sizeLabel = sizeLabel
        )

        val prefs = userPreferencesDataSource.userPreferencesFlow.first()
        if (prefs.autoAcceptSmallFiles &&
            event.offer.sizeBytes <= AUTO_ACCEPT_MAX_BYTES &&
            fileStorageHelper.hasEnoughStorage(event.offer.sizeBytes)
        ) {
            acceptIncomingFile(event.offer.transferId)
        }
    }

    private suspend fun handleAcceptReceived(event: FileProtocolEvent.AcceptReceived) {
        val session = sessionCoordinator.activeSession.value ?: return
        val myNodeId = userPreferencesDataSource.ensureNodeIdInitialized()
        val transferId = event.request.transferId
        val localRecord = sharedFileDao.getTransferById(transferId)

        // Case 1: We are the original sender of this shared file!
        if (localRecord != null && localRecord.senderNodeId == myNodeId) {
            val stagedFile = localRecord.localFilePath?.let { File(it) } ?: return
            if (!stagedFile.exists()) return

            startOutgoingFileStream(
                transferId = transferId,
                targetEndpointId = event.fromEndpointId,
                targetNodeId = event.request.requesterNodeId,
                sourceFile = stagedFile,
                fileName = localRecord.fileName,
                mimeType = localRecord.mimeType,
                isRelayForward = false
            )
            return
        }

        // Case 2: We are the Session Host relaying a file from Joiner B to Joiner C!
        if (session.isHost && localRecord != null) {
            // Check if we already received or relay-cached this file
            val readyFile = localRecord.localFilePath?.let { File(it) }?.takeIf { it.exists() }
                ?: relayCachedFiles[transferId]?.takeIf { it.exists() }

            if (readyFile != null) {
                startOutgoingFileStream(
                    transferId = transferId,
                    targetEndpointId = event.fromEndpointId,
                    targetNodeId = event.request.requesterNodeId,
                    sourceFile = readyFile,
                    fileName = localRecord.fileName,
                    mimeType = localRecord.mimeType,
                    isRelayForward = true
                )
            } else {
                // Subscribe downstream requester and pull file stream once from original sender
                val subscribers = relaySubscribers.computeIfAbsent(transferId) {
                    ConcurrentHashMap.newKeySet()
                }
                subscribers.add(
                    RelaySubscriber(
                        endpointId = event.fromEndpointId,
                        requesterNodeId = event.request.requesterNodeId
                    )
                )

                if (relayFetchInFlight.add(transferId)) {
                    val senderEndpoint = sessionCoordinator.resolveNextHopEndpoint(localRecord.senderNodeId)
                    if (senderEndpoint != null) {
                        sessionCoordinator.sendProtocolPayloadToEndpoints(
                            endpointIds = listOf(senderEndpoint),
                            payload = ProtocolPayload.FileAcceptRequest(
                                transferId = transferId,
                                requesterNodeId = myNodeId,
                                requesterNickname = session.creatorNickname,
                                forRelayOnly = true
                            )
                        )
                    } else {
                        relayFetchInFlight.remove(transferId)
                    }
                }
            }
        }
    }

    private suspend fun handleRejectionReceived(event: FileProtocolEvent.RejectionReceived) {
        val myNodeId = userPreferencesDataSource.ensureNodeIdInitialized()
        val localRecord = sharedFileDao.getTransferById(event.rejection.transferId) ?: return
        if (localRecord.senderNodeId != myNodeId) return

        val remainingCount = (localRecord.recipientCount - 1).coerceAtLeast(0)
        val completed = completedRecipientsPerTransfer[localRecord.transferId]?.size
            ?: localRecord.completedRecipients

        if (remainingCount == 0 && completed == 0) {
            sharedFileDao.updateFinalState(
                transferId = localRecord.transferId,
                status = TransferStatus.REJECTED.name,
                localFilePath = localRecord.localFilePath,
                bytesTransferred = 0L,
                errorMessage = "Declined by recipient."
            )
        } else if (completed >= remainingCount && remainingCount > 0) {
            sharedFileDao.updateProgress(
                transferId = localRecord.transferId,
                status = TransferStatus.COMPLETED.name,
                bytesTransferred = localRecord.sizeBytes,
                recipientCount = remainingCount,
                completedRecipients = completed
            )
        } else {
            sharedFileDao.updateProgress(
                transferId = localRecord.transferId,
                status = localRecord.status,
                bytesTransferred = localRecord.bytesTransferred,
                recipientCount = remainingCount.coerceAtLeast(1),
                completedRecipients = completed
            )
        }
    }

    private suspend fun handleStreamHeaderReceived(event: FileProtocolEvent.StreamHeaderReceived) {
        val header = event.header
        val localRecord = sharedFileDao.getTransferById(header.transferId)
        val isForLocalUserAccept = localRecord != null &&
            localRecord.direction == TransferDirection.INCOMING.name &&
            (localRecord.status == TransferStatus.QUEUED.name ||
                localRecord.status == TransferStatus.IN_PROGRESS.name)

        val forRelayOnly = !isForLocalUserAccept && relayFetchInFlight.contains(header.transferId)

        incomingTracks[header.filePayloadId] = IncomingPayloadTrack(
            transferId = header.transferId,
            payloadId = header.filePayloadId,
            fromEndpointId = event.fromEndpointId,
            fileName = header.fileName,
            totalBytes = header.sizeBytes,
            forRelayOnly = forRelayOnly
        )

        if (isForLocalUserAccept) {
            sharedFileDao.bindPayloadId(
                transferId = header.transferId,
                payloadId = header.filePayloadId,
                status = TransferStatus.IN_PROGRESS.name
            )
        }
    }

    private suspend fun startOutgoingFileStream(
        transferId: String,
        targetEndpointId: String,
        targetNodeId: String,
        sourceFile: File,
        fileName: String,
        mimeType: String,
        isRelayForward: Boolean
    ) {
        val myNodeId = userPreferencesDataSource.ensureNodeIdInitialized()
        val prepared = nearbyTransport.prepareFilePayload(targetEndpointId, sourceFile).getOrElse { err ->
            if (!isRelayForward) {
                sharedFileDao.updateFinalState(
                    transferId = transferId,
                    status = TransferStatus.FAILED.name,
                    localFilePath = sourceFile.absolutePath,
                    bytesTransferred = 0L,
                    errorMessage = err.localizedMessage ?: "Failed to open outgoing file."
                )
            }
            return
        }

        val totalSize = sourceFile.length()
        outgoingTracks[prepared.payloadId] = OutgoingPayloadTrack(
            transferId = transferId,
            payloadId = prepared.payloadId,
            targetEndpointId = targetEndpointId,
            targetNodeId = targetNodeId,
            totalBytes = totalSize,
            isRelayForward = isRelayForward
        )

        if (!isRelayForward) {
            sharedFileDao.bindPayloadId(
                transferId = transferId,
                payloadId = prepared.payloadId,
                status = TransferStatus.IN_PROGRESS.name
            )
        }

        // Send header BEFORE streaming file payload so receiver immediately binds payloadId -> transferId
        sessionCoordinator.sendProtocolPayloadToEndpoints(
            endpointIds = listOf(targetEndpointId),
            payload = ProtocolPayload.FileStreamHeader(
                transferId = transferId,
                filePayloadId = prepared.payloadId,
                senderNodeId = myNodeId,
                targetNodeId = targetNodeId,
                fileName = fileName,
                mimeType = mimeType,
                sizeBytes = totalSize,
                isRelayHop = isRelayForward
            )
        )

        val sendResult = prepared.sendAction()
        if (sendResult.isFailure) {
            outgoingTracks.remove(prepared.payloadId)
            if (!isRelayForward) {
                sharedFileDao.updateFinalState(
                    transferId = transferId,
                    status = TransferStatus.FAILED.name,
                    localFilePath = sourceFile.absolutePath,
                    bytesTransferred = 0L,
                    errorMessage = sendResult.exceptionOrNull()?.localizedMessage ?: "File send failed."
                )
            }
        }
    }

    private suspend fun handlePayloadTransferUpdate(event: NearbyTransportEvent.PayloadTransferUpdated) {
        outgoingTracks[event.payloadId]?.let { outTrack ->
            handleOutgoingTransferUpdate(outTrack, event)
            return
        }
        incomingTracks[event.payloadId]?.let { inTrack ->
            handleIncomingTransferUpdate(inTrack, event)
        }
    }

    private suspend fun handleOutgoingTransferUpdate(
        track: OutgoingPayloadTrack,
        event: NearbyTransportEvent.PayloadTransferUpdated
    ) {
        when (event.status) {
            TransferUpdateStatus.IN_PROGRESS -> {
                track.bytesSent = event.bytesTransferred
                if (!track.isRelayForward && shouldEmitProgressUpdate(track.transferId)) {
                    val entity = sharedFileDao.getTransferById(track.transferId) ?: return
                    val activeMaxBytes = outgoingTracks.values
                        .filter { it.transferId == track.transferId && !it.isRelayForward }
                        .maxOfOrNull { it.bytesSent } ?: event.bytesTransferred
                    val completedCount = completedRecipientsPerTransfer[track.transferId]?.size
                        ?: entity.completedRecipients
                    sharedFileDao.updateProgress(
                        transferId = track.transferId,
                        status = TransferStatus.IN_PROGRESS.name,
                        bytesTransferred = activeMaxBytes,
                        recipientCount = entity.recipientCount.coerceAtLeast(1),
                        completedRecipients = completedCount
                    )
                }
            }

            TransferUpdateStatus.SUCCESS -> {
                outgoingTracks.remove(event.payloadId)
                if (track.isRelayForward) return

                val entity = sharedFileDao.getTransferById(track.transferId) ?: return
                val completedSet = completedRecipientsPerTransfer.computeIfAbsent(track.transferId) {
                    ConcurrentHashMap.newKeySet()
                }
                completedSet.add(track.targetNodeId)
                val doneCount = completedSet.size
                val targetCount = entity.recipientCount.coerceAtLeast(doneCount)
                val allFinished = doneCount >= targetCount &&
                    outgoingTracks.values.none { it.transferId == track.transferId && !it.isRelayForward }

                sharedFileDao.updateProgress(
                    transferId = track.transferId,
                    status = if (allFinished) TransferStatus.COMPLETED.name else TransferStatus.IN_PROGRESS.name,
                    bytesTransferred = track.totalBytes,
                    recipientCount = targetCount,
                    completedRecipients = doneCount
                )
            }

            TransferUpdateStatus.FAILURE,
            TransferUpdateStatus.CANCELED -> {
                outgoingTracks.remove(event.payloadId)
                if (track.isRelayForward) return
                val status = if (event.status == TransferUpdateStatus.CANCELED) {
                    TransferStatus.CANCELED
                } else {
                    TransferStatus.FAILED
                }
                sharedFileDao.updateFinalState(
                    transferId = track.transferId,
                    status = status.name,
                    localFilePath = null,
                    bytesTransferred = track.bytesSent,
                    errorMessage = if (status == TransferStatus.CANCELED) {
                        "Transfer canceled."
                    } else {
                        "Wireless file transfer was interrupted."
                    }
                )
            }
        }
    }

    private suspend fun handleIncomingTransferUpdate(
        track: IncomingPayloadTrack,
        event: NearbyTransportEvent.PayloadTransferUpdated
    ) {
        when (event.status) {
            TransferUpdateStatus.IN_PROGRESS -> {
                if (!track.forRelayOnly && shouldEmitProgressUpdate(track.transferId)) {
                    sharedFileDao.updateProgress(
                        transferId = track.transferId,
                        status = TransferStatus.IN_PROGRESS.name,
                        bytesTransferred = event.bytesTransferred,
                        recipientCount = 1,
                        completedRecipients = 0
                    )
                }
            }

            TransferUpdateStatus.SUCCESS -> {
                incomingTracks.remove(event.payloadId)
                val descriptor = incomingDescriptors.remove(event.payloadId)

                if (track.forRelayOnly) {
                    relayFetchInFlight.remove(track.transferId)
                    val relaySave = fileStorageHelper.persistRelayPayload(
                        transferId = track.transferId,
                        pfd = descriptor?.parcelFileDescriptor,
                        fallbackJavaFile = descriptor?.javaFile,
                        desiredFileName = track.fileName
                    )
                    relaySave.onSuccess { relayFile ->
                        relayCachedFiles[track.transferId] = relayFile
                        fanOutRelayedFile(track.transferId, relayFile)
                    }
                    return
                }

                val savedResult = fileStorageHelper.persistReceivedPayload(
                    pfd = descriptor?.parcelFileDescriptor,
                    fallbackJavaFile = descriptor?.javaFile,
                    desiredFileName = track.fileName
                )
                savedResult.onSuccess { savedFile ->
                    val entity = sharedFileDao.getTransferById(track.transferId)
                    sharedFileDao.updateFinalState(
                        transferId = track.transferId,
                        status = TransferStatus.COMPLETED.name,
                        localFilePath = savedFile.absolutePath,
                        bytesTransferred = savedFile.length(),
                        errorMessage = null
                    )
                    if (entity != null) {
                        serviceController.notifyFileReceived(
                            senderNickname = entity.senderNickname,
                            fileName = savedFile.name,
                            sessionId = entity.sessionId
                        )
                    }
                    // If Host also has pending downstream relay subscribers for this transferId, serve them now!
                    relayFetchInFlight.remove(track.transferId)
                    fanOutRelayedFile(track.transferId, savedFile)
                }.onFailure { err ->
                    sharedFileDao.updateFinalState(
                        transferId = track.transferId,
                        status = TransferStatus.FAILED.name,
                        localFilePath = null,
                        bytesTransferred = event.bytesTransferred,
                        errorMessage = err.localizedMessage ?: "Could not save received file."
                    )
                }
            }

            TransferUpdateStatus.FAILURE,
            TransferUpdateStatus.CANCELED -> {
                incomingTracks.remove(event.payloadId)
                incomingDescriptors.remove(event.payloadId)?.parcelFileDescriptor?.closeQuietly()
                relayFetchInFlight.remove(track.transferId)

                if (!track.forRelayOnly) {
                    val status = if (event.status == TransferUpdateStatus.CANCELED) {
                        TransferStatus.CANCELED
                    } else {
                        TransferStatus.FAILED
                    }
                    sharedFileDao.updateFinalState(
                        transferId = track.transferId,
                        status = status.name,
                        localFilePath = null,
                        bytesTransferred = event.bytesTransferred,
                        errorMessage = if (status == TransferStatus.CANCELED) {
                            "Transfer canceled."
                        } else {
                            "Download failed or connection dropped."
                        }
                    )
                }
            }
        }
    }

    private suspend fun fanOutRelayedFile(transferId: String, sourceFile: File) {
        val subscribers = relaySubscribers.remove(transferId) ?: return
        val record = sharedFileDao.getTransferById(transferId) ?: return
        subscribers.forEach { sub ->
            startOutgoingFileStream(
                transferId = transferId,
                targetEndpointId = sub.endpointId,
                targetNodeId = sub.requesterNodeId,
                sourceFile = sourceFile,
                fileName = record.fileName,
                mimeType = record.mimeType,
                isRelayForward = true
            )
        }
    }

    private suspend fun handleEndpointDisconnected(event: FileProtocolEvent.EndpointDisconnected) {
        val failedOutgoing = outgoingTracks.values.filter { it.targetEndpointId == event.endpointId }
        failedOutgoing.forEach { track ->
            outgoingTracks.remove(track.payloadId)
            if (!track.isRelayForward) {
                sharedFileDao.updateFinalState(
                    transferId = track.transferId,
                    status = TransferStatus.FAILED.name,
                    localFilePath = null,
                    bytesTransferred = track.bytesSent,
                    errorMessage = "Recipient disconnected during transfer."
                )
            }
        }

        val failedIncoming = incomingTracks.values.filter { it.fromEndpointId == event.endpointId }
        failedIncoming.forEach { track ->
            incomingTracks.remove(track.payloadId)
            incomingDescriptors.remove(track.payloadId)?.parcelFileDescriptor?.closeQuietly()
            relayFetchInFlight.remove(track.transferId)
            if (!track.forRelayOnly) {
                sharedFileDao.updateFinalState(
                    transferId = track.transferId,
                    status = TransferStatus.FAILED.name,
                    localFilePath = null,
                    bytesTransferred = 0L,
                    errorMessage = "Sender disconnected during transfer."
                )
            }
        }
    }

    private fun cleanupSessionState() {
        outgoingTracks.clear()
        incomingTracks.clear()
        incomingDescriptors.values.forEach { it.parcelFileDescriptor?.closeQuietly() }
        incomingDescriptors.clear()
        relaySubscribers.clear()
        relayFetchInFlight.clear()
        relayCachedFiles.values.forEach { runCatching { it.delete() } }
        relayCachedFiles.clear()
        completedRecipientsPerTransfer.clear()
        lastProgressWriteAt.clear()
    }

    private fun shouldEmitProgressUpdate(transferId: String): Boolean {
        val now = System.currentTimeMillis()
        val prev = lastProgressWriteAt[transferId] ?: 0L
        return if (now - prev >= 120L) {
            lastProgressWriteAt[transferId] = now
            true
        } else {
            false
        }
    }

    private fun ParcelFileDescriptor.closeQuietly() {
        runCatching { close() }
    }

    companion object {
        private const val AUTO_ACCEPT_MAX_BYTES = 10L * 1024L * 1024L // 10 MB
    }
}
