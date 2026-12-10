package com.wififilemanager

import android.app.*
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

class ServerService : Service() {

    companion object {
        const val PORT = 8080
        const val CHANNEL_ID = "wifi_share_channel"
        const val NOTIF_ID = 1001
        @Volatile var isRunning: Boolean = false
        @Volatile var serverIp: String? = null
    }

    private var server: WiFiFileServer? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Promote immediately to comply with Android foreground-service timing.
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("WiFi File Manager")
            .setContentText("Starting WiFi file server…")
            .setSmallIcon(android.R.drawable.ic_menu_share)
            .setOngoing(true)
            .build()
        startForeground(NOTIF_ID, notif)

        if (!isRunning) {
            try {
                val ip = WifiUtils.getWifiIp(this)
                server = WiFiFileServer(this, PORT).also { it.start() }
                serverIp = ip
                isRunning = true
            } catch (e: Exception) {
                server?.stop()
                server = null
                isRunning = false
                serverIp = null
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        try { server?.stop() } catch (_: Exception) {}
        server = null
        isRunning = false
        serverIp = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(
                CHANNEL_ID, "WiFi File Server",
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(ch)
        }
    }
}
