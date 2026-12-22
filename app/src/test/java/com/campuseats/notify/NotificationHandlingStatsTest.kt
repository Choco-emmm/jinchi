package com.campuseats.notify

import com.campuseats.storage.CaptureAuditLog
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** B28 处理量 / 原因聚合：按结果、收起状态与保留原因分组，不携带正文。 */
class NotificationHandlingStatsTest {

    private fun log(
        outcome: String,
        cleaned: Boolean = false,
        reason: String? = null,
    ) = CaptureAuditLog(
        id = java.util.UUID.randomUUID().toString(),
        sourceName = null,
        channelId = null,
        title = null,
        bodyPreview = null,
        outcome = outcome,
        cleaned = cleaned,
        leadId = null,
        activityId = null,
        rejectReason = reason,
        createdAtEpochMillis = 1L,
    )

    @Test
    fun aggregatesTotalCollapsedByOutcomeAndReason() {
        val summary = listOf(
            log("LeadCreated", cleaned = true, reason = "已收起同一条通知"),
            log("LeadCreated"),
            log("Failed", reason = "保存失败"),
            log("Ignored", reason = "纯履约到货 / 存柜通知"),
        ).toHandlingSummary()

        assertThat(summary.total).isEqualTo(4)
        assertThat(summary.collapsed).isEqualTo(1)
        assertThat(summary.byOutcome).containsExactly("LeadCreated", 2, "Failed", 1, "Ignored", 1)
        assertThat(summary.byReason).containsExactly(
            "已收起同一条通知", 1,
            "保存失败", 1,
            "纯履约到货 / 存柜通知", 1,
        )
    }

    @Test
    fun emptyLog_hasZeroTotals() {
        val summary = emptyList<CaptureAuditLog>().toHandlingSummary()
        assertThat(summary.total).isEqualTo(0)
        assertThat(summary.collapsed).isEqualTo(0)
        assertThat(summary.byOutcome).isEmpty()
        assertThat(summary.byReason).isEmpty()
    }
}
