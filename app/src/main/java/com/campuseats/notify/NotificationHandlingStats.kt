package com.campuseats.notify

import com.campuseats.storage.CaptureAuditLog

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
