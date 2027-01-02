package com.d3vle0.wifi.ui.screens.session

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.d3vle0.wifi.domain.model.ChatMessage
import com.d3vle0.wifi.domain.model.Participant
import com.d3vle0.wifi.domain.model.RadioStatus
import com.d3vle0.wifi.domain.model.SharedFileTransfer
import com.d3vle0.wifi.domain.model.WifiAppError
import com.d3vle0.wifi.domain.model.WifiSession
import com.d3vle0.wifi.domain.repository.ChatRepository
import com.d3vle0.wifi.domain.repository.FileTransferRepository
import com.d3vle0.wifi.domain.repository.SessionRepository
import com.d3vle0.wifi.domain.usecase.SendGroupMessageUseCase
import com.d3vle0.wifi.domain.usecase.ShareGroupFileUseCase
import com.d3vle0.wifi.ui.navigation.SessionTab
import com.d3vle0.wifi.util.FileStorageHelper
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

data class SessionUiState(
    val session: WifiSession? = null,
    val participants: List<Participant> = emptyList(),
    val messages: List<ChatMessage> = emptyList(),
    val fileTransfers: List<SharedFileTransfer> = emptyList(),
    val selectedTab: SessionTab = SessionTab.CHAT,
    val messageInput: String = "",
    val isSendingMessage: Boolean = false,
    val isPreparingFile: Boolean = false,
    val showLeaveDialog: Boolean = false,
    val radioStatus: RadioStatus = RadioStatus(),
    val bannerError: WifiAppError? = null
) {
    val activeParticipantCount: Int
        get() = participants.count { it.isActivelyConnected }.coerceAtLeast(1)

    val pendingIncomingFilesCount: Int
        get() = fileTransfers.count { it.isAwaitingUserReview }
}

sealed interface SessionUiEvent {
    data class ShowSnackbar(val message: String) : SessionUiEvent
    data class OpenLocalFile(val contentUri: Uri, val mimeType: String) : SessionUiEvent
    data class ShareLocalFile(val contentUri: Uri, val mimeType: String, val fileName: String) : SessionUiEvent
    data object SessionLeft : SessionUiEvent
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SessionViewModel @Inject constructor(
    private val sessionRepository: SessionRepository,
    private val chatRepository: ChatRepository,
    private val fileTransferRepository: FileTransferRepository,
    private val sendGroupMessageUseCase: SendGroupMessageUseCase,
    private val shareGroupFileUseCase: ShareGroupFileUseCase,
    private val fileStorageHelper: FileStorageHelper
) : ViewModel() {

    private data class LocalInteractionState(
        val selectedTab: SessionTab = SessionTab.CHAT,
        val messageInput: String = "",
        val isSendingMessage: Boolean = false,
        val isPreparingFile: Boolean = false,
        val showLeaveDialog: Boolean = false
    )

    private val interactionState = MutableStateFlow(LocalInteractionState())
    private var pendingExportTransferId: String? = null

    private val _events = Channel<SessionUiEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private val messagesFlow = sessionRepository.activeSession.flatMapLatest { session ->
        if (session == null) flowOf(emptyList())
        else chatRepository.observeMessages(session.sessionId)
    }

    private val transfersFlow = sessionRepository.activeSession.flatMapLatest { session ->
        if (session == null) flowOf(emptyList())
        else fileTransferRepository.observeTransfers(session.sessionId)
    }

    val uiState: StateFlow<SessionUiState> = combine(
        sessionRepository.activeSession,
        sessionRepository.participants,
        messagesFlow,
        transfersFlow,
        sessionRepository.radioStatus
    ) { session, participants, messages, transfers, radio ->
        SessionUiState(
            session = session,
            participants = participants,
            messages = messages,
            fileTransfers = transfers,
            radioStatus = radio
        )
    }.combine(
        combine(sessionRepository.latestBannerError, interactionState) { err, local -> err to local }
    ) { base, (bannerErr, local) ->
        base.copy(
            selectedTab = local.selectedTab,
            messageInput = local.messageInput,
            isSendingMessage = local.isSendingMessage,
            isPreparingFile = local.isPreparingFile,
            showLeaveDialog = local.showLeaveDialog,
            bannerError = bannerErr
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SessionUiState()
    )

    fun selectTab(tab: SessionTab) {
        interactionState.update { it.copy(selectedTab = tab) }
    }

    fun onMessageInputChanged(text: String) {
        interactionState.update {
            it.copy(messageInput = text.take(SendGroupMessageUseCase.MAX_MESSAGE_LENGTH))
        }
    }

    fun sendMessage() {
        val currentText = interactionState.value.messageInput
        if (currentText.isBlank() || interactionState.value.isSendingMessage) return

        viewModelScope.launch {
            interactionState.update { it.copy(isSendingMessage = true) }
            val result = sendGroupMessageUseCase(currentText)
            if (result.isSuccess) {
                interactionState.update {
                    it.copy(messageInput = "", isSendingMessage = false)
                }
            } else {
                interactionState.update { it.copy(isSendingMessage = false) }
                _events.send(
                    SessionUiEvent.ShowSnackbar(
                        result.exceptionOrNull()?.localizedMessage ?: "Failed to send message."
                    )
                )
            }
        }
    }

    fun onFilePickedForSharing(uri: Uri) {
        viewModelScope.launch {
            interactionState.update { it.copy(isPreparingFile = true) }
            val result = shareGroupFileUseCase(uri)
            interactionState.update { it.copy(isPreparingFile = false) }
            result.onSuccess { transfer ->
                _events.send(SessionUiEvent.ShowSnackbar("Sharing \"${transfer.fileName}\" with group..."))
            }.onFailure { err ->
                _events.send(
                    SessionUiEvent.ShowSnackbar(
                        err.localizedMessage ?: "Unable to share selected file."
                    )
                )
            }
        }
    }

    fun acceptIncomingFile(transferId: String) {
        viewModelScope.launch {
            fileTransferRepository.acceptIncomingFile(transferId).onFailure { err ->
                _events.send(
                    SessionUiEvent.ShowSnackbar(
                        err.localizedMessage ?: "Could not accept file transfer."
                    )
                )
            }
        }
    }

    fun rejectIncomingFile(transferId: String) {
        viewModelScope.launch {
            fileTransferRepository.rejectIncomingFile(transferId)
        }
    }

    fun cancelTransfer(transferId: String) {
        viewModelScope.launch {
            fileTransferRepository.cancelTransfer(transferId)
        }
    }

    fun retryTransfer(transferId: String) {
        viewModelScope.launch {
            fileTransferRepository.retryTransfer(transferId).onFailure { err ->
                _events.send(
                    SessionUiEvent.ShowSnackbar(
                        err.localizedMessage ?: "Unable to retry transfer."
                    )
                )
            }
        }
    }

    fun openCompletedFile(transfer: SharedFileTransfer) {
        val path = transfer.localFilePath ?: return
        val file = File(path)
        if (!file.exists()) {
            viewModelScope.launch {
                _events.send(SessionUiEvent.ShowSnackbar("File is no longer available on disk."))
            }
            return
        }
        val contentUri = fileStorageHelper.getShareableUri(file)
        viewModelScope.launch {
            _events.send(SessionUiEvent.OpenLocalFile(contentUri, transfer.mimeType))
        }
    }

    fun shareCompletedFileExternally(transfer: SharedFileTransfer) {
        val path = transfer.localFilePath ?: return
        val file = File(path)
        if (!file.exists()) {
            viewModelScope.launch {
                _events.send(SessionUiEvent.ShowSnackbar("File is no longer available on disk."))
            }
            return
        }
        val contentUri = fileStorageHelper.getShareableUri(file)
        viewModelScope.launch {
            _events.send(
                SessionUiEvent.ShareLocalFile(
                    contentUri = contentUri,
                    mimeType = transfer.mimeType,
                    fileName = transfer.fileName
                )
            )
        }
    }

    fun markPendingExportTransfer(transferId: String) {
        pendingExportTransferId = transferId
    }

    fun onExportDestinationSelected(destinationUri: Uri?) {
        val transferId = pendingExportTransferId ?: return
        pendingExportTransferId = null
        if (destinationUri == null) return

        viewModelScope.launch {
            fileTransferRepository.exportReceivedFile(transferId, destinationUri)
                .onSuccess {
                    _events.send(SessionUiEvent.ShowSnackbar("Saved copy to selected folder."))
                }
                .onFailure { err ->
                    _events.send(
                        SessionUiEvent.ShowSnackbar(
                            err.localizedMessage ?: "Failed to save file copy."
                        )
                    )
                }
        }
    }

    fun requestLeaveConfirmation() {
        interactionState.update { it.copy(showLeaveDialog = true) }
    }

    fun dismissLeaveConfirmation() {
        interactionState.update { it.copy(showLeaveDialog = false) }
    }

    fun confirmLeaveSession() {
        viewModelScope.launch {
            interactionState.update { it.copy(showLeaveDialog = false) }
            sessionRepository.leaveSession()
            _events.send(SessionUiEvent.SessionLeft)
        }
    }

    fun triggerReconnect() {
        viewModelScope.launch {
            sessionRepository.triggerManualReconnect()
        }
    }

    fun dismissBannerError() {
        sessionRepository.dismissBannerError()
    }
}
