package com.campuseats.notify

import android.content.ComponentName
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.campuseats.core.Clock
import com.campuseats.storage.UserPreferencesRepository

/**
 * 监听连接状态编排：正常连接不触发重绑；断连才请求重绑，并记录最近一次重绑时间。
 * 时间戳经注入的 [Clock] 取时，落盘到 [UserPreferencesRepository]；
 * 只有标准重绑调用成功发出后才写入时间戳，避免把未生效的重试记成已重试。
 */
class NotificationListenerConnectionController(
    private val reconnectPort: NotificationReconnectPort,
    private val preferences: UserPreferencesRepository,
    private val clock: Clock,
    private val hasPermission: () -> Boolean,
) {

    /** 进程内最近一次连接状态；只供顶部健康条判断「监听是否断连」，不落盘。 */
    private val connected = MutableStateFlow(false)
    val connectionState = connected.asStateFlow()

    /** 当前监听服务是否处于已绑定状态。 */
    val isConnected: Boolean
        get() = connected.value

    private var lastAttempt: Long? = null

    @Synchronized
    fun onConnected() {
        connected.value = true
        lastAttempt = null
    }

    fun markDisconnected() { connected.value = false }

    suspend fun onDisconnected(component: ComponentName) {
        markDisconnected()
        recover(component)
    }

    suspend fun recover(component: ComponentName) {
        val requestedAt = synchronized(this) {
            if (!hasPermission()) {
                connected.value = false
                lastAttempt = null
                return
            }
            if (isConnected) return
            val now = clock.nowEpochMillis()
            if (lastAttempt?.let { now - it in 0L until 30_000L } == true) return
            lastAttempt = now
            if (!reconnectPort.requestRebind(component)) return
            now
        }
        preferences.setLastNotifyRebindEpochMillis(requestedAt)
    }
}
