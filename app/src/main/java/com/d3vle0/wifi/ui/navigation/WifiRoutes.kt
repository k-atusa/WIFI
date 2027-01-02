package com.d3vle0.wifi.ui.navigation

import kotlinx.serialization.Serializable

sealed interface WifiRoute {
    @Serializable
    data object Welcome : WifiRoute

    @Serializable
    data object Discovery : WifiRoute

    @Serializable
    data object ActiveSession : WifiRoute

    @Serializable
    data object Settings : WifiRoute
}

enum class SessionTab(val label: String) {
    CHAT("Chat"),
    FILES("Files"),
    PARTICIPANTS("People")
}
