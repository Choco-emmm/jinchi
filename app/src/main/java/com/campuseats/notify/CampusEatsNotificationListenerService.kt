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
import kotlinx.coroutines.delay
import com.campuseats.core.SystemClock

/**
 * 系统通知监听薄适配：只负责把 [StatusBarNotification] 拆成纯数据
 * [NotificationSnapshot] 交给编排层；渠道判定、关键词识别与落盘全部在纯 Kotlin 编排层，
 * 收起请求与系统移除回调按同一通知实例关联。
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
    @Suppress("DEPRECATION")
    private fun messageEntries(extras: Bundle?): List<*> =
        when (val raw = runCatching { extras?.get(Notification.EXTRA_MESSAGES) }.getOrNull()) {
            is Array<*> -> raw.toList()
            is List<*> -> raw
            null -> emptyList<Any>()
            else -> listOf(raw)
        }

    private fun messageTitles(entry: Any?): List<String> {
        val fields = when (entry) {
            is Bundle -> listOfNotNull(entry, entry.getBundle("extras"))
            is Notification.MessagingStyle.Message -> listOf(entry.extras)
            else -> emptyList()
        }
        return fields.flatMap { bundle ->
            listOf(Notification.EXTRA_CONVERSATION_TITLE, "conversationTitle", "groupName")
                .mapNotNull { bundle.getCharSequence(it)?.toString()?.trim() }
        }
    }

    private fun readExpandedText(extras: Bundle?, entries: List<*>): String? {
        extras ?: return null
        val messages = NotificationMessageReader.readMessageTexts(
            entries,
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

    private fun StatusBarNotification.identity() =
        NotificationDismissRequest(packageName, key, tag, id, postTime)

    internal val dismissTracker by lazy {
        NotificationDismissTracker((application as? CampusEatsApplication)?.container?.clock ?: SystemClock()) { target ->
            checkNotNull(activeNotifications).any { it.identity() == target }
        }
    }

    internal fun requestDismiss(request: NotificationDismissRequest, session: Long): DismissAttempt {
        val ticket = dismissTracker.request(request) { key ->
            check(boundService === this && session == listenerSession)
            cancelNotification(key)
        } ?: return DismissAttempt(DismissOutcome.NOT_PRESENT)
        if (ticket.failed) return DismissAttempt(DismissOutcome.UNAVAILABLE, ticket.instanceId)
        scope.launch {
            delay(NotificationDismissTracker.TIMEOUT_MS)
            dismissTracker.timeout(ticket)
        }
        // 即使回调先于审计插入，完成结果也会保留到写入之后。
        return DismissAttempt(DismissOutcome.REQUESTED, ticket.instanceId) {
            scope.launch {
                val status = ticket.completion.await()
                val container = (application as? CampusEatsApplication)?.container ?: return@launch
                runCatching {
                    container.captureAuditLogRepository.updateDismissStatusByInstance(ticket.instanceId, status)
                }
            }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?, rankingMap: RankingMap?, reason: Int) {
        if (sbn != null && boundService === this) {
            dismissTracker.removed(sbn.identity(), reason == REASON_LISTENER_CANCEL)
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn?.notification == null) return
        dismissTracker.posted(sbn.identity())
        val snapshot = snapshotOf(sbn)
        scope.launch {
            val container = (application as? CampusEatsApplication)?.container ?: return@launch
            container.notificationOrchestrator.handle(snapshot)
        }
    }

    @Suppress("DEPRECATION")
    internal fun snapshotOf(sbn: StatusBarNotification): NotificationSnapshot {
        val notification = sbn.notification
        val extras = notification.extras
        val entries = messageEntries(extras)
        val wechat = sbn.packageName == NotificationChannelPolicy.WECHAT_PACKAGE
        val titles = if (wechat) entries.map { messageTitles(it) } else emptyList()
        val visibleEntries = if (wechat) {
            entries.map { if (it is Bundle) it.getCharSequence("text") else it }
        } else entries
        val expandedText = readExpandedText(extras, visibleEntries)
        val flags = notification.flags
        val isGroupSummary = (flags and Notification.FLAG_GROUP_SUMMARY) != 0
        val isOngoing = (flags and Notification.FLAG_ONGOING_EVENT) != 0
        @Suppress("DEPRECATION")
        val hasCustomContentView = notification.contentView != null || notification.bigContentView != null
        val extrasKeys = extras?.keySet()?.sorted().orEmpty()
        val effectiveTime = if (notification.`when` > 0L) notification.`when` else sbn.postTime
        return NotificationSnapshot(
            conversationTitle = extras?.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString(),
            isGroupConversation = extras?.get(Notification.EXTRA_IS_GROUP_CONVERSATION) as? Boolean,
            groupKey = sbn.groupKey,
            messagingConversationTitles = titles.flatten().distinct(),
            incompleteMessageTitles = titles.any { it.isEmpty() },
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
    }

    override fun onListenerConnected() {
        boundService?.dismissTracker?.disconnect()
        listenerSession = sessions.incrementAndGet()
        boundService = this
        val container = (application as? CampusEatsApplication)?.container ?: return
        container.notificationListenerConnectionController.onConnected()
        // 进程退出可能丢失超时任务。仅归档连接前的请求，不重发取消操作。
        val connectedAt = container.clock.nowEpochMillis()
        scope.launch {
            delay(NotificationDismissTracker.TIMEOUT_MS)
            runCatching { container.captureAuditLogRepository.expireDismissRequests(connectedAt) }
        }
        scope.launch { runCatching { container.durableInboxConsumerService.recover() } }
    }

    override fun onDestroy() {
        if (boundService === this) boundService = null
        listenerSession = 0L
        dismissTracker.disconnect()
        super.onDestroy()
    }

    override fun onListenerDisconnected() {
        if (boundService === this) boundService = null
        listenerSession = 0L
        dismissTracker.disconnect()
        val container = (application as? CampusEatsApplication)?.container ?: return
        val component = ComponentName(packageName, javaClass.name)
        // Record the callback synchronously so a later onConnected wins over queued work.
        container.notificationListenerConnectionController.markDisconnected()
        scope.launch {
            container.notificationListenerConnectionController.recover(component)
        }
    }
}
