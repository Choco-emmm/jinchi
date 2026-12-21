package com.campuseats.capture

import com.campuseats.core.DAY_MILLIS
import com.campuseats.parser.ParseMode
import com.campuseats.parser.StoredKeywordList
import com.campuseats.parser.TriggerMode
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.DurableInboxEntry
import com.campuseats.storage.InboxStatus
import com.campuseats.storage.WatchSource
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** 配置体检：纯本地、零成本，覆盖零到达、全被过滤、样本偏少与两类配置问题。 */
class SourceConfigCheckupEvaluatorTest {

    private val now = 1_760_000_000_000L
    private val global = StoredKeywordList.seed()

    private fun source(
        createdAt: Long = now - 2 * DAY_MILLIS,
        enabled: Boolean = true,
        triggerMode: TriggerMode = TriggerMode.CONDITIONAL,
        parseMode: ParseMode = ParseMode.LOCAL_ONLY,
        triggerAtAll: Boolean = true,
        triggerKeywords: List<String> = listOf("开团"),
        keywordList: StoredKeywordList = StoredKeywordList(),
    ) = WatchSource(
        id = "s-1",
        merchantId = "m-1",
        sourceName = "午餐群",
        sourceType = WatchSourceType.GROUP_CHAT,
        enabled = enabled,
        keywordList = keywordList,
        triggerMode = triggerMode,
        triggerAtAll = triggerAtAll,
        triggerKeywords = triggerKeywords,
        parseMode = parseMode,
        createdAtEpochMillis = createdAt,
    )

    private fun entry(
        body: String,
        sourceKey: String = "午餐群",
        receivedAt: Long = now - DAY_MILLIS,
        expiresAt: Long = now + DAY_MILLIS,
        own: Boolean = false,
    ) = DurableInboxEntry(
        id = "e-${body.hashCode()}-$receivedAt-$own",
        sourceKey = sourceKey,
        merchantId = "m-1",
        rawBody = body,
        receivedAt = receivedAt,
        status = InboxStatus.PENDING,
        retryCount = 0,
        nextRetryAt = null,
        expiresAt = expiresAt,
        channelTarget = null,
        isOwnMessage = own,
    )

    @Test
    fun zeroArrivalAfterBoundDayExplainsWechatPush() {
        val findings = SourceConfigCheckupEvaluator.fromInbox(source(), emptyList(), global, emptyList(), now)

        assertThat(findings.map { it.issue }).containsExactly(SourceCheckupIssue.ZERO_ARRIVAL)
        val finding = findings.single()
        assertThat(finding.title).isEqualTo("绑定以来没收到过这个群的通知")
        assertThat(finding.detail).contains("关注的群成员")
        assertThat(finding.detail).contains("@所有人")
        assertThat(finding.detail).contains("免打扰")
    }

    @Test
    fun zeroArrivalBeyondRetentionWindowSaysLastSevenDays() {
        val findings = SourceConfigCheckupEvaluator.fromInbox(
            source(createdAt = now - 10 * DAY_MILLIS), emptyList(), global, emptyList(), now,
        )

        assertThat(findings.single().title).isEqualTo("近 7 天没收到过这个群的通知")
    }

    @Test
    fun freshlyBoundSourceDoesNotWarnZeroArrival() {
        val findings = SourceConfigCheckupEvaluator.fromInbox(
            source(createdAt = now - 12 * 60 * 60 * 1000L), emptyList(), global, emptyList(), now,
        )

        assertThat(findings).isEmpty()
    }

    @Test
    fun disabledOrIgnoredSourcesSkipCheckup() {
        assertThat(
            SourceConfigCheckupEvaluator.fromInbox(source(enabled = false), emptyList(), global, emptyList(), now),
        ).isEmpty()
        assertThat(
            SourceConfigCheckupEvaluator.fromInbox(
                source(), listOf(entry("今天开团")), global, listOf("午餐群"), now,
            ),
        ).isEmpty()
    }

    @Test
    fun blockedArrivalsStillCountAsArrivedAndReportAllFiltered() {
        val withBlockWord = source(
            keywordList = StoredKeywordList(open = listOf("开团"), block = listOf("广告君")),
        )
        val findings = SourceConfigCheckupEvaluator.fromInbox(
            withBlockWord, listOf(entry("广告君 明天开团")), global, emptyList(), now,
        )

        assertThat(findings.map { it.issue }).containsExactly(SourceCheckupIssue.ALL_FILTERED)
        assertThat(findings.single().title).isEqualTo("收到 1 条通知，全被屏蔽词或发送人过滤了")
    }

    @Test
    fun lowSamplesBelowGuideThreshold() {
        val bodies = List(3) { "今日午餐开团 $it" }
        val findings = SourceConfigCheckupEvaluator.fromInbox(
            source(), bodies.map { entry(it) }, global, emptyList(), now,
        )

        assertThat(findings.map { it.issue }).containsExactly(SourceCheckupIssue.LOW_SAMPLES)
        assertThat(findings.single().title).isEqualTo("可用样本偏少：近 7 天仅 3 条通知")
    }

    @Test
    fun fiveEffectiveSamplesProduceNoFinding() {
        val bodies = List(5) { "今日午餐开团 $it" }
        val findings = SourceConfigCheckupEvaluator.fromInbox(
            source(), bodies.map { entry(it) }, global, emptyList(), now,
        )

        assertThat(findings).isEmpty()
    }

    @Test
    fun emptyConditionReported() {
        val findings = SourceConfigCheckupEvaluator.fromInbox(
            source(createdAt = now - 60 * 60 * 1000L, triggerAtAll = false, triggerKeywords = emptyList()),
            emptyList(), global, emptyList(), now,
        )

        assertThat(findings.map { it.issue }).containsExactly(SourceCheckupIssue.EMPTY_CONDITION)
        assertThat(findings.single().title).isEqualTo("触发条件全空，暂不解析该来源")
    }

    @Test
    fun aiPausedReported() {
        val findings = SourceConfigCheckupEvaluator.fromInbox(
            source(
                createdAt = now - 60 * 60 * 1000L,
                parseMode = ParseMode.AI_ENHANCED,
                triggerMode = TriggerMode.ANY_NOTIFICATION,
            ),
            emptyList(), global, emptyList(), now,
        )

        assertThat(findings.map { it.issue }).containsExactly(SourceCheckupIssue.AI_PAUSED)
        assertThat(findings.single().title).isEqualTo("智能增强被暂停，正退回纯本地")
    }

    @Test
    fun aiPausedIsListedBeforeZeroArrival() {
        val findings = SourceConfigCheckupEvaluator.fromInbox(
            source(parseMode = ParseMode.AI_ENHANCED, triggerMode = TriggerMode.ANY_NOTIFICATION),
            emptyList(), global, emptyList(), now,
        )

        assertThat(findings.map { it.issue })
            .containsExactly(SourceCheckupIssue.AI_PAUSED, SourceCheckupIssue.ZERO_ARRIVAL).inOrder()
    }

    @Test
    fun fromInboxIgnoresOtherSourcesOwnOldAndExpiredEntries() {
        val bound = source()
        val ignoredEntries = listOf(
            entry("今天开团", sourceKey = "晚餐群"),
            entry("今天开团", own = true),
            entry("今天开团", receivedAt = bound.createdAtEpochMillis - 1),
            entry("今天开团", expiresAt = now - 1),
        )
        val findings = SourceConfigCheckupEvaluator.fromInbox(bound, ignoredEntries, global, emptyList(), now)
        assertThat(findings.map { it.issue }).containsExactly(SourceCheckupIssue.ZERO_ARRIVAL)

        val arrived = SourceConfigCheckupEvaluator.fromInbox(
            bound, ignoredEntries + entry("今天开团"), global, emptyList(), now,
        )
        assertThat(arrived.map { it.issue }).containsExactly(SourceCheckupIssue.LOW_SAMPLES)
    }
}