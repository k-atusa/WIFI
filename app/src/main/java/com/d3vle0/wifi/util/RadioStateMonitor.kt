package com.d3vle0.wifi.util

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import androidx.core.content.ContextCompat
import com.d3vle0.wifi.domain.model.RadioStatus
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

interface RadioStatusProvider {
    val radioStatus: StateFlow<RadioStatus>
    fun refresh(): RadioStatus
}

@Singleton
class RadioStateMonitor @Inject constructor(
    @ApplicationContext private val context: Context
) : RadioStatusProvider {
    private val bluetoothManager =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val wifiManager =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    private val _radioStatus = MutableStateFlow(readCurrentStatus())
    override val radioStatus: StateFlow<RadioStatus> = _radioStatus.asStateFlow()

    private var isRegistered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            refresh()
        }
    }

    init {
        register()
    }

    @Synchronized
    fun register() {
        if (isRegistered) return
        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        isRegistered = true
        refresh()
    }

    override fun refresh(): RadioStatus {
        val updated = readCurrentStatus()
        _radioStatus.value = updated
        return updated
    }

    private fun readCurrentStatus(): RadioStatus {
        val pm = context.packageManager
        val hasBt = pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH)
        val hasBle = pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)
        val hasWifi = pm.hasSystemFeature(PackageManager.FEATURE_WIFI)

        val btEnabled = runCatching {
            bluetoothManager?.adapter?.isEnabled ?: false
        }.getOrDefault(false)

        val wifiEnabled = runCatching {
            wifiManager?.isWifiEnabled ?: false
        }.getOrDefault(false)

        return RadioStatus(
            isBluetoothSupported = hasBt,
            isBluetoothEnabled = btEnabled,
            isBluetoothLeSupported = hasBle,
            isWifiSupported = hasWifi,
            isWifiEnabled = wifiEnabled
        )
    }
}
