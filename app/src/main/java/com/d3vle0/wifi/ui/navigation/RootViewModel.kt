package com.d3vle0.wifi.ui.navigation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.d3vle0.wifi.domain.model.ThemeMode
import com.d3vle0.wifi.domain.repository.SessionRepository
import com.d3vle0.wifi.domain.repository.UserPreferencesRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class RootAppState(
    val isReady: Boolean = false,
    val hasNickname: Boolean = false,
    val hasActiveSession: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true
)

@HiltViewModel
class RootViewModel @Inject constructor(
    private val userPreferencesRepository: UserPreferencesRepository,
    private val sessionRepository: SessionRepository
) : ViewModel() {

    private val isInitialized = MutableStateFlow(false)

    val rootState: StateFlow<RootAppState> = combine(
        isInitialized,
        userPreferencesRepository.userPreferences,
        sessionRepository.activeSession
    ) { initialized, prefs, activeSession ->
        RootAppState(
            isReady = initialized,
            hasNickname = prefs.hasCompletedOnboarding,
            hasActiveSession = activeSession != null,
            themeMode = prefs.themeMode,
            dynamicColor = prefs.dynamicColor
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = RootAppState(isReady = false)
    )

    init {
        viewModelScope.launch {
            userPreferencesRepository.ensureNodeId()
            sessionRepository.attemptSessionRecoveryIfNeeded()
            isInitialized.value = true
        }
    }
}
