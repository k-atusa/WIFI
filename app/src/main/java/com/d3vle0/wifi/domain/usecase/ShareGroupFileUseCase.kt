package com.d3vle0.wifi.domain.usecase

import android.net.Uri
import com.d3vle0.wifi.domain.model.SharedFileTransfer
import com.d3vle0.wifi.domain.repository.FileTransferRepository
import com.d3vle0.wifi.domain.repository.SessionRepository
import javax.inject.Inject

class ShareGroupFileUseCase @Inject constructor(
    private val fileTransferRepository: FileTransferRepository,
    private val sessionRepository: SessionRepository
) {
    suspend operator fun invoke(uri: Uri): Result<SharedFileTransfer> {
        if (sessionRepository.activeSession.value == null) {
            return Result.failure(IllegalStateException("Join or create a session before sharing files."))
        }
        return fileTransferRepository.shareFileWithGroup(uri)
    }
}
