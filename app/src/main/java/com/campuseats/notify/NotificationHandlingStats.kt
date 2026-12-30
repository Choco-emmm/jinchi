package com.campuseats.notify

import com.campuseats.storage.CaptureAuditLog
import com.campuseats.storage.GroupBuyActivity

data class WeeklyNotificationStats(
    val periodStartMillis: Long,
    val periodEndMillis: Long,
    val confirmedCollapsedCount: Int,
    val organizedGroupBuyCount: Int,
    val hasReliableData: Boolean,
)

fun computeWeeklyNotificationStats(
    logs: List<CaptureAuditLog>,
    activities: List<GroupBuyActivity>,
    periodStartMillis: Long,
    periodEndMillis: Long,
): WeeklyNotificationStats {
    val period = periodStartMillis until periodEndMillis
    val collapsed = logs.asSequence()
        .filter { it.createdAtEpochMillis in period && it.dismissStatus == DismissStatus.CONFIRMED.name }
        .distinctBy { it.notificationInstanceId?.takeUnless(String::isBlank) ?: it.id }
        .count()
    val organized = activities.asSequence()
        .filter { it.createdAtEpochMillis in period }
        .distinctBy { it.id }
        .count()
    return WeeklyNotificationStats(
        periodStartMillis, periodEndMillis, collapsed, organized,
        hasReliableData = collapsed > 0 || organized > 0,
    )
}

/**
 * 通知处理量与原因聚合（只读派生，不落新表）。
 *
 * [total] 为本窗口内有审计记录的通知数；[collapsed] 为其中已收起同一条通知的数量；
 * [byOutcome] 按识别结果聚合，[byReason] 按保留 / 收起原因聚合（空原因不计入）。
 */
data class NotificationHandlingSummary(
    val total: Int,
    val collapsed: Int,
    val byOutcome: Map<String, Int>,
    val byReason: Map<String, Int>,
)

/** 审计日志 → 处理量 / 原因聚合；不含标题、正文或群名。 */
fun List<CaptureAuditLog>.toHandlingSummary(): NotificationHandlingSummary {
    val byOutcome = groupingBy { it.outcome }.eachCount()
    val byReason = filter { !it.rejectReason.isNullOrBlank() }
        .groupingBy { it.rejectReason!! }
        .eachCount()
    return NotificationHandlingSummary(
        total = size,
        collapsed = count { it.cleaned },
        byOutcome = byOutcome,
        byReason = byReason,
    )
}
