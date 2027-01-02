package com.d3vle0.wifi.domain.repository

import android.net.Uri
import com.d3vle0.wifi.domain.model.SharedFileTransfer
import kotlinx.coroutines.flow.Flow

interface FileTransferRepository {
    fun observeTransfers(sessionId: String): Flow<List<SharedFileTransfer>>
    suspend fun shareFileWithGroup(documentUri: Uri): Result<SharedFileTransfer>
    suspend fun acceptIncomingFile(transferId: String): Result<Unit>
    suspend fun rejectIncomingFile(transferId: String): Result<Unit>
    suspend fun cancelTransfer(transferId: String): Result<Unit>
    suspend fun retryTransfer(transferId: String): Result<Unit>
    suspend fun exportReceivedFile(transferId: String, destinationUri: Uri): Result<Unit>
}
