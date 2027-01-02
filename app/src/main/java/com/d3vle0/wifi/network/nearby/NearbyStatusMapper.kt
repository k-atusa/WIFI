package com.d3vle0.wifi.network.nearby

import com.google.android.gms.common.api.ApiException
import com.google.android.gms.nearby.connection.ConnectionsStatusCodes
import com.d3vle0.wifi.domain.model.ErrorActionType
import com.d3vle0.wifi.domain.model.WifiAppError
import java.util.UUID

object NearbyStatusMapper {

    // Documented Nearby Connections numeric codes for internal Wi-Fi / permission statuses
    private const val CODE_WIFI_LAN_ERROR = 8029
    private val MISSING_PERMISSION_CODES = 8030..8039

    fun mapException(throwable: Throwable, fallbackTitle: String): WifiAppError {
        val statusCode = (throwable as? ApiException)?.statusCode
        return if (statusCode != null) {
            mapStatusCode(statusCode, fallbackTitle)
        } else if (throwable is SecurityException) {
            WifiAppError(
                id = UUID.randomUUID().toString(),
                title = "Permissions Required",
                message = "WIFI needs Nearby Devices permissions to communicate offline.",
                actionType = ErrorActionType.REQUEST_PERMISSIONS,
                actionLabel = "Grant Permissions"
            )
        } else {
            WifiAppError(
                id = UUID.randomUUID().toString(),
                title = fallbackTitle,
                message = throwable.localizedMessage ?: "An unexpected local communication error occurred.",
                actionType = ErrorActionType.NONE
            )
        }
    }

    fun mapStatusCode(statusCode: Int, fallbackTitle: String = "Nearby Connection Issue"): WifiAppError {
        val statusName = ConnectionsStatusCodes.getStatusCodeString(statusCode)
        return when {
            statusCode == ConnectionsStatusCodes.STATUS_BLUETOOTH_ERROR -> WifiAppError(
                id = UUID.randomUUID().toString(),
                title = "Bluetooth Unavailable",
                message = "Bluetooth encountered an error or is turned off. Enable Bluetooth to discover and connect to nearby friends.",
                actionType = ErrorActionType.ENABLE_BLUETOOTH,
                actionLabel = "Bluetooth Settings"
            )
            statusCode == CODE_WIFI_LAN_ERROR || statusName.contains("WIFI", ignoreCase = true) -> WifiAppError(
                id = UUID.randomUUID().toString(),
                title = "Wi-Fi Radio Issue",
                message = "Local Wi-Fi peer connection failed. Make sure Wi-Fi is turned on (no internet router required).",
                actionType = ErrorActionType.ENABLE_WIFI,
                actionLabel = "Wi-Fi Settings"
            )
            statusCode == ConnectionsStatusCodes.STATUS_CONNECTION_REJECTED -> WifiAppError(
                id = UUID.randomUUID().toString(),
                title = "Connection Declined",
                message = "The session host declined or could not accept the connection request.",
                actionType = ErrorActionType.RETRY_DISCOVERY,
                actionLabel = "Refresh"
            )
            statusCode in MISSING_PERMISSION_CODES ||
                statusName.contains("MISSING_PERMISSION", ignoreCase = true) -> WifiAppError(
                id = UUID.randomUUID().toString(),
                title = "Permissions Required",
                message = "WIFI needs Nearby Devices permissions ($statusName) to communicate offline.",
                actionType = ErrorActionType.REQUEST_PERMISSIONS,
                actionLabel = "Grant Permissions"
            )
            statusCode == ConnectionsStatusCodes.STATUS_ENDPOINT_UNKNOWN ||
                statusCode == ConnectionsStatusCodes.STATUS_ENDPOINT_IO_ERROR -> WifiAppError(
                id = UUID.randomUUID().toString(),
                title = "Device Out of Range",
                message = "Lost radio link with the nearby device. Move closer and try again.",
                actionType = ErrorActionType.RETRY_DISCOVERY,
                actionLabel = "Retry"
            )
            else -> WifiAppError(
                id = UUID.randomUUID().toString(),
                title = fallbackTitle,
                message = "Nearby status: $statusName ($statusCode).",
                actionType = ErrorActionType.NONE
            )
        }
    }
}
