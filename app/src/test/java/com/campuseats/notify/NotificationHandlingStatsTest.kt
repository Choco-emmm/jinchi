package com.campuseats.notify

import com.campuseats.storage.CaptureAuditLog
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyDisposition
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** B28 处理量 / 原因聚合：按结果、收起状态与保留原因分组，不携带正文。 */
class NotificationHandlingStatsTest {

    private fun confirmed(instance: String?) = log("LeadCreated").copy(
        dismissStatus = DismissStatus.CONFIRMED.name,
        notificationInstanceId = instance,
    )

    private fun activity(id: String, created: Long = 1L) = GroupBuyActivity(
        id = id,
        merchantId = "merchant",
        channelEntryId = null,
        openAtEpochMillis = null,
        cutoffAtEpochMillis = null,
        cutoffIsEstimated = false,
        pickupAtEpochMillis = null,
        summary = "",
        isClosed = false,
        disposition = GroupBuyDisposition.PENDING,
        manuallyEdited = false,
        createdAtEpochMillis = created,
        updatedAtEpochMillis = created,
    )

    @Test
    fun adjacentWeeksCountBoundaryOnlyInLaterWeek() {
        val week = 7 * 86_400_000L
        val logs = listOf(confirmed("boundary").copy(createdAtEpochMillis = week))
        val activities = listOf(activity("boundary", week))
        assertThat(computeWeeklyNotificationStats(logs, activities, 0, week))
            .isEqualTo(WeeklyNotificationStats(0, week, 0, 0, false))
        assertThat(computeWeeklyNotificationStats(logs, activities, week, week * 2))
            .isEqualTo(WeeklyNotificationStats(week, week * 2, 1, 1, true))
        assertThat(computeWeeklyNotificationStats(logs, activities, week * 2, week * 3).hasReliableData)
            .isFalse()
    }

    @Test
    fun repeatedCallbacksForFoldedNotificationCountOnceWithoutActivity() {
        val folded = confirmed("folded").copy(bodyPreview = "[20条] 群消息")
        val logs = listOf(folded, folded.copy(id = "callback"))
        assertThat(computeWeeklyNotificationStats(logs, emptyList(), 1, 10))
            .isEqualTo(WeeklyNotificationStats(1, 10, 1, 0, true))
    }

    @Test
    fun missingAndBlankInstancesUseLogId() {
        val first = confirmed(null)
        val logs = listOf(first, first.copy(notificationInstanceId = " "), confirmed(" "), confirmed(""))
        assertThat(computeWeeklyNotificationStats(logs, emptyList(), 1, 10).confirmedCollapsedCount)
            .isEqualTo(3)
    }

    @Test
    fun distinctCreationsCountWithoutCollapseAndUpdatesDoNotCount() {
        val first = activity("first")
        val activities = listOf(
            first, first.copy(updatedAtEpochMillis = 5), activity("second"),
            activity("older", 0).copy(updatedAtEpochMillis = 5),
        )
        assertThat(computeWeeklyNotificationStats(emptyList(), activities, 1, 10))
            .isEqualTo(WeeklyNotificationStats(1, 10, 0, 2, true))
    }

    @Test
    fun emptyOrUnconfirmedRecordsNeverProvideReliableCounts() {
        val empty = WeeklyNotificationStats(1, 10, 0, 0, false)
        assertThat(computeWeeklyNotificationStats(emptyList(), emptyList(), 1, 10)).isEqualTo(empty)
        for (status in listOf(null, "FAILED", "REQUESTED", "UNCONFIRMED", "SKIPPED", "USER_SWIPED", "REPLACED")) {
            val entry = log("Ignored", cleaned = true).copy(dismissStatus = status)
            assertThat(computeWeeklyNotificationStats(listOf(entry), emptyList(), 1, 10)).isEqualTo(empty)
        }
    }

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
