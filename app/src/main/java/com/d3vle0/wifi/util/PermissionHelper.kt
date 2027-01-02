package com.d3vle0.wifi.util

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

data class PermissionRationaleItem(
    val title: String,
    val description: String
)

object PermissionHelper {

    /**
     * Returns the exact runtime permissions required by Google Nearby Connections
     * for the current Android API level without requesting unnecessary location access
     * on Android 13+ (where NEARBY_WIFI_DEVICES with neverForLocation replaces location).
     */
    fun getRequiredNearbyPermissions(): List<String> {
        return when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> listOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_ADVERTISE,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.NEARBY_WIFI_DEVICES
            )
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> listOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_ADVERTISE,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            )
            else -> listOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            )
        }
    }

    fun getNotificationPermissions(): List<String> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            listOf(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            emptyList()
        }
    }

    fun getAllSessionRuntimePermissions(): List<String> {
        return getRequiredNearbyPermissions() + getNotificationPermissions()
    }

    fun hasNearbyPermissions(context: Context): Boolean {
        return getRequiredNearbyPermissions().all { perm ->
            ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun hasNotificationPermission(context: Context): Boolean {
        val perms = getNotificationPermissions()
        return perms.isEmpty() || perms.all { perm ->
            ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun getMissingNearbyPermissions(context: Context): List<String> {
        return getRequiredNearbyPermissions().filter { perm ->
            ContextCompat.checkSelfPermission(context, perm) != PackageManager.PERMISSION_GRANTED
        }
    }

    fun getPermissionRationales(): List<PermissionRationaleItem> {
        val items = mutableListOf<PermissionRationaleItem>()
        items += PermissionRationaleItem(
            title = "Nearby Devices",
            description = "Discover and connect to nearby devices over Bluetooth and Wi-Fi."
        )
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            items += PermissionRationaleItem(
                title = "Location (Android 12 and older)",
                description = "Required by Android to scan for nearby Bluetooth and Wi-Fi peers."
            )
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            items += PermissionRationaleItem(
                title = "Notifications",
                description = "Show active session status and incoming file alerts."
            )
        }
        return items
    }
}
