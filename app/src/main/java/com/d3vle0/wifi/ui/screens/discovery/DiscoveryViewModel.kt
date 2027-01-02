package com.d3vle0.wifi.ui.screens.discovery

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.d3vle0.wifi.domain.model.DiscoveredSession
import com.d3vle0.wifi.domain.model.RadioStatus
import com.d3vle0.wifi.domain.model.WifiAppError
import com.d3vle0.wifi.domain.repository.SessionRepository
import com.d3vle0.wifi.domain.repository.UserPreferencesRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class DiscoveryUiState(
    val nickname: String = "",
    val discoveredSessions: List<DiscoveredSession> = emptyList(),
    val isDiscovering: Boolean = false,
    val isCreatingSession: Boolean = false,
    val showCreateDialog: Boolean = false,
    val sessionNameInput: String = "",
    val radioStatus: RadioStatus = RadioStatus(),
    val bannerError: WifiAppError? = null
) {
    val defaultSessionName: String
        get() = "${nickname.ifBlank { "Cabin" }}'s Lounge"
}

@HiltViewModel
class DiscoveryViewModel @Inject constructor(
    private val sessionRepository: SessionRepository,
    userPreferencesRepository: UserPreferencesRepository
) : ViewModel() {

    private data class DialogState(
        val showCreateDialog: Boolean = false,
        val sessionNameInput: String = "",
        val isCreating: Boolean = false
    )

    private val dialogState = MutableStateFlow(DialogState())

    val uiState: StateFlow<DiscoveryUiState> = combine(
        userPreferencesRepository.userPreferences,
        sessionRepository.discoveredSessions,
        sessionRepository.isDiscovering,
        sessionRepository.radioStatus,
        sessionRepository.latestBannerError
    ) { prefs, sessions, discovering, radio, error ->
        DiscoveryUiState(
            nickname = prefs.nickname,
            discoveredSessions = sessions,
            isDiscovering = discovering,
            radioStatus = radio,
            bannerError = error
        )
    }.combine(dialogState) { base, dialog ->
        base.copy(
            showCreateDialog = dialog.showCreateDialog,
            sessionNameInput = dialog.sessionNameInput,
            isCreatingSession = dialog.isCreating
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = DiscoveryUiState()
    )

    fun onPermissionsReady() {
        viewModelScope.launch {
            if (sessionRepository.activeSession.value == null &&
                !sessionRepository.isDiscovering.value
            ) {
                sessionRepository.startDiscovery()
            }
        }
    }

    fun refreshDiscovery() {
        viewModelScope.launch {
            sessionRepository.refreshDiscovery()
        }
    }

    fun stopDiscoveryWhenLeavingScreen() {
        viewModelScope.launch {
            if (sessionRepository.activeSession.value == null) {
                sessionRepository.stopDiscovery()
            }
        }
    }

    fun openCreateSessionDialog() {
        dialogState.update {
            it.copy(
                showCreateDialog = true,
                sessionNameInput = ""
            )
        }
    }

    fun dismissCreateSessionDialog() {
        dialogState.update {
            it.copy(
                showCreateDialog = false,
                sessionNameInput = ""
            )
        }
    }

    fun onSessionNameChanged(value: String) {
        dialogState.update { it.copy(sessionNameInput = value.take(40)) }
    }

    fun createSession() {
        val sessionName = dialogState.value.sessionNameInput.trim()
            .ifBlank { uiState.value.defaultSessionName }
        viewModelScope.launch {
            dialogState.update { it.copy(isCreating = true) }
            val result = sessionRepository.createSession(sessionName)
            dialogState.update {
                it.copy(
                    isCreating = false,
                    showCreateDialog = result.isFailure,
                    sessionNameInput = if (result.isSuccess) "" else it.sessionNameInput
                )
            }
        }
    }

    fun joinSession(discovered: DiscoveredSession) {
        viewModelScope.launch {
            sessionRepository.joinSession(discovered)
        }
    }

    fun dismissError() {
        sessionRepository.dismissBannerError()
    }
}
