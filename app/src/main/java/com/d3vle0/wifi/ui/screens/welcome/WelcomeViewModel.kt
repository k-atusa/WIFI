package com.d3vle0.wifi.ui.screens.welcome

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.d3vle0.wifi.domain.repository.UserPreferencesRepository
import com.d3vle0.wifi.domain.usecase.UpdateNicknameUseCase
import com.d3vle0.wifi.util.NicknameValidationResult
import com.d3vle0.wifi.util.NicknameValidator
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class WelcomeUiState(
    val nicknameInput: String = "",
    val defaultNickname: String = "",
    val validationError: String? = null,
    val isSaving: Boolean = false
) {
    val canContinue: Boolean
        get() = !isSaving && NicknameValidator.validate(nicknameInput) is NicknameValidationResult.Valid
}

sealed interface WelcomeEvent {
    data object OnboardingCompleted : WelcomeEvent
}

@HiltViewModel
class WelcomeViewModel @Inject constructor(
    private val userPreferencesRepository: UserPreferencesRepository,
    private val updateNicknameUseCase: UpdateNicknameUseCase
) : ViewModel() {

    private val _uiState = MutableStateFlow(WelcomeUiState())
    val uiState: StateFlow<WelcomeUiState> = _uiState.asStateFlow()

    private val _events = Channel<WelcomeEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    init {
        viewModelScope.launch {
            val nodeId = userPreferencesRepository.ensureNodeId()
            val prefs = userPreferencesRepository.userPreferences.first()
            val initialNickname = prefs.nickname.ifBlank { nodeId.take(8) }
            _uiState.update { state ->
                state.copy(
                    nicknameInput = state.nicknameInput.ifBlank { initialNickname },
                    defaultNickname = nodeId.take(8)
                )
            }
        }
    }

    fun onNicknameChanged(value: String) {
        val capped = value.take(NicknameValidator.MAX_LENGTH + 4)
        val validationError = if (capped.isBlank()) {
            null
        } else {
            (NicknameValidator.validate(capped) as? NicknameValidationResult.Invalid)?.reason
        }
        _uiState.update {
            it.copy(
                nicknameInput = capped,
                validationError = validationError
            )
        }
    }

    fun submitNickname() {
        val current = _uiState.value.nicknameInput
        when (val check = NicknameValidator.validate(current)) {
            is NicknameValidationResult.Invalid -> {
                _uiState.update { it.copy(validationError = check.reason) }
            }
            is NicknameValidationResult.Valid -> {
                viewModelScope.launch {
                    _uiState.update { it.copy(isSaving = true, validationError = null) }
                    val res = updateNicknameUseCase(check.sanitized)
                    if (res.isSuccess) {
                        _uiState.update { it.copy(isSaving = false) }
                        _events.send(WelcomeEvent.OnboardingCompleted)
                    } else {
                        _uiState.update {
                            it.copy(
                                isSaving = false,
                                validationError = res.exceptionOrNull()?.localizedMessage
                                    ?: "Could not save nickname."
                            )
                        }
                    }
                }
            }
        }
    }
}
