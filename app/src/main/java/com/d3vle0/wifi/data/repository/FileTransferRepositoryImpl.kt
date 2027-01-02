package com.d3vle0.wifi.data.repository

import android.net.Uri
import com.d3vle0.wifi.data.local.db.SharedFileDao
import com.d3vle0.wifi.domain.model.SharedFileTransfer
import com.d3vle0.wifi.domain.repository.FileTransferRepository
import com.d3vle0.wifi.network.transfer.FileTransferCoordinator
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class FileTransferRepositoryImpl @Inject constructor(
    private val sharedFileDao: SharedFileDao,
    private val fileTransferCoordinator: FileTransferCoordinator
) : FileTransferRepository {

    override fun observeTransfers(sessionId: String): Flow<List<SharedFileTransfer>> {
        return sharedFileDao.observeTransfersForSession(sessionId).map { entities ->
            entities.map { it.toDomain() }
        }
    }

    override suspend fun shareFileWithGroup(documentUri: Uri): Result<SharedFileTransfer> =
        fileTransferCoordinator.shareFileWithGroup(documentUri)

    override suspend fun acceptIncomingFile(transferId: String): Result<Unit> =
        fileTransferCoordinator.acceptIncomingFile(transferId)

    override suspend fun rejectIncomingFile(transferId: String): Result<Unit> =
        fileTransferCoordinator.rejectIncomingFile(transferId)

    override suspend fun cancelTransfer(transferId: String): Result<Unit> =
        fileTransferCoordinator.cancelTransfer(transferId)

    override suspend fun retryTransfer(transferId: String): Result<Unit> =
        fileTransferCoordinator.retryTransfer(transferId)

    override suspend fun exportReceivedFile(transferId: String, destinationUri: Uri): Result<Unit> =
        fileTransferCoordinator.exportReceivedFile(transferId, destinationUri)
}
