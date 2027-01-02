package com.d3vle0.wifi.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.ServiceCompat
import com.d3vle0.wifi.network.connection.SessionCoordinator
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Foreground Service keeping the offline Nearby Connections session alive independently
 * of Activity lifecycle, screen lock, or app switching.
 *
 * Only terminates the session when the user explicitly triggers [ACTION_LEAVE_SESSION]
 * (either inside the app UI or via the notification's "Leave Session" action).
 */
@AndroidEntryPoint
class WifiSessionService : Service() {

    @Inject
    lateinit var sessionCoordinator: SessionCoordinator

    @Inject
    lateinit var notificationController: AndroidSessionServiceController

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    private var isForegroundStarted = false

    override fun onCreate() {
        super.onCreate()
        notificationController.ensureNotificationChannels()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_OR_UPDATE -> {
                val sessionName = intent.getStringExtra(EXTRA_SESSION_NAME)
                    ?: sessionCoordinator.activeSession.value?.sessionName
                    ?: "WIFI Session"
                val statusText = intent.getStringExtra(EXTRA_STATUS_TEXT)
                    ?: "Active offline session"
                promoteToForeground(sessionName, statusText)
                acquirePartialWakeLock()
            }

            ACTION_LEAVE_SESSION -> {
                serviceScope.launch {
                    sessionCoordinator.leaveSession()
                    stopForegroundAndSelf()
                }
                return START_NOT_STICKY
            }

            ACTION_STOP_SERVICE -> {
                stopForegroundAndSelf()
                return START_NOT_STICKY
            }

            null -> {
                // Process recreated by Android after low-memory kill (START_STICKY)
                promoteToForeground("WIFI Session", "Restoring offline session...")
                acquirePartialWakeLock()
                serviceScope.launch {
                    sessionCoordinator.attemptSessionRecoveryIfNeeded()
                    if (sessionCoordinator.activeSession.value == null) {
                        stopForegroundAndSelf()
                    }
                }
            }
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep session running when user swipes app UI from Recents; only explicit Leave shuts down.
        val active = sessionCoordinator.activeSession.value
        if (active != null) {
            notificationController.updateSessionNotification(
                sessionName = active.sessionName,
                statusText = "Running in background"
            )
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        releasePartialWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun promoteToForeground(sessionName: String, statusText: String) {
        val notification = AndroidSessionServiceController.buildSessionNotification(
            context = this,
            sessionName = sessionName,
            statusText = statusText
        )
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        } else {
            0
        }
        runCatching {
            ServiceCompat.startForeground(
                this,
                AndroidSessionServiceController.SESSION_NOTIFICATION_ID,
                notification,
                fgsType
            )
            isForegroundStarted = true
        }.onFailure {
            // If Android 14+ rejects connectedDevice FGS due to revoked runtime permissions,
            // avoid crashing the process and gracefully stop self.
            if (!isForegroundStarted) {
                stopSelf()
            }
        }
    }

    private fun stopForegroundAndSelf() {
        releasePartialWakeLock()
        if (isForegroundStarted) {
            runCatching {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            }
            isForegroundStarted = false
        }
        stopSelf()
    }

    private fun acquirePartialWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        wakeLock = pm.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "WIFI::OfflineSessionWakeLock"
        ).apply {
            setReferenceCounted(false)
            // Bound to 6 hours per acquisition for battery safety on long-haul flights
            runCatching { acquire(6L * 60L * 60L * 1000L) }
        }
    }

    private fun releasePartialWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
        wakeLock = null
    }

    companion object {
        const val ACTION_START_OR_UPDATE = "com.d3vle0.wifi.service.ACTION_START_OR_UPDATE"
        const val ACTION_LEAVE_SESSION = "com.d3vle0.wifi.service.ACTION_LEAVE_SESSION"
        const val ACTION_STOP_SERVICE = "com.d3vle0.wifi.service.ACTION_STOP_SERVICE"
        const val EXTRA_SESSION_NAME = "extra_session_name"
        const val EXTRA_STATUS_TEXT = "extra_status_text"
    }
}
