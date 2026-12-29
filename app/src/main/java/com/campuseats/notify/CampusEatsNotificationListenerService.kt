package com.campuseats.notify

import android.app.Notification
import android.content.ComponentName
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.campuseats.CampusEatsApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 系统通知监听薄适配：只负责把 [StatusBarNotification] 拆成纯数据
 * [NotificationSnapshot] 交给编排层；渠道判定、关键词识别与落盘全部在纯 Kotlin 编排层，
 * 本类不写任何业务规则，也从不改写或清除用户的通知。
 */
class CampusEatsNotificationListenerService : NotificationListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    internal var listenerSession = 0L
        private set

    companion object {
        private val sessions = java.util.concurrent.atomic.AtomicLong()
        /** 当前已绑定的监听服务实例；断连 / 解绑时清空。读取通知栏活跃会话只能经由本实例。 */
        @Volatile
        var boundService: CampusEatsNotificationListenerService? = null
            private set
    }

    /**
     * 读取 MessagingStyle 消息列表与多行文本。
     * 消息原始值兼容数组 / 列表 / 单条对象 / 纯文本；类型不符的元素跳过，
     * 单条类型异常不会丢掉整条通知。
     */
    private fun readExpandedText(extras: Bundle?): String? {
        extras ?: return null
        val messages = NotificationMessageReader.readMessageTexts(
            runCatching { extras.get(Notification.EXTRA_MESSAGES) }.getOrNull(),
        )
        val textLines = NotificationMessageReader.readMessageTexts(
            runCatching { extras.get(Notification.EXTRA_TEXT_LINES) }.getOrNull(),
        )
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        return NotificationMessageReader.mergeExpandedText(bigText, messages, textLines)
    }

    private fun readLiveFocusPayload(extras: Bundle?): String? {
        extras ?: return null
        val candidateKeys = listOf(
            "miui.focus.param",
            "miui.focus.param.custom",
            "hw_capsule_param",
            "huawei.live_view",
            "live_view_data",
            "oplus.live.param",
            "com.oplus.exsystemservice.live_data",
            "fluid_cloud_data",
            "vivo.island.param",
            "origin_island_data",
        )
        for (key in candidateKeys) {
            val value = runCatching { extras.getCharSequence(key)?.toString() }
                .getOrNull()
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            if (value != null) return value.take(8192)
        }
        return null
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val notification = sbn?.notification ?: return
        val extras = notification.extras
        val expandedText = readExpandedText(extras)
        val flags = notification.flags
        val isGroupSummary = (flags and Notification.FLAG_GROUP_SUMMARY) != 0
        val isOngoing = (flags and Notification.FLAG_ONGOING_EVENT) != 0
        @Suppress("DEPRECATION")
        val hasCustomContentView = notification.contentView != null || notification.bigContentView != null
        val extrasKeys = extras?.keySet()?.sorted().orEmpty()
        val effectiveTime = if (notification.`when` > 0L) notification.`when` else sbn.postTime
        val snapshot = NotificationSnapshot(
            packageName = sbn.packageName,
            channelId = notification.channelId,
            category = notification.category,
            title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            text = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
            expandedText = expandedText,
            key = sbn.key,
            tag = sbn.tag,
            id = sbn.id,
            postTimeMillis = effectiveTime,
            systemPostTimeMillis = sbn.postTime,
            listenerSession = listenerSession,
            isGroupSummary = isGroupSummary,
            isOngoing = isOngoing,
            hasCustomContentView = hasCustomContentView,
            subText = extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString(),
            bigTitle = extras?.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString(),
            extrasKeys = extrasKeys,
            liveFocusPayload = readLiveFocusPayload(extras),
        )
        scope.launch {
            val container = (application as? CampusEatsApplication)?.container ?: return@launch
            container.notificationOrchestrator.handle(snapshot)
        }
    }

    override fun onListenerConnected() {
        listenerSession = sessions.incrementAndGet()
        boundService = this
        val container = (application as? CampusEatsApplication)?.container ?: return
        container.notificationListenerConnectionController.onConnected()
        scope.launch { runCatching { container.durableInboxConsumerService.recover() } }
    }

    override fun onDestroy() {
        if (boundService === this) boundService = null
        listenerSession = 0L
        super.onDestroy()
    }

    override fun onListenerDisconnected() {
        if (boundService === this) boundService = null
        listenerSession = 0L
        val container = (application as? CampusEatsApplication)?.container ?: return
        val component = ComponentName(packageName, javaClass.name)
        // Record the callback synchronously so a later onConnected wins over queued work.
        container.notificationListenerConnectionController.markDisconnected()
        scope.launch {
            container.notificationListenerConnectionController.recover(component)
        }
    }
}
