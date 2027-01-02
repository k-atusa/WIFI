package com.d3vle0.wifi.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.d3vle0.wifi.MainActivity
import com.d3vle0.wifi.R
import com.d3vle0.wifi.util.PermissionHelper
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AndroidSessionServiceController @Inject constructor(
    @ApplicationContext private val context: Context
) : SessionServiceController {

    private val alertNotificationIdGenerator = AtomicInteger(2000)

    init {
        ensureNotificationChannels()
    }

    fun ensureNotificationChannels() {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return

        val sessionChannel = NotificationChannel(
            CHANNEL_ACTIVE_SESSION,
            context.getString(R.string.notification_channel_session_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = context.getString(R.string.notification_channel_session_desc)
            setShowBadge(false)
        }

        val transferChannel = NotificationChannel(
            CHANNEL_TRANSFERS,
            context.getString(R.string.notification_channel_transfers_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = context.getString(R.string.notification_channel_transfers_desc)
        }

        manager.createNotificationChannels(listOf(sessionChannel, transferChannel))
    }

    override fun ensureForegroundSessionRunning(sessionName: String, statusText: String) {
        val intent = Intent(context, WifiSessionService::class.java).apply {
            action = WifiSessionService.ACTION_START_OR_UPDATE
            putExtra(WifiSessionService.EXTRA_SESSION_NAME, sessionName)
            putExtra(WifiSessionService.EXTRA_STATUS_TEXT, statusText)
        }
        runCatching {
            ContextCompat.startForegroundService(context, intent)
        }
    }

    @SuppressLint("MissingPermission")
    override fun updateSessionNotification(sessionName: String, statusText: String) {
        if (!PermissionHelper.hasNotificationPermission(context)) return
        val notification = buildSessionNotification(context, sessionName, statusText)
        runCatching {
            NotificationManagerCompat.from(context).notify(SESSION_NOTIFICATION_ID, notification)
        }
    }

    @SuppressLint("MissingPermission")
    override fun notifyIncomingFileOffer(
        senderNickname: String,
        fileName: String,
        sizeLabel: String
    ) {
        if (!PermissionHelper.hasNotificationPermission(context)) return
        val openPendingIntent = createOpenAppPendingIntent(context, destinationTab = "files")
        val notification = NotificationCompat.Builder(context, CHANNEL_TRANSFERS)
            .setSmallIcon(R.drawable.ic_wifi_notification)
            .setContentTitle("Incoming File from $senderNickname")
            .setContentText("$fileName ($sizeLabel)")
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(openPendingIntent)
            .build()

        runCatching {
            NotificationManagerCompat.from(context)
                .notify(alertNotificationIdGenerator.incrementAndGet(), notification)
        }
    }

    @SuppressLint("MissingPermission")
    override fun notifyFileReceived(
        senderNickname: String,
        fileName: String,
        sessionId: String
    ) {
        if (!PermissionHelper.hasNotificationPermission(context)) return
        val openPendingIntent = createOpenAppPendingIntent(context, destinationTab = "files")
        val notification = NotificationCompat.Builder(context, CHANNEL_TRANSFERS)
            .setSmallIcon(R.drawable.ic_wifi_notification)
            .setContentTitle("File Received from $senderNickname")
            .setContentText("$fileName saved")
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(openPendingIntent)
            .build()

        runCatching {
            NotificationManagerCompat.from(context)
                .notify(alertNotificationIdGenerator.incrementAndGet(), notification)
        }
    }

    override fun stopForegroundSession() {
        val intent = Intent(context, WifiSessionService::class.java).apply {
            action = WifiSessionService.ACTION_STOP_SERVICE
        }
        runCatching {
            context.startService(intent)
        }.onFailure {
            runCatching { context.stopService(Intent(context, WifiSessionService::class.java)) }
        }
    }

    companion object {
        const val CHANNEL_ACTIVE_SESSION = "wifi_active_session_channel"
        const val CHANNEL_TRANSFERS = "wifi_file_transfers_channel"
        const val SESSION_NOTIFICATION_ID = 1001
        const val EXTRA_NAVIGATE_TAB = "extra_navigate_tab"

        fun buildSessionNotification(
            context: Context,
            sessionName: String,
            statusText: String
        ): Notification {
            val openPendingIntent = createOpenAppPendingIntent(context)

            val leaveIntent = Intent(context, WifiSessionService::class.java).apply {
                action = WifiSessionService.ACTION_LEAVE_SESSION
            }
            val leavePendingIntent = PendingIntent.getService(
                context,
                102,
                leaveIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            return NotificationCompat.Builder(context, CHANNEL_ACTIVE_SESSION)
                .setSmallIcon(R.drawable.ic_wifi_notification)
                .setContentTitle(sessionName.ifBlank { "WIFI Offline Session" })
                .setContentText(statusText.ifBlank { "Connected offline" })
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .setContentIntent(openPendingIntent)
                .addAction(
                    0,
                    context.getString(R.string.notification_action_open),
                    openPendingIntent
                )
                .addAction(
                    0,
                    context.getString(R.string.notification_action_leave),
                    leavePendingIntent
                )
                .build()
        }

        private fun createOpenAppPendingIntent(
            context: Context,
            destinationTab: String? = null
        ): PendingIntent {
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                if (destinationTab != null) {
                    putExtra(EXTRA_NAVIGATE_TAB, destinationTab)
                }
            }
            return PendingIntent.getActivity(
                context,
                if (destinationTab == "files") 103 else 101,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }
}
