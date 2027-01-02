package com.d3vle0.wifi.data.local.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.d3vle0.wifi.data.model.SharedFileEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SharedFileDao {

    @Query(
        """
        SELECT * FROM shared_files
        WHERE sessionId = :sessionId
        ORDER BY timestamp DESC, transferId ASC
        """
    )
    fun observeTransfersForSession(sessionId: String): Flow<List<SharedFileEntity>>

    @Query("SELECT * FROM shared_files WHERE transferId = :transferId LIMIT 1")
    suspend fun getTransferById(transferId: String): SharedFileEntity?

    @Query("SELECT * FROM shared_files WHERE payloadId = :payloadId LIMIT 1")
    suspend fun getTransferByPayloadId(payloadId: Long): SharedFileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTransfer(transfer: SharedFileEntity)

    @Query(
        """
        UPDATE shared_files
        SET payloadId = :payloadId,
            status = :status
        WHERE transferId = :transferId
        """
    )
    suspend fun bindPayloadId(transferId: String, payloadId: Long, status: String)

    @Query(
        """
        UPDATE shared_files
        SET status = :status,
            bytesTransferred = :bytesTransferred,
            recipientCount = :recipientCount,
            completedRecipients = :completedRecipients
        WHERE transferId = :transferId
        """
    )
    suspend fun updateProgress(
        transferId: String,
        status: String,
        bytesTransferred: Long,
        recipientCount: Int,
        completedRecipients: Int
    )

    @Query(
        """
        UPDATE shared_files
        SET status = :status,
            localFilePath = COALESCE(:localFilePath, localFilePath),
            bytesTransferred = :bytesTransferred,
            errorMessage = :errorMessage
        WHERE transferId = :transferId
        """
    )
    suspend fun updateFinalState(
        transferId: String,
        status: String,
        localFilePath: String?,
        bytesTransferred: Long,
        errorMessage: String?
    )

    @Query(
        """
        UPDATE shared_files
        SET status = 'FAILED',
            errorMessage = :reason
        WHERE sessionId = :sessionId
          AND status IN ('QUEUED', 'IN_PROGRESS')
        """
    )
    suspend fun failInterruptedTransfers(sessionId: String, reason: String)
}
