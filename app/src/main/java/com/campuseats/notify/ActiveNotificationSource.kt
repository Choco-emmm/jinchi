package com.campuseats.notify

import com.campuseats.core.Clock
import com.campuseats.core.DAY_MILLIS
import com.campuseats.storage.BoundSourceMatcher
import com.campuseats.storage.CaptureAuditLog

/**
 * 冷启动导群候选会话（隐私白名单模型）。
 *
 * 只暴露群名、来源 App 与最近活跃时间三类元数据；**绝不**携带消息正文、标题原文或聊天内容，
 * 因此本结构根本不声明 body / text / rawBody / title 之类字段，而不是「存了再清空」。
 */
data class ActiveNotificationSourceItem(
    /** 群名 / 会话名（通知标题口径）。 */
    val groupName: String,
    /** 来源 App 展示名（微信 / 企业微信 / 微店 / 本地记录）。 */
    val sourceApp: String,
    /** 最近一次活跃时间（epoch 毫秒）。 */
    val lastActiveEpochMillis: Long,
)

/**
 * 系统隔离端口：读取当前通知栏活跃会话，供冷启动向导一键多选批量建发团来源。
 *
 * 实现侧只做系统通知读取与白名单渠道判定；本地近 7 天未绑定记录的合并由
 * [ActiveNotificationSourceMerger] 在纯 Kotlin 编排层完成，测试注入 Fake。
 */
interface ActiveNotificationSource {
    /** 当前通知栏内仍活跃、且属于可监听渠道的会话候选；读不到系统会话时返回空列表。 */
    suspend fun activeSessions(): List<ActiveNotificationSourceItem>
}

/** 测试 / 装配兜底：不触碰任何系统通知，返回空候选。 */
object NoOpActiveNotificationSource : ActiveNotificationSource {
    override suspend fun activeSessions(): List<ActiveNotificationSourceItem> = emptyList()
}

/**
 * 双来源合并编排（纯 Kotlin，零 Android 依赖）：
 * 把「当前通知栏活跃会话」与「本地近 7 天收到过但未绑定、未屏蔽的群通知元数据」按群名归一化去重合并，
 * 同名取最近活跃时间较新的一条；已绑定与已屏蔽的来源不进入候选。
 */
object ActiveNotificationSourceMerger {

    /** 本地未绑定记录的回溯窗口：与捕获日志一致，只看最近 7 天。 */
    const val LOCAL_WINDOW_MILLIS: Long = 7 * DAY_MILLIS

    private val GROUP_CHAT_APPS = setOf("微信", "企业微信", "微信群")
    private val NON_CHAT_TITLES = setOf("服务通知", "订阅消息", "微信团队", "微信支付", "文件传输助手")

    /**
     * 「选择最近群聊」只接受聊天类来源：微信 / 企业微信会话。
     * 美团、淘宝闪购等外卖平台，微店订阅消息，以及来源不明的旧本地记录不是群聊，不应混入。
     */
    fun isGroupChatSourceApp(sourceApp: String): Boolean = sourceApp in GROUP_CHAT_APPS

    fun isGroupChatCandidate(item: ActiveNotificationSourceItem): Boolean =
        isGroupChatSourceApp(item.sourceApp) && item.groupName.trim() !in NON_CHAT_TITLES

    fun merge(
        systemSessions: List<ActiveNotificationSourceItem>,
        localLogs: List<CaptureAuditLog>,
        boundNames: Set<String>,
        ignoredSources: Set<String>,
        clock: Clock,
    ): List<ActiveNotificationSourceItem> {
        val cutoff = clock.nowEpochMillis() - LOCAL_WINDOW_MILLIS
        val bound = boundNames.map { BoundSourceMatcher.normalizeName(it) }.toSet()
        val ignored = ignoredSources.map { BoundSourceMatcher.normalizeName(it) }.toSet()

        val candidates = LinkedHashMap<String, ActiveNotificationSourceItem>()
        val chatSessions = systemSessions.filter { isGroupChatCandidate(it) }
        val localItems = localLogs.filter { it.sourceName == NotifySource.WECHAT_GROUP.name }
            .mapNotNull { log -> log.toLocalItem(cutoff) }
        (chatSessions + localItems).forEach { item ->
            val key = BoundSourceMatcher.normalizeName(item.groupName)
            if (key.isEmpty() || key in bound || key in ignored) return@forEach
            val existing = candidates[key]
            if (existing == null || item.lastActiveEpochMillis >= existing.lastActiveEpochMillis) {
                candidates[key] = item
            }
        }
        return candidates.values.sortedByDescending { it.lastActiveEpochMillis }
    }

    /** 审计日志行 → 本地候选；超出 7 天窗口、无群名或正文预览被丢弃的行不参与合并。 */
    private fun CaptureAuditLog.toLocalItem(cutoff: Long): ActiveNotificationSourceItem? {
        val name = title?.trim().orEmpty()
        if (name.isEmpty() || createdAtEpochMillis < cutoff) return null
        return ActiveNotificationSourceItem(
            groupName = name,
            sourceApp = localSourceAppName(sourceName),
            lastActiveEpochMillis = createdAtEpochMillis,
        )
    }

    private fun localSourceAppName(channelName: String?): String =
        runCatching { NotifySource.valueOf(channelName ?: "") }
            .getOrNull()
            ?.displayName
            ?: "本地记录"
}
