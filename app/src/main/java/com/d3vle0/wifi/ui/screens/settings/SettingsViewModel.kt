package com.d3vle0.wifi.ui.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.d3vle0.wifi.domain.model.ThemeMode
import com.d3vle0.wifi.domain.model.UserPreferences
import com.d3vle0.wifi.domain.model.WifiSession
import com.d3vle0.wifi.domain.repository.SessionRepository
import com.d3vle0.wifi.domain.repository.UserPreferencesRepository
import com.d3vle0.wifi.domain.usecase.UpdateNicknameUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SettingsUiState(
    val preferences: UserPreferences = UserPreferences(nickname = "", nodeId = ""),
    val activeSession: WifiSession? = null,
    val showNicknameDialog: Boolean = false,
    val nicknameDraft: String = "",
    val nicknameError: String? = null,
    val showLeaveDialog: Boolean = false
)

sealed interface SettingsEvent {
    data class ShowMessage(val message: String) : SettingsEvent
    data object LeftSession : SettingsEvent
}

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val userPreferencesRepository: UserPreferencesRepository,
    private val sessionRepository: SessionRepository,
    private val updateNicknameUseCase: UpdateNicknameUseCase
) : ViewModel() {

    private data class DialogDraftState(
        val showNicknameDialog: Boolean = false,
        val nicknameDraft: String = "",
        val nicknameError: String? = null,
        val showLeaveDialog: Boolean = false
    )

    private val dialogState = MutableStateFlow(DialogDraftState())
    private val _events = Channel<SettingsEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    val uiState: StateFlow<SettingsUiState> = combine(
        userPreferencesRepository.userPreferences,
        sessionRepository.activeSession,
        dialogState
    ) { prefs, session, dialog ->
        SettingsUiState(
            preferences = prefs,
            activeSession = session,
            showNicknameDialog = dialog.showNicknameDialog,
            nicknameDraft = dialog.nicknameDraft,
            nicknameError = dialog.nicknameError,
            showLeaveDialog = dialog.showLeaveDialog
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SettingsUiState()
    )

    fun openNicknameDialog() {
        val current = uiState.value.preferences.nickname
        dialogState.update {
            it.copy(
                showNicknameDialog = true,
                nicknameDraft = current,
                nicknameError = null
            )
        }
    }

    fun dismissNicknameDialog() {
        dialogState.update { it.copy(showNicknameDialog = false, nicknameError = null) }
    }

    fun onNicknameDraftChanged(value: String) {
        dialogState.update { it.copy(nicknameDraft = value.take(28), nicknameError = null) }
    }

    fun saveNickname() {
        val draft = dialogState.value.nicknameDraft
        viewModelScope.launch {
            val res = updateNicknameUseCase(draft)
            res.onSuccess { clean ->
                dialogState.update { it.copy(showNicknameDialog = false, nicknameError = null) }
                _events.send(SettingsEvent.ShowMessage("Nickname updated to \"$clean\""))
            }.onFailure { err ->
                dialogState.update {
                    it.copy(nicknameError = err.localizedMessage ?: "Invalid nickname.")
                }
            }
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            userPreferencesRepository.updateThemeMode(mode)
        }
    }

    fun setDynamicColor(enabled: Boolean) {
        viewModelScope.launch {
            userPreferencesRepository.updateDynamicColor(enabled)
        }
    }

    fun setAutoAcceptSmallFiles(enabled: Boolean) {
        viewModelScope.launch {
            userPreferencesRepository.updateAutoAcceptSmallFiles(enabled)
        }
    }

    fun requestLeaveSession() {
        dialogState.update { it.copy(showLeaveDialog = true) }
    }

    fun dismissLeaveSession() {
        dialogState.update { it.copy(showLeaveDialog = false) }
    }

    fun confirmLeaveSession() {
        viewModelScope.launch {
            dialogState.update { it.copy(showLeaveDialog = false) }
            sessionRepository.leaveSession()
            _events.send(SettingsEvent.LeftSession)
        }
    }
}
