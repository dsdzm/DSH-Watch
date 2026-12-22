package com.dshwatch.service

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
import androidx.core.content.ContextCompat
import com.dshwatch.MainActivity
import com.dshwatch.R
import com.dshwatch.core.Logx
import com.dshwatch.domain.agent.LocalToolServer

/**
 * 本机工具服务：让 DSH 进程保持在前台并把 `127.0.0.1:18812` 的工具接口挂起来。
 *
 * QQ Max 的机器人调用 DSH 的联网搜索 / B 站查询工具时，会显式
 * `startForegroundService` 拉起这个服务；服务启动后 DSH 进程就在，工具接口可用。
 * 不需要用户事先打开 DSH 界面。DSH 自己打开时也会启动 [LocalToolServer]。
 */
class ToolBridgeService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        runCatching { ensureChannel() }
        enterForeground()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        runCatching { LocalToolServer.start(applicationContext) }
            .onFailure { Logx.w(TAG, "启动本机工具服务失败", it) }
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        }
        super.onDestroy()
    }

    private fun enterForeground() {
        runCatching {
            val n = build()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIFICATION_ID, n)
            }
        }.onFailure { Logx.w(TAG, "进前台失败：${it.message}") }
    }

    private fun build(): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("DSH 工具服务")
            .setContentText("已向本机 QQ Max 开放联网搜索 / B 站查询")
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL) != null) return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "DSH 工具服务", NotificationManager.IMPORTANCE_LOW).apply {
                description = "供本机 QQ Max 调用 DSH 工具时保持进程"
                setShowBadge(false)
                enableVibration(false)
            }
        )
    }

    companion object {
        private const val TAG = "ToolBridgeService"
        private const val CHANNEL = "dsh_tool_bridge"
        private const val NOTIFICATION_ID = 0x5152

        /** 供 QQ Max 通过显式 Intent 拉起（服务在清单里 exported=true）。 */
        const val ACTION_START = "com.dshwatch.TOOL_BRIDGE_START"

        fun start(ctx: Context) {
            runCatching {
                ContextCompat.startForegroundService(
                    ctx,
                    Intent(ctx, ToolBridgeService::class.java).setAction(ACTION_START),
                )
            }.onFailure { Logx.w(TAG, "启动工具服务失败", it) }
        }
    }
}
