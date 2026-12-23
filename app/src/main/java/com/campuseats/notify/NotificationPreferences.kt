package com.campuseats.notify

import com.campuseats.storage.BoundSourceMatcher
import com.campuseats.storage.UserPreferences

/** DataStore 偏好 → 渠道策略使用的本地捕获策略快照。 */
fun UserPreferences.toNotificationPolicy(): NotificationPolicy = NotificationPolicy(
    ignoredSources = ignoredSources,
    hosting = toNotificationHostingPolicy(),
)

/** DataStore 偏好 → 群消息托管策略快照；旧数据 / 非法枚举回落出厂默认。 */
fun UserPreferences.toNotificationHostingPolicy(): NotificationHostingPolicy {
    val globalMode = runCatching { NotificationGroupMode.valueOf(notifyGlobalGroupMode) }
        .getOrNull() ?: NotificationGroupMode.KEEP
    val scope = runCatching { NotificationReminderScope.valueOf(notifyReminderScope) }
        .getOrNull() ?: NotificationReminderScope.CURATED
    val perGroupModes = notifyPerGroupModes.mapNotNull { (rawName, mode) ->
        val key = BoundSourceMatcher.normalizeName(rawName)
        val normalized = runCatching { NotificationGroupMode.valueOf(mode) }.getOrNull()
            ?: return@mapNotNull null
        if (key.isEmpty()) null else key to normalized
    }.toMap()
    return NotificationHostingPolicy(
        enabled = notifyHostingEnabled,
        paused = notifyHostingPaused,
        globalMode = globalMode,
        reminderScope = scope,
        perGroupModes = perGroupModes,
        customReminderChannels = notifyCustomReminderChannels,
    )
}
