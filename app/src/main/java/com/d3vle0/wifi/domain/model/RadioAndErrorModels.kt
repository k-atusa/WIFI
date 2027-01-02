package com.d3vle0.wifi.domain.model

data class RadioStatus(
    val isBluetoothSupported: Boolean = true,
    val isBluetoothEnabled: Boolean = true,
    val isBluetoothLeSupported: Boolean = true,
    val isWifiSupported: Boolean = true,
    val isWifiEnabled: Boolean = true
) {
    val isReadyForNearby: Boolean
        get() = (!isBluetoothSupported || isBluetoothEnabled) && (!isWifiSupported || isWifiEnabled)
}

enum class ErrorActionType {
    NONE,
    ENABLE_BLUETOOTH,
    ENABLE_WIFI,
    REQUEST_PERMISSIONS,
    OPEN_APP_SETTINGS,
    RETRY_DISCOVERY,
    RETRY_RECONNECT,
    LEAVE_SESSION
}

data class WifiAppError(
    val id: String,
    val title: String,
    val message: String,
    val actionType: ErrorActionType = ErrorActionType.NONE,
    val actionLabel: String? = null,
    val timestamp: Long = System.currentTimeMillis()
)
