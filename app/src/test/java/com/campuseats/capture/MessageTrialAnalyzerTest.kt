package com.campuseats.capture

import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.SupplyMode
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.TestFixtures
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * B16 识别试跑：只读预览分类与字段解析回归。试跑不写库、不建活动、不发提醒，
 * 因此用纯本地解析器 + 内存商家清单验证，不注入任何仓储。
 */
class MessageTrialAnalyzerTest {

    private val clock = FakeClock(1_760_000_000_000L) // 2025-10-09 周四 14:13 CST
    private val analyzer = MessageTrialAnalyzer()

    private fun merchants(vararg names: com.campuseats.storage.MerchantProfile) = names.toList()

    @Test
    fun openMessage_matchesMerchantAndParsesSlot() {
        val bread = TestFixtures.merchantProfile(
            id = "m-bread",
            name = "面包商家B",
            supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
            stance = MerchantStance.FAVORITE,
        )

        val result = analyzer.analyze(
            text = "面包商家B：明日下午团开啦 栗子泥奶酪球",
            merchants = merchants(bread),
            clock = clock,
            sourceName = "面包商家B群",
            sourceType = WatchSourceType.GROUP_CHAT,
        )

        assertThat(result.type).isEqualTo(MessageTrialType.OPEN)
        assertThat(result.matchedMerchantId).isEqualTo("m-bread")
        assertThat(result.matchedMerchantName).isEqualTo("面包商家B")
        assertThat(result.insufficient).isFalse()
        assertThat(result.slots).isNotEmpty()
        assertThat(result.evidence).isNotEmpty()
    }

    @Test
    fun countdownCutoff_isClassifiedAsCutoff() {
        val result = analyzer.analyze("还有10分钟截单", merchants = emptyList(), clock = clock)

        assertThat(result.type).isEqualTo(MessageTrialType.CUTOFF)
        assertThat(result.insufficient).isFalse()
    }

    @Test
    fun stopClosure_isClassifiedAsStopClosed() {
        val result = analyzer.analyze(
            "以上接龙都有，现在停接。明早有多余在群里通知",
            merchants = emptyList(),
            clock = clock,
        )

        assertThat(result.type).isEqualTo(MessageTrialType.STOP_CLOSED)
        assertThat(result.insufficient).isFalse()
    }

    @Test
    fun fulfillmentNotice_isClassifiedAsDelivery() {
        val result = analyzer.analyze(
            "已送达，到三饭取餐了",
            merchants = emptyList(),
            clock = clock,
        )

        assertThat(result.type).isEqualTo(MessageTrialType.DELIVERY)
        assertThat(result.insufficient).isFalse()
    }

    @Test
    fun questionMessage_isClassifiedAsChat() {
        val result = analyzer.analyze(
            "请问今天还有面包吗？",
            merchants = emptyList(),
            clock = clock,
        )

        assertThat(result.type).isEqualTo(MessageTrialType.CHAT)
        assertThat(result.insufficient).isFalse()
        assertThat(result.matchedMerchantId).isNull()
    }

    @Test
    fun blankText_isInsufficientWaitingForFirstMessage() {
        val result = analyzer.analyze("", merchants = emptyList(), clock = clock)

        assertThat(result.insufficient).isTrue()
        assertThat(result.type).isEqualTo(MessageTrialType.UNKNOWN)
        assertThat(result.evidence).isEqualTo("等待首次消息")
        assertThat(result.slots).isEmpty()
    }

    @Test
    fun noiseMessage_isInsufficientWithoutMerchantOrSlot() {
        val result = analyzer.analyze(
            "[转账] 已收款",
            merchants = emptyList(),
            clock = clock,
        )

        assertThat(result.insufficient).isTrue()
        assertThat(result.type).isEqualTo(MessageTrialType.UNKNOWN)
        assertThat(result.slots).isEmpty()
        assertThat(result.matchedMerchantId).isNull()
    }

    @Test
    fun unmatchedMerchant_leavesPendingConfirmation() {
        val other = TestFixtures.merchantProfile(id = "m-other", name = "北门手作吐司")

        val result = analyzer.analyze(
            "陌生新店群：明天午餐开团 三明治",
            merchants = merchants(other),
            clock = clock,
        )

        assertThat(result.matchedMerchantId).isNull()
        assertThat(result.matchedMerchantName).isNull()
        assertThat(result.insufficient).isFalse()
    }

    @Test
    fun aliasMatch_resolvesMerchant() {
        val shop = TestFixtures.merchantProfile(
            id = "m-shop",
            name = "北门手作吐司",
            aliases = listOf("吐司小群"),
        )

        val result = analyzer.analyze(
            "【吐司小群】明天午餐套餐 12.8 元",
            merchants = merchants(shop),
            clock = clock,
        )

        assertThat(result.matchedMerchantId).isEqualTo("m-shop")
        assertThat(result.slots).isNotEmpty()
    }
}
