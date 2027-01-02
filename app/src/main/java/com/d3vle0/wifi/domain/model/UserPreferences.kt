package com.d3vle0.wifi.domain.model

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK
}

data class UserPreferences(
    val nickname: String,
    val nodeId: String,
    val hasCompletedOnboarding: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val autoAcceptSmallFiles: Boolean = false
)

data class ActiveSessionSnapshot(
    val sessionId: String,
    val sessionName: String,
    val isHost: Boolean,
    val hostNodeId: String,
    val hostNickname: String,
    val createdAt: Long
)
