package com.mgxd.mirror.network

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.mgxd.mirror.MainActivity
import com.mgxd.mirror.R
import com.mgxd.mirror.util.NetUtils

/**
 * 局域网共享聊天的前台服务（条目 N2）。
 *
 * Android 上 ServerSocket 长驻必须挂前台服务，否则息屏后会被系统回收。
 * 通知栏会常驻显示访问地址，点击可回到 App。
 */
class LanChatService : Service() {

    private var server: LanChatServer? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
        if (server == null) {
            server = LanChatServer(applicationContext).also { it.start() }
        }
        instance = server
        running = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 若服务被系统重启，确保服务器仍在跑
        if (server?.isRunning != true) {
            server?.stop()
            server = LanChatServer(applicationContext).also { it.start() }
            instance = server
        }
        running = true
        return START_STICKY
    }

    override fun onDestroy() {
        server?.stop()
        server = null
        instance = null
        running = false
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (e: Exception) {
            // 兼容低版本
        }
        super.onDestroy()
    }

    private fun buildNotification(): android.app.Notification {
        val ip = NetUtils.localIpAddress() ?: "本机IP"
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("局域网共享聊天进行中")
            .setContentText("同一个 Wi-Fi 下访问 http://$ip:${LanChatServer.DEFAULT_PORT}")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        "局域网共享",
                        NotificationManager.IMPORTANCE_LOW
                    ).apply {
                        description = "局域网共享聊天运行状态"
                        setShowBadge(false)
                    }
                )
            }
        }
    }

    companion object {
        private const val CHANNEL_ID = "lan_share"
        private const val NOTIFICATION_ID = 2001

        @Volatile
        private var instance: LanChatServer? = null

        @Volatile
        var running: Boolean = false
            private set

        fun isRunning(): Boolean = running

        fun start(context: Context) {
            val intent = Intent(context, LanChatService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, LanChatService::class.java))
            running = false
        }
    }
}