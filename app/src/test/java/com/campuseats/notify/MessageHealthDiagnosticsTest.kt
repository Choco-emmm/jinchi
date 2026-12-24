package com.campuseats.notify

import com.campuseats.core.DAY_MILLIS
import com.campuseats.parser.ParseMode
import com.campuseats.parser.TriggerMode
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.CaptureAuditLog
import com.campuseats.storage.DurableInboxEntry
import com.campuseats.storage.InboxStatus
import com.campuseats.storage.WatchSource
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * B36 消息与提醒健康排查（spec 第 35、52、127、134 条）。
 *
 * 纯本地只读分类：区分未收到 / 没有可读正文 / 无法匹配本场；无样本显示等待首次消息；
 * 断连给出可恢复入口所需的连接状态。不读微信关注名单，也不从消息缺失推断是否出发。
 */
class MessageHealthDiagnosticsTest {

    private val now = 1_760_000_000_000L

    private fun source(
        id: String = "s-1",
        merchantId: String = "m-1",
        name: String = "午餐群",
        createdAt: Long = now - 2 * DAY_MILLIS,
        enabled: Boolean = true,
    ) = WatchSource(
        id = id,
        merchantId = merchantId,
        sourceName = name,
        sourceType = WatchSourceType.GROUP_CHAT,
        enabled = enabled,
        triggerMode = TriggerMode.CONDITIONAL,
        triggerAtAll = true,
        triggerKeywords = listOf("开团"),
        parseMode = ParseMode.LOCAL_ONLY,
        createdAtEpochMillis = createdAt,
    )

    private fun entry(
        body: String,
        sourceKey: String = "午餐群",
        receivedAt: Long = now - DAY_MILLIS,
        expiresAt: Long = now + DAY_MILLIS,
        status: InboxStatus = InboxStatus.DONE,
        retryCount: Int = 0,
        own: Boolean = false,
    ) = DurableInboxEntry(
        id = "e-${body.hashCode()}-$receivedAt-$own",
        sourceKey = sourceKey,
        merchantId = "m-1",
        rawBody = body,
        receivedAt = receivedAt,
        status = status,
        retryCount = retryCount,
        nextRetryAt = null,
        expiresAt = expiresAt,
        channelTarget = null,
        isOwnMessage = own,
    )

    private fun audit(
        sourceName: String = "午餐群",
        outcome: String = "Ignored",
        rejectReason: String? = null,
        createdAt: Long = now - 2 * 3_600_000L,
        id: String = "a-1",
    ) = CaptureAuditLog(
        id = id,
        sourceName = sourceName,
        channelId = null,
        title = null,
        bodyPreview = "脱敏摘要",
        outcome = outcome,
        cleaned = false,
        leadId = null,
        activityId = null,
        rejectReason = rejectReason,
        hitKeyword = null,
        hitOrigin = null,
        createdAtEpochMillis = createdAt,
    )

    private fun evaluate(
        permissionGranted: Boolean = true,
        listenerConnected: Boolean = true,
        batteryIgnored: Boolean = true,
        hostingPaused: Boolean = false,
        sources: List<WatchSource> = emptyList(),
        inbox: List<DurableInboxEntry> = emptyList(),
        auditLogs: List<CaptureAuditLog> = emptyList(),
        health: NotificationHealthStatus = NotificationHealthStatus.EMPTY,
    ) = MessageHealthDiagnostics.evaluate(
        permissionGranted = permissionGranted,
        listenerConnected = listenerConnected,
        batteryOptimizationIgnored = batteryIgnored,
        hostingPaused = hostingPaused,
        sources = sources,
        inboxEntries = inbox,
        auditLogs = auditLogs,
        healthStatus = health,
        nowMillis = now,
    )

    @Test
    fun permissionMissingReportedAsDisconnectedWithoutRecoveryAssumption() {
        val overview = evaluate(permissionGranted = false, listenerConnected = false)

        assertThat(overview.connection).isEqualTo(MessageConnectionState.PERMISSION_MISSING)
        assertThat(overview.hasAnySample).isFalse()
    }

    @Test
    fun grantedButListenerDisconnectedReportedSeparately() {
        val overview = evaluate(permissionGranted = true, listenerConnected = false)

        assertThat(overview.connection).isEqualTo(MessageConnectionState.LISTENER_DISCONNECTED)
    }

    @Test
    fun grantedAndConnectedIsHealthy() {
        val overview = evaluate(permissionGranted = true, listenerConnected = true)

        assertThat(overview.connection).isEqualTo(MessageConnectionState.CONNECTED)
    }

    @Test
    fun freshlyBoundSourceWithNoArrivalShowsWaitingFirstMessage() {
        val boundRecently = source(createdAt = now - 12 * 60 * 60_000L)
        val overview = evaluate(sources = listOf(boundRecently))

        val row = overview.sources.single()
        assertThat(row.diagnosis).isEqualTo(SourceDiagnosis.WAITING_FIRST)
        assertThat(row.latestReceivedAt).isNull()
        assertThat(overview.needsFollowGuidance).isFalse()
    }

    @Test
    fun sourceOlderThanADayWithNoArrivalIsNotReceived() {
        val overview = evaluate(sources = listOf(source()))

        val row = overview.sources.single()
        assertThat(row.diagnosis).isEqualTo(SourceDiagnosis.NOT_RECEIVED)
        assertThat(overview.needsFollowGuidance).isTrue()
    }

    @Test
    fun arrivalWithoutReadableBodyIsSeparatedFromNotReceived() {
        val overview = evaluate(sources = listOf(source()), inbox = listOf(entry("   ")))

        val row = overview.sources.single()
        assertThat(row.diagnosis).isEqualTo(SourceDiagnosis.NO_READABLE_BODY)
        assertThat(row.arrivalCount).isEqualTo(1)
    }

    @Test
    fun bodyPresentButIgnoredByRulesCannotMatchThisActivity() {
        val reason = "屏蔽词过滤"
        val overview = evaluate(
            sources = listOf(source()),
            inbox = listOf(entry("广告君 明天开团")),
            auditLogs = listOf(audit(outcome = "Ignored", rejectReason = reason)),
        )

        val row = overview.sources.single()
        assertThat(row.diagnosis).isEqualTo(SourceDiagnosis.CANNOT_MATCH_ACTIVITY)
        assertThat(row.retainReason).isEqualTo(reason)
        assertThat(row.latestRecognizedAt).isNotNull()
    }

    @Test
    fun recognizedOutcomeIsMatchedWithRecognizedTime() {
        val recognizedAt = now - 3_600_000L
        val overview = evaluate(
            sources = listOf(source()),
            inbox = listOf(entry("明天午餐开团 12:00 截单")),
            auditLogs = listOf(audit(outcome = "AutoPromoted", createdAt = recognizedAt)),
        )

        val row = overview.sources.single()
        assertThat(row.diagnosis).isEqualTo(SourceDiagnosis.MATCHED)
        assertThat(row.latestRecognizedAt).isEqualTo(recognizedAt)
        assertThat(overview.needsFollowGuidance).isFalse()
    }

    @Test
    fun globalTimesAggregateAcrossSources() {
        val lunch = source(id = "s-lunch", name = "午餐群", createdAt = now - 2 * DAY_MILLIS)
        val dinner = source(id = "s-dinner", merchantId = "m-2", name = "晚餐群", createdAt = now - 2 * DAY_MILLIS)
        val overview = evaluate(
            sources = listOf(lunch, dinner),
            inbox = listOf(
                entry("午餐开团", sourceKey = "午餐群", receivedAt = now - 2 * 3_600_000L),
                entry("晚餐开团", sourceKey = "晚餐群", receivedAt = now - 3_600_000L),
            ),
            auditLogs = listOf(
                audit(sourceName = "午餐群", outcome = "CutoffUpdated", createdAt = now - 2 * 3_600_000L),
                audit(sourceName = "晚餐群", outcome = "DeliveryUpdated", createdAt = now - 3_600_000L, id = "a-2"),
            ),
        )

        assertThat(overview.latestGlobalReceivedAt).isEqualTo(now - 3_600_000L)
        assertThat(overview.latestGlobalRecognizedAt).isEqualTo(now - 3_600_000L)
        assertThat(overview.sources).hasSize(2)
    }

    @Test
    fun disabledSourceIsListedButExcludedFromDiagnosisGuidance() {
        val overview = evaluate(
            sources = listOf(source(enabled = false)),
            inbox = emptyList(),
        )

        val row = overview.sources.single()
        assertThat(row.diagnosis).isEqualTo(SourceDiagnosis.DISABLED)
        assertThat(overview.needsFollowGuidance).isFalse()
    }

    @Test
    fun ordinaryMessageOnAnotherSourceMeansDoNotRepeatFollowSetup() {
        val lunch = source(id = "s-lunch", name = "午餐群")
        val dinner = source(id = "s-dinner", merchantId = "m-2", name = "晚餐群")
        val overview = evaluate(
            sources = listOf(lunch, dinner),
            inbox = listOf(entry("晚餐正常开团", sourceKey = "晚餐群")),
        )

        assertThat(overview.hasOrdinaryMessage).isTrue()
        assertThat(overview.sources.first { it.sourceId == "s-lunch" }.diagnosis)
            .isEqualTo(SourceDiagnosis.NOT_RECEIVED)
    }

    @Test
    fun failedAndProcessingInboxEntriesAreCounted() {
        val overview = evaluate(
            sources = listOf(source()),
            inbox = listOf(
                entry("失败消息", status = InboxStatus.FAILED, retryCount = 2),
                entry("待处理消息", status = InboxStatus.PENDING),
                entry("处理中消息", status = InboxStatus.PROCESSING),
            ),
        )

        assertThat(overview.failedCount).isEqualTo(1)
        assertThat(overview.processingCount).isEqualTo(2)
    }

    @Test
    fun ownAndExpiredEntriesDoNotCountAsArrival() {
        val bound = source()
        val overview = evaluate(
            sources = listOf(bound),
            inbox = listOf(
                entry("自己发的", own = true),
                entry("已过期", expiresAt = now - 1),
            ),
        )

        val row = overview.sources.single()
        assertThat(row.diagnosis).isEqualTo(SourceDiagnosis.NOT_RECEIVED)
        assertThat(row.arrivalCount).isEqualTo(0)
    }
}
