package com.example.poupaisk5

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat

class Socks5VpnService : VpnService() {
    private var tun: ParcelFileDescriptor? = null
    private lateinit var engine: Tun2SocksEngine
    override fun onCreate() { super.onCreate(); engine = Tun2SocksEngine(this) }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_DISCONNECT) { stopTunnel(); stopSelf(); return START_NOT_STICKY }
        startForegroundCompat()
        return try {
            val config = NodeRepository(this).load() ?: error("请先保存 SOCKS5 节点")
            config.validate()?.let { error(it) }
            if (tun != null) return START_STICKY
            val descriptor = Builder().setSession("澎湃 SK5").setMtu(1500).setBlocking(false)
                .addAddress("10.77.0.2", 32).addAddress("fd77::2", 128)
                .addRoute("0.0.0.0", 0).addRoute("::", 0)
                .addDnsServer("1.1.1.1").addDnsServer("2606:4700:4700::1111")
                .addDisallowedApplication(packageName).establish() ?: error("系统未允许创建 VPN 隧道")
            tun = descriptor
            engine.start(descriptor, config)
            updateNotification("转发引擎已启动：${config.host}:${config.port}")
            broadcastState("转发引擎已启动；尚未验证节点连通性")
            START_STICKY
        } catch (t: Throwable) {
            broadcastState("连接失败：${t.message ?: "未知错误"}")
            stopTunnel(); stopSelf(); START_NOT_STICKY
        }
    }
    override fun onRevoke() { stopTunnel(); stopSelf(); super.onRevoke() }
    override fun onDestroy() { stopTunnel(); super.onDestroy() }
    private fun stopTunnel() {
        runCatching { engine.stop() }; runCatching { tun?.close() }; tun = null
        broadcastState("已断开")
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else @Suppress("DEPRECATION") stopForeground(true)
    }
    private fun startForegroundCompat() {
        val id = "sk5_vpn"
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(id, "澎湃 SK5 连接状态", NotificationManager.IMPORTANCE_LOW))
        val n = buildNotification(id, "正在启动 SOCKS5 VPN")
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(NOTIFICATION_ID, n)
    }
    private fun updateNotification(message: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification("sk5_vpn", message))
    }
    private fun buildNotification(channelId: String, message: String): Notification {
        val pending = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, channelId).setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle("澎湃 SK5").setContentText(message).setContentIntent(pending).setOngoing(true).build()
    }
    private fun broadcastState(message: String) {
        sendBroadcast(Intent(ACTION_STATE).setPackage(packageName).putExtra(EXTRA_STATE, message))
    }
    companion object {
        const val ACTION_STATE = "com.example.poupaisk5.STATE"
        const val EXTRA_STATE = "state"
        const val ACTION_DISCONNECT = "com.example.poupaisk5.DISCONNECT"
        private const val NOTIFICATION_ID = 5105
    }
}
