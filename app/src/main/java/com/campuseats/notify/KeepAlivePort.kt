package com.campuseats.notify

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import com.campuseats.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 后台常驻保活通知薄端口：开关开启后显示常驻通知，关闭后移除；测试注入 Fake，不触碰 NotificationManager。
 */
interface KeepAlivePort {
    val startFailed: StateFlow<Boolean> get() = NO_FAILURE

    /** 按开关状态显示 / 取消常驻保活通知。 */
    fun setKeepAliveNotification(enabled: Boolean)
}

private val NO_FAILURE = MutableStateFlow(false)

object NoOpKeepAlivePort : KeepAlivePort {
    override fun setKeepAliveNotification(enabled: Boolean) = Unit
}

class AndroidKeepAlivePort(
    private val context: Context,
) : KeepAlivePort {

    private var requested = false
    override val startFailed = MutableStateFlow(false)

    @Synchronized
    override fun setKeepAliveNotification(enabled: Boolean) {
        val service = Intent(context, GroupWatchService::class.java)
        if (!enabled) {
            context.stopService(service)
            requested = false
            startFailed.value = false
            context.getSystemService(NotificationManager::class.java)?.cancel(WATCH_ID)
        } else if (!requested) {
            try {
                checkNotNull(context.startForegroundService(service))
                startFailed.value = false
            } catch (e: RuntimeException) {
                startFailed.value = true
                throw e
            }
            requested = true
        }
    }

    @Synchronized
    internal fun stopped() { requested = false }
}

private const val WATCH_ID = 2001
private const val CHANNEL_ID = "keep_alive"

class GroupWatchService : Service() {
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "后台保活", NotificationManager.IMPORTANCE_LOW))
            val notification = NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_jinchi)
                .setContentTitle("今吃 · 后台保活中")
                .setContentText("可在今吃的通知捕获设置中关闭")
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .build()
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(WATCH_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(WATCH_ID, notification)
            }
        } catch (_: RuntimeException) {
            val app = application as? com.campuseats.CampusEatsApplication
            (app?.container?.keepAlivePort as? AndroidKeepAlivePort)?.startFailed?.value = true
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        val app = application as? com.campuseats.CampusEatsApplication
        (app?.container?.keepAlivePort as? AndroidKeepAlivePort)?.stopped()
        super.onDestroy()
    }
}
