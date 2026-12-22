package com.campuseats.notify

import com.campuseats.storage.BoundSourceMatcher

/**
 * 单个已授权群的通知处理档位。
 *
 * - [KEEP]：保留原系统通知，今吃只在本机记录线索；
 * - [AUTO_COLLAPSE]：确认绑定且成功保存后，收起被捕获的那一条原通知（仅精确匹配同一条）；
 * - [SILENT]：静默收集，不在本机弹提醒，原通知保留。
 */
enum class NotificationGroupMode {
    KEEP,
    AUTO_COLLAPSE,
    SILENT,
}

/** 今吃提醒范围档位。 */
enum class NotificationReminderScope {
    /** 全面追团：新团、截单、配送、异常全部提醒。 */
    FULL,

    /** 精选提醒（推荐）：特别关注、临近截单、已跟团变动。 */
    CURATED,

    /** 极简免打扰：只提醒已跟团的取餐、发货与异常。 */
    MINIMAL,

    /** 逐项自定义：见 [NotificationHostingPolicy.customReminderChannels]。 */
    CUSTOM,
}

/**
 * 群消息托管偏好快照（DataStore 读取后的不可变值）。
 *
 * 默认关闭：老用户与旧数据读取时均回到出厂默认，不主动监听收起。
 * [perGroupModes] 键为归一化后的来源会话名（见 [BoundSourceMatcher.normalizeName]），
 * 未配置的群回落到 [globalMode]。
 */
data class NotificationHostingPolicy(
    val enabled: Boolean = false,
    val paused: Boolean = false,
    val globalMode: NotificationGroupMode = NotificationGroupMode.KEEP,
    val reminderScope: NotificationReminderScope = NotificationReminderScope.CURATED,
    val perGroupModes: Map<String, NotificationGroupMode> = emptyMap(),
    val customReminderChannels: Set<String> = emptySet(),
) {
    /** 解析某会话名生效的处理档位：逐群覆盖优先，否则全局默认。 */
    fun modeFor(sourceKey: String): NotificationGroupMode {
        val key = BoundSourceMatcher.normalizeName(sourceKey)
        if (key.isEmpty()) return globalMode
        return perGroupModes[key] ?: globalMode
    }

    companion object {
        /** 出厂默认：关闭、不暂停、保留原通知、精选提醒。 */
        val DEFAULT = NotificationHostingPolicy()
    }
}
