package com.zenith.agent

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import java.util.concurrent.atomic.AtomicBoolean

class ZenithRealtimeService : Service() {
    companion object {
        const val ACTION_START = "com.zenith.agent.realtime.START"
        const val ACTION_STOP = "com.zenith.agent.realtime.STOP"
        const val EXTRA_PERMISSION_DATA = "realtime_projection_permission"
        private const val CHANNEL_ID = "zenith_realtime"
        private const val NOTIFICATION_ID = 303
    }

    private var peer: ZenithRealtimePeer? = null
    private val stopping = AtomicBoolean(false)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSession()
                stopSelf(startId)
                return START_NOT_STICKY
            }
            ACTION_START -> {
                if (peer != null) return START_NOT_STICKY
                startForegroundCompat()
                val permissionData = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(EXTRA_PERMISSION_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_PERMISSION_DATA)
                }
                if (permissionData == null) {
                    ZenithOverlayService.resumeVoiceAfterLiveSession()
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                peer = ZenithRealtimePeer(
                    this,
                    permissionData,
                    { status -> updateStatus(status) },
                    { ZenithOverlayService.endLiveSession() },
                    {
                        peer = null
                        ZenithOverlayService.endLiveSession()
                        ZenithOverlayService.resumeVoiceAfterLiveSession()
                        stopSelf()
                    }
                ).also { it.start() }
                return START_NOT_STICKY
            }
            else -> {
                stopSelf(startId)
                return START_NOT_STICKY
            }
        }
    }

    private fun startForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "ZENITH live AI session",
                NotificationManager.IMPORTANCE_LOW
            )
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(channel)
        }
        startForeground(NOTIFICATION_ID, buildNotification("Live session is connecting"))
    }

    private fun buildNotification(status: String): Notification {
        val stopIntent = Intent(this, ZenithRealtimeService::class.java).apply { action = ACTION_STOP }
        val stopPendingIntent = PendingIntent.getService(
            this,
            304,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("ZENITH live AI session")
            .setContentText(status)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stopPendingIntent)
            .build()
    }

    private fun updateStatus(status: String) {
        val terminal = status == "Paused" || status.startsWith("Paused ·")
        if (stopping.get() && !terminal) return
        if (terminal) {
            peer = null
            ZenithOverlayService.endLiveSession()
            ZenithOverlayService.resumeVoiceAfterLiveSession()
        }
        if (!stopping.get()) {
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .notify(NOTIFICATION_ID, buildNotification(status))
        }
        ZenithOverlayService.updateStatus(status)
    }

    private fun stopSession() {
        if (!stopping.compareAndSet(false, true)) return
        ZenithOverlayService.endLiveSession()
        // Resume local microphone only after the peer has completed cleanup.
        peer?.stop()
    }

    override fun onDestroy() {
        if (peer == null) {
            ZenithOverlayService.endLiveSession()
            ZenithOverlayService.resumeVoiceAfterLiveSession()
        }
        stopSession()
        stopForeground(true)
        super.onDestroy()
    }
}
